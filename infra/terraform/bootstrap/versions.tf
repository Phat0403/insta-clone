terraform {
  required_version = ">= 1.10"

  required_providers {
    google = {
      source  = "hashicorp/google"
      version = "~> 8.12"
    }
    archive = {
      source  = "hashicorp/archive"
      version = "~> 2.7"
    }
  }

  # State lives in the bucket this stack creates. The very first apply runs with local state:
  # see "Bring-up" in docs/infrastructure.md (local_override.tf, then `init -migrate-state`).
  # The bucket name is passed at init time: -backend-config="bucket=<project>-tfstate".
  backend "gcs" {
    prefix = "bootstrap"
  }
}

provider "google" {
  project = var.project_id
  region  = var.region

  # Credentials come from GOOGLE_OAUTH_ACCESS_TOKEN or Application Default Credentials.
  # User credentials need an explicit quota project for the Billing Budget API.
  user_project_override = true
  billing_project       = var.project_id

  default_labels = {
    app = "insta"
  }
}
