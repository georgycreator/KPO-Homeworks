#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

JAVA_MAJOR=$(java -version 2>&1 | head -n 1 | sed -E 's/.*version "([0-9]+).*/\1/')
if [[ -z "$JAVA_MAJOR" || "$JAVA_MAJOR" -lt 21 ]]; then
  echo "Нужен JDK 21 или новее. Текущая версия: ${JAVA_MAJOR:-unknown}" >&2
  exit 1
fi

rm -rf build
mkdir -p build/{common,file-store,file-analysis,gateway,tests}
compile_module() {
  local src="$1" out="$2" cp="${3:-}"
  # macOS ships Bash 3.2, which does not provide mapfile/readarray.
  # Populate the array with a read loop so the script works on stock macOS Bash.
  local sources=()
  local source
  while IFS= read -r source; do
    sources+=("$source")
  done < <(find "$src" -type f -name '*.java' | sort)
  if [[ ${#sources[@]} -eq 0 ]]; then echo "Нет исходников в $src" >&2; exit 1; fi
  local args=(--release 21 --add-modules jdk.httpserver,jdk.compiler -encoding UTF-8 -d "$out")
  if [[ -n "$cp" ]]; then args+=(-classpath "$cp"); fi
  javac "${args[@]}" "${sources[@]}"
}

compile_module common/src/main/java build/common
jar --create --file build/common.jar -C build/common .
compile_module file-store/src/main/java build/file-store build/common.jar
jar --create --file build/file-store.jar -C build/file-store .
compile_module file-analysis/src/main/java build/file-analysis build/common.jar
jar --create --file build/file-analysis.jar -C build/file-analysis .
compile_module gateway/src/main/java build/gateway build/common.jar
jar --create --file build/gateway.jar -C build/gateway .
compile_module tests/src/main/java build/tests "build/common.jar:build/file-analysis.jar:build/gateway.jar"
jar --create --file build/tests.jar -C build/tests .

echo "Build complete:" && ls -lh build/*.jar
