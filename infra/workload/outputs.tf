output "instance_public_ips" {
  value = oci_core_instance.workload[*].public_ip
}
