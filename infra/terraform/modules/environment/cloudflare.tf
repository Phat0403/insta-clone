# ---- API: proxied DNS record + strict TLS to the origin ------------------------------------------

resource "cloudflare_dns_record" "api" {
  zone_id = local.zone_id
  name    = local.api_hostname
  type    = "A"
  content = google_compute_address.vm.address
  proxied = true
  ttl     = 1 # automatic (required for proxied records)
  comment = "insta ${var.environment_name} API (Terraform)"
}

# Zone-wide: affects every hostname of the domain (documented in docs/infrastructure.md).
resource "cloudflare_zone_setting" "ssl" {
  count = var.manage_zone_settings ? 1 : 0

  zone_id    = local.zone_id
  setting_id = "ssl"
  value      = "strict"
}

resource "cloudflare_zone_setting" "always_use_https" {
  count = var.manage_zone_settings ? 1 : 0

  zone_id    = local.zone_id
  setting_id = "always_use_https"
  value      = "on"
}

# Origin CA certificate for Caddy on the VM; Cloudflare validates it in strict mode.
resource "tls_private_key" "origin" {
  algorithm = "RSA"
  rsa_bits  = 2048
}

resource "tls_cert_request" "origin" {
  private_key_pem = tls_private_key.origin.private_key_pem
  dns_names       = [local.api_hostname]

  subject {
    common_name = local.api_hostname
  }
}

resource "cloudflare_origin_ca_certificate" "api" {
  csr                = tls_cert_request.origin.cert_request_pem
  hostnames          = [local.api_hostname]
  request_type       = "origin-rsa"
  requested_validity = 5475 # 15 years
}

# ---- R2 ------------------------------------------------------------------------------------------

locals {
  # Presigned PUTs from the browser send these headers; CORS must allow exactly the web origin.
  upload_headers = ["Content-Type", "Content-Length", "Cache-Control"]
}

# Public media, served only through the image hostname (no r2.dev URL, no listing).
# force_destroy: destroy empties the bucket first (teardown of a non-empty bucket).
resource "cloudflare_r2_bucket" "media" {
  account_id    = var.cloudflare_account_id
  name          = "${local.name}-media"
  location      = "apac"
  force_destroy = true
}

resource "cloudflare_r2_custom_domain" "media" {
  account_id  = var.cloudflare_account_id
  bucket_name = cloudflare_r2_bucket.media.name
  domain      = local.img_hostname
  zone_id     = local.zone_id
  enabled     = true
  min_tls     = "1.2"
}

resource "cloudflare_r2_managed_domain" "media" {
  account_id  = var.cloudflare_account_id
  bucket_name = cloudflare_r2_bucket.media.name
  enabled     = false
}

resource "cloudflare_r2_bucket_cors" "media" {
  account_id  = var.cloudflare_account_id
  bucket_name = cloudflare_r2_bucket.media.name

  rules = [{
    id = "web-origin"
    allowed = {
      origins = [local.web_origin]
      methods = ["GET", "HEAD", "PUT"]
      headers = local.upload_headers
    }
    expose_headers  = ["ETag"]
    max_age_seconds = 3600
  }]
}

# Private originals awaiting processing: no custom domain, no r2.dev URL; only presigned access.
resource "cloudflare_r2_bucket" "uploads" {
  account_id    = var.cloudflare_account_id
  name          = "${local.name}-uploads"
  location      = "apac"
  force_destroy = true
}

resource "cloudflare_r2_managed_domain" "uploads" {
  account_id  = var.cloudflare_account_id
  bucket_name = cloudflare_r2_bucket.uploads.name
  enabled     = false
}

resource "cloudflare_r2_bucket_cors" "uploads" {
  account_id  = var.cloudflare_account_id
  bucket_name = cloudflare_r2_bucket.uploads.name

  rules = [{
    id = "web-origin-presigned-put"
    allowed = {
      origins = [local.web_origin]
      methods = ["PUT"]
      headers = local.upload_headers
    }
    expose_headers  = ["ETag"]
    max_age_seconds = 3600
  }]
}

# ---- Pages ---------------------------------------------------------------------------------------

# Direct-upload project (no Git source); CD deploys builds with Wrangler.
resource "cloudflare_pages_project" "web" {
  account_id        = var.cloudflare_account_id
  name              = "${local.name}-web"
  production_branch = "main"
}

resource "cloudflare_dns_record" "web" {
  zone_id = local.zone_id
  name    = local.web_hostname
  type    = "CNAME"
  content = cloudflare_pages_project.web.subdomain
  proxied = true
  ttl     = 1
  comment = "insta ${var.environment_name} web app on Cloudflare Pages (Terraform)"
}

resource "cloudflare_pages_domain" "web" {
  account_id   = var.cloudflare_account_id
  project_name = cloudflare_pages_project.web.name
  name         = local.web_hostname

  depends_on = [cloudflare_dns_record.web]
}

# ---- Runtime R2 credentials ----------------------------------------------------------------------

# An account-owned token limited to object read/write on this environment's two buckets. Its S3
# credentials are access key id = token id, secret access key = SHA-256 of the token value; both
# are stored in Secret Manager (and therefore in the private Terraform state).
data "cloudflare_account_api_token_permission_groups_list" "all" {
  account_id = var.cloudflare_account_id
  max_items  = 1000
}

locals {
  r2_item_permission_names = ["Workers R2 Storage Bucket Item Read", "Workers R2 Storage Bucket Item Write"]
  r2_item_permissions_by_name = {
    for g in data.cloudflare_account_api_token_permission_groups_list.all.result : g.name => g.id...
    if contains(local.r2_item_permission_names, g.name)
  }
  r2_item_permission_ids = [for ids in values(local.r2_item_permissions_by_name) : ids[0]]
}

resource "cloudflare_account_token" "r2_runtime" {
  account_id = var.cloudflare_account_id
  name       = "${local.name}-r2-runtime"

  policies = [{
    effect            = "allow"
    permission_groups = [for id in local.r2_item_permission_ids : { id = id }]
    resources = jsonencode({
      for b in [cloudflare_r2_bucket.media.name, cloudflare_r2_bucket.uploads.name] :
      "com.cloudflare.edge.r2.bucket.${var.cloudflare_account_id}_default_${b}" => "*"
    })
  }]

  lifecycle {
    precondition {
      condition     = length(local.r2_item_permissions_by_name) == length(local.r2_item_permission_names)
      error_message = "Cloudflare permission groups ${join(", ", local.r2_item_permission_names)} not found; check the Terraform token has Account API Tokens: Edit."
    }
  }
}

# ---- Pages deploy token for CD -------------------------------------------------------------------

# The deployment workflow publishes the web build with Wrangler and rolls it back through the Pages
# API. Cloudflare has no keyless federation for GitHub Actions, so this account-owned token (Pages
# read/write on this account, nothing else) is stored as the GitHub environment secret
# CLOUDFLARE_API_TOKEN by deploy/scripts/sync-github-config.sh. Rotate: terraform apply -replace.
locals {
  pages_permission_names = ["Pages Read", "Pages Write"]
  pages_permissions_by_name = {
    for g in data.cloudflare_account_api_token_permission_groups_list.all.result : g.name => g.id...
    if contains(local.pages_permission_names, g.name) && contains(g.scopes, "com.cloudflare.api.account")
  }
  pages_permission_ids = [for ids in values(local.pages_permissions_by_name) : ids[0]]
}

resource "cloudflare_account_token" "pages_deploy" {
  account_id = var.cloudflare_account_id
  name       = "${local.name}-pages-deploy"

  policies = [{
    effect            = "allow"
    permission_groups = [for id in local.pages_permission_ids : { id = id }]
    resources = jsonencode({
      "com.cloudflare.api.account.${var.cloudflare_account_id}" = "*"
    })
  }]

  lifecycle {
    precondition {
      condition     = length(local.pages_permissions_by_name) == length(local.pages_permission_names)
      error_message = "Cloudflare permission groups ${join(", ", local.pages_permission_names)} not found; check the Terraform token has Account API Tokens: Edit."
    }
  }
}
