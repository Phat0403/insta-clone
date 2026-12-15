# Runbook: switch cost mode (standard ⇄ economy)

| Mode | Database | VM | ~Cost/month |
|---|---|---|---|
| `standard` | Cloud SQL Postgres 18 (`db-f1-micro`, private IP, daily backups kept 7) | `e2-medium` | 35-45 USD |
| `economy` | Postgres container on the VM (named volume on the VM disk, **no managed backups**) | `e2-small` | 15-20 USD |

The mode is the `cost_mode` variable of `infra/terraform/envs/<env>` (in `terraform.tfvars`). The VM
metadata key `db-mode` (`cloudsql` | `local`) tells the deploy scripts which database to use. Costs
and background: [docs/infrastructure.md](../infrastructure.md#cost).

Expect 10-30 minutes of downtime: the app is in maintenance while data moves, and changing the
machine type restarts the VM. Commands run in Git Bash/WSL from the repository root with the
credentials of [docs/infrastructure.md](../infrastructure.md#credentials-for-every-terraform-command)
exported. Examples use `demo`.

```sh
ENV=demo
ZONE=asia-southeast1-b
TF="terraform -chdir=infra/terraform/envs/$ENV"
vm() { gcloud compute ssh "insta-$ENV" --zone "$ZONE" --tunnel-through-iap --command "$1"; }
```

## Before you start

1. Note the deployed version (`curl -s https://insta-api.<domain>/api/v1/health | jq .version`).
2. Write a sentinel row so you can prove the data moved. Open `psql` on the current database
   (standard: the `docker run ... psql -h <db-host>` command of "Economy → standard" step 5; economy:
   `vm "cd /opt/insta && sudo docker compose exec -T postgres psql -U insta -d insta -c '<sql>'"`) and run
   `CREATE TABLE IF NOT EXISTS ops_sentinel (note text, at timestamptz DEFAULT now()); INSERT INTO ops_sentinel(note) VALUES ('switch');`.
   Drop the table once the switch is verified.

## Standard → economy

1. **Maintenance:** stop writers.
   `vm 'cd /opt/insta && sudo docker compose stop api worker'`
2. **Dump Cloud SQL** through the VM (only the VM can reach the private IP) and copy it home:

   ```sh
   vm 'set -e; H=$(curl -s -H Metadata-Flavor:Google http://metadata.google.internal/computeMetadata/v1/instance/attributes/db-host)
       P=$(gcloud secrets versions access latest --secret='"$ENV"'-db-password)
       sudo docker run --rm -e PGPASSWORD="$P" postgres:18-alpine pg_dump -h "$H" -U insta -d insta -Fc > /tmp/insta.dump
       ls -l /tmp/insta.dump'
   gcloud compute scp --zone "$ZONE" --tunnel-through-iap "insta-$ENV:/tmp/insta.dump" "./insta-$ENV-$(date +%F).dump"
   ```
3. **Apply economy, keeping Cloud SQL** (first of two applies): set `cost_mode = "economy"` and
   `retain_cloud_sql = true` in `terraform.tfvars`, then `$TF apply`. The plan must show the VM
   machine type change and the `db-mode`/`db-host` metadata change, and **no** Cloud SQL deletion.
4. **Start the VM database:** redeploy the current version (run the deployment workflow for the
   deployed SHA; with `db-mode=local` it starts the Postgres container). Then stop api and worker
   again (step 1) so nothing writes before the restore.
5. **Restore** into the container (the dump is still in `/tmp` on the VM unless it rebooted;
   otherwise `gcloud compute scp` it back):

   ```sh
   vm 'cd /opt/insta && sudo docker compose exec -T postgres pg_restore -U insta -d insta --clean --if-exists --no-owner --no-privileges < /tmp/insta.dump'
   ```
6. **Verify:** `vm 'cd /opt/insta && sudo docker compose start api worker'`;
   `/api/v1/health` is `UP`, the web app shows existing posts, and the sentinel row exists
   (`vm "cd /opt/insta && sudo docker compose exec -T postgres psql -U insta -d insta -c 'SELECT * FROM ops_sentinel'"`).
7. **Remove Cloud SQL** (second apply): set `retain_cloud_sql = false`, `$TF apply` (plan: only the
   Cloud SQL instance, database, user and the PSA range/connection are destroyed). Confirm
   `gcloud sql instances list` is empty.
8. **Backups are now your job:** economy mode has no managed backups. Take one regularly:

   ```sh
   vm 'cd /opt/insta && sudo docker compose exec -T postgres pg_dump -U insta -d insta -Fc' > "insta-$ENV-$(date +%F).dump"
   ```

## Economy → standard

1. **Maintenance and dump** from the container:

   ```sh
   vm 'cd /opt/insta && sudo docker compose stop api worker'
   vm 'cd /opt/insta && sudo docker compose exec -T postgres pg_dump -U insta -d insta -Fc > /tmp/insta.dump'
   gcloud compute scp --zone "$ZONE" --tunnel-through-iap "insta-$ENV:/tmp/insta.dump" "./insta-$ENV-$(date +%F).dump"
   ```
2. **Apply standard:** set `cost_mode = "standard"` (and `retain_cloud_sql = false`), `$TF apply`.
   Creating Cloud SQL takes ~10-15 minutes; the VM is resized and `db-mode` becomes `cloudsql`. The
   Postgres volume on the VM disk is untouched.
3. **Restore into Cloud SQL** (`/tmp` survives only if the VM did not restart; otherwise copy the
   dump back with `gcloud compute scp ./insta-*.dump insta-$ENV:/tmp/insta.dump ...`):

   ```sh
   vm 'set -e; H=$(curl -s -H Metadata-Flavor:Google http://metadata.google.internal/computeMetadata/v1/instance/attributes/db-host)
       P=$(gcloud secrets versions access latest --secret='"$ENV"'-db-password)
       sudo docker run --rm -i -e PGPASSWORD="$P" postgres:18-alpine pg_restore -h "$H" -U insta -d insta --clean --if-exists --no-owner --no-privileges < /tmp/insta.dump'
   ```
4. **Redeploy** the current version (deployment workflow for the deployed SHA); it now uses Cloud
   SQL and no longer starts the Postgres container.
5. **Verify** health, existing posts and the sentinel row (query through
   `sudo docker run --rm -e PGPASSWORD=... postgres:18-alpine psql -h <db-host> -U insta -d insta`).
6. **Clean up** the old container volume once verified:
   `vm 'sudo docker volume ls'` and `sudo docker volume rm <project>_postgres-data`.

## If something goes wrong

- Restore failed or data missing: the source database still exists (Cloud SQL is only removed in
  the second apply; the VM volume only in the clean-up step). Point back by re-applying the previous
  `cost_mode` and redeploying.
- Lost both: restore the dump you copied home in step 1/2 with the same `pg_restore` command.
