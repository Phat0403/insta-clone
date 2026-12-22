// First page of the home feed for readers who follow exactly BUCKET people, at rising request
// rates (open model: requests start on schedule whether or not earlier ones finished).
import exec from "k6/execution";
import http from "k6/http";
import { Counter, Trend } from "k6/metrics";

const BASE = __ENV.BASE || "http://api-a:8080";
const BUCKET = __ENV.BUCKET;
const RATES = (__ENV.RATES || "10,25,50,100,200,400").split(",").map(Number);
const STEP = Number(__ENV.STEP || 30);
const WARMUP = Number(__ENV.WARMUP || 30);
const GAP = 5;
const readers = JSON.parse(open("/data/manifest.json")).buckets[BUCKET];

const latency = new Trend("feed_ms", true);
const ok = new Counter("feed_ok");
const failed = new Counter("feed_failed");

const scenarios = {
  // Every reader once or more, so JIT, pools and cached timelines are warm before measuring.
  warmup: {
    executor: "constant-arrival-rate",
    rate: 20,
    timeUnit: "1s",
    duration: `${WARMUP}s`,
    preAllocatedVUs: 50,
    maxVUs: 200,
    exec: "warmup",
  },
};
const thresholds = {};
RATES.forEach((rate, i) => {
  scenarios[`r${rate}`] = {
    executor: "constant-arrival-rate",
    rate,
    timeUnit: "1s",
    duration: `${STEP}s`,
    startTime: `${WARMUP + GAP + i * (STEP + GAP)}s`,
    preAllocatedVUs: 200,
    maxVUs: 200,
    gracefulStop: `${GAP}s`,
    exec: "read",
    env: { RATE: String(rate) },
  };
  // Always-true thresholds: they make k6 report each metric per rate.
  thresholds[`feed_ms{rate:${rate}}`] = ["p(95)>=0"];
  thresholds[`feed_ok{rate:${rate}}`] = ["count>=0"];
  thresholds[`feed_failed{rate:${rate}}`] = ["count>=0"];
});

export const options = {
  scenarios,
  thresholds,
  setupTimeout: "5m",
  summaryTrendStats: ["med", "p(95)", "p(99)", "max", "count"],
};

export function setup() {
  const tokens = [];
  for (let i = 0; i < readers.length; i += 10) {
    const responses = http.batch(
      readers.slice(i, i + 10).map((reader) => [
        "POST",
        `${BASE}/api/v1/auth/login`,
        JSON.stringify({ identifier: reader.username, password: "synthetic-password" }),
        { headers: { "Content-Type": "application/json" } },
      ]),
    );
    for (const response of responses) {
      if (response.status !== 200) {
        throw new Error(`login failed: ${response.status} ${response.body}`);
      }
      tokens.push(response.json("accessToken"));
    }
  }
  return { tokens };
}

function firstPage(tokens, token) {
  return http.get(`${BASE}/api/v1/feed`, {
    headers: { Authorization: `Bearer ${token}` },
    timeout: "10s",
  });
}

export function warmup({ tokens }) {
  // Round-robin over all readers: the first request of each rebuilds their timeline.
  firstPage(tokens, tokens[exec.scenario.iterationInTest % tokens.length]);
}

export function read({ tokens }) {
  const tags = { rate: __ENV.RATE };
  const response = firstPage(tokens, tokens[Math.floor(Math.random() * tokens.length)]);
  // A full page is 20 posts; anything else would make a fast answer meaningless.
  if (response.status === 200 && response.json("items").length === 20) {
    latency.add(response.timings.duration, tags);
    ok.add(1, tags);
  } else {
    failed.add(1, tags);
  }
}

export function handleSummary(data) {
  const rows = RATES.map((rate) => {
    const ms = data.metrics[`feed_ms{rate:${rate}}`]?.values ?? {};
    const succeeded = data.metrics[`feed_ok{rate:${rate}}`]?.values.count ?? 0;
    return {
      strategy: __ENV.STRATEGY,
      follows: Number(BUCKET),
      targetRps: rate,
      achievedRps: Math.round((succeeded / STEP) * 10) / 10,
      p50: ms.med,
      p95: ms["p(95)"],
      p99: ms["p(99)"],
      failed: data.metrics[`feed_failed{rate:${rate}}`]?.values.count ?? 0,
    };
  });
  const table = rows
    .map((r) =>
      [r.strategy, r.follows, r.targetRps, r.achievedRps, r.p50?.toFixed(1), r.p95?.toFixed(1), r.p99?.toFixed(1), r.failed].join("\t"),
    )
    .join("\n");
  return {
    stdout: `strategy\tfollows\ttarget\tachieved\tp50\tp95\tp99\tfailed\n${table}\n`,
    [`/results/${__ENV.OUT}.json`]: JSON.stringify(rows, null, 2),
  };
}
