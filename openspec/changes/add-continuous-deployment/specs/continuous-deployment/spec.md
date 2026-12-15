# Spec Delta

## Purpose

Turns every verified commit on the main branch into the running release automatically and safely: database changes are applied before the application, releases are verified after rollout, and failed releases are rolled back without manual intervention.

## ADDED Requirements

### Requirement: Automatic deployment of verified commits
When all CI checks pass for a commit pushed to `main`, the system SHALL deploy that commit's API, worker and web app to the demo environment without manual steps; commits whose CI checks fail MUST NOT be deployed.

#### Scenario: Green commit deployed
- **WHEN** CI passes for commit `abc1234` on `main`
- **THEN** a deployment of `abc1234` starts automatically and, on success, the API health endpoint reports version `abc1234`

#### Scenario: Red commit not deployed
- **WHEN** CI fails for a commit on `main`
- **THEN** no deployment of that commit starts and the previous release keeps serving

### Requirement: Versioned immutable artifacts
Each deployed API and worker image SHALL be identified by the commit it was built from, and a published image for a commit MUST NOT be replaced by a different image under the same identifier.

#### Scenario: Image traceable to commit
- **WHEN** commit `abc1234` has been deployed
- **THEN** the running API and worker images are tagged with that commit and report version `abc1234`

### Requirement: Migrations run before rollout
Database migrations of a release SHALL complete successfully before any instance of that release's API or worker starts serving, and the API and worker MUST NOT apply migrations themselves on startup in the cloud.

#### Scenario: Release with a new migration
- **WHEN** a release containing a new migration is deployed
- **THEN** the migration is applied first and the new API and worker start only afterwards

### Requirement: Failed migration aborts the deployment
When a migration fails, the deployment SHALL stop before rolling out the new release, the previously deployed release SHALL keep serving, and the deployment SHALL be reported as failed.

#### Scenario: Broken migration
- **WHEN** a release whose migration contains an invalid statement is deployed
- **THEN** the deployment fails, the API health endpoint still reports the previous version as `UP`, and the schema is unchanged

### Requirement: Schema compatibility with the previous release
Before applying migrations, the deployment SHALL verify that the currently deployed release starts and reports healthy against the schema produced by the new release's migrations, and SHALL abort without changing the live database if it does not.

#### Scenario: Incompatible migration rejected
- **WHEN** a release whose migration renames a column used by the currently deployed release is deployed
- **THEN** the deployment fails before migrating the live database and the previous release keeps serving

#### Scenario: Additive migration accepted
- **WHEN** a release whose migration only adds a nullable column is deployed
- **THEN** the compatibility check passes and the deployment proceeds

### Requirement: Post-deployment verification
After rollout, the deployment SHALL verify through the public hostnames that the API reports `UP` with the new version and that the web app loads and shows the new web version and an operational API, within a bounded time.

#### Scenario: Successful verification
- **WHEN** a release has been rolled out and both checks pass within the time limit
- **THEN** the deployment is reported as successful

### Requirement: Automatic API and worker rollback
When API verification fails after rollout, the deployment SHALL restore the previously deployed API and worker versions without reverting database migrations, verify the restored release, and report the deployment as failed.

#### Scenario: New API fails health check
- **WHEN** the new API release does not report `UP` with its version within the time limit
- **THEN** the previous API and worker versions are running again, the API health endpoint reports the previous version as `UP`, and the deployment is reported as failed

### Requirement: Automatic web rollback
When web verification fails after the web app was published, the deployment SHALL restore the previously published web app and report the deployment as failed.

#### Scenario: New web build broken
- **WHEN** the newly published web app does not show the operational status page within the time limit
- **THEN** the previously published web app is served again and the deployment is reported as failed

### Requirement: Backward-compatible API rollout order
The API and worker SHALL be rolled out and verified before the web app is published, so that the web app is never served against an older API than the one it was built for.

#### Scenario: Web published last
- **WHEN** a release is deployed
- **THEN** the new web app is published only after the new API passed verification

### Requirement: Manual deployment of a chosen version
The owner SHALL be able to deploy any earlier commit of `main` on demand, following the same migration, verification and rollback rules, even if its images are no longer in the registry.

#### Scenario: Manual rollback to earlier release
- **WHEN** the owner triggers a deployment of earlier commit `0ff1ce5`
- **THEN** after the deployment the API health endpoint reports version `0ff1ce5` and the web app shows web version `0ff1ce5`

### Requirement: Serialized deployments
Deployments to the same environment MUST NOT run concurrently; when several deployments are waiting, the newest requested commit SHALL be deployed and a running deployment SHALL NOT be cancelled.

#### Scenario: Two merges in quick succession
- **WHEN** a deployment is running and CI passes for two newer commits on `main`
- **THEN** the running deployment finishes, then only the newest of the two commits is deployed

### Requirement: Runtime secrets injected at deploy time
The deployment SHALL supply runtime secrets to the API and worker from the cloud secret store at deploy time; container images, workflow logs and the repository MUST NOT contain secret values.

#### Scenario: Image inspection
- **WHEN** a deployed API image's layers and environment are inspected
- **THEN** no database password, storage key or TLS private key is found

### Requirement: Public API surface
The API hostname SHALL serve only the API's public endpoints over HTTPS; management and worker endpoints MUST NOT be reachable through it.

#### Scenario: Management endpoint blocked
- **WHEN** a client requests `https://insta-api.<domain>/actuator/health`
- **THEN** the response is HTTP 404 and no management data is returned

### Requirement: Original client address preserved
The API SHALL receive the original client IP address of each request rather than the address of the CDN or reverse proxy.

#### Scenario: Client IP forwarded
- **WHEN** a client with address `203.0.113.7` calls the API through the public hostname
- **THEN** the API observes `203.0.113.7` as the client address

### Requirement: Cost mode honored by deployment
The deployment SHALL run the database on the VM when the environment is in economy cost mode and SHALL use the managed database otherwise, without changes to the workflow.

#### Scenario: Economy mode deploy
- **WHEN** the demo environment is in economy mode and a release is deployed
- **THEN** a database runs on the VM, migrations are applied to it, and the API reports `UP`

### Requirement: Deployment record
Each deployment run SHALL report the deployed version, the previously running version and the outcome (succeeded, failed before migration, failed and rolled back), and the environment SHALL retain which version is current and which was previous.

#### Scenario: Summary after rollback
- **WHEN** a deployment fails verification and is rolled back
- **THEN** the run summary shows the attempted version, the restored version and the outcome "rolled back"
