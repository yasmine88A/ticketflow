#!/bin/bash
set -euo pipefail

for name in identity customer event booking payment ticket notification assistant; do
    password_var="TF_PG_${name^^}"
    psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
        --set=db="$name" --set=credential="${!password_var}" <<'SQL'
CREATE ROLE :"db" LOGIN PASSWORD :'credential';
CREATE DATABASE :"db" OWNER :"db";
REVOKE CONNECT ON DATABASE :"db" FROM PUBLIC;
SQL
done
