# Mon's server on Hetzner Cloud (ADR 7): two app servers behind a load balancer, one Postgres
# server, all on a private network. Only SSH (from admin_cidrs) and the load balancer (443, 80)
# face the internet.

locals {
  subnet  = "10.0.1.0/24"
  lb_ip   = "10.0.1.2"
  db_ip   = "10.0.1.5"
  app_ips = [for i in range(var.app_count) : cidrhost(local.subnet, 10 + i)]
  labels  = { app = "mon" }
}

resource "hcloud_ssh_key" "admin" {
  name       = "mon-admin"
  public_key = var.ssh_public_key
}

resource "hcloud_network" "mon" {
  name     = "mon"
  ip_range = "10.0.0.0/16"
  labels   = local.labels
}

resource "hcloud_network_subnet" "mon" {
  network_id   = hcloud_network.mon.id
  type         = "cloud"
  network_zone = var.network_zone
  ip_range     = local.subnet
}

# Hetzner's firewall filters the public interface only; private network traffic (load balancer to
# app, app to database) is not filtered by it.
resource "hcloud_firewall" "ssh_only" {
  name   = "mon-ssh-only"
  labels = local.labels
  rule {
    description = "SSH from the administrator"
    direction   = "in"
    protocol    = "tcp"
    port        = "22"
    source_ips  = var.admin_cidrs
  }
  rule {
    description = "ping"
    direction   = "in"
    protocol    = "icmp"
    source_ips  = ["0.0.0.0/0", "::/0"]
  }
}

resource "hcloud_server" "app" {
  count        = var.app_count
  name         = "mon-app-${count.index + 1}"
  server_type  = var.app_server_type
  image        = var.image
  location     = var.location
  ssh_keys     = [hcloud_ssh_key.admin.id]
  firewall_ids = [hcloud_firewall.ssh_only.id]
  labels       = merge(local.labels, { role = "app" })
  user_data = templatefile("${path.module}/../cloud-init/app.yaml", {
    private_ip = local.app_ips[count.index]
    compose    = file("${path.module}/../compose/app.compose.yaml")
  })

  network {
    network_id = hcloud_network.mon.id
    ip         = local.app_ips[count.index]
  }

  depends_on = [hcloud_network_subnet.mon]

  lifecycle {
    ignore_changes = [user_data, image] # cloud-init runs once; later changes go through deploy.sh
  }
}

resource "hcloud_server" "db" {
  name         = "mon-db"
  server_type  = var.db_server_type
  image        = var.image
  location     = var.location
  ssh_keys     = [hcloud_ssh_key.admin.id]
  firewall_ids = [hcloud_firewall.ssh_only.id]
  labels       = merge(local.labels, { role = "db" })
  backups      = true # Daily snapshots of the server, kept 7 days (+20 % of its price).
  user_data = templatefile("${path.module}/../cloud-init/db.yaml", {
    private_ip = local.db_ip
    compose    = file("${path.module}/../compose/db.compose.yaml")
  })

  network {
    network_id = hcloud_network.mon.id
    ip         = local.db_ip
  }

  depends_on = [hcloud_network_subnet.mon]

  lifecycle {
    prevent_destroy = true # It holds the users' data.
    ignore_changes  = [user_data, image]
  }
}

# Postgres' data lives on a volume, so the server can be rebuilt without touching it.
resource "hcloud_volume" "db" {
  name      = "mon-db-data"
  size      = var.db_volume_size
  location  = var.location
  format    = "ext4"
  labels    = local.labels
  server_id = hcloud_server.db.id
  automount = false # cloud-init mounts it at /mnt/pgdata

  lifecycle {
    prevent_destroy = true
  }
}

resource "hcloud_load_balancer" "api" {
  name               = "mon-api"
  load_balancer_type = "lb11"
  location           = var.location
  labels             = local.labels
}

resource "hcloud_load_balancer_network" "api" {
  load_balancer_id = hcloud_load_balancer.api.id
  network_id       = hcloud_network.mon.id
  ip               = local.lb_ip
  depends_on       = [hcloud_network_subnet.mon]
}

resource "hcloud_load_balancer_target" "app" {
  count            = var.app_count
  type             = "server"
  load_balancer_id = hcloud_load_balancer.api.id
  server_id        = hcloud_server.app[count.index].id
  use_private_ip   = true
  depends_on       = [hcloud_load_balancer_network.api]
}

resource "hcloud_managed_certificate" "api" {
  count        = var.managed_certificate ? 1 : 0
  name         = "mon-api"
  domain_names = [var.domain]
  labels       = local.labels
}

resource "hcloud_load_balancer_service" "https" {
  load_balancer_id = hcloud_load_balancer.api.id
  protocol         = "https"
  listen_port      = 443
  destination_port = 8080

  http {
    certificates    = var.managed_certificate ? [hcloud_managed_certificate.api[0].id] : [var.certificate_id]
    redirect_http   = true
    sticky_sessions = false
  }

  # Only instances whose models are loaded get traffic (ADR 1). /ready ignores the database on
  # purpose (ADR 6).
  health_check {
    protocol = "http"
    port     = 8080
    interval = 10
    timeout  = 5
    retries  = 2
    http {
      path         = "/ready"
      status_codes = ["2??"]
    }
  }
}
