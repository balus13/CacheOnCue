#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
export COMPOSE_PROJECT_NAME="cacheoncue-test-$(openssl rand -hex 6)"
export PG_PASSWORD="$(openssl rand -hex 24)"
export REDIS_PASSWORD="$(openssl rand -hex 24)"
export ADMIN_TOKEN="$(openssl rand -hex 32)"
export ADMIN_ENABLED=true
export DEMO_PORT=18080
docker compose config --quiet
trap 'docker compose down -v --remove-orphans' EXIT
docker compose up -d --build
python3 check.py live
docker compose stop redis
python3 check.py degraded
docker compose start redis
python3 check.py ready
docker compose stop db
python3 check.py down
docker compose start db
python3 check.py ready
