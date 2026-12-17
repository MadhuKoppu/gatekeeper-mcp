output "gatekeeper_public_ip" {
  value = oci_core_instance.gatekeeper.public_ip
}

output "workload_compartment_id" {
  value = oci_identity_compartment.workload.id
}

output "site_address" {
  description = "Free DNS name that points at the VM, usable for a Let's Encrypt certificate"
  value       = "${oci_core_instance.gatekeeper.public_ip}.sslip.io"
}

output "ssh" {
  value = "ssh ubuntu@${oci_core_instance.gatekeeper.public_ip}"
}
