#!/bin/sh
# Runs once, on an empty data directory. The owner role runs Flyway migrations; the app role gets only
# what V1__schema.sql grants it (no UPDATE/DELETE on audit_log).
set -eu
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" \
     -v app_pw="$APP_DB_PASSWORD" <<'SQL'
CREATE ROLE gatekeeper_app LOGIN PASSWORD :'app_pw';
GRANT CONNECT ON DATABASE gatekeeper TO gatekeeper_app;
GRANT USAGE ON SCHEMA public TO gatekeeper_app;
SQL
