# Set by the gatekeeper container through TF_VAR_* environment variables.
variable "region" {
  type = string
}

variable "compartment_id" {
  type        = string
  description = "The workload compartment (never the one the gatekeeper VM runs in)"
}

variable "oci_auth" {
  type    = string
  default = "InstancePrincipal"
}

variable "config_file_profile" {
  type    = string
  default = "DEFAULT"
}

variable "ssh_public_key" {
  type    = string
  default = ""
}

# --- The only variables the agent can change (see PlanVariables.java) ---

variable "instance_count" {
  type    = number
  default = 1
  validation {
    condition     = var.instance_count >= 0 && var.instance_count <= 4
    error_message = "instance_count must be 0-4."
  }
}

variable "ocpus" {
  type    = number
  default = 1
}

variable "memory_in_gbs" {
  type    = number
  default = 6
}

variable "display_name" {
  type    = string
  default = "web"
}

variable "ssh_source_cidr" {
  type    = string
  default = "203.0.113.7/32"
  validation {
    condition     = can(cidrhost(var.ssh_source_cidr, 0))
    error_message = "ssh_source_cidr must be a CIDR."
  }
}
