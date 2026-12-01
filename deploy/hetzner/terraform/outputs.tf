output "load_balancer_ipv4" {
  description = "Point an A record for the domain here."
  value       = hcloud_load_balancer.api.ipv4
}

output "load_balancer_ipv6" {
  description = "Point an AAAA record for the domain here."
  value       = hcloud_load_balancer.api.ipv6
}

output "app_public_ips" {
  description = "For SSH and deploy.sh."
  value       = hcloud_server.app[*].ipv4_address
}

output "app_private_ips" {
  value = local.app_ips
}

output "db_public_ip" {
  description = "For SSH only; Postgres listens on the private network."
  value       = hcloud_server.db.ipv4_address
}

output "db_private_ip" {
  description = "The host of MON_DATABASE_URL."
  value       = local.db_ip
}
