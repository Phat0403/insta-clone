# Architecture

## Repository layout

| Path | Contents |
|---|---|
| `backend/` | Maven reactor (Java 25, Spring Boot 4.2) with modules `common`, `api`, `worker`, `datagen` |
| `web/` | React + Vite + TypeScript single-page app |
| `deploy/` | Docker Compose for local development; later the production compose files |
| `infra/terraform/` | Cloud infrastructure (GCP + Cloudflare), added by `provision-cloud-infrastructure` |
| `loadtest/` | k6 load tests, added by `add-feed-load-tests` |
| `docs/` | Architecture notes, the OpenAPI snapshot (`docs/api/openapi.json`), benchmarks |
| `openspec/` | Specs and planned changes |

## Backend modules and deployables

The backend is a modular monolith: one codebase, two deployable applications.

| Module | Kind | Role |
|---|---|---|
| `common` | library | Code shared by both applications (health checks now; IDs, config later). Its test-jar holds the shared Testcontainers setup |
| `api` | Spring Boot app | Public HTTP API on port 8080; owns the Flyway migrations |
| `worker` | Spring Boot app | Background jobs; its only HTTP surface is internal health |
| `datagen` | CLI (empty) | Synthetic data generator, filled by `add-synthetic-data-generator` |

`api` and `worker` run as separate containers so they scale and fail independently: the API scales
with requests, the worker with queued work. Both use virtual threads and plain blocking code.

### Ports

| Port | Who | Exposed publicly |
|---|---|---|
| 8080 | api: `/api/v1/**`, `/v3/api-docs` | yes (through the reverse proxy) |
| 8081 | api management (Actuator) | no |
| 8081 | worker management (Actuator); 8082 when run locally next to the api | no |

## Health

- `GET /api/v1/health` is public and returns `{status, version, components: {database, cache}}`
  with only `UP`/`DOWN` values: HTTP 200 when everything is up, 503 otherwise. It never includes
  hosts, errors or other details.
- The checks behind it are the `database` and `cache` health indicators. Each runs with a hard
  deadline (`app.health.check-timeout`, default 3 s) because drivers can hang for a long time on an
  unreachable host. Spring Boot's default `db` and `redis` indicators are disabled for that reason.
- The same indicators form the Actuator readiness group (`/actuator/health/readiness` on the
  management port), which container health checks and deployments use. Object storage is not part
  of readiness: an object-store blip should not take the API out of rotation.
- `version` is the commit the image was built from (`-Drevision.sha`, the Docker `REVISION` build
  argument); local builds report `dev`. The worker reports it at `/actuator/info`.

## API conventions

- Every business endpoint lives under `/api/v1`.
- Errors use RFC 9457 problem details (`application/problem+json`), including unknown paths. Add
  handlers for new exceptions to `ApiExceptionHandler`.
- CORS allows only the configured web origins (`app.web.allowed-origins`), with credentials, since
  the web app (Cloudflare Pages) and API run on different origins.
- IDs are 64-bit time-sortable values serialized as strings; lists use opaque cursors, default page
  size 20, maximum 50. These are first implemented by the feature changes.
- The OpenAPI document is committed as `docs/api/openapi.json`; `OpenApiSnapshotIT` fails when the
  API changes without updating it. The web app generates its types from that file
  (`npm run gen:api`), so the web build never needs a running backend.

## Database

- Flyway migrations live in `backend/api/src/main/resources/db/migration`. `V1__baseline.sql` is
  intentionally empty; features add `V2` onwards. Migrations must be backward compatible
  (expand/contract) so the previous release still runs during a rollback.
- Flyway runs on API startup only locally and in tests. In the cloud the deployment pipeline runs it
  before the rollout. The worker never migrates.
- Hibernate only validates the schema (`ddl-auto=validate`).

## Local environment

`deploy/compose.dev.yaml` runs Postgres 18, Valkey 9.2 and MinIO with named volumes. Host ports are
15432, 16379 and 19000/19001 to avoid clashing with other local projects. The `local` Spring profile
(the default when no profile is set) matches these values. The optional `app` profile also runs the
api and worker images, which the end-to-end tests use.

Official MinIO container images are no longer published, so local development and tests use
`pgsty/minio`, a community rebuild of the same server. Production uses Cloudflare R2.

## Tests

- Unit tests: `*Test`, run by Surefire.
- Integration tests: `*IT`, run by Failsafe against real containers (Testcontainers). Shared
  containers (`SharedPostgres`, `SharedValkey`) start once per test run; tests that take a
  dependency down on purpose use their own containers and pause them.
- Web: Vitest + Testing Library for components, Playwright in `web/e2e/` for end-to-end tests.

## Web app

React 19, Vite, TypeScript (strict), React Router, TanStack Query and Tailwind CSS 3 with shadcn/ui
components. The Tailwind/shadcn foundation comes from vibeX (MIT, pinned to commit `98da3d7`),
re-themed to an Instagram-like palette. Its feature pages (auth, feed, profile, post, search) are
copied in by the changes that build those features, rewired from Supabase to this API with
TanStack Query. Licence texts are in `web/THIRD_PARTY_NOTICES.md`.

All API calls go through `web/src/api/client.ts`: one base URL (`VITE_API_BASE_URL`), JSON, and
cookies included. The web build version comes from `VITE_APP_VERSION` (`dev` locally).
