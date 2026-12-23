set -euo pipefail
export RETENTION=yes
{
    timeout 90s "$(cat consumer.path)"
    timeout 90s "$(cat java.path)"
    timeout 90s python3 study/load.py
    timeout 90s build/load
    timeout 90s node --expose-gc study/load.mjs
    timeout 90s dotnet dotnet/Checks/bin/Release/net10.0/Checks.dll
} | python3 study/retention.py
