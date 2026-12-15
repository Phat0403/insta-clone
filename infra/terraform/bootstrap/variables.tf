variable "project_id" {
  description = "GCP project that hosts every environment."
  type        = string
}

variable "region" {
  description = "Region of the state bucket and the image registry."
  type        = string
  default     = "asia-southeast1"
}

variable "billing_account_id" {
  description = "Billing account linked to the project (XXXXXX-XXXXXX-XXXXXX); budgets are created on it."
  type        = string

  validation {
    condition     = can(regex("^[0-9A-F]{6}-[0-9A-F]{6}-[0-9A-F]{6}$", var.billing_account_id))
    error_message = "billing_account_id must look like 013ACC-9E99F7-C3464C."
  }
}

variable "budget_currency" {
  description = "Currency of the billing account; budget amounts are in this currency."
  type        = string
  default     = "VND"
}

variable "monthly_budget" {
  description = "Gross monthly budget (credits excluded), whole units of budget_currency."
  type        = number
  default     = 1200000
}

variable "net_spend_threshold" {
  description = "Monthly spend not covered by credits that triggers the 'real money' alert, whole units of budget_currency."
  type        = number
  default     = 25000
}

variable "owner_email" {
  description = "Address that receives budget alerts."
  type        = string
}

variable "github_repository" {
  description = "GitHub repository (owner/name) whose main-branch workflows may impersonate the deployer."
  type        = string
  default     = "Phat0403/insta-clone"
}

variable "github_repository_id" {
  description = "Numeric id of github_repository (`gh api repos/<owner>/<name> --jq .id`); survives renames, unlike the name."
  type        = string
  default     = "1477406576"

  validation {
    condition     = can(regex("^[0-9]+$", var.github_repository_id))
    error_message = "github_repository_id must be the numeric repository id."
  }
}

variable "registry_keep_count" {
  description = "Newest image versions kept per image by the registry cleanup policy."
  type        = number
  default     = 10
}

variable "registry_cleanup_dry_run" {
  description = "When true the cleanup policy only reports what it would delete."
  type        = bool
  default     = false
}
