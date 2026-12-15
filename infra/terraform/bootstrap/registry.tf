# Shared by all environments, so destroying an environment keeps the release history.
resource "google_artifact_registry_repository" "images" {
  location      = var.region
  repository_id = "insta"
  format        = "DOCKER"
  description   = "Container images of the insta api and worker (tag = full commit SHA)."

  docker_config {
    # A pushed version tag can never be repointed to another image.
    immutable_tags = true
  }

  cleanup_policy_dry_run = var.registry_cleanup_dry_run

  # KEEP wins over DELETE: everything except the newest versions of each image is deleted.
  cleanup_policies {
    id     = "keep-newest"
    action = "KEEP"
    most_recent_versions {
      keep_count = var.registry_keep_count
    }
  }

  cleanup_policies {
    id     = "delete-older"
    action = "DELETE"
    condition {
      tag_state = "ANY"
    }
  }

  depends_on = [google_project_service.this]
}
