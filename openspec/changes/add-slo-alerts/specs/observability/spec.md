# Spec Delta

## ADDED Requirements

### Requirement: Feed latency SLO
The system SHALL define and continuously evaluate a service level objective that the 99th percentile server-side latency of successful home feed requests stays below 300 ms, evaluated over 5-minute windows and reported as the share of windows meeting it over the last 7 days.

#### Scenario: Compliance visible
- **WHEN** an operator opens the SLO dashboard
- **THEN** it shows the current 5-minute feed p99, the 300 ms target, and the percentage of 5-minute windows in the last 7 days that met it

### Requirement: Job queue lag SLO
The system SHALL define and continuously evaluate a service level objective that the age of the oldest ready pending background job stays below 30 seconds, for every job type.

#### Scenario: Lag per job type
- **WHEN** an operator opens the SLO dashboard
- **THEN** it shows the current oldest-ready-job age per job type against the 30-second target and the share of time in the last 7 days it was met

### Requirement: Upload-to-visible SLO
The system SHALL measure, for every post, the time from the accepted create-post request until the post is published, and SHALL define a service level objective that its 95th percentile stays below 10 seconds over 1-hour windows.

#### Scenario: Upload-to-visible measured
- **WHEN** a user creates a post with uploaded images and it becomes published 4 seconds later
- **THEN** a 4-second sample is recorded in the upload-to-visible measurement shown on the SLO dashboard

#### Scenario: Failed processing counted separately
- **WHEN** a post's processing fails
- **THEN** no upload-to-visible sample is recorded and the failure is counted in a separate failed-processing measurement

### Requirement: SLO breach alerts
When any SLO target is violated continuously for 10 minutes, the system SHALL notify the owner by email within 5 minutes after that period, and SHALL send a resolved notification when the target is met again.

#### Scenario: Sustained feed slowness alerts
- **WHEN** feed p99 latency stays above 300 ms for 10 consecutive minutes
- **THEN** the owner receives an email alert naming the SLO, the current value and a runbook link

#### Scenario: Short spike does not alert
- **WHEN** queue lag exceeds 30 seconds for 3 minutes and then recovers
- **THEN** no alert notification is sent

#### Scenario: Recovery notified
- **WHEN** a firing SLO alert's metric meets its target again
- **THEN** the owner receives a resolved notification

### Requirement: Availability and dead job alerts
The system SHALL alert the owner when the API or worker health check fails for 3 consecutive minutes, when telemetry from the API stops arriving for 10 minutes, and when any background job enters the dead state.

#### Scenario: API down
- **WHEN** the API health endpoint fails for 3 consecutive minutes
- **THEN** the owner receives an email alert identifying the failing service

#### Scenario: Dead job
- **WHEN** a background job exhausts its retries and becomes dead
- **THEN** the owner receives an alert naming the job type

### Requirement: Alert runbooks
Every alert rule SHALL link to a runbook in the repository that states what the alert means, how to confirm it, and the first mitigation steps.

#### Scenario: Runbook linked
- **WHEN** an alert notification is received
- **THEN** it contains a link to an existing runbook document for that alert

### Requirement: Dashboards as code
Dashboards and alert rules SHALL be defined in version-controlled files and applied by the infrastructure tooling, so that recreating the monitoring setup requires no manual console edits.

#### Scenario: Recreate from code
- **WHEN** the dashboards and alert rules are deleted in the monitoring backend and the infrastructure apply is run
- **THEN** all dashboards and alert rules are recreated identically

#### Scenario: Required dashboards present
- **WHEN** an operator lists dashboards
- **THEN** there are dashboards for SLO status, API request rate/errors/latency, feed and fan-out, job queue, media processing, cache and database health, and web vitals

### Requirement: Real-user Core Web Vitals reporting
The web application SHALL report Largest Contentful Paint, Cumulative Layout Shift and Interaction to Next Paint from real user page views, labeled by page route, and the system SHALL display their 75th percentiles against the thresholds LCP 2.5 s, CLS 0.1 and INP 200 ms.

#### Scenario: Vitals recorded per route
- **WHEN** a user loads the home feed page and later leaves it
- **THEN** LCP, CLS and INP values for the feed route are recorded and appear in the web vitals dashboard

#### Scenario: No personal data in vitals
- **WHEN** a vitals report is received
- **THEN** the recorded data contains no user id, username, IP address or full URL with identifiers, only the route pattern and metric values

### Requirement: Vitals intake protection
The vitals intake SHALL accept reports without authentication, SHALL reject malformed or out-of-range values, and SHALL rate-limit reports per client so that abusive senders cannot distort the metrics or overload the API.

#### Scenario: Malformed report rejected
- **WHEN** a client sends a vitals report with an unknown metric name or a negative value
- **THEN** the response is 400 and nothing is recorded

#### Scenario: Flood limited
- **WHEN** one client sends more than 30 vitals reports within one minute
- **THEN** the excess reports are rejected with 429 and not recorded
