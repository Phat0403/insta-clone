resource "google_compute_network" "this" {
  name                    = local.name
  auto_create_subnetworks = false
}

resource "google_compute_subnetwork" "this" {
  name                     = local.name
  region                   = var.region
  network                  = google_compute_network.this.id
  ip_cidr_range            = var.subnet_cidr
  private_ip_google_access = true
}

# A custom VPC denies all ingress unless a rule allows it; these are the only two.
data "cloudflare_ip_ranges" "this" {}

resource "google_compute_firewall" "web_from_cloudflare" {
  name          = "${local.name}-allow-web-from-cloudflare"
  network       = google_compute_network.this.id
  description   = "HTTP(S) only from Cloudflare's published IPv4 ranges (re-read on every apply)."
  direction     = "INGRESS"
  source_ranges = data.cloudflare_ip_ranges.this.ipv4_cidrs
  target_tags   = [local.name]

  allow {
    protocol = "tcp"
    ports    = ["80", "443"]
  }
}

resource "google_compute_firewall" "ssh_from_iap" {
  name          = "${local.name}-allow-ssh-from-iap"
  network       = google_compute_network.this.id
  description   = "SSH only through Identity-Aware Proxy TCP forwarding."
  direction     = "INGRESS"
  source_ranges = ["35.235.240.0/20"]
  target_tags   = [local.name]

  allow {
    protocol = "tcp"
    ports    = ["22"]
  }
}

resource "google_compute_address" "vm" {
  name   = "${local.name}-vm"
  region = var.region
  labels = local.labels
}
