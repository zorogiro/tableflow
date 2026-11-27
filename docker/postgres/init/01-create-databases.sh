#!/bin/sh
# Runs once, when the Postgres volume is first initialised.
# Creates one database per service, each owned by its own role, so that a service
# cannot reach another service's data even though they share one server locally.
set -eu

create_service_database() {
  name="$1"
  password="$2"

  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
    -v name="$name" -v password="$password" <<'EOSQL'
CREATE ROLE :"name" LOGIN PASSWORD :'password';
CREATE DATABASE :"name" OWNER :"name";
REVOKE ALL ON DATABASE :"name" FROM PUBLIC;
EOSQL
}

create_service_database orders "$ORDERS_DB_PASSWORD"
create_service_database payments "$PAYMENTS_DB_PASSWORD"
create_service_database kitchen "$KITCHEN_DB_PASSWORD"

# Service roles have no business in the administrative databases either.
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres <<'EOSQL'
REVOKE CONNECT, TEMPORARY ON DATABASE postgres FROM PUBLIC;
REVOKE CONNECT, TEMPORARY ON DATABASE template1 FROM PUBLIC;
EOSQL
