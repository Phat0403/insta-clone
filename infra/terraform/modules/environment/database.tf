# Standard cost mode only (plus economy with retain_cloud_sql while switching modes). Economy mode
# runs Postgres as a container on the VM (db-mode=local) and has none of these resources.

# Private Service Access: a peered range so Cloud SQL gets a private IP inside the VPC.
resource "google_compute_global_address" "psa" {
  count = local.cloud_sql ? 1 : 0

  name          = "${local.name}-psa"
  purpose       = "VPC_PEERING"
  address_type  = "INTERNAL"
  prefix_length = 20
  network       = google_compute_network.this.id
  labels        = local.labels
}

resource "google_service_networking_connection" "psa" {
  count = local.cloud_sql ? 1 : 0

  network                 = google_compute_network.this.id
  service                 = "servicenetworking.googleapis.com"
  reserved_peering_ranges = [google_compute_global_address.psa[0].name]

  # Removing the peering right after deleting Cloud SQL fails for days; abandoning it lets destroy
  # finish (the peering goes away with the network).
  deletion_policy = "ABANDON"
}

resource "google_sql_database_instance" "db" {
  count = local.cloud_sql ? 1 : 0

  name                = local.name
  region              = var.region
  database_version    = var.postgres_version
  deletion_protection = var.deletion_protection

  settings {
    edition           = "ENTERPRISE"
    tier              = "db-f1-micro"
    availability_type = "ZONAL"
    disk_type         = "PD_SSD"
    disk_size         = 10
    disk_autoresize   = true
    user_labels       = local.labels

    location_preference {
      zone = var.zone
    }

    ip_configuration {
      ipv4_enabled    = false
      private_network = google_compute_network.this.id
    }

    backup_configuration {
      enabled                        = true
      start_time                     = "19:00" # UTC = 02:00 in Vietnam
      point_in_time_recovery_enabled = false

      backup_retention_settings {
        retained_backups = 7
        retention_unit   = "COUNT"
      }
    }

    maintenance_window {
      day  = 7 # Sunday
      hour = 20
    }
  }

  depends_on = [google_service_networking_connection.psa]
}

resource "google_sql_database" "insta" {
  count = local.cloud_sql ? 1 : 0

  name     = "insta"
  instance = google_sql_database_instance.db[0].name
}

resource "google_sql_user" "insta" {
  count = local.cloud_sql ? 1 : 0

  name     = "insta"
  instance = google_sql_database_instance.db[0].name
  password = random_password.db.result
}
