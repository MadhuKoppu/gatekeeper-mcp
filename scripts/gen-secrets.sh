#!/usr/bin/env bash
# Creates .env with fresh random secrets and prints the two you need ONCE. Re-running refuses to overwrite.
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ -f .env ]]; then
  echo ".env already exists; delete it first if you really want new secrets." >&2
  exit 1
fi
rand() { openssl rand -hex "$1"; }
API_KEY="gk_$(rand 32)"
APPROVER_PW="$(rand 12)"
API_KEY_SHA=$(printf %s "$API_KEY" | sha256sum | cut -d' ' -f1)
# Caddy ships a bcrypt hasher, so no extra tools are needed.
PW_HASH=$(docker run --rm caddy:2.11.9 caddy hash-password --plaintext "$APPROVER_PW")

umask 077
sed -e "s|^APP_DB_PASSWORD=.*|APP_DB_PASSWORD=$(rand 24)|" \
    -e "s|^OWNER_DB_PASSWORD=.*|OWNER_DB_PASSWORD=$(rand 24)|" \
    -e "s|^MCP_API_KEY_SHA256=.*|MCP_API_KEY_SHA256=$API_KEY_SHA|" \
    -e "s|^APPROVER_PASSWORD_HASH=.*|APPROVER_PASSWORD_HASH='{bcrypt}$PW_HASH'|" \
    -e "s|^MCP_REQUEST_STATE_SECRET=.*|MCP_REQUEST_STATE_SECRET=$(rand 32)|" \
    .env.example > .env

cat <<MSG
.env written (mode 600). Save these now; they are not stored anywhere in plain text:

  MCP API key (for Claude Code only):  $API_KEY
  Approver login:                      approver / $APPROVER_PW

Keep them apart: the agent must never see the approver password.
MSG
