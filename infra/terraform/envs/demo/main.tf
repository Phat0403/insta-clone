terraform {
  required_version = ">= 1.10"

  required_providers {
    google = {
      source  = "hashicorp/google"
      version = "~> 8.12"
    }
    cloudflare = {
      source  = "cloudflare/cloudflare"
      version = "~> 5.30"
    }
    random = {
      source  = "hashicorp/random"
      version = "~> 3.9"
    }
    tls = {
      source  = "hashicorp/tls"
      version = "~> 4.4"
    }
  }

  # Bucket from `terraform -chdir=../../bootstrap output -raw state_bucket`, passed at init:
  # terraform init -backend-config="bucket=<project>-tfstate"
  backend "gcs" {
    prefix = "envs/demo"
  }
}

provider "google" {
  project = var.project_id
  region  = var.region
  zone    = var.zone

  # Credentials: GOOGLE_OAUTH_ACCESS_TOKEN or Application Default Credentials.
  user_project_override = true
  billing_project       = var.project_id
}

# Credentials: CLOUDFLARE_API_TOKEN.
provider "cloudflare" {}

module "environment" {
  source = "../../modules/environment"

  environment_name      = "demo"
  project_id            = var.project_id
  region                = var.region
  zone                  = var.zone
  domain                = var.domain
  hostname_prefix       = var.hostname_prefix
  cloudflare_account_id = var.cloudflare_account_id
  cost_mode             = var.cost_mode
  google_client_id      = var.google_client_id
  machine_type          = var.machine_type
  deletion_protection   = var.deletion_protection
  retain_cloud_sql      = var.retain_cloud_sql
}
