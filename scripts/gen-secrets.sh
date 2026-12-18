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
# bcrypt: Caddy's hasher if Docker is running, otherwise Spring Security's BCrypt from the Maven cache.
if docker info >/dev/null 2>&1; then
  PW_HASH=$(docker run --rm caddy:2.11.9 caddy hash-password --plaintext "$APPROVER_PW")
else
  ./mvnw -q -B dependency:resolve >/dev/null
  M2="${HOME}/.m2/repository"
  CP="$(find "$M2/org/springframework/security/spring-security-crypto" -name '*.jar' ! -name '*sources*' | sort | tail -1)"
  TMP_JAVA="$(mktemp -d)/BcryptHash.java"
  cat > "$TMP_JAVA" <<'JAVA'
public class BcryptHash {
    public static void main(String[] a) {
        System.out.println(org.springframework.security.crypto.bcrypt.BCrypt.hashpw(a[0],
                org.springframework.security.crypto.bcrypt.BCrypt.gensalt(12)));
    }
}
JAVA
  if [[ "$(uname -s)" == MINGW* || "$(uname -s)" == MSYS* ]]; then
    CP="$(cygpath -w "$CP")"
    TMP_JAVA="$(cygpath -w "$TMP_JAVA")"
  fi
  PW_HASH=$(java -cp "$CP" "$TMP_JAVA" "$APPROVER_PW" 2>/dev/null | tail -1)
fi
[[ "$PW_HASH" == \$2* ]] || { echo "could not create a bcrypt hash" >&2; exit 1; }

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
