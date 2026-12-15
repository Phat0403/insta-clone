# Tasks

## 1. Prerequisites and bootstrap stack

- [x] 1.1 Write the prerequisites section of `docs/infrastructure.md` (GCP project + billing account, domain active on Cloudflare, account-owned Cloudflare API token scopes incl. Account API Tokens Edit, `gcloud`/`terraform`/`curl`/`jq` CLIs with optional `aws`, Windows via Git Bash/WSL); verify by following it on the owner's machine until `gcloud auth print-access-token` and a Cloudflare token verify call both succeed.
- [x] 1.2 Create `infra/terraform/bootstrap/` with pinned providers, required APIs, and the versioned GCS state bucket (uniform access, owner-only IAM); apply with local state, then migrate the state into the bucket; verify `terraform plan` shows no changes and `gsutil ls -a` lists a versioned state object.
- [ ] 1.3 Add the Artifact Registry Docker repository (asia-southeast1, immutable tags, cleanup policy keeping the 10 newest per image) to bootstrap; verify pushing the same tag twice is rejected and, after pushing 11 test tags of a tiny image, the cleanup policy dry-run lists only the oldest for deletion.
- [ ] 1.4 Add the WIF pool/provider (repository_id + `refs/heads/main` condition) and the `deployer` service account with only `artifactregistry.writer` and `iap.tunnelResourceAccessor`; verify with a throwaway workflow on `main` that `google-github-actions/auth` succeeds and the same workflow on another branch fails, then delete the throwaway workflow.
- [x] 1.5 Add the email notification channel and the two billing budgets (gross with credits excluded at 50/90/100% + forecast; net with credits included at a small threshold); verify both budgets appear in the billing console with the expected thresholds and recipient.
- [x] 1.6 Add the billing guard (net budget publishes to a Pub/Sub topic; a Cloud Function unlinks billing from the project once spend after credits passes the threshold; ignores other budgets); verify by publishing a below-threshold message and a high-cost message from another budget, and that both are logged as ignored or under the cap while billing stays enabled.

## 2. Environment module: network, VM, secrets

- [ ] 2.1 Create `modules/environment/` and `envs/demo/` with variables (`domain`, `environment_name`, `cost_mode`, `machine_type`, `deletion_protection`, labels) and the Cloudflare zone lookup with an active-zone precondition; verify a plan with a non-existent domain fails with the zone error and creates nothing.
- [x] 2.2 Add VPC, subnet and firewall rules (80/443 from Cloudflare ranges, 22 from IAP range only); verify with `gcloud compute firewall-rules list` and that `curl -m 5 https://<vm-ip>` from the owner's network times out.
- [ ] 2.3 Add the VM (Debian 12, Shielded, OS Login, static IP, metadata `db-mode`/`db-host`/`environment`/hostnames, VM service account) with the idempotent Docker install startup script, and per-instance `osAdminLogin`/`serviceAccountUser` for the deployer (`compute.viewer` is granted in bootstrap); verify `gcloud compute ssh --tunnel-through-iap` works, `docker compose version` prints on the VM, and plain SSH to the public IP times out.
- [ ] 2.4 Add Secret Manager secrets (`<env>-db-password` generated, `<env>-r2-access-key-id`, `<env>-r2-secret-access-key` minted by Terraform as in 4.2) with accessor granted only to the VM service account; verify from the VM `gcloud secrets versions access latest --secret=demo-db-password` succeeds and the deployer identity is denied.

## 3. Database (standard mode)

- [ ] 3.1 Add Private Service Access (ABANDON deletion policy) and the Cloud SQL instance (`db-f1-micro`, pinned Postgres major, private IP only, daily backups 7 days, database and user `insta`) guarded by `cost_mode == "standard"`; verify `psql` from the VM connects over the private IP with the secret password and `gcloud sql instances describe` shows no public IP and backups enabled.

## 4. Cloudflare

- [x] 4.1 Add the proxied API DNS record, zone SSL `strict` + Always Use HTTPS, and the origin CA certificate (TLS key + cert stored as `<env>-origin-tls-*` secrets); verify `dig insta-api.<domain>` returns Cloudflare IPs and both secrets have a version.
- [x] 4.2 Add the R2 media bucket with custom domain on the image hostname, `r2.dev` access disabled and CORS for the web origin (allowing `PUT` with `Content-Type`, `Content-Length` and `Cache-Control`, required by presigned media uploads from `add-media-upload`); mint an account token limited to object read/write on the environment's buckets and store its S3 credentials (token id, SHA-256 of the token value) in the secrets; verify an uploaded test object is served at `https://insta-img.<domain>/<key>` with a Cloudflare `cf-cache-status` header, the hostname root returns no listing, and a preflight from a foreign origin is rejected.
- [x] 4.3 Add the Pages project (direct upload) with the web hostname as custom domain; verify `npx wrangler pages deploy` of a placeholder `index.html` is served at `https://insta.<domain>`.
- [x] 4.4 Expose outputs needed by CD and observability (VM name/zone, registry URL, WIF provider, deployer email, Pages project, hostnames, db mode); verify `terraform output` lists them and contains no secret values.
- [x] 4.5 Add the private R2 `uploads` bucket (no custom domain, `r2.dev` access disabled, CORS for presigned `PUT` from the web origin like the media bucket) and pass its name to api and worker as `APP_STORAGE_UPLOADS_BUCKET`; moved here from `add-media-processing-pipeline` (its MinIO equivalent and the denied-unsigned-GET test exist); verify `terraform plan` shows only the new bucket and an unsigned GET of an uploaded object returns 403/404.

## 5. Cost modes and teardown

- [ ] 5.1 Implement `cost_mode = "economy"` (no Cloud SQL/PSA, default `e2-small`, `db-mode=local`) and write `docs/runbooks/switch-cost-mode.md` (dump, apply, restore, verify, then remove the old instance); verify on demo with test data: standard -> economy -> standard keeps a sentinel row and `gcloud sql instances list` is empty while in economy.
- [ ] 5.2 Write `infra/scripts/teardown.sh <env>` (typed confirmation, empty R2 buckets, destroy, verify no instances/disks/addresses/SQL by label, PASS/FAIL summary); verify typing a wrong name deletes nothing, and a full teardown of a scratch environment reports PASS, then re-apply demo.

## 6. Cost documentation and CI check

- [ ] 6.1 Complete `docs/infrastructure.md`: architecture diagram, hostnames, cost table per mode re-checked in the GCP pricing calculator, credit expiry 2027-01-02 with the pre-expiry decision checklist, budgets behavior (alerts, no cap), how to add an environment; verify every command in the doc was run once and the cost numbers cite the calculator date.
- [ ] 6.2 Add `.github/workflows/infra.yml` (fmt check, `init -backend=false`, validate for bootstrap/module/envs, tflint) on PRs touching `infra/**`; verify a PR with a mis-formatted `.tf` file fails the check and a fixed one passes.

## 7. Integration check

- [ ] 7.1 With demo in standard mode: `terraform plan` for bootstrap and demo shows no changes, `curl https://insta-api.<domain>` reaches Cloudflare (origin may return 502 until CD exists), `https://insta.<domain>` serves the placeholder page, `gcloud iam service-accounts keys list --managed-by=user` is empty for all accounts, and the gross and net budgets are visible.

## Workflow follow-up

- Archive the change with `openspec archive provision-cloud-infrastructure` after review is complete.
- Verify the archived `openspec/specs/cloud-infrastructure/spec.md` has the Purpose and all requirements.
