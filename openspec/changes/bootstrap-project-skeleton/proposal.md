# Proposal

## Why

The repository is empty, and every later change (auth, posts, feed, CI/CD, observability) needs a shared, working foundation to build on. A walking skeleton - the thinnest vertical slice where the web app shows the API's health status, backed by real Postgres and Valkey - proves the whole toolchain end to end before any feature work starts, and gives CI, infrastructure and deployment something real to build, ship and monitor.

## What Changes

- Create the repository layout from the plan: `backend/`, `web/`, `infra/terraform/`, `deploy/`, `loadtest/`, `docs/`.
- Add a Maven multi-module backend (`common`, `api`, `worker`, `datagen`) on Java 25 and Spring Boot 4.x with virtual threads enabled; `api` and `worker` are two separately runnable deployables built from one codebase, `datagen` is an empty CLI placeholder.
- Add a public API health endpoint (`GET /api/v1/health`) reporting overall status, build version and dependency readiness (database, cache), plus an internal worker health endpoint.
- Establish API conventions used by every later change: `/api/v1` prefix, RFC 9457 problem+json errors, CORS restricted to the configured web origin, OpenAPI document generated from code and committed as a snapshot.
- Add Flyway with an initial baseline migration and Hibernate schema validation.
- Add a Vite + React + TypeScript web app (React Router, TanStack Query, Tailwind CSS) whose home page shows API status and build versions, using API types generated from the OpenAPI snapshot.
- Add a local development environment with Docker Compose (Postgres, Valkey, MinIO) and container images (Dockerfiles) for `api` and `worker`.
- Add tests: backend unit + Testcontainers integration tests, web unit tests (Vitest + Testing Library), and a Playwright E2E test of the status page.
- Add a README with a one-page "run it locally" guide and `docs/architecture.md` describing the modules.

## Capabilities

### New Capabilities

- `platform-health`: Health reporting of the API and worker deployables, the web status page that displays API health and build version, baseline API conventions (error format, CORS), and the local development environment that runs the whole slice.

### Modified Capabilities

(none)

## Impact

- Dependencies on earlier changes: none (this is change 1 of milestone M0).
- Unblocks: `add-ci-pipeline`, `provision-cloud-infrastructure`, `add-observability-baseline`, `add-user-auth` and transitively every other change.
- New code: `backend/` (Maven reactor + 4 modules), `web/`, `deploy/compose.dev.yaml`, `backend/api/Dockerfile`, `backend/worker/Dockerfile`, `docs/api/openapi.json`, `README.md`, `docs/architecture.md`.
- New external dependencies: Spring Boot 4.x, Flyway, Spring Data JPA, Spring Data Redis (Lettuce), springdoc-openapi, Testcontainers; React, Vite, TanStack Query, React Router, Tailwind CSS, openapi-typescript, Vitest, Playwright. Local tooling: JDK 25, Node.js 24 LTS, Docker.
