terraform {
  required_version = ">= 1.6"
  required_providers {
    hcloud = {
      source  = "hetznercloud/hcloud"
      version = "~> 1.49"
    }
  }
}

# The API token comes from the environment (HCLOUD_TOKEN), never from a file in the repository.
provider "hcloud" {}
