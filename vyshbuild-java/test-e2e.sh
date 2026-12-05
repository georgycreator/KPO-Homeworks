#!/usr/bin/env bash
set -euo pipefail
SCRIPT_DIR="$(CDPATH= cd "$(dirname "$0")" && pwd)"
cd "$SCRIPT_DIR"

if [[ ! -f build/tests.jar ]]; then
  ./build.sh
fi

if ! curl --fail --silent --show-error --max-time 5 \
  http://localhost:8080/health/deps >/dev/null; then
  echo "Gateway is not reachable at http://localhost:8080. Start Docker Compose first." >&2
  exit 1
fi

java --add-modules jdk.httpserver,jdk.compiler \
  -cp 'build/common.jar:build/file-analysis.jar:build/gateway.jar:build/tests.jar' \
  ru.vyshbuild.tests.SmokeTest
