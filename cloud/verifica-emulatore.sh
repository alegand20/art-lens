#!/bin/sh
# Requires the local Firebase emulator jar (v1.23.0) and a Java 25 runtime.
set -eu
cd "$(dirname "$0")"
JAVA_BIN=${JAVA_BIN:-local/jre25/Contents/Home/bin/java}
JAR=${FIRESTORE_JAR:-local/firestore.jar}
"$JAVA_BIN" -jar "$JAR" --host 127.0.0.1 --port 18373 --project_id demo-art-lens >local/firestore.log 2>&1 &
pid=$!
trap 'kill "$pid" 2>/dev/null || true' EXIT
for n in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15; do
    kill -0 "$pid"
    if grep -q 'Dev App Server is now running' local/firestore.log; then
        FIRESTORE_EMULATOR_HOST=127.0.0.1:18373 .venv/bin/python -m pytest -q
        exit
    fi
    sleep 1
done
exit 1
