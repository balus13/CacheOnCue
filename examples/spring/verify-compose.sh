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
cleanup() {
    result=$?
    trap - EXIT
    if [[ $result != 0 ]]; then
        docker compose ps --all || true
        docker compose logs --no-color --tail 100 app 2>&1 |
            sed -e "s/$PG_PASSWORD/[hidden]/g" -e "s/$REDIS_PASSWORD/[hidden]/g" -e "s/$ADMIN_TOKEN/[hidden]/g" >&2 || true
    fi
    docker compose down -v --remove-orphans || exit 1
    exit "$result"
}
trap cleanup EXIT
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
