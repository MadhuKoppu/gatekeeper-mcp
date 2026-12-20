variable "tenancy_ocid" {
  type = string
}

variable "region" {
  type        = string
  description = "e.g. eu-frankfurt-1. Always Free A1 capacity is only in your home region."
}

variable "config_file_profile" {
  type    = string
  default = "DEFAULT"
}

variable "parent_compartment_ocid" {
  type        = string
  default     = ""
  description = "Where to create the two compartments. Empty = tenancy root."
}

variable "my_ip_cidr" {
  type        = string
  description = "Your public IP as /32. Only this address can SSH to the gatekeeper VM."
  validation {
    condition     = can(cidrhost(var.my_ip_cidr, 0)) && var.my_ip_cidr != "0.0.0.0/0"
    error_message = "my_ip_cidr must be a CIDR and must not be 0.0.0.0/0."
  }
}

variable "ssh_public_key_path" {
  type    = string
  default = "~/.ssh/id_ed25519.pub"
}

variable "ocpus" {
  type    = number
  default = 2
}

variable "memory_in_gbs" {
  type    = number
  default = 12
}

variable "availability_domain_index" {
  type        = number
  default     = 0
  description = "Which AD to use (0, 1, 2). Free A1 capacity varies by AD; try another on 'Out of host capacity'."
}
