# Tasks

## 1. Repository and backend scaffolding

- [ ] 1.1 Create top-level folders (`backend/`, `web/`, `infra/terraform/`, `deploy/`, `loadtest/`, `docs/`), `.gitignore`, `.gitattributes` (LF for `*.sh`, `mvnw`, Dockerfiles) and `.editorconfig`; verify `git status` shows only intended files and `git ls-files --eol` reports LF for scripts.
- [ ] 1.2 Create the Maven parent `backend/pom.xml` (Java 25, Spring Boot 4.x parent, Maven Wrapper) with modules `common`, `api`, `worker`, `datagen`, each empty; verify `./mvnw -q verify` succeeds from `backend/`.
- [ ] 1.3 Add the `api` and `worker` Spring Boot applications with virtual threads enabled, separate management port 8081, and `build-info` version from `-Drevision.sha` (default `dev`); verify both start locally and `/actuator/health/liveness` on 8081 returns `UP`.

## 2. Local environment

- [ ] 2.1 Write `deploy/compose.dev.yaml` with Postgres (pinned major), Valkey and MinIO + `minio-init` bucket job, named volumes, health checks and ports on `127.0.0.1`; verify `docker compose -f deploy/compose.dev.yaml up -d` reports all services healthy and data survives `down`/`up` without `-v`.
- [ ] 2.2 Add `local` profile config for api and worker matching compose defaults, Flyway with `V1__baseline.sql`, `ddl-auto=validate`; verify the API starts against compose with no extra config and `flyway_schema_history` contains version 1.
- [ ] 2.3 Add the shared Testcontainers base (Postgres, Valkey, MinIO singletons) in the `common` test-jar and Failsafe `*IT` configuration; verify a trivial `ApplicationStartsIT` in `api` and `worker` passes with `./mvnw verify`.

## 3. API health and conventions

- [ ] 3.1 Implement `GET /api/v1/health` (status, version, components database/cache with only `UP`/`DOWN`, 200/503) on top of the readiness group; verify `HealthEndpointIT` covers UP, Postgres stopped -> 503 DOWN with no host/exception text, and recovery to UP after the container is restarted.
- [ ] 3.2 Enable problem+json errors including unknown paths and add the base `@RestControllerAdvice`; verify an IT asserting `GET /api/v1/does-not-exist` returns 404 `application/problem+json` with `status` 404.
- [ ] 3.3 Configure CORS from `app.web.allowed-origins` with credentials; verify an IT asserting preflight from the allowed origin succeeds and from a foreign origin is rejected.
- [ ] 3.4 Add worker health (database indicator only, management port only); verify `WorkerHealthIT` reports `UP` and DOWN when Postgres is stopped.
- [ ] 3.5 Add springdoc and `OpenApiSnapshotIT` comparing `/v3/api-docs` with `docs/api/openapi.json` (rewrite with `-Dopenapi.update=true`); verify the test passes after generating the snapshot and fails after editing it by hand.

## 4. Container images

- [ ] 4.1 Write multi-stage Dockerfiles for `api` and `worker` (JDK 25 build stage, JRE 25 runtime, non-root user, `REVISION` build arg passed to the version, container-aware heap flags); verify `docker build` succeeds for both and `docker run` of the api image against compose returns the passed version from `/api/v1/health`.
- [ ] 4.2 Add an optional `app` profile to `deploy/compose.dev.yaml` that runs the api and worker images against the local dependencies; verify `docker compose --profile app up -d --build` makes `http://localhost:8080/api/v1/health` return UP.

## 5. Web status page

- [ ] 5.1 Scaffold `web/` with Vite + React + TypeScript strict, React Router, TanStack Query, Tailwind, ESLint, Prettier and scripts `dev`, `build`, `lint`, `typecheck`, `test`; verify all scripts succeed on the empty app.
- [ ] 5.2 Add `npm run gen:api` (openapi-typescript from `docs/api/openapi.json` to `web/src/api/schema.d.ts`) and a typed API client using `VITE_API_BASE_URL`; verify generation is deterministic (running twice leaves `git diff` empty) and `typecheck` passes.
- [ ] 5.3 Build the home page showing API operational/unavailable, API version and web version (`VITE_APP_VERSION`, default `dev`), polling every 10 s; verify Vitest + Testing Library tests for UP, DOWN and network-error states pass.
- [ ] 5.4 Add Playwright in `web/e2e/` with a test that opens the app against the compose `app` profile and sees the API operational and its version, plus a test that stops the API container and sees "unavailable"; verify `npx playwright test` passes locally.

## 6. Documentation

- [ ] 6.1 Write `README.md` (prerequisites: JDK 25, Node 24 LTS, Docker; one command per step to run deps, api, worker, web, tests; how to update the OpenAPI snapshot) and `docs/architecture.md` (modules, deployables, conventions from design D2-D6); verify a teammate-style dry run of the README on a clean clone reaches a green status page.

## 7. Integration check

- [ ] 7.1 From a clean clone run `./mvnw verify`, `npm ci && npm run lint && npm run typecheck && npm test && npm run build`, and the Playwright suite against the compose `app` profile; verify everything passes and the browser shows the API operational with versions.

## Workflow follow-up

- Archive the change with `openspec archive bootstrap-project-skeleton` after review is complete.
- Verify the archived `openspec/specs/platform-health/spec.md` has the Purpose and all requirements.
