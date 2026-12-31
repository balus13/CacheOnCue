#!/usr/bin/env bash
# Disposable, single-node cluster on a hosted Linux runner.
set -euo pipefail
cd "$(dirname "$0")/.."
[[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_ENVIRONMENT:-} == github-hosted ]] || exit 2
for tool in docker kubectl helm minikube; do command -v "$tool"; done
umask 077
work=$(mktemp -d)
export KUBECONFIG="$work/config" MINIKUBE_HOME="$work/home"
mkdir -p "$MINIKUBE_HOME"
touch "$KUBECONFIG"
profile="coc-$(openssl rand -hex 6)"
image="localhost/cacheoncue-demo:$profile"
cleanup() {
    result=$?
    trap - EXIT
    if [[ $result != 0 ]]; then
        kubectl --context "$profile" -n trial get pods -o wide || true
        kubectl --context "$profile" -n trial get events --sort-by=.lastTimestamp | tail -25 || true
    fi
    minikube delete -p "$profile" || result=1
    docker image rm "$image" || result=1
    rm -rf "$work"
    exit "$result"
}
docker build -t "$image" examples/spring
trap cleanup EXIT
# Avoid a preloaded image archive that the runner cannot always remove.
minikube start --preload=false -p "$profile" --driver=docker --container-runtime=containerd --cni=calico --cpus=2 --memory=4000mb
docker save "$image" -o "$work/image.tar"
minikube image load -p "$profile" "$work/image.tar"
k() { kubectl --context "$profile" -n trial "$@"; }
h() { helm --kube-context "$profile" -n trial "$@"; }
k create namespace trial
pg=$(openssl rand -hex 20)
redis=$(openssl rand -hex 20)
echo "::add-mask::$pg"
echo "::add-mask::$redis"
k create secret generic cacheoncue-backends --from-literal=PG_USER=cacheoncue --from-literal=PG_PASSWORD="$pg" --from-literal=REDIS_PASSWORD="$redis"
k run postgres --image=postgres:16-alpine --port=5432 --env=POSTGRES_DB=postgres --env=POSTGRES_USER=cacheoncue --env=POSTGRES_PASSWORD="$pg"
k expose pod postgres --port=5432
k run redis --image=redis:7-alpine --port=6379 --env=REDISCLI_AUTH="$redis" --command -- sh -ec 'exec redis-server --requirepass "$REDISCLI_AUTH"'
k expose pod redis --port=6379
for client in allowed blocked; do
    k run "$client" --image=curlimages/curl:8.12.1 --command -- sleep 1800
done
k label pod allowed cacheoncue-client=pilot
k wait --for=condition=Ready pods --all --timeout=180s
for _ in {1..30}; do
    if k exec postgres -- pg_isready -h 127.0.0.1 -U cacheoncue -d postgres && k exec redis -- redis-cli ping | grep -x PONG >/dev/null; then break; fi
    sleep 2
done
k exec postgres -- pg_isready -h 127.0.0.1 -U cacheoncue -d postgres
k exec redis -- redis-cli ping | grep -x PONG >/dev/null
options=(--set-string "image=$image" --set-string imagePullPolicy=Never --wait --timeout 4m)
h install pilot deploy/cacheoncue "${options[@]}"
read_inventory() {
    k exec "$1" -- curl --retry 5 --retry-all-errors --retry-delay 2 --max-time 5 -fsS http://pilot:8080/demo/inventory | grep synthetic-stock >/dev/null
}
read_inventory allowed
ip=$(k get service pilot -o jsonpath='{.spec.clusterIP}')
for _ in 1 2; do
    if k exec blocked -- curl --connect-timeout 3 --max-time 5 -sS "http://$ip:8080/demo/inventory"; then
        echo 'Unexpected access from blocked client' >&2
        exit 1
    else
        code=$?
        [[ $code == 28 || $code == 7 ]] || exit "$code"
    fi
done
k label pod blocked cacheoncue-client=pilot
read_inventory blocked
old=$(k get pod -l app.kubernetes.io/instance=pilot -o jsonpath='{.items[0].metadata.uid}')
k rollout restart deployment/pilot
k rollout status deployment/pilot --timeout=180s
new=$(k get pod -l app.kubernetes.io/instance=pilot -o jsonpath='{.items[0].metadata.uid}')
[[ -n $old && -n $new && $old != "$new" ]]
read_inventory allowed
h upgrade pilot deploy/cacheoncue "${options[@]}" --set metrics=true
k exec allowed -- curl -fsS --retry 5 --retry-all-errors --max-time 10 http://pilot:8080/internal/metrics >"$work/metrics"
grep -q cacheoncue_storage "$work/metrics"
h rollback pilot 1 --wait --timeout 4m
read_inventory allowed
test "$(k exec allowed -- curl -sS --max-time 10 -o /dev/null -w '%{http_code}' http://pilot:8080/internal/metrics)" = 404
echo 'PASS cluster inventory, ingress policy, restart, metrics and rollback'
