# insta-clone

[![CI](https://github.com/Phat0403/insta-clone/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/Phat0403/insta-clone/actions/workflows/ci.yml)

An Instagram-style photo sharing app built as a full-stack portfolio project: Java 25 / Spring Boot
backend, React web app, PostgreSQL, Valkey and S3-compatible storage. Planning lives in
[`openspec/`](openspec/) (one change per feature) and work is tracked in GitHub issues.

Current state: accounts, profiles, follows, avatars, photo posts, likes, comments and a home
feed. You can sign up, log in and out, find people with the search box, follow them and see
their posts on `/`, edit your name, bio and photo at `/accounts/edit`, publish posts of up to 10
photos at `/create`, view, like and comment on them at `/p/<id>`, browse the grid on `/<username>`, and delete your own
(images upload straight to object storage, see
[`docs/architecture/media.md`](docs/architecture/media.md)); the system status page is at `/status`. See [`docs/architecture.md`](docs/architecture.md) for the
module layout and conventions and [`docs/architecture/auth.md`](docs/architecture/auth.md) for
how sessions work. A synthetic dataset (100,000 users, 20 million follows, 1 million posts with
real CC0 photos) can be generated for performance work: see
[`docs/benchmarks/dataset.md`](docs/benchmarks/dataset.md). Background work runs through a
transactional job queue in Postgres: [`docs/architecture/job-queue.md`](docs/architecture/job-queue.md).
Post photos are processed in the background (type check, metadata stripping, WebP sizes,
blurhash) before others see them: [`docs/architecture/media.md`](docs/architecture/media.md).
The home feed reads precomputed per-user timelines from Valkey (fan-out on write), rebuilt from
Postgres when missing; posts by accounts with 10,000+ followers are merged in at read time
instead of fanned out: [`docs/architecture/feed.md`](docs/architecture/feed.md). Like counts
are buffered in Valkey and applied every 5 seconds:
[`docs/architecture/counters.md`](docs/architecture/counters.md#like-counts-buffered).
Direct messages (1-to-1, with message requests, read receipts and shared posts) arrive in real
time over a WebSocket, fanned out across API instances through Valkey pub/sub:
[`docs/architecture/messages.md`](docs/architecture/messages.md).

The web app follows Instagram's layout: a sidebar on wide screens, an icon rail on tablets, top
and bottom bars on phones, light and dark appearance (More → Switch appearance), and
double-tap to like. Instagram features this app does not have yet are shown as inert controls
(they do nothing, show "Coming soon" on hover and are announced as unavailable): Explore, Reels,
Notifications, stories, Save, the Saved and Tagged profile tabs, highlights, View archive, audio
and video calls, account switching, "Forgot password?", "Continue with Google" until Google
sign-in is configured (see below), the app store badges, footer links, and the emoji, location
and accessibility options when creating a post.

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

Every pull request runs the same checks in GitHub Actions; see [`docs/ci.md`](docs/ci.md). Commits
on `main` that pass them are deployed to the demo environment: [`docs/deployment.md`](docs/deployment.md).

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
from SecLists (MIT); see [`backend/THIRD_PARTY_NOTICES.md`](backend/THIRD_PARTY_NOTICES.md).
