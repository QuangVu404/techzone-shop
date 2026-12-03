#!/bin/bash
set -euo pipefail
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" \
  --set=app_password="$TECHZONE_APP_DB_PASSWORD" --set=kc_password="$KEYCLOAK_DB_PASSWORD" <<'SQL'
CREATE USER techzone_app WITH PASSWORD :'app_password';
CREATE DATABASE techzone_demo OWNER techzone_app;
CREATE USER keycloak WITH PASSWORD :'kc_password';
CREATE DATABASE keycloak OWNER keycloak;
SQL
