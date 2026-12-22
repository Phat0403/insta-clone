# insta-clone

[![CI](https://github.com/Phat0403/insta-clone/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/Phat0403/insta-clone/actions/workflows/ci.yml)

A full-stack photo sharing app in the style of Instagram: Spring Boot, React, PostgreSQL and Valkey
(Redis-compatible), with a precomputed home feed and real-time chat, load-tested on 100,000 users and
20 million follows.

![Home feed](docs/images/home.webp)

| Direct messages | Profile |
|---|---|
| ![Direct messages with a shared post](docs/images/messages.webp) | ![Profile with photo grid](docs/images/profile.webp) |

| Post and comments | Dark mode |
|---|---|
| ![Post page](docs/images/post.webp) | ![Home feed in dark mode](docs/images/home-dark.webp) |

<p align="center"><img src="docs/images/phone.webp" alt="Home feed on a phone" width="260"></p>

## Measured results

| | Before | After |
|---|---|---|
| Home feed p95, reader following 2,000 people, 50 requests/s | 73 ms | **18 ms** |
| Home feed peak throughput, same reader | 98 requests/s | **370 requests/s** |
| Chat delivery p95 across two API instances, 2,000 open sockets, 200 messages/s | | **at most 19 ms** |

"Before" is a tuned SQL query on every read; "after" is timelines precomputed in Valkey. All
94,510 chat messages of the test arrived exactly once. Everything ran on one laptop, load generator
included, so the numbers compare designs and are not production capacity. For readers following only
50 people the plain query is faster. Method and full tables:
[`docs/benchmarks/feed-and-chat.md`](docs/benchmarks/feed-and-chat.md).

## Features

- Sign up and log in with a password or Google, rotating refresh tokens, rate limits
- Profiles with avatar and bio, follow and unfollow, username search
- Posts with up to 10 photos, likes (double-tap too), comments
- Home feed of the people you follow, loading more on scroll
- 1-to-1 chat with message requests, read receipts, typing indicator and shared posts
- Phone, tablet and desktop layouts, light and dark

Instagram features the app does not have (Explore, Reels, notifications, stories, saved posts, calls)
are shown as buttons marked "Coming soon".

## How it works

```mermaid
flowchart LR
  web["React web app"] -->|REST| api["API"]
  web <-->|WebSocket| api
  web -->|"presigned upload"| s3[("S3 storage")]
  api --> pg[("PostgreSQL")]
  api <-->|"timelines, counters, pub/sub"| vk[("Valkey")]
  pg -->|"job queue"| worker["Worker"]
  worker -->|"photo sizes"| s3
  worker -->|"feed fan-out"| vk
```

- **Hybrid feed.** A new post is pushed into its followers' timelines; posts by accounts with
  10,000+ followers are merged in when the feed is read. A lost timeline is rebuilt from Postgres.
  [`feed.md`](docs/architecture/feed.md)
- **Chat on several servers.** Each API instance subscribes to the Valkey channels of the users
  connected to it. Resending a message never duplicates it, and clients catch up after a reconnect.
  [`messages.md`](docs/architecture/messages.md)
- **Background jobs in Postgres.** Jobs are written in the same transaction as the data, then run
  with retries. Photos lose their metadata and get WebP sizes before anyone else sees them.
  [`job-queue.md`](docs/architecture/job-queue.md), [`media.md`](docs/architecture/media.md)
- **Buffered like counts.** Counted in Valkey, applied to Postgres every 5 seconds and checked
  against the real likes. [`counters.md`](docs/architecture/counters.md#like-counts-buffered)
- **Safe deployments.** Before a release, the version already running is started against the new
  database schema; if it cannot start, the release stops. [`deployment.md`](docs/deployment.md)

More: [module layout](docs/architecture.md), [sessions and security](docs/architecture/auth.md),
[infrastructure](docs/infrastructure.md), [telemetry](docs/observability.md),
[synthetic dataset](docs/benchmarks/dataset.md).

**Stack:** Java 25, Spring Boot 4, PostgreSQL 18, Valkey, React 19, TypeScript, TanStack Query, Tailwind,
Docker, Terraform, Google Cloud, Cloudflare (Pages, R2), GitHub Actions, Testcontainers, Vitest,
Playwright, k6.

**Status:** the app ran on Google Cloud and Cloudflare in December 2026 and is offline now to save cost;
the Terraform code and deployment workflow are in the repository. Features were planned as
[OpenSpec](openspec/) changes and built with Claude Code.

## Prerequisites

- JDK 25 (`java -version`)
- Node.js 22.12+ (24 LTS recommended) and npm
- Docker with Docker Compose v2
- libvips 8.15+ for the worker and its tests (the worker image has its own): `apt install
  libvips42t64` (Debian/Ubuntu), `brew install vips` (macOS), or on Windows the
  `vips-dev-x64-web` zip from [libvips/build-win64-mxe](https://github.com/libvips/build-win64-mxe/releases)
  with its `bin` folder on `PATH`

Maven is not needed: the backend uses the Maven Wrapper (`./mvnw`, or `mvnw.cmd` on Windows).

## Run it locally

All commands run from the repository root unless noted.

1. Start the dependencies (Postgres, Valkey, MinIO). Host ports are 15432, 16379 and 19000/19001
   so they do not clash with other local projects:

   ```sh
   docker compose -f deploy/compose.dev.yaml up -d
   ```

2. Build the backend once (installs the shared `common` module):

   ```sh
   cd backend && ./mvnw install -DskipTests
   ```

3. Start the API (http://localhost:8080; management on 8081). It applies database migrations on
   startup:

   ```sh
   cd backend && ./mvnw -pl api spring-boot:run
   ```

4. Start the worker (management on http://localhost:8082):

   ```sh
   cd backend && ./mvnw -pl worker spring-boot:run
   ```

5. Start the web app and open http://localhost:5173:

   ```sh
   cd web && npm ci && npm run dev
   ```

Open http://localhost:5173, sign up, and you land on the home page signed in.
http://localhost:5173/status shows the API as **Operational** with version `dev`.

## Configuration

Local runs need no configuration: the `local` Spring profile (the default) matches the compose
ports and includes a development-only JWT secret. Deployed environments run the `cloud` profile,
which reads every setting (database, Valkey, R2, `AUTH_JWT_SECRET`, web origin, ...) from
environment variables the deployment renders from Terraform and Secret Manager, and never migrates
on startup: see [`docs/deployment.md`](docs/deployment.md#configuration). `SPRING_PROFILES_ACTIVE`
must never include `local` there (that profile carries the development secret and auto-migrates).

The compose `app` profile also activates `e2e`, which raises the login and sign-up rate limits so
browser tests can sign up repeatedly.

Stop everything with `docker compose -f deploy/compose.dev.yaml down` (add `-v` to delete the
local data).

### Sign in with Google (optional)

"Continue with Google" on the login and sign-up pages needs an OAuth client from Google. Without
one the button is inert and the API answers `POST /api/v1/auth/google` with 404.

1. In the [Google Cloud console](https://console.cloud.google.com/), open **Google Auth
   Platform** (set up the OAuth consent screen first if asked: app name, support email, audience
   External, and add yourself as a test user while the app is in testing).
2. **Clients → Create client**, type **Web application**. Under **Authorized JavaScript
   origins** add `http://localhost:5173` (and the deployed web origin, `https://insta.<domain>`).
   No redirect URIs are needed: the button uses a popup.
3. Copy the client ID (`…apps.googleusercontent.com`; it is public, no client secret is used) and
   set it in both places, in untracked files:
   - API: env var `AUTH_GOOGLE_CLIENT_ID` (property `app.auth.google.client-id`). For
     `./mvnw -pl api spring-boot:run` export it in the shell; for the compose `app` profile put
     `AUTH_GOOGLE_CLIENT_ID=…` in `deploy/.env` and recreate the api container.
   - Web: `VITE_GOOGLE_CLIENT_ID=…` in `web/.env.local` (see [`web/.env.example`](web/.env.example)),
     then restart `npm run dev`. Production builds read it at build time.
   - Deployed: `google_client_id` in the environment's `terraform.tfvars`; it reaches the API through
     the VM metadata and the web build through the GitHub variable `GOOGLE_CLIENT_ID`
     ([`docs/deployment.md`](docs/deployment.md#first-deployment)).

See [`docs/architecture/auth.md`](docs/architecture/auth.md#sign-in-with-google) for how it works.

### Telemetry (optional)

Local runs export no telemetry. To see traces and metrics locally, start Grafana with
`docker compose -f deploy/compose.dev.yaml --profile observability up -d lgtm` and run the api or
worker with `APP_TELEMETRY_EXPORT_ENABLED=true`; `LOG_FORMAT=json` switches to the cloud log
format. Deployed environments export to Grafana Cloud: [`docs/observability.md`](docs/observability.md).

## Tests

Backend unit and integration tests (integration tests start real containers, so Docker must run):

```sh
cd backend && ./mvnw verify
```

Web checks:

```sh
cd web && npm run lint && npm run typecheck && npm test && npm run build
```

End-to-end tests run the browser against the API image from the compose `app` profile:

```sh
docker compose -f deploy/compose.dev.yaml --profile app up -d --build
cd web && npx playwright install chromium && npm run e2e
```

Every pull request runs the same checks in GitHub Actions; see [`docs/ci.md`](docs/ci.md). The
workflow that deployed `main` is switched off while the demo is offline:
[`docs/deployment.md`](docs/deployment.md).

## Changing the API contract

`docs/api/openapi.json` is a committed snapshot of the API's OpenAPI document, and the web app's
types in `web/src/api/schema.d.ts` are generated from it. The backend build fails when the running
API no longer matches the snapshot. After an intended API change:

```sh
cd backend && ./mvnw -pl api -am verify -Dit.test=OpenApiSnapshotIT \
  -Dfailsafe.failIfNoSpecifiedTests=false -Dsurefire.failIfNoSpecifiedTests=false \
  -Dopenapi.update=true
cd ../web && npm run gen:api
```

Commit both files.

## Third-party code

The web UI foundation is derived from vibeX and shadcn/ui (both MIT); see
[`web/THIRD_PARTY_NOTICES.md`](web/THIRD_PARTY_NOTICES.md). The bundled common-password list comes
from SecLists (MIT); see [`backend/THIRD_PARTY_NOTICES.md`](backend/THIRD_PARTY_NOTICES.md). The photos in
the screenshots are CC0; see [`LICENSES.md`](backend/datagen/image-pool/LICENSES.md).
