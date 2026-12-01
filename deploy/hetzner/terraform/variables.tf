# No secrets here: they would end up in the state file. Secrets live in the servers' env files
# (see ../README.md).

variable "domain" {
  description = "The API's host name, e.g. api.example.com. Clients only ever use this name (ADR 5)."
  type        = string
}

variable "managed_certificate" {
  description = "Let Hetzner issue the TLS certificate. Needs the domain's DNS zone in Hetzner DNS; otherwise upload a certificate and set certificate_id."
  type        = bool
  default     = true
}

variable "certificate_id" {
  description = "An uploaded certificate's id, when managed_certificate is false."
  type        = number
  default     = null
}

variable "location" {
  description = "fsn1 (Falkenstein), nbg1 (Nuremberg) or hel1 (Helsinki)."
  type        = string
  default     = "fsn1"
}

variable "network_zone" {
  type    = string
  default = "eu-central"
}

variable "app_server_type" {
  description = "2 vCPU, 4 GB. Check `hcloud server-type list`: Hetzner renames its cheapest line now and then."
  type        = string
  default     = "cx22"
}

variable "db_server_type" {
  type    = string
  default = "cx22"
}

variable "app_count" {
  description = "Always-on app servers (ADR 1 needs at least two)."
  type        = number
  default     = 2
  validation {
    condition     = var.app_count >= 2
    error_message = "At least two app servers, so a deploy or a failure never takes the API down."
  }
}

variable "db_volume_size" {
  description = "GB for Postgres' data and the nightly dumps."
  type        = number
  default     = 10
}

variable "ssh_public_key" {
  description = "The administrator's SSH public key (the key itself, e.g. file(\"~/.ssh/id_ed25519.pub\"))."
  type        = string
}

variable "admin_cidrs" {
  description = "Addresses allowed to SSH in, e.g. [\"203.0.113.7/32\"]."
  type        = list(string)
}

variable "image" {
  type    = string
  default = "ubuntu-24.04"
}
