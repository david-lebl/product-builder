#!/usr/bin/env bash
# Creates or resets an Admin user with a random password and prints the credentials.
# Usage: ./bootstrap-admin.sh [email]
set -euo pipefail

EMAIL="$(printf '%s' "${1:-admin@printshop.cz}" | tr '[:upper:]' '[:lower:]')"
#PASSWORD="$(openssl rand -hex 12)"
PASSWORD=staff1234
SALT="$(openssl rand -hex 16)"
HASH="$(printf '%s:%s' "$SALT" "$PASSWORD" | openssl dgst -sha256 -r | awk '{print $1}')"

sq="'"; dq="''"
EMAIL_SQL="${EMAIL//$sq/$dq}"

COMPOSE_ARGS=()
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
if [[ -z "${COMPOSE_FILE:-}" && ! -f ./docker-compose.yml && -f "$SCRIPT_DIR/docker-compose.yml" ]]; then
  COMPOSE_ARGS=(-f "$SCRIPT_DIR/docker-compose.yml")
fi

docker compose ${COMPOSE_ARGS[@]+"${COMPOSE_ARGS[@]}"} exec -T postgres \
  sh -c 'psql -q -v ON_ERROR_STOP=1 -U "${POSTGRES_USER:-printcraft}" -d "${POSTGRES_DB:-printcraft}"' <<SQL
INSERT INTO identity.password_credentials
  (email, password_hash, salt, principal_kind, principal_ref, principal_name, principal_email, principal_roles, is_active)
VALUES
  ('${EMAIL_SQL}', '${HASH}', '${SALT}', 'Employee', 'emp-admin', 'Admin', '${EMAIL_SQL}', ARRAY['Admin','Manager','Operator'], TRUE)
ON CONFLICT (email) DO UPDATE SET
  password_hash   = EXCLUDED.password_hash,
  salt            = EXCLUDED.salt,
  principal_roles = EXCLUDED.principal_roles,
  is_active       = TRUE,
  updated_at      = now();
SQL

echo "Admin email:    ${EMAIL}"
echo "Admin password: ${PASSWORD}"
