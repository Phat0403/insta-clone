# ci-pipeline Specification

## Purpose

Automatically verifies every pull request and every commit on the main branch with the project's real build, tests and contract checks, so that only verified code can be merged and deployed.

## Requirements

### Requirement: Checks run on pull requests and main
The CI pipeline SHALL run automatically for every pull request targeting `main`, on every new commit pushed to such a pull request, and on every push to `main`.

#### Scenario: Pull request opened
- **WHEN** a contributor opens a pull request targeting `main`
- **THEN** the CI checks start for the pull request's head commit and report their status on the pull request

#### Scenario: Push to main
- **WHEN** a commit lands on `main`
- **THEN** the CI checks run for that commit and their result is recorded against it

### Requirement: Failing checks block merging
Merging into `main` SHALL require a pull request whose required CI checks all passed on its latest commit; direct pushes to `main` SHALL be rejected.

#### Scenario: Failing test blocks merge
- **WHEN** a pull request contains a commit that makes any backend, web or E2E test fail
- **THEN** the pull request cannot be merged until a new commit makes all required checks pass

#### Scenario: Direct push rejected
- **WHEN** someone pushes a commit directly to `main`
- **THEN** the push is rejected

### Requirement: Backend tests against real dependencies
The CI pipeline SHALL run the backend unit and integration test suites, with integration tests running against real database, cache and object storage instances, and SHALL fail rather than skip when those instances cannot be started.

#### Scenario: Integration tests executed
- **WHEN** the backend check completes successfully
- **THEN** its test report shows the integration tests were executed, not skipped

#### Scenario: Container runtime unavailable
- **WHEN** the integration test dependencies cannot be started
- **THEN** the backend check fails

### Requirement: Web quality checks
The CI pipeline SHALL run web linting, type checking, unit tests and a production build, and SHALL fail if any of them fails.

#### Scenario: Type error
- **WHEN** a pull request introduces a TypeScript type error in the web app
- **THEN** the web check fails

### Requirement: API contract consistency
The CI pipeline SHALL fail when the committed API description does not match the API implementation, or when the committed web API types do not match the committed API description.

#### Scenario: Endpoint changed without snapshot update
- **WHEN** a pull request changes an API endpoint but not the committed API description
- **THEN** the backend check fails

#### Scenario: Stale web types
- **WHEN** a pull request updates the committed API description but not the generated web API types
- **THEN** the web check fails

### Requirement: End-to-end tests on the full stack
The CI pipeline SHALL run the browser end-to-end test suite against the web app, API, worker and their real dependencies started together.

#### Scenario: Broken user journey
- **WHEN** a pull request breaks a user journey covered by an end-to-end test
- **THEN** the E2E check fails

### Requirement: Deployable images build
The CI pipeline SHALL build the API and worker container images for every run and SHALL fail if either image cannot be built; pull request runs MUST NOT publish images.

#### Scenario: Broken Dockerfile
- **WHEN** a pull request breaks the API image build
- **THEN** the backend check fails and no image is published

### Requirement: Failure evidence retained
When a check fails, the CI pipeline SHALL retain the test reports, and for end-to-end failures the browser traces and screenshots, as downloadable run artifacts for at least 7 days.

#### Scenario: E2E failure artifacts
- **WHEN** an end-to-end test fails
- **THEN** the run offers the test report, trace and screenshot of the failing test for download

### Requirement: Superseded runs cancelled
When a new commit is pushed to a pull request while a CI run for an older commit of the same pull request is in progress, the older run SHALL be cancelled.

#### Scenario: Rapid pushes
- **WHEN** a contributor pushes two commits to a pull request within a minute
- **THEN** only the run for the newer commit completes

### Requirement: CI runs without secrets
The CI checks SHALL NOT require repository secrets or cloud credentials, so that they behave identically for pull requests from forks.

#### Scenario: Fork pull request
- **WHEN** a pull request is opened from a fork with no access to repository secrets
- **THEN** all CI checks run and can pass
