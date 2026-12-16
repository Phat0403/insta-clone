resource "google_service_account" "vm" {
  account_id   = "${local.name}-vm"
  display_name = "insta ${var.environment_name} VM"
}

resource "google_artifact_registry_repository_iam_member" "vm_reader" {
  location   = data.google_artifact_registry_repository.images.location
  repository = data.google_artifact_registry_repository.images.name
  role       = "roles/artifactregistry.reader"
  member     = google_service_account.vm.member
}

locals {
  r2_endpoint = "https://${var.cloudflare_account_id}.r2.cloudflarestorage.com"

  # Non-secret runtime configuration for api and worker, read by the deploy scripts from the VM
  # metadata key "app-env" (dotenv format). Secrets come from Secret Manager (label runtime-env=true).
  app_env = join("\n", [
    "APP_STORAGE_ENDPOINT=${local.r2_endpoint}",
    "APP_STORAGE_PUBLIC_ENDPOINT=${local.r2_endpoint}",
    "APP_STORAGE_REGION=auto",
    "APP_STORAGE_PATH_STYLE=true",
    "APP_STORAGE_BUCKET=${cloudflare_r2_bucket.media.name}",
    "APP_STORAGE_UPLOADS_BUCKET=${cloudflare_r2_bucket.uploads.name}",
    "MEDIA_PUBLIC_BASE_URL=https://${local.img_hostname}",
    "APP_WEB_ALLOWED_ORIGINS=${local.web_origin}",
    "AUTH_GOOGLE_CLIENT_ID=${var.google_client_id}",
    "TRACING_SAMPLING_PROBABILITY=${var.tracing_sampling_probability}",
  ])

  # Secret Manager ids the deploy scripts inject as environment variables (label runtime-env=true).
  # Listed here because the VM's identity may read these secrets but not list the project's secrets.
  # Optional ones (values added by hand) are skipped by the deploy scripts while they have none.
  runtime_secrets          = join(" ", [for k, v in local.secrets : google_secret_manager_secret.this[k].secret_id if v.runtime_env && !v.optional])
  optional_runtime_secrets = join(" ", [for k, v in local.secrets : google_secret_manager_secret.this[k].secret_id if v.runtime_env && v.optional])
}

resource "google_compute_instance" "vm" {
  name         = local.name
  zone         = var.zone
  machine_type = local.machine_type
  tags         = [local.name]
  labels       = local.labels

  allow_stopping_for_update = true

  boot_disk {
    initialize_params {
      image  = "debian-cloud/debian-12"
      size   = 20
      type   = "pd-balanced"
      labels = local.labels
    }
  }

  network_interface {
    subnetwork = google_compute_subnetwork.this.id

    access_config {
      nat_ip = google_compute_address.vm.address
    }
  }

  service_account {
    email  = google_service_account.vm.email
    scopes = ["cloud-platform"]
  }

  shielded_instance_config {
    enable_secure_boot          = true
    enable_vtpm                 = true
    enable_integrity_monitoring = true
  }

  metadata = {
    enable-oslogin         = "TRUE"
    block-project-ssh-keys = "TRUE"
    startup-script         = file("${path.module}/templates/startup.sh")

    # Read by the deploy scripts (add-continuous-deployment).
    environment              = var.environment_name
    db-mode                  = local.standard ? "cloudsql" : "local"
    db-host                  = local.standard ? google_sql_database_instance.db[0].private_ip_address : ""
    db-name                  = "insta"
    db-user                  = "insta"
    secret-prefix            = "${var.environment_name}-"
    registry-url             = local.registry_url
    web-hostname             = local.web_hostname
    api-hostname             = local.api_hostname
    img-hostname             = local.img_hostname
    media-bucket             = cloudflare_r2_bucket.media.name
    uploads-bucket           = cloudflare_r2_bucket.uploads.name
    app-env                  = local.app_env
    runtime-secrets          = local.runtime_secrets
    optional-runtime-secrets = local.optional_runtime_secrets
  }

  depends_on = [
    google_artifact_registry_repository_iam_member.vm_reader,
    google_secret_manager_secret_iam_member.vm_accessor,
  ]
}

locals {
  registry_url = "${data.google_artifact_registry_repository.images.location}-docker.pkg.dev/${var.project_id}/${data.google_artifact_registry_repository.images.repository_id}"
}

# The deployer may log in to this VM (sudo, for docker) and act as its service account, nothing more.
resource "google_compute_instance_iam_member" "deployer_os_admin_login" {
  zone          = google_compute_instance.vm.zone
  instance_name = google_compute_instance.vm.name
  role          = "roles/compute.osAdminLogin"
  member        = data.google_service_account.deployer.member
}

resource "google_service_account_iam_member" "deployer_acts_as_vm" {
  service_account_id = google_service_account.vm.name
  role               = "roles/iam.serviceAccountUser"
  member             = data.google_service_account.deployer.member
}
