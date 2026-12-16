variable "environment_name" {
  description = "Short environment name (demo, loadtest, ...). Prefixes resource names, secrets and non-demo hostnames."
  type        = string

  validation {
    condition     = can(regex("^[a-z][a-z0-9]{1,11}$", var.environment_name))
    error_message = "environment_name must be 2-12 lowercase letters/digits, starting with a letter."
  }
}

variable "project_id" {
  description = "GCP project (the one bootstrap was applied to)."
  type        = string
}

variable "region" {
  type    = string
  default = "asia-southeast1"
}

variable "zone" {
  type    = string
  default = "asia-southeast1-b"
}

variable "domain" {
  description = "Owner's domain; its zone must be active in the Cloudflare account. No default on purpose."
  type        = string
}

variable "hostname_prefix" {
  description = "First label of every hostname: demo gets <prefix>., <prefix>-api., <prefix>-img.; other environments <prefix>-<env>., <prefix>-<env>-api., <prefix>-<env>-img."
  type        = string
  default     = "insta"
}

variable "cloudflare_account_id" {
  description = "Cloudflare account that owns the zone, the R2 buckets and the Pages project."
  type        = string
}

variable "cost_mode" {
  description = "standard: Cloud SQL + e2-medium. economy: no Cloud SQL, Postgres container on the VM, e2-small."
  type        = string
  default     = "standard"

  validation {
    condition     = contains(["standard", "economy"], var.cost_mode)
    error_message = "cost_mode must be \"standard\" or \"economy\"."
  }
}

variable "google_client_id" {
  description = "Google OAuth Web client ID for \"Continue with Google\" (public, not a secret); empty turns Google sign-in off. Its authorized JavaScript origins must include the web origin."
  type        = string
  default     = ""
}

variable "tracing_sampling_probability" {
  description = "Share of new traces the api and worker record (TRACING_SAMPLING_PROBABILITY); requests that carry a sampling decision keep it. Lower it for load tests (docs/observability.md#sampling)."
  type        = number
  default     = 1.0

  validation {
    condition     = var.tracing_sampling_probability >= 0 && var.tracing_sampling_probability <= 1
    error_message = "tracing_sampling_probability must be between 0 and 1."
  }
}

variable "machine_type" {
  description = "VM machine type; null picks the cost mode default (e2-medium standard, e2-small economy)."
  type        = string
  default     = null
}

variable "retain_cloud_sql" {
  description = "Keep the Cloud SQL instance in economy mode until the restore into the VM database is verified (docs/runbooks/switch-cost-mode.md); then set back to false."
  type        = bool
  default     = false
}

variable "deletion_protection" {
  description = "Protects the Cloud SQL instance from deletion. Off by default so teardown is one command (demo data is synthetic)."
  type        = bool
  default     = false
}

variable "manage_zone_settings" {
  description = "Manage the zone-wide SSL mode (strict) and Always Use HTTPS. Exactly one environment per zone may own them; set false for extra environments on the same domain."
  type        = bool
  default     = true
}

variable "postgres_version" {
  description = "Cloud SQL database_version; same major as deploy/compose.dev.yaml and Testcontainers."
  type        = string
  default     = "POSTGRES_18"
}

variable "subnet_cidr" {
  type    = string
  default = "10.10.0.0/24"
}

variable "registry_repository_id" {
  description = "Artifact Registry repository created by bootstrap."
  type        = string
  default     = "insta"
}

variable "deployer_account_id" {
  description = "Account id of the deployer service account created by bootstrap."
  type        = string
  default     = "deployer"
}

variable "workload_identity_provider_id" {
  description = "Pool and provider ids created by bootstrap, used only to output the provider name for CD."
  type = object({
    pool     = string
    provider = string
  })
  default = {
    pool     = "github"
    provider = "github-actions"
  }
}

variable "labels" {
  description = "Extra labels added to every GCP resource (app and env are always set)."
  type        = map(string)
  default     = {}
}
