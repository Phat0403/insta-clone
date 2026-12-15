# Hard spending cap. The net budget (spend after credits) publishes every update to a topic; the
# function unlinks billing from the project once real money above the budget is charged. Budget
# data lags actual usage by a few hours, so the cap can overshoot by that much usage.

locals {
  billing_guard_services = toset([
    "cloudbilling.googleapis.com",
    "cloudbuild.googleapis.com",
    "cloudfunctions.googleapis.com",
    "eventarc.googleapis.com",
    "pubsub.googleapis.com",
    "run.googleapis.com",
  ])
}

resource "google_project_service" "billing_guard" {
  for_each = local.billing_guard_services

  service            = each.value
  disable_on_destroy = false
}

resource "google_pubsub_topic" "billing_guard" {
  name = "billing-guard"

  depends_on = [google_project_service.billing_guard]
}

# Cloud Billing publishes budget notifications as this Google-managed account.
resource "google_pubsub_topic_iam_member" "budget_publisher" {
  topic  = google_pubsub_topic.billing_guard.id
  role   = "roles/pubsub.publisher"
  member = "serviceAccount:billing-budget-alert@system.gserviceaccount.com"
}

resource "google_service_account" "billing_guard" {
  account_id   = "billing-guard"
  display_name = "Unlinks billing when real money is charged"
}

# Enough to remove the project's billing link; nothing else.
resource "google_project_iam_member" "billing_guard" {
  for_each = toset(["roles/billing.projectManager", "roles/run.invoker", "roles/eventarc.eventReceiver"])

  project = var.project_id
  role    = each.value
  member  = "serviceAccount:${google_service_account.billing_guard.email}"
}

# Builds the function image; kept separate from the runtime identity.
resource "google_service_account" "billing_guard_build" {
  account_id   = "billing-guard-build"
  display_name = "Builds the billing guard function"
}

resource "google_project_iam_member" "billing_guard_build" {
  for_each = toset(["roles/logging.logWriter", "roles/artifactregistry.writer", "roles/storage.objectViewer"])

  project = var.project_id
  role    = each.value
  member  = "serviceAccount:${google_service_account.billing_guard_build.email}"
}

data "archive_file" "billing_guard" {
  type        = "zip"
  source_dir  = "${path.module}/billing-guard"
  output_path = "${path.module}/.terraform/billing-guard.zip"
}

resource "google_storage_bucket_object" "billing_guard" {
  name   = "functions/billing-guard-${data.archive_file.billing_guard.output_md5}.zip"
  bucket = google_storage_bucket.tfstate.name
  source = data.archive_file.billing_guard.output_path
}

resource "google_cloudfunctions2_function" "billing_guard" {
  name     = "billing-guard"
  location = var.region

  build_config {
    runtime         = "python312"
    entry_point     = "stop_billing"
    service_account = google_service_account.billing_guard_build.id
    source {
      storage_source {
        bucket = google_storage_bucket.tfstate.name
        object = google_storage_bucket_object.billing_guard.name
      }
    }
  }

  service_config {
    max_instance_count    = 1
    available_memory      = "256M"
    timeout_seconds       = 60
    service_account_email = google_service_account.billing_guard.email
    environment_variables = {
      PROJECT_ID  = var.project_id
      BUDGET_NAME = local.net_budget_name
    }
  }

  event_trigger {
    trigger_region        = var.region
    event_type            = "google.cloud.pubsub.topic.v1.messagePublished"
    pubsub_topic          = google_pubsub_topic.billing_guard.id
    retry_policy          = "RETRY_POLICY_RETRY"
    service_account_email = google_service_account.billing_guard.email
  }

  depends_on = [google_project_iam_member.billing_guard, google_project_iam_member.billing_guard_build]
}
