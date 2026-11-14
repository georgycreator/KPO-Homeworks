#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
./build.sh
rm -rf build/test-classes
mkdir -p build/test-classes
find src/test/java -name '*.java' -print > build/test-sources.txt
javac --release 21 -Xlint:all -Werror -encoding UTF-8 -cp build/classes -d build/test-classes @build/test-sources.txt
java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -ea -cp build/classes:build/test-classes ru.hse.pos.tests.TestRunner
