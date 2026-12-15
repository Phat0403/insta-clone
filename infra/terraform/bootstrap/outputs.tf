output "state_bucket" {
  description = "Bucket holding all Terraform state; pass to every root as -backend-config=\"bucket=...\"."
  value       = google_storage_bucket.tfstate.name
}

output "project_number" {
  value = data.google_project.this.number
}

output "registry_url" {
  description = "Docker registry prefix: <registry_url>/api:<sha>, <registry_url>/worker:<sha>."
  value       = "${google_artifact_registry_repository.images.location}-docker.pkg.dev/${var.project_id}/${google_artifact_registry_repository.images.repository_id}"
}

output "workload_identity_provider" {
  description = "Value for google-github-actions/auth `workload_identity_provider`."
  value       = google_iam_workload_identity_pool_provider.github.name
}

output "deployer_email" {
  description = "Value for google-github-actions/auth `service_account`."
  value       = google_service_account.deployer.email
}
