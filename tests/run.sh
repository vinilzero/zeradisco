#!/usr/bin/env bash
# Testes do ZeraDisco sem rede e sem /tmp: fixtures e stubs no repositório.
set -euo pipefail
cd "$(dirname "$0")/.."
KOTLINC="${KOTLINC:-$(command -v kotlinc || echo "$HOME/workspace/tools/kotlinc/bin/kotlinc")}"
OUT="build/test-classes"
if [ ! -f tests/lib/json.jar ]; then
  mkdir -p tests/lib
  curl -fsSL -o tests/lib/json.jar \
    https://repo1.maven.org/maven2/org/json/json/20240303/json-20240303.jar
fi
rm -rf "$OUT"; mkdir -p "$OUT"
javac -d "$OUT" $(find tests/stubs -name '*.java')
"$KOTLINC" -classpath "tests/lib/json.jar:$OUT" -jvm-target 1.8 -include-runtime -d build/tests.jar \
  app/src/main/kotlin/br/com/primecell/registrodealbuns/Models.kt \
  app/src/main/kotlin/br/com/primecell/registrodealbuns/Net.kt \
  app/src/main/kotlin/br/com/primecell/registrodealbuns/Store.kt \
  app/src/main/kotlin/br/com/primecell/registrodealbuns/Sync.kt \
  app/src/main/kotlin/br/com/primecell/registrodealbuns/Import.kt \
  tests/TestMain.kt
java -cp "$OUT:build/tests.jar:tests/lib/json.jar" TestMainKt tests/fixtures
