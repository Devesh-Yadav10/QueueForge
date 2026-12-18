#!/bin/sh
set -eu
# Only the web port is public. Each container gets a fresh, disposable database.
export PATH="/usr/lib/postgresql/15/bin:$PATH"
export DB_USER=queueforge
export DB_PASSWORD="$(openssl rand -hex 32)"
export DB_URL=jdbc:postgresql://127.0.0.1:5432/queueforge
export PGDATA=/tmp/qf-data
export SERVER_PORT="${PORT:-8080}"
export BIND_ADDRESS=0.0.0.0
export SPRING_PROFILES_ACTIVE=showcase
if [ ! -s "$PGDATA/PG_VERSION" ]; then
  printf '%s\n' "$DB_PASSWORD" | initdb -U queueforge --auth-local=trust --auth-host=scram-sha-256 --pwfile=/dev/stdin
fi
pg_ctl -o "-h 127.0.0.1 -k /tmp -c shared_buffers=12MB -c max_connections=20" -w start
psql -h /tmp -U queueforge -d postgres -c "ALTER USER queueforge PASSWORD '$DB_PASSWORD'" >/dev/null
psql -h /tmp -U queueforge -d postgres -tAc "SELECT 1 FROM pg_database WHERE datname='queueforge'" | grep -q 1 || createdb -h /tmp -U queueforge queueforge
redis-server --bind 127.0.0.1 --save "" --appendonly no --maxmemory 12mb --maxmemory-policy allkeys-lru --daemonize yes --dir /tmp
exec java -Xms48m -Xmx168m -XX:ActiveProcessorCount=2 -XX:+UseSerialGC -jar /app/app.jar
