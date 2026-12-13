# Design

## Context

Greenfield repository (see proposal.md - Why). The stack is fixed by the project plan: Java 25 + Spring Boot 4.x (virtual threads, Spring MVC, blocking code), Maven multi-module modular monolith with two deployables (`api`, `worker`), PostgreSQL + Flyway + JPA (`ddl-auto=validate`), Valkey via Spring Data Redis (Lettuce), S3-compatible storage (MinIO locally), React + Vite + TypeScript SPA with TanStack Query, React Router, Tailwind CSS and openapi-typescript. In the cloud the API runs at `api.<domain>` and the web app at `app.<domain>` (Cloudflare Pages), so the browser talks to the API cross-origin. The owner is a single junior engineer; the skeleton must be easy to understand and run on Windows, macOS and Linux.

## Goals / Non-Goals

**Goals:**
- One thin, fully wired vertical slice (web -> API -> Postgres/Valkey) that CI can test, Terraform can host and CD can deploy.
- Fix conventions once (module layout, API prefix, error format, CORS, config, OpenAPI type generation, test style) so later changes copy them.

**Non-Goals:**
- Any domain feature, authentication, or object storage usage beyond having MinIO available locally (first used by `add-media-upload`).
- Production deployment files (Caddy, prod compose) - owned by `add-continuous-deployment`.
- Telemetry export, JSON logs and tracing - owned by `add-observability-baseline`.
- `datagen` behavior - the module only exists so the reactor shape is final (`add-synthetic-data-generator` fills it).

## Decisions

### D1. Maven reactor with four modules and two Spring Boot applications
`backend/pom.xml` is the parent (Spring Boot parent BOM, Java 25, Maven Wrapper committed). `common` holds shared code (ID generation later, config properties, shared test fixtures via a `test-jar`); `api` and `worker` each have their own `@SpringBootApplication` and Dockerfile; `datagen` is a plain CLI jar. Alternative: Gradle - rejected; plan fixes Maven. Alternative: one app with profiles for api/worker - rejected; two deployables lets the worker scale and fail independently.

### D2. Health endpoints
- Public `GET /api/v1/health` is a small controller that calls the same `database` and `cache` health indicators that make up the Actuator readiness group and returns `{status, version, components: {database, cache}}` with only `UP`/`DOWN` values; 200 when `UP`, 503 when `DOWN`. Alternative: expose `/actuator/health` publicly - rejected; its format is framework-shaped, may leak details, and lives outside `/api/v1`.
- (Implementation) The indicators are our own, each with a hard deadline (`app.health.check-timeout`, 3 s), and Spring Boot's default `db`/`redis` indicators are disabled: the default DB check validates with no timeout and hangs while the database is unreachable, which would make the endpoint hang instead of answering 503.
- Actuator (`/actuator/health/liveness`, `/actuator/health/readiness`, later `/actuator/prometheus`-style endpoints) runs on a separate management port (`8081`) that is never published through the reverse proxy. Container health checks use it.
- Object storage is NOT part of readiness: an object-store blip must not take the API out of rotation, and nothing uses it yet. Recorded because the plan is silent.
- The worker is a non-web application except for the management port, so its only HTTP surface is internal health.

### D3. Build version
Maven writes `build-info` (Spring Boot plugin) with `version` = `${git.commit.id.abbrev}` supplied by CI via `-Drevision.sha=<sha>`; local builds use `dev`. The web app reads `import.meta.env.VITE_APP_VERSION` set at build time (CI sets it to the commit SHA, local default `dev`).

### D4. API conventions
- All business endpoints under `/api/v1`. Errors: `spring.mvc.problemdetails.enabled=true` plus a `@RestControllerAdvice` base for later custom problems; 404s for unknown paths are returned as problem+json (no Whitelabel page).
- CORS: allowed origins from config property `app.web.allowed-origins` (list; local default `http://localhost:5173`), credentials allowed (needed later for the refresh cookie), exposed headers configurable. Alternative: same-origin via a proxy path - rejected; the plan hosts web on Pages and API on the VM.
- IDs as strings, cursor pagination etc. are conventions documented in `docs/architecture.md` but first implemented by later changes.

### D5. OpenAPI snapshot and generated web types
springdoc publishes `/v3/api-docs` (enabled in all envs; it is not secret). An integration test boots the API and compares the published document with `docs/api/openapi.json`; with `-Dopenapi.update=true` it rewrites the snapshot instead. `web/` runs `npm run gen:api` (openapi-typescript) to produce `web/src/api/schema.d.ts` from the snapshot; both files are committed so the web build never needs a running backend. Alternative: generate at web build time from a live API - rejected; couples web CI to backend startup.

### D6. Database baseline
Flyway migrations live in `backend/api/src/main/resources/db/migration`; `V1__baseline.sql` creates nothing but a comment so later changes start at `V2`. Flyway runs on API startup only in `local` and test profiles; in the cloud it is disabled on startup and executed by the deployment pipeline (see `add-continuous-deployment`). The worker never runs migrations. Hibernate `ddl-auto=validate` in all profiles. Postgres major version is pinned identically in local compose, Testcontainers and Cloud SQL (newest major offered by Cloud SQL at implementation time, expected 18).

### D7. Local environment
`deploy/compose.dev.yaml` runs Postgres, Valkey and MinIO (plus a one-shot `minio-init` creating the dev bucket) with named volumes and health checks, ports bound to `127.0.0.1`. The API/worker run from the IDE or `./mvnw spring-boot:run` with the `local` profile whose defaults match compose (no `.env` editing). Web runs with `npm run dev` on port 5173. Alternative: run api/worker in compose too - kept as an optional `app` profile for E2E/CI, not the default dev loop, so hot reload stays fast.

### D8. Web structure
Vite + React + TS strict, React Router with one route (`/`), TanStack Query hook `useApiHealth` polling every 10 s with retry, a typed `apiClient` (fetch wrapper) whose base URL comes from `VITE_API_BASE_URL`. Tailwind for styling. ESLint + Prettier, `tsc --noEmit` as typecheck.

(Implementation, owner request) To save UI design time the web foundation is taken from vibeX (https://github.com/Amarsingh-24/vibeX-instagram-clone-MVP-, MIT, pinned commit `98da3d7`): its Tailwind/shadcn configuration, theme-token structure, `cn` helper and shadcn primitives, re-themed from neon to an Instagram-like palette (no Instagram logo or wordmark). Tailwind stays on v3 (with `tailwind-merge` 2.x) so vibeX pages can be copied later without a rewrite; React 19, Vite 8 and TypeScript 5.9 are newer than vibeX's. Only files the status page uses are copied now; each feature change copies the vibeX page it needs from the pinned commit and rewires it from Supabase to this API. Licence texts live in `web/THIRD_PARTY_NOTICES.md`. Alternative: plain shadcn scaffold - rejected because vibeX's pages cover every Tier 1 screen.

### D9. Tests
- Backend: JUnit 5; integration tests named `*IT` run by Failsafe using Testcontainers (Postgres, Valkey) with a shared singleton-container base class in `common` test-jar. Testcontainers MinIO base is added but unused until media upload.
- Web: Vitest + Testing Library for the status component (UP, DOWN, network error states via mocked fetch).
- E2E: Playwright in `web/e2e/` against the compose `app` profile (real API + dependencies), covering the status page.

## Risks / Trade-offs

- [Spring Boot 4.x / Java 25 library incompatibilities (springdoc, Testcontainers)] -> Pin versions in the parent POM; task 1.1 verifies an empty build before adding libraries; fall back to the latest compatible minor and note it in `docs/architecture.md`.
- [Windows line endings and shell scripts break containers] -> `.gitattributes` forcing LF for `*.sh`, `mvnw`, Dockerfiles.
- [Health endpoint hammered by uptime checks hits the DB] -> Actuator DB check is a cheap validation query; acceptable at demo scale.
- [Snapshot test is annoying when endpoints change] -> One documented update flag; failure message prints the command.
- [Official MinIO container images are no longer published (Docker Hub and Quay deny pulls)] -> Local compose and Testcontainers use `pgsty/minio`, a community rebuild of the same server pinned by release tag; production uses Cloudflare R2, so only development depends on it.
- [Default host ports 5432/6379/9000 often taken by other local projects] -> Compose publishes Postgres, Valkey and MinIO on 15432, 16379 and 19000/19001; the `local` profile matches, so nothing needs editing.

## Open Questions

- None that affect the specs or tasks.
