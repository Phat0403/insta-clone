// Real-time chat across two api instances: every sender is connected to and posts through api-a,
// every recipient's socket is on api-b, so each delivery crosses Valkey pub/sub. Latency is from
// just before the POST to the frame arriving on the recipient's socket (same clock: one k6 process).
import exec from "k6/execution";
import http from "k6/http";
import { Counter, Trend } from "k6/metrics";
import { setTimeout } from "k6/timers";
import { WebSocket } from "k6/websockets";
import { uuidv4 } from "./uuid.js";

const A = __ENV.BASE_A || "http://api-a:8080";
const B = __ENV.BASE_B || "http://api-b:8080";
const ORIGIN = "http://localhost:5173";
const PAIRS = Number(__ENV.PAIRS || 1000);
const RATES = (__ENV.RATES || "50,100,200,400").split(",").map(Number);
const STEP = Number(__ENV.STEP || 30);
const SOCKET_VUS = 50;
const CONNECT = Number(__ENV.CONNECT || 60);
const GAP = 5;
const TOTAL = CONNECT + RATES.length * (STEP + GAP) + 10;
const users = JSON.parse(open("/data/chat-users.json")).slice(0, PAIRS * 2);

const delivery = new Trend("delivery_ms", true);
const sendTime = new Trend("send_ms", true);
const sent = new Counter("messages_sent");
const received = new Counter("messages_received");
const duplicates = new Counter("messages_duplicated");
const sendFailed = new Counter("messages_send_failed");
const opened = new Counter("sockets_opened");
const dropped = new Counter("sockets_dropped");

const scenarios = {
  sockets: {
    executor: "per-vu-iterations",
    vus: SOCKET_VUS,
    iterations: 1,
    maxDuration: `${TOTAL + 60}s`,
    exec: "sockets",
  },
};
const thresholds = {};
RATES.forEach((rate, i) => {
  scenarios[`r${rate}`] = {
    executor: "constant-arrival-rate",
    rate,
    timeUnit: "1s",
    duration: `${STEP}s`,
    startTime: `${CONNECT + i * (STEP + GAP)}s`,
    preAllocatedVUs: 100,
    maxVUs: 200,
    gracefulStop: `${GAP}s`,
    exec: "send",
    env: { RATE: String(rate) },
  };
  for (const metric of ["messages_sent", "messages_received", "messages_send_failed"]) {
    thresholds[`${metric}{rate:${rate}}`] = ["count>=0"];
  }
  thresholds[`delivery_ms{rate:${rate}}`] = ["p(95)>=0"];
  thresholds[`send_ms{rate:${rate}}`] = ["p(95)>=0"];
});

export const options = {
  scenarios,
  thresholds,
  setupTimeout: "15m",
  summaryTrendStats: ["med", "p(95)", "p(99)", "max", "count"],
};

const jsonHeaders = (token) => ({
  headers: { "Content-Type": "application/json", ...(token ? { Authorization: `Bearer ${token}` } : {}) },
});

function batched(items, size, request, handle) {
  for (let i = 0; i < items.length; i += size) {
    http.batch(items.slice(i, i + size).map(request)).forEach((response, j) => handle(response, i + j));
  }
}

export function setup() {
  const tokens = [];
  batched(
    users,
    16,
    (username) => [
      "POST",
      `${A}/api/v1/auth/login`,
      JSON.stringify({ identifier: username, password: "synthetic-password" }),
      jsonHeaders(),
    ],
    (response, i) => {
      if (response.status !== 200) {
        throw new Error(`login failed: ${response.status} ${response.body}`);
      }
      tokens[i] = response.json("accessToken");
    },
  );
  const conversations = [];
  for (let i = 0; i < PAIRS; i++) {
    const response = http.post(
      `${A}/api/v1/conversations`,
      JSON.stringify({ username: users[PAIRS + i] }),
      jsonHeaders(tokens[i]),
    );
    if (response.status !== 200 && response.status !== 201) {
      throw new Error(`conversation failed: ${response.status} ${response.body}`);
    }
    conversations.push(response.json("id"));
  }
  return { tokens, conversations };
}

/** Each VU holds an equal share of all sockets: users [0, PAIRS) on api-a, the rest on api-b. */
export function sockets({ tokens }) {
  let closing = false;
  const mine = [];
  const seen = new Set();
  // Not __VU: ids of one scenario's VUs are not consecutive, so two could share the same users.
  for (let user = exec.scenario.iterationInTest; user < tokens.length; user += SOCKET_VUS) {
    const base = user < PAIRS ? A : B;
    const response = http.post(`${base}/api/v1/realtime/ticket`, null, {
      headers: { Authorization: `Bearer ${tokens[user]}` },
    });
    const url = `${base.replace("http", "ws")}/api/v1/realtime?ticket=${response.json("ticket")}`;
    const socket = new WebSocket(url, null, { headers: { Origin: ORIGIN } });
    mine.push(socket);
    socket.onopen = () => opened.add(1);
    socket.onclose = () => {
      if (!closing) {
        dropped.add(1);
      }
    };
    socket.onmessage = (event) => {
      const frame = JSON.parse(event.data);
      if (frame.type === "ping") {
        socket.send('{"type":"pong"}');
      } else if (frame.type === "message.created" && user >= PAIRS) {
        const now = Date.now();
        const [, rate, sentAt] = frame.message.text.split("|");
        if (seen.has(frame.message.id)) {
          duplicates.add(1);
          return;
        }
        seen.add(frame.message.id);
        delivery.add(now - Number(sentAt), { rate });
        received.add(1, { rate });
      }
    };
  }
  setTimeout(() => {
    closing = true;
    mine.forEach((socket) => socket.close());
  }, TOTAL * 1000);
}

export function send({ tokens, conversations }) {
  const tags = { rate: __ENV.RATE };
  const pair = Math.floor(Math.random() * PAIRS);
  const response = http.post(
    `${A}/api/v1/conversations/${conversations[pair]}/messages`,
    JSON.stringify({ clientMessageId: uuidv4(), text: `bench|${__ENV.RATE}|${Date.now()}` }),
    jsonHeaders(tokens[pair]),
  );
  if (response.status === 201) {
    sent.add(1, tags);
    sendTime.add(response.timings.duration, tags);
  } else {
    sendFailed.add(1, tags);
  }
}

export function handleSummary(data) {
  const value = (name, stat) => data.metrics[name]?.values[stat] ?? 0;
  const rows = RATES.map((rate) => {
    const tag = `{rate:${rate}}`;
    return {
      sockets: value("sockets_opened", "count"),
      socketsDropped: value("sockets_dropped", "count"),
      duplicated: value("messages_duplicated", "count"),
      targetPerSecond: rate,
      sentPerSecond: Math.round((value(`messages_sent${tag}`, "count") / STEP) * 10) / 10,
      sent: value(`messages_sent${tag}`, "count"),
      received: value(`messages_received${tag}`, "count"),
      sendFailed: value(`messages_send_failed${tag}`, "count"),
      deliveryP50: value(`delivery_ms${tag}`, "med"),
      deliveryP95: value(`delivery_ms${tag}`, "p(95)"),
      deliveryP99: value(`delivery_ms${tag}`, "p(99)"),
      sendP95: value(`send_ms${tag}`, "p(95)"),
    };
  });
  return {
    stdout: `${rows.map((row) => JSON.stringify(row)).join("\n")}\n`,
    [`/results/${__ENV.OUT}.json`]: JSON.stringify(rows, null, 2),
  };
}
