resource "oci_core_vcn" "host" {
  compartment_id = oci_identity_compartment.host.id
  cidr_blocks    = ["10.20.0.0/16"]
  display_name   = "gatekeeper-vcn"
  dns_label      = "gatekeeper"
}

resource "oci_core_internet_gateway" "host" {
  compartment_id = oci_identity_compartment.host.id
  vcn_id         = oci_core_vcn.host.id
  display_name   = "gatekeeper-igw"
}

resource "oci_core_route_table" "host" {
  compartment_id = oci_identity_compartment.host.id
  vcn_id         = oci_core_vcn.host.id
  display_name   = "gatekeeper-rt"
  route_rules {
    destination       = "0.0.0.0/0"
    network_entity_id = oci_core_internet_gateway.host.id
  }
}

resource "oci_core_security_list" "host" {
  compartment_id = oci_identity_compartment.host.id
  vcn_id         = oci_core_vcn.host.id
  display_name   = "gatekeeper-sl"

  egress_security_rules {
    destination = "0.0.0.0/0"
    protocol    = "all"
  }

  # SSH from your IP only.
  ingress_security_rules {
    protocol = "6"
    source   = var.my_ip_cidr
    tcp_options {
      min = 22
      max = 22
    }
  }

  # HTTPS for Claude Code and the approval page. Caddy gets its certificate with the TLS-ALPN challenge on
  # 443, so port 80 stays closed.
  ingress_security_rules {
    protocol = "6"
    source   = "0.0.0.0/0"
    tcp_options {
      min = 443
      max = 443
    }
  }
}

resource "oci_core_subnet" "host" {
  compartment_id    = oci_identity_compartment.host.id
  vcn_id            = oci_core_vcn.host.id
  cidr_block        = "10.20.1.0/24"
  display_name      = "gatekeeper-subnet"
  dns_label         = "public"
  route_table_id    = oci_core_route_table.host.id
  security_list_ids = [oci_core_security_list.host.id]
}
