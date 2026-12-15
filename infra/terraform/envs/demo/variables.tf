variable "project_id" {
  type = string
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
  description = "Owner's domain, active as a zone in the Cloudflare account."
  type        = string
}

variable "hostname_prefix" {
  type    = string
  default = "insta"
}

variable "cloudflare_account_id" {
  type = string
}

variable "cost_mode" {
  description = "standard or economy; see docs/runbooks/switch-cost-mode.md before changing it."
  type        = string
  default     = "standard"
}

variable "google_client_id" {
  description = "Google OAuth Web client ID (public); empty turns Google sign-in off."
  type        = string
  default     = ""
}

variable "machine_type" {
  type    = string
  default = null
}

variable "retain_cloud_sql" {
  description = "Only while switching standard -> economy; see docs/runbooks/switch-cost-mode.md."
  type        = bool
  default     = false
}

variable "deletion_protection" {
  type    = bool
  default = false
}
