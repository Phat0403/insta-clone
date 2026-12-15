# Spec Delta

## Purpose

Defines how the cloud environments hosting the application are created, secured, paid for and destroyed, entirely from version-controlled code, so they can be rebuilt, duplicated for testing and removed at will.

## ADDED Requirements

### Requirement: Infrastructure provisioned from code
Every cloud resource hosting the application, on both GCP and Cloudflare, SHALL be created and updated only from the version-controlled infrastructure code, and applying unchanged code to a provisioned environment SHALL report no changes.

#### Scenario: Provision from scratch
- **WHEN** the owner, having met the documented prerequisites, applies the bootstrap stack and then the demo environment to an empty GCP project and Cloudflare zone
- **THEN** the VM, database, registry, secrets, DNS records, media bucket and web hosting project all exist

#### Scenario: No drift after apply
- **WHEN** the owner plans the demo environment again immediately after a successful apply
- **THEN** the plan reports no changes

### Requirement: Owner-provided custom domain
The custom domain SHALL be an input of the infrastructure code, and the web, API and image hostnames SHALL be derived from it; provisioning SHALL fail before creating any resource when the domain's zone is not active in the Cloudflare account.

#### Scenario: Hostnames derived from domain
- **WHEN** the demo environment is applied with domain `example.dev`
- **THEN** the web app is served at `insta.example.dev`, the API at `insta-api.example.dev` and images at `insta-img.example.dev`

#### Scenario: Zone missing
- **WHEN** the demo environment is planned with a domain whose zone is not in the Cloudflare account
- **THEN** the plan fails with an error naming the missing zone and no resource is created

### Requirement: Shared, locked infrastructure state
Infrastructure state SHALL be stored remotely in a versioned bucket so it survives the loss of the owner's machine, and concurrent modifications of the same stack SHALL be prevented by a lock.

#### Scenario: Concurrent apply blocked
- **WHEN** a second apply of the demo environment starts while one is running
- **THEN** the second apply fails to acquire the state lock and changes nothing

#### Scenario: Previous state recoverable
- **WHEN** a state file is overwritten by a faulty apply
- **THEN** a previous version of the state can be restored from the bucket's history

### Requirement: Keyless CI authentication
Automation running in GitHub Actions SHALL obtain short-lived GCP credentials through workload identity federation, only for workflows of this repository running on the `main` branch; no long-lived service account keys SHALL exist.

#### Scenario: Main branch workflow authenticates
- **WHEN** a workflow of this repository running on `main` requests GCP credentials
- **THEN** it receives short-lived credentials for the deployer identity

#### Scenario: Other repository or branch denied
- **WHEN** a workflow from a fork, another repository, or a non-`main` branch requests GCP credentials
- **THEN** the request is denied

#### Scenario: No exported keys
- **WHEN** the service accounts of the project are inspected
- **THEN** none has a user-managed key

### Requirement: Least-privilege deployer identity
The deployer identity used by automation SHALL be able only to publish container images, look up and reach the application VM for deployment; it MUST NOT be able to change infrastructure, IAM policies, billing or the database instance.

#### Scenario: Deployer cannot change infrastructure
- **WHEN** the deployer identity attempts to delete the VM or modify an IAM policy
- **THEN** the request is denied

### Requirement: Restricted network exposure
The application VM SHALL accept HTTP and HTTPS only from Cloudflare's published address ranges, SHALL accept SSH only through the identity-aware tunnel, and the managed database MUST NOT have a public IP address.

#### Scenario: Direct origin access blocked
- **WHEN** a client outside Cloudflare connects to the VM's public IP on port 443
- **THEN** the connection is refused or times out

#### Scenario: Public SSH blocked
- **WHEN** a client connects to the VM's public IP on port 22 without the identity-aware tunnel
- **THEN** the connection is refused or times out

#### Scenario: Database private only
- **WHEN** the managed database instance is inspected
- **THEN** it has a private IP address and no public IP address

### Requirement: End-to-end encrypted public endpoints
Public hostnames SHALL be served over HTTPS, and traffic between Cloudflare and the VM SHALL use TLS with a certificate that Cloudflare validates.

#### Scenario: Strict TLS to origin
- **WHEN** the zone's TLS settings and the origin certificate are inspected
- **THEN** Cloudflare is configured to require a valid origin certificate and the VM has one issued for the API hostname

### Requirement: Secrets kept out of code
Runtime secrets (database password, object storage credentials, TLS private key) SHALL be stored in the cloud secret store, readable by the VM's identity, and MUST NOT appear in the repository or in container images.

#### Scenario: VM reads secrets
- **WHEN** a process on the VM using the VM's identity requests the database password
- **THEN** it receives the current secret value

#### Scenario: Repository scan
- **WHEN** the repository is searched for the database password or the object storage secret key
- **THEN** neither is found

### Requirement: Media bucket served through the image domain
The media bucket SHALL serve stored objects publicly over HTTPS on the image hostname through the CDN, SHALL NOT expose a listing of its contents, and SHALL accept browser uploads only from the web app origin.

#### Scenario: Object served via CDN
- **WHEN** an object with key `k` exists in the media bucket and a client requests `https://insta-img.<domain>/k`
- **THEN** the object is returned through Cloudflare

#### Scenario: Listing not exposed
- **WHEN** a client requests the root of the image hostname
- **THEN** no list of object keys is returned

#### Scenario: Cross-origin upload policy
- **WHEN** a browser on a foreign origin sends a CORS preflight for an upload to the media bucket
- **THEN** the upload is not allowed

### Requirement: Image registry retention
The container image registry SHALL keep at least the 10 most recent images per application, SHALL automatically delete older images, and SHALL reject overwriting an existing image tag.

#### Scenario: Tag cannot be overwritten
- **WHEN** an image is pushed with a tag that already exists in the registry
- **THEN** the push is rejected and the existing image is unchanged

#### Scenario: Old images cleaned up
- **WHEN** more than 10 images of the API exist and the cleanup policy runs
- **THEN** the 10 most recent remain and older ones are deleted

### Requirement: Managed database backups
In standard cost mode the managed database SHALL take automated daily backups retained for at least 7 days.

#### Scenario: Backup available
- **WHEN** the managed database has been running for more than one day in standard mode
- **THEN** at least one automated backup from the last 24 hours exists

### Requirement: Billing alerts
Billing budgets SHALL notify the owner by email when gross monthly spend reaches 50%, 90% and 100% of the configured monthly budget, and separately as soon as spend not covered by credits exceeds a small configured threshold.

#### Scenario: Gross spend threshold
- **WHEN** the month's gross spend crosses 90% of the configured budget
- **THEN** the owner receives an email alert

#### Scenario: Credits exhausted or expired
- **WHEN** spend not covered by credits exceeds the configured threshold
- **THEN** the owner receives an email alert stating that real money is being charged

### Requirement: Hard spending cap
When spend not covered by credits exceeds the configured threshold, billing SHALL be removed from the project automatically, without owner action, so that no further billable usage accrues beyond the delay of billing data. Notifications for other budgets SHALL NOT trigger it.

#### Scenario: Real money charged
- **WHEN** a net-spend budget notification reports cost above the threshold
- **THEN** the project's billing is disabled and its billable resources stop

#### Scenario: Below the cap or another budget
- **WHEN** a notification reports cost below the threshold, or comes from a different budget
- **THEN** billing stays enabled

### Requirement: Cost transparency
The repository SHALL document the estimated monthly cost of each cost mode, the credit expiry date 2027-01-02, and the action the owner must choose before that date: keep standard mode, switch to economy mode, or tear down.

#### Scenario: Cost documented
- **WHEN** a reader opens the infrastructure documentation
- **THEN** it states the monthly cost estimate per mode, the credit expiry date and the pre-expiry decision checklist

### Requirement: Economy cost mode
The environment SHALL support an economy cost mode that removes the managed database and runs the database on the VM, with a documented procedure that moves existing data between modes without loss.

#### Scenario: Switch to economy
- **WHEN** the owner follows the documented procedure to apply the demo environment with economy mode
- **THEN** no managed database instance exists afterwards and the application serves the same data from the database on the VM

#### Scenario: Switch back to standard
- **WHEN** the owner follows the documented procedure to apply standard mode again
- **THEN** a managed database instance exists and contains the data that was on the VM

### Requirement: One-command teardown
A single documented command SHALL destroy an environment and verify that afterwards no VM, disk, static IP, managed database, media bucket or web hosting project of that environment remains; it SHALL require typing the environment name to confirm.

#### Scenario: Teardown demo
- **WHEN** the owner runs the teardown command for `demo` and confirms with `demo`
- **THEN** all resources of the demo environment are deleted, including a non-empty media bucket, and the command reports that no billable environment resources remain

#### Scenario: Teardown not confirmed
- **WHEN** the owner runs the teardown command and types anything other than the environment name
- **THEN** nothing is deleted

### Requirement: Isolated additional environments
The infrastructure code SHALL allow creating another environment (such as a temporary load-test environment) under a different name, with its own state, resources and hostnames, without changing or affecting the demo environment.

#### Scenario: Second environment
- **WHEN** an environment named `loadtest` is applied next to `demo`
- **THEN** its resources and hostnames are distinct from demo's and a plan of `demo` reports no changes

### Requirement: Infrastructure code checked on pull requests
Pull requests that change infrastructure code SHALL be checked for formatting and validity, and a failing check SHALL be reported on the pull request.

#### Scenario: Invalid infrastructure code
- **WHEN** a pull request introduces a syntax error in the infrastructure code
- **THEN** the infrastructure check fails on that pull request
