#!/bin/sh
# Long-lived sandbox: bring Postgres up on tmpfs, then idle. Work arrives via `docker exec`.
set -e
pg-up
exec sleep infinity
