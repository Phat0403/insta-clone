# Consumed by add-continuous-deployment and add-observability-baseline. No secret values here:
# secrets are referenced by name only.

output "environment_name" {
  value = var.environment_name
}

output "project_id" {
  value = var.project_id
}

output "cost_mode" {
  value = var.cost_mode
}

output "vm_name" {
  value = google_compute_instance.vm.name
}

output "vm_zone" {
  value = google_compute_instance.vm.zone
}

output "vm_external_ip" {
  value = google_compute_address.vm.address
}

output "vm_service_account" {
  value = google_service_account.vm.email
}

output "registry_url" {
  value = local.registry_url
}

output "workload_identity_provider" {
  value = data.google_iam_workload_identity_pool_provider.github.name
}

output "deployer_email" {
  value = data.google_service_account.deployer.email
}

output "web_hostname" {
  value = local.web_hostname
}

output "api_hostname" {
  value = local.api_hostname
}

output "img_hostname" {
  value = local.img_hostname
}

output "pages_project" {
  value = cloudflare_pages_project.web.name
}

output "db_mode" {
  description = "cloudsql (standard) or local (economy: Postgres container on the VM)."
  value       = local.standard ? "cloudsql" : "local"
}

output "db_host" {
  description = "Cloud SQL private IP in standard mode, empty in economy mode."
  value       = local.standard ? google_sql_database_instance.db[0].private_ip_address : ""
}

output "cloudflare_account_id" {
  value = var.cloudflare_account_id
}

output "r2_endpoint" {
  value = local.r2_endpoint
}

output "media_bucket" {
  value = cloudflare_r2_bucket.media.name
}

output "uploads_bucket" {
  value = cloudflare_r2_bucket.uploads.name
}

output "google_client_id" {
  value = var.google_client_id
}

output "pages_deploy_token" {
  description = "Cloudflare token for Wrangler (Pages read/write on the account); stored in GitHub as CLOUDFLARE_API_TOKEN."
  value       = cloudflare_account_token.pages_deploy.value
  sensitive   = true
}

output "secret_names" {
  description = "Secret Manager secret ids of this environment, by short name."
  value       = { for k, s in google_secret_manager_secret.this : k => s.secret_id }
}
