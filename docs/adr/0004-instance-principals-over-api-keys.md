# ADR 0004 — Instance principals over API keys

- **Status:** Accepted
- **Date:** 2026-12-17

## Context

The app needs OCI credentials to read instances, perform power actions and run Terraform.
The usual option is a user API signing key: a private key file plus user OCID, tenancy OCID
and fingerprint in `~/.oci/config`. That key is long-lived, tied to a human user (and usually
all of that user's permissions), and has to be copied onto the server, where it can leak
through backups, images, logs or a compromised container.

OCI **instance principals** let a compute instance authenticate as itself. A **dynamic group**
matches the instance, and IAM policies grant that group permissions. The SDK fetches
short-lived, automatically rotated certificates from the instance metadata service.

## Decision

- In `MODE=real` on OCI, the OCI Java SDK and the Terraform OCI provider use instance-principal
  auth (`InstancePrincipalsAuthenticationDetailsProvider`, `auth = "InstancePrincipal"`).
- A dynamic group matches only the gatekeeper VM (by instance OCID).
- The policy is least-privilege, scoped to one compartment, with IAM conditions withholding
  `INSTANCE_DELETE`, `VOLUME_DELETE` and `BOOT_VOLUME_DELETE`, as defence in depth behind
  rules R1/R2.
- For local development against real OCI, a config-file profile is supported but opt-in
  (`GATEKEEPER_OCI_AUTH=config`) and never committed.

## Consequences

- No private key on disk, in images, or in the repo. Nothing to rotate by hand.
- Even a fully compromised app cannot delete volumes: IAM refuses.
- Bootstrapping (creating the VM, dynamic group, policy) still needs a human's credentials,
  once, from the developer's machine via `infra/oci` Terraform.
- Only works on OCI compute. Locally, use `MODE=mock` (the default).

## Alternatives considered

- **User API key on the VM:** rejected. Long-lived, human-scoped, leakable.
- **OCI Vault holding an API key:** better, but still a long-lived key plus more moving parts,
  and Vault secrets beyond the free allowance would break the $0 goal.
