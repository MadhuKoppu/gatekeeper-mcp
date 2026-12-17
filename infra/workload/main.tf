# The workload the agent manages through gatekeeper. The agent cannot edit this file: it can only set the
# variables PlanVariables allows (instance_count, ocpus, memory_in_gbs, display_name, ssh_source_cidr).
# Runs on the gatekeeper VM with instance-principal auth, inside the workload compartment only.

terraform {
  required_version = ">= 1.10"
  required_providers {
    oci = {
      source  = "oracle/oci"
      version = "~> 10.0"
    }
  }
  # State lives on a Docker volume, outside the image, so it survives redeploys.
  backend "local" {
    path = "/var/lib/gatekeeper/workload.tfstate"
  }
}

provider "oci" {
  # InstancePrincipal on the gatekeeper VM. Teardown runs from your laptop with ApiKey, because the VM is
  # (deliberately) not allowed to delete instances.
  auth                = var.oci_auth
  config_file_profile = var.oci_auth == "ApiKey" ? var.config_file_profile : null
  region              = var.region
}

data "oci_identity_availability_domains" "ads" {
  compartment_id = var.compartment_id
}

data "oci_core_images" "ubuntu_arm" {
  compartment_id           = var.compartment_id
  operating_system         = "Canonical Ubuntu"
  operating_system_version = "24.04"
  shape                    = "VM.Standard.A1.Flex"
  sort_by                  = "TIMECREATED"
  sort_order               = "DESC"
}

resource "oci_core_vcn" "workload" {
  compartment_id = var.compartment_id
  cidr_blocks    = ["10.30.0.0/16"]
  display_name   = "workload-vcn"
  dns_label      = "workload"
}

resource "oci_core_internet_gateway" "workload" {
  compartment_id = var.compartment_id
  vcn_id         = oci_core_vcn.workload.id
  display_name   = "workload-igw"
}

resource "oci_core_route_table" "workload" {
  compartment_id = var.compartment_id
  vcn_id         = oci_core_vcn.workload.id
  display_name   = "workload-rt"
  route_rules {
    destination       = "0.0.0.0/0"
    network_entity_id = oci_core_internet_gateway.workload.id
  }
}

resource "oci_core_security_list" "workload" {
  compartment_id = var.compartment_id
  vcn_id         = oci_core_vcn.workload.id
  display_name   = "workload-sl"

  egress_security_rules {
    destination = "0.0.0.0/0"
    protocol    = "all"
  }
  ingress_security_rules {
    protocol = "6"
    source   = var.ssh_source_cidr
    tcp_options {
      min = 22
      max = 22
    }
  }
  ingress_security_rules {
    protocol = "6"
    source   = "0.0.0.0/0"
    tcp_options {
      min = 443
      max = 443
    }
  }
}

resource "oci_core_subnet" "workload" {
  compartment_id    = var.compartment_id
  vcn_id            = oci_core_vcn.workload.id
  cidr_block        = "10.30.1.0/24"
  display_name      = "workload-subnet"
  dns_label         = "app"
  route_table_id    = oci_core_route_table.workload.id
  security_list_ids = [oci_core_security_list.workload.id]
}

resource "oci_core_instance" "workload" {
  count               = var.instance_count
  compartment_id      = var.compartment_id
  availability_domain = data.oci_identity_availability_domains.ads.availability_domains[0].name
  display_name        = "${var.display_name}-${count.index + 1}"
  shape               = "VM.Standard.A1.Flex"

  shape_config {
    ocpus         = var.ocpus
    memory_in_gbs = var.memory_in_gbs
  }

  source_details {
    source_type = "image"
    source_id   = data.oci_core_images.ubuntu_arm.images[0].id
  }

  create_vnic_details {
    subnet_id        = oci_core_subnet.workload.id
    assign_public_ip = true
  }

  metadata = {
    ssh_authorized_keys = var.ssh_public_key
  }

  # Deliberately false: terminating an instance deletes its disk, and gatekeeper rule R1 denies exactly that.
  # IAM also withholds INSTANCE_DELETE, so scale-down is a human console action by design.
  preserve_boot_volume = false

  lifecycle {
    # A newer image must not force a replace (which R1 would deny anyway).
    ignore_changes = [source_details[0].source_id]
  }
}
