#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
rm -rf build/classes
mkdir -p build/classes
find src/main/java -name '*.java' -print > build/main-sources.txt
javac --release 21 -Xlint:all -Werror -encoding UTF-8 -d build/classes @build/main-sources.txt
echo "Сборка завершена: build/classes"
