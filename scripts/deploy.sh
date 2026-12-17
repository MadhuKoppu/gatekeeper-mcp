#!/usr/bin/env bash
# Deploy gatekeeper to Oracle Cloud Always Free.
#   1. terraform apply infra/oci (compartments, VCN, A1 VM, dynamic group, policy)
#   2. wait for cloud-init (Docker)
#   3. copy compose files + .env, build the image natively on the arm64 VM and start the stack
#      (--pull: use the prebuilt multi-arch image from scripts/build-images.sh instead)
# Requirements on your machine: terraform, ssh, scp, and ~/.oci/config for the bootstrap only.
set -euo pipefail
cd "$(dirname "$0")/.."

BUILD_ON_VM=true
[[ "${1:-}" == "--pull" ]] && BUILD_ON_VM=false

[[ -f .env ]] || { echo "No .env. Run ./scripts/gen-secrets.sh first." >&2; exit 1; }
[[ -f infra/oci/terraform.tfvars ]] || { echo "Copy infra/oci/terraform.tfvars.example to terraform.tfvars and fill it in." >&2; exit 1; }

echo "==> Provisioning OCI resources (you will be asked to confirm)"
terraform -chdir=infra/oci init -input=false
terraform -chdir=infra/oci apply

IP=$(terraform -chdir=infra/oci output -raw gatekeeper_public_ip)
SITE=$(terraform -chdir=infra/oci output -raw site_address)
WORKLOAD=$(terraform -chdir=infra/oci output -raw workload_compartment_id)
REGION=$(grep -E '^region' infra/oci/terraform.tfvars | cut -d'"' -f2)
SSH="ssh -o StrictHostKeyChecking=accept-new ubuntu@$IP"

echo "==> Waiting for cloud-init on $IP"
until $SSH 'cloud-init status --wait >/dev/null 2>&1 && docker version >/dev/null 2>&1'; do sleep 10; done

echo "==> Writing real-mode settings into a copy of .env"
TMP_ENV=$(mktemp)
trap 'rm -f "$TMP_ENV"' EXIT
grep -vE '^(MODE|SITE_ADDRESS|OCI_REGION|WORKLOAD_COMPARTMENT_ID)=' .env > "$TMP_ENV"
cat >> "$TMP_ENV" <<VARS
MODE=real
SITE_ADDRESS=$SITE
OCI_REGION=$REGION
WORKLOAD_COMPARTMENT_ID=$WORKLOAD
VARS

echo "==> Copying stack to the VM"
$SSH 'mkdir -p /opt/gatekeeper/deploy/postgres'
scp -q docker-compose.yml "ubuntu@$IP:/opt/gatekeeper/"
scp -q deploy/Caddyfile "ubuntu@$IP:/opt/gatekeeper/deploy/"
scp -q deploy/postgres/init-roles.sh "ubuntu@$IP:/opt/gatekeeper/deploy/postgres/"
scp -q "$TMP_ENV" "ubuntu@$IP:/opt/gatekeeper/.env"
$SSH 'chmod 600 /opt/gatekeeper/.env'

if $BUILD_ON_VM; then
  echo "==> Building on the VM (native arm64)"
  tar --exclude=target --exclude=.git --exclude=.env --exclude='*.tfvars' --exclude='.terraform' -cz . \
    | $SSH 'mkdir -p /opt/gatekeeper/src && tar -xz -C /opt/gatekeeper/src'
  $SSH 'cd /opt/gatekeeper/src && docker build -t gatekeeper-mcp:local . && cd .. && APP_IMAGE=gatekeeper-mcp:local docker compose up -d --no-build'
else
  $SSH 'cd /opt/gatekeeper && docker compose pull && docker compose up -d --no-build'
fi

echo "==> Waiting for https://$SITE/actuator/health"
until curl -fs "https://$SITE/actuator/health" >/dev/null; do sleep 5; done

cat <<MSG

Done.
  MCP endpoint:   https://$SITE/mcp
  Approvals:      https://$SITE/approvals
  SSH:            ssh ubuntu@$IP

Add it to Claude Code:
  claude mcp add --transport http gatekeeper https://$SITE/mcp --header "X-API-Key: <your MCP API key>"
MSG
