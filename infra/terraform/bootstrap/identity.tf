# Keyless authentication for GitHub Actions: only workflows of this repository (matched by its
# numeric id, which a re-created repository with the same name does not get) running on main.
resource "google_iam_workload_identity_pool" "github" {
  workload_identity_pool_id = "github"
  display_name              = "GitHub Actions"
  description               = "Workflows of ${var.github_repository}"

  depends_on = [google_project_service.this]
}

resource "google_iam_workload_identity_pool_provider" "github" {
  workload_identity_pool_id          = google_iam_workload_identity_pool.github.workload_identity_pool_id
  workload_identity_pool_provider_id = "github-actions"
  display_name                       = "GitHub Actions OIDC"

  attribute_mapping = {
    "google.subject"          = "assertion.sub"
    "attribute.repository"    = "assertion.repository"
    "attribute.repository_id" = "assertion.repository_id"
    "attribute.ref"           = "assertion.ref"
  }

  attribute_condition = "assertion.repository_id == '${var.github_repository_id}' && assertion.ref == 'refs/heads/main'"

  oidc {
    issuer_uri = "https://token.actions.githubusercontent.com"
  }
}

# Publishes images and reaches the VM through IAP for deployment. Per-instance OS Login and
# serviceAccountUser are granted by each environment; nothing here can change infrastructure,
# IAM, billing or the database. No keys are ever created for it.
resource "google_service_account" "deployer" {
  account_id   = "deployer"
  display_name = "GitHub Actions deployer"

  depends_on = [google_project_service.this]
}

resource "google_service_account_iam_member" "deployer_wif" {
  service_account_id = google_service_account.deployer.name
  role               = "roles/iam.workloadIdentityUser"
  member             = "principalSet://iam.googleapis.com/${google_iam_workload_identity_pool.github.name}/attribute.repository_id/${var.github_repository_id}"
}

resource "google_artifact_registry_repository_iam_member" "deployer_writer" {
  location   = google_artifact_registry_repository.images.location
  repository = google_artifact_registry_repository.images.name
  role       = "roles/artifactregistry.writer"
  member     = google_service_account.deployer.member
}

# Project-wide because IAP tunnels and instance lookup are per project; granted here rather than in
# an environment so destroying one environment does not revoke them for the others.
resource "google_project_iam_member" "deployer" {
  for_each = toset([
    "roles/iap.tunnelResourceAccessor",
    "roles/compute.viewer",
  ])

  project = var.project_id
  role    = each.value
  member  = google_service_account.deployer.member
}
