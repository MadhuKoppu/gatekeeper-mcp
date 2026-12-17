# Instance principal (ADR 0004): this VM, and only this VM, is in the dynamic group.
resource "oci_identity_dynamic_group" "gatekeeper" {
  compartment_id = var.tenancy_ocid
  name           = "gatekeeper-dg"
  description    = "The gatekeeper VM"
  matching_rule  = "ALL {instance.id = '${oci_core_instance.gatekeeper.id}'}"
}

# Least privilege, scoped to the workload compartment. Deletes of instances and disks are withheld here as
# well, so even a fully compromised gatekeeper cannot destroy data: IAM refuses before rules R1/R2 matter.
resource "oci_identity_policy" "gatekeeper" {
  compartment_id = var.tenancy_ocid
  name           = "gatekeeper-least-privilege"
  description    = "What the gatekeeper VM may do in the workload compartment"
  statements = [
    "Allow dynamic-group gatekeeper-dg to read instance-family in compartment id ${oci_identity_compartment.workload.id}",
    "Allow dynamic-group gatekeeper-dg to use instances in compartment id ${oci_identity_compartment.workload.id}",
    "Allow dynamic-group gatekeeper-dg to manage instance-family in compartment id ${oci_identity_compartment.workload.id} where all {request.permission != 'INSTANCE_DELETE', request.permission != 'BOOT_VOLUME_DELETE'}",
    "Allow dynamic-group gatekeeper-dg to manage volume-family in compartment id ${oci_identity_compartment.workload.id} where all {request.permission != 'VOLUME_DELETE', request.permission != 'BOOT_VOLUME_DELETE', request.permission != 'VOLUME_BACKUP_DELETE', request.permission != 'BOOT_VOLUME_BACKUP_DELETE'}",
    "Allow dynamic-group gatekeeper-dg to manage virtual-network-family in compartment id ${oci_identity_compartment.workload.id}",
  ]
}
