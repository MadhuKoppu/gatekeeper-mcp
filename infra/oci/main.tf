locals {
  parent = var.parent_compartment_ocid != "" ? var.parent_compartment_ocid : var.tenancy_ocid
}

# Two compartments: the gatekeeper lives in one, the agent manages only the other. The agent therefore
# cannot stop or change the machine that is supervising it.
resource "oci_identity_compartment" "host" {
  compartment_id = local.parent
  name           = "gatekeeper-host"
  description    = "Runs the gatekeeper MCP server"
  enable_delete  = true
}

resource "oci_identity_compartment" "workload" {
  compartment_id = local.parent
  name           = "gatekeeper-workload"
  description    = "Resources the agent may manage through gatekeeper"
  enable_delete  = true
}

data "oci_identity_availability_domains" "ads" {
  compartment_id = var.tenancy_ocid
}

data "oci_core_images" "ubuntu_arm" {
  compartment_id           = oci_identity_compartment.host.id
  operating_system         = "Canonical Ubuntu"
  operating_system_version = "24.04"
  shape                    = "VM.Standard.A1.Flex"
  sort_by                  = "TIMECREATED"
  sort_order               = "DESC"
}
