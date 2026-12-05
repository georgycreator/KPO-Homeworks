#!/usr/bin/env bash
set -euo pipefail
SCRIPT_DIR="$(CDPATH= cd "$(dirname "$0")" && pwd)"
cd "$SCRIPT_DIR"

./build.sh
java --add-modules jdk.httpserver,jdk.compiler \
  -cp 'build/common.jar:build/file-analysis.jar:build/gateway.jar:build/tests.jar' \
  ru.vyshbuild.tests.ProjectTests
