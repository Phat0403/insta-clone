locals {
  name      = "insta-${var.environment_name}"
  is_demo   = var.environment_name == "demo"
  standard  = var.cost_mode == "standard"
  cloud_sql = local.standard || var.retain_cloud_sql
  host_stem = local.is_demo ? var.hostname_prefix : "${var.hostname_prefix}-${var.environment_name}"

  # Single-level subdomains so the free Universal SSL certificate (*.<domain>) covers them.
  web_hostname = "${local.host_stem}.${var.domain}"
  api_hostname = "${local.host_stem}-api.${var.domain}"
  img_hostname = "${local.host_stem}-img.${var.domain}"
  web_origin   = "https://${local.web_hostname}"

  machine_type = coalesce(var.machine_type, local.standard ? "e2-medium" : "e2-small")

  labels = merge(var.labels, {
    app = "insta"
    env = var.environment_name
  })
}

# Fails the plan, before anything is created, when the domain is not an active zone of the account.
data "cloudflare_zones" "this" {
  name    = var.domain
  account = { id = var.cloudflare_account_id }

  lifecycle {
    postcondition {
      condition     = length(self.result) == 1 && try(self.result[0].status, "") == "active"
      error_message = "Cloudflare zone ${var.domain} not found or not active in account ${var.cloudflare_account_id}."
    }
  }
}

locals {
  zone_id = data.cloudflare_zones.this.result[0].id
}

# Shared resources owned by bootstrap.
data "google_artifact_registry_repository" "images" {
  location      = var.region
  repository_id = var.registry_repository_id
}

data "google_service_account" "deployer" {
  account_id = var.deployer_account_id
}

data "google_iam_workload_identity_pool_provider" "github" {
  workload_identity_pool_id          = var.workload_identity_provider_id.pool
  workload_identity_pool_provider_id = var.workload_identity_provider_id.provider
}
