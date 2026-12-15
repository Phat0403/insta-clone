# Budgets only send alerts. The hard cap is the billing guard (billing_guard.tf), triggered by the
# net budget below.
resource "google_monitoring_notification_channel" "owner_email" {
  display_name = "Insta owner email"
  type         = "email"

  labels = {
    email_address = var.owner_email
  }

  depends_on = [google_project_service.this]
}

locals {
  budget_scope    = ["projects/${data.google_project.this.number}"]
  net_budget_name = "insta REAL MONEY charged (spend after credits)"
}

# Gross spend with credits excluded: shows the real burn rate even while the credit pays for it.
resource "google_billing_budget" "gross" {
  billing_account = var.billing_account_id
  display_name    = "insta gross monthly spend (credits excluded)"

  budget_filter {
    projects               = local.budget_scope
    credit_types_treatment = "EXCLUDE_ALL_CREDITS"
    calendar_period        = "MONTH"
  }

  amount {
    specified_amount {
      currency_code = var.budget_currency
      units         = tostring(var.monthly_budget)
    }
  }

  threshold_rules {
    threshold_percent = 0.5
  }
  threshold_rules {
    threshold_percent = 0.9
  }
  threshold_rules {
    threshold_percent = 1.0
  }
  threshold_rules {
    threshold_percent = 1.0
    spend_basis       = "FORECASTED_SPEND"
  }

  all_updates_rule {
    monitoring_notification_channels = [google_monitoring_notification_channel.owner_email.id]
    disable_default_iam_recipients   = true
  }
}

# Net spend with all credits applied: fires as soon as real money is charged (credit used up or
# expired on 2027-01-02).
resource "google_billing_budget" "net" {
  billing_account = var.billing_account_id
  display_name    = local.net_budget_name

  budget_filter {
    projects               = local.budget_scope
    credit_types_treatment = "INCLUDE_ALL_CREDITS"
    calendar_period        = "MONTH"
  }

  amount {
    specified_amount {
      currency_code = var.budget_currency
      units         = tostring(var.net_spend_threshold)
    }
  }

  threshold_rules {
    threshold_percent = 1.0
  }

  all_updates_rule {
    monitoring_notification_channels = [google_monitoring_notification_channel.owner_email.id]
    disable_default_iam_recipients   = true
    # Every budget update (several a day) reaches the billing guard, which disables billing on
    # the project once the net cost passes this budget's amount.
    pubsub_topic   = google_pubsub_topic.billing_guard.id
    schema_version = "1.0"
  }
}
