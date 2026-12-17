#!/usr/bin/env bash
# Removes everything: the agent-managed workload, the stack, then the bootstrap infrastructure.
# The workload is destroyed with YOUR credentials, because the gatekeeper VM is not allowed to delete
# instances or volumes (that is the point of its IAM policy).
set -euo pipefail
cd "$(dirname "$0")/.."

read -r -p "This destroys the gatekeeper VM, its data and all workload resources. Type 'destroy' to continue: " ok
[[ "$ok" == "destroy" ]] || { echo "Aborted."; exit 1; }

IP=$(terraform -chdir=infra/oci output -raw gatekeeper_public_ip)
WORKLOAD=$(terraform -chdir=infra/oci output -raw workload_compartment_id)
REGION=$(grep -E '^region' infra/oci/terraform.tfvars | cut -d'"' -f2)
PROFILE=$(grep -E '^config_file_profile' infra/oci/terraform.tfvars | cut -d'"' -f2 || echo DEFAULT)
SSH="ssh -o StrictHostKeyChecking=accept-new ubuntu@$IP"
STATE_DIR=$(mktemp -d)
trap 'rm -rf "$STATE_DIR"' EXIT

echo "==> Fetching workload state from the VM"
$SSH 'docker run --rm -v gatekeeper_workload-state:/s alpine cat /s/workload.tfstate 2>/dev/null' > "$STATE_DIR/workload.tfstate" || true

if [[ -s "$STATE_DIR/workload.tfstate" ]]; then
  echo "==> Destroying workload resources with your own credentials"
  terraform -chdir=infra/workload init -input=false -reconfigure -backend-config="path=$STATE_DIR/workload.tfstate"
  TF_VAR_oci_auth=ApiKey TF_VAR_config_file_profile="${PROFILE:-DEFAULT}" TF_VAR_region="$REGION" \
    TF_VAR_compartment_id="$WORKLOAD" terraform -chdir=infra/workload destroy
else
  echo "==> No workload state found; skipping"
fi

echo "==> Stopping the stack"
$SSH 'cd /opt/gatekeeper && docker compose down -v' || true

echo "==> Destroying bootstrap infrastructure"
terraform -chdir=infra/oci destroy
