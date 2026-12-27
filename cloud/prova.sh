#!/bin/sh
set -eu
cd "$(dirname "$0")"
. .venv/bin/activate
unset DEMO_DB DEMO_NODES
MOCK_RESULT=discovery python -m uvicorn lens.demo:demo --factory --host 127.0.0.1 --port 8137 --no-access-log &
pid=$!
trap 'kill "$pid" 2>/dev/null || true' EXIT
for n in 1 2 3 4 5 6 7 8 9 10; do
    kill -0 "$pid"
    if curl --noproxy '*' -fs http://127.0.0.1:8137/v1/health >/dev/null; then
        python -m lens.smoke
        exit
    fi
    sleep 1
done
exit 1
