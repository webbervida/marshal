#!/bin/sh
# Start a private Postgres in $PGDATA (tmpfs at runtime) listening on localhost only.
set -e
if [ ! -s "$PGDATA/PG_VERSION" ]; then
  initdb -D "$PGDATA" -U postgres --auth=trust >/dev/null
fi
pg_ctl -D "$PGDATA" -o "-c listen_addresses=localhost -c unix_socket_directories=/tmp -c fsync=off -c max_connections=400" -l "$PGDATA/log" -w start >/dev/null
psql -h localhost -U postgres -tc "SELECT 1 FROM pg_roles WHERE rolname='shortlink'" | grep -q 1 \
  || psql -h localhost -U postgres -q -c "CREATE ROLE shortlink LOGIN PASSWORD 'shortlink'" -c "CREATE DATABASE shortlink OWNER shortlink"
