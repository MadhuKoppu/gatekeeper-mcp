terraform {
  required_version = ">= 1.10"
  required_providers {
    oci = {
      source  = "oracle/oci"
      version = "~> 10.0"
    }
  }
}

# Bootstrap runs from your laptop with YOUR credentials (~/.oci/config), once.
# After this, the gatekeeper VM uses its own instance principal; no key goes onto the server.
provider "oci" {
  region              = var.region
  config_file_profile = var.config_file_profile
}
