# Secret Manager secrets "<env>-<name>". runtime-env=true marks those the deploy scripts inject
# into containers as environment variables; the TLS pair is mounted into Caddy instead.
# Generated values end up in Terraform state (private, versioned, owner-only bucket).
# optional: Terraform creates only the secret; the owner adds its value by hand
# (`gcloud secrets versions add`), so it never enters the state, and deployments skip it until
# then (VM metadata "optional-runtime-secrets").
locals {
  secrets = {
    "db-password"          = { runtime_env = true, optional = false }
    "r2-access-key-id"     = { runtime_env = true, optional = false }
    "r2-secret-access-key" = { runtime_env = true, optional = false }
    "auth-jwt-secret"      = { runtime_env = true, optional = false }
    "origin-tls-cert"      = { runtime_env = false, optional = false }
    "origin-tls-key"       = { runtime_env = false, optional = false }
    # Grafana Cloud OTLP export for the telemetry collector (docs/observability.md): the OTLP
    # gateway URL, the stack's instance id (basic-auth user) and an access policy token
    # (metrics:write, logs:write, traces:write).
    "grafana-otlp-endpoint" = { runtime_env = true, optional = true }
    "grafana-instance-id"   = { runtime_env = true, optional = true }
    "grafana-otlp-token"    = { runtime_env = true, optional = true }
  }
}

resource "google_secret_manager_secret" "this" {
  for_each = local.secrets

  secret_id = "${var.environment_name}-${each.key}"
  labels    = merge(local.labels, { runtime-env = tostring(each.value.runtime_env) })

  replication {
    auto {}
  }
}

# Only the VM's identity can read the values; the deployer is not granted access.
resource "google_secret_manager_secret_iam_member" "vm_accessor" {
  for_each = local.secrets

  secret_id = google_secret_manager_secret.this[each.key].id
  role      = "roles/secretmanager.secretAccessor"
  member    = google_service_account.vm.member
}

resource "random_password" "db" {
  length  = 32
  special = false
}

# HS256 signing key of the API's access tokens (AUTH_JWT_SECRET): 48 random bytes, base64.
# Replacing it signs every user out (their access tokens stop verifying; refresh tokens still work).
resource "random_bytes" "auth_jwt_secret" {
  length = 48
}

resource "google_secret_manager_secret_version" "auth_jwt_secret" {
  secret      = google_secret_manager_secret.this["auth-jwt-secret"].id
  secret_data = random_bytes.auth_jwt_secret.base64
}

resource "google_secret_manager_secret_version" "db_password" {
  secret      = google_secret_manager_secret.this["db-password"].id
  secret_data = random_password.db.result
}

# S3 credentials of the R2 runtime token (cloudflare.tf).
resource "google_secret_manager_secret_version" "r2_access_key_id" {
  secret      = google_secret_manager_secret.this["r2-access-key-id"].id
  secret_data = cloudflare_account_token.r2_runtime.id
}

resource "google_secret_manager_secret_version" "r2_secret_access_key" {
  secret      = google_secret_manager_secret.this["r2-secret-access-key"].id
  secret_data = sha256(cloudflare_account_token.r2_runtime.value)
}

resource "google_secret_manager_secret_version" "origin_tls_cert" {
  secret      = google_secret_manager_secret.this["origin-tls-cert"].id
  secret_data = cloudflare_origin_ca_certificate.api.certificate
}

resource "google_secret_manager_secret_version" "origin_tls_key" {
  secret      = google_secret_manager_secret.this["origin-tls-key"].id
  secret_data = tls_private_key.origin.private_key_pem
}
