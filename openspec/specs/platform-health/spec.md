# platform-health Specification

## Purpose

Lets operators, deployment tooling and users see whether the API and worker are running and ready, which build version is live, and gives developers a reproducible local environment that runs the full vertical slice.

## Requirements

### Requirement: API health status
The API SHALL expose a public, unauthenticated endpoint `GET /api/v1/health` that returns HTTP 200 with status `UP` and the API build version when the API is ready to serve requests.

#### Scenario: Healthy API
- **WHEN** a client calls `GET /api/v1/health` while the database and cache are reachable
- **THEN** the response is HTTP 200 with a JSON body containing `status` equal to `UP` and a non-empty `version`

### Requirement: API health reflects dependency outages
The API health endpoint SHALL return HTTP 503 with status `DOWN` when the database or the cache is unreachable, and SHALL return to `UP` without a restart once the dependency recovers.

#### Scenario: Database unreachable
- **WHEN** the database becomes unreachable and a client calls `GET /api/v1/health`
- **THEN** the response is HTTP 503 with `status` equal to `DOWN`

#### Scenario: Dependency recovers
- **WHEN** the unreachable database becomes reachable again
- **THEN** a subsequent `GET /api/v1/health` returns HTTP 200 with `status` equal to `UP` without restarting the API

### Requirement: Health responses do not leak internals
Public health responses MUST NOT contain hostnames, connection strings, credentials, exception messages or stack traces; they SHALL contain only overall status, version and per-dependency `UP`/`DOWN` states.

#### Scenario: Failure details hidden
- **WHEN** the database is unreachable and a client calls `GET /api/v1/health`
- **THEN** the body names the database component as `DOWN` and contains no host, port, credential or exception text

### Requirement: Build version identification
The API and worker SHALL report the version they were built from, equal to the source commit identifier for CI-built artifacts and to a fixed development marker for local builds.

#### Scenario: CI-built version
- **WHEN** the API image built from commit `abc1234` is running and a client calls `GET /api/v1/health`
- **THEN** the `version` field equals `abc1234`

### Requirement: Worker health status
The worker SHALL expose a health endpoint reachable only on the internal network that reports `UP` when the worker is running and the database is reachable, and `DOWN` otherwise.

#### Scenario: Worker healthy
- **WHEN** the worker is running with the database reachable and its internal health endpoint is queried
- **THEN** it reports `UP`

#### Scenario: Worker not publicly exposed
- **WHEN** a client on the public internet requests any worker endpoint
- **THEN** the request does not reach the worker

### Requirement: Web status page
The web app home page SHALL display whether the API is operational, using the API health endpoint, together with the API version it reports.

#### Scenario: API operational
- **WHEN** a user opens the web app while the API health endpoint returns `UP` with version `abc1234`
- **THEN** the page shows that the API is operational and shows `abc1234`

#### Scenario: API unavailable
- **WHEN** a user opens the web app while the API is unreachable or returns `DOWN`
- **THEN** the page shows that the API is unavailable, without a blank page or unhandled error, and retries automatically

### Requirement: Web build version display
The web app SHALL display its own build version so a user can tell which frontend release is loaded.

#### Scenario: Web version shown
- **WHEN** a user opens the web app built from commit `def5678`
- **THEN** the page shows web version `def5678`

### Requirement: Problem details error format
API error responses SHALL use the RFC 9457 problem details format with content type `application/problem+json`, including at least `type`, `title` and `status`.

#### Scenario: Unknown endpoint
- **WHEN** a client calls `GET /api/v1/does-not-exist`
- **THEN** the response is HTTP 404 with content type `application/problem+json` and a body whose `status` is 404

### Requirement: Cross-origin access limited to the web origin
The API SHALL allow browser cross-origin requests, including credentialed requests, only from the configured web app origin(s).

#### Scenario: Allowed origin
- **WHEN** a browser on the configured web origin sends a CORS preflight to `/api/v1/health`
- **THEN** the response allows that origin

#### Scenario: Foreign origin rejected
- **WHEN** a browser on an origin that is not configured sends a CORS preflight to `/api/v1/health`
- **THEN** the response does not allow that origin

### Requirement: Published API contract
The API SHALL publish a machine-readable OpenAPI description of all `/api/v1` endpoints, and the repository SHALL contain a snapshot of it that matches what the running API publishes.

#### Scenario: Snapshot matches running API
- **WHEN** the backend test suite runs
- **THEN** it fails if the OpenAPI description published by the API differs from the committed snapshot

### Requirement: Reproducible local environment
A developer with Docker, JDK and Node.js installed SHALL be able to start all local dependencies (database, cache, object storage) with one documented command and run the API, worker and web app against them without editing configuration.

#### Scenario: Fresh clone
- **WHEN** a developer follows the README on a fresh clone, starts the local dependencies, the API, the worker and the web app
- **THEN** the web app shows the API as operational

#### Scenario: Local data persists across restarts
- **WHEN** the developer stops and restarts the local dependencies without removing volumes
- **THEN** database and object storage data are retained
