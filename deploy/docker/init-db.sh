#!/bin/sh
# The image may source this file; isolate shell options from its entrypoint.
(
set -eu
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" \
    --set=app_password="$HANDBOOK_DB_PASSWORD" <<'SQL'
CREATE ROLE handbook LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'app_password';
ALTER DATABASE handbook OWNER TO handbook;
GRANT USAGE, CREATE ON SCHEMA public TO handbook;
SQL
)
