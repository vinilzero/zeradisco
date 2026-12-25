#!/usr/bin/env bash
# Compila e assina o ZeraDisco (Kotlin) sem Gradle: aapt2 + kotlinc + d8.
#
# Requisitos: JDK 17, Android SDK (build-tools 34 + platform android-34)
# e o compilador Kotlin (kotlinc no PATH ou em ~/workspace/tools/kotlinc).
# Aponte ANDROID_SDK_ROOT (ou ANDROID_HOME) para o seu SDK; se a pasta
# ~/workspace/android-sdk existir, ela é usada como padrão.
#
# Assinatura: copie keystore.properties.example para keystore.properties
# (ignorado pelo git) e ajuste. Sem esse arquivo, uma keystore de
# desenvolvimento é gerada localmente. NUNCA versione a keystore/senhas.
#
# applicationId: o padrão público é app.zeradisco. Quem já tem o app
# instalado com outro identificador (atualização por cima, sem perder
# dados) define applicationId=<seu identificador> no keystore.properties
# local ou APPLICATION_ID no ambiente; esse valor nunca vai para o git.
set -euo pipefail
cd "$(dirname "$0")"

SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/workspace/android-sdk}}"
if [ -d "$SDK/jdk" ]; then export JAVA_HOME="$SDK/jdk"; fi
export PATH="${JAVA_HOME:-}/bin:$PATH"
BT="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
KOTLINC="${KOTLINC:-$(command -v kotlinc || echo "$HOME/workspace/tools/kotlinc/bin/kotlinc")}"
KOTLIN_HOME="$(dirname "$(dirname "$KOTLINC")")"
KOTLIN_STDLIB="$KOTLIN_HOME/lib/kotlin-stdlib.jar"
VERSION_CODE="${VERSION_CODE:-33}"
VERSION_NAME="${VERSION_NAME:-2.4.1}"
OUT_APK="${OUT_APK:-build/ZeraDisco.apk}"
rm -rf build/gen build/classes build/dex
mkdir -p build/gen build/classes build/dex "$(dirname "$OUT_APK")"

# applicationId da build (padrão público genérico; ver cabeçalho)
APP_ID="${APPLICATION_ID:-}"
if [ -z "$APP_ID" ] && [ -f keystore.properties ]; then
  APP_ID=$(sed -n 's/^applicationId=//p' keystore.properties)
fi
APP_ID="${APP_ID:-app.zeradisco}"
# Manifest da build: package e authorities acompanham o applicationId;
# os nomes das classes continuam app.zeradisco.* (pacote do código-fonte).
sed -e "s|package=\"app.zeradisco\"|package=\"$APP_ID\"|" \
    -e "s|android:authorities=\"app.zeradisco.fileprovider\"|android:authorities=\"$APP_ID.fileprovider\"|" \
  app/src/main/AndroidManifest.xml > build/AndroidManifest.xml
echo "applicationId: $APP_ID"

# 1) recursos
"$BT/aapt2" compile --dir app/src/main/res -o build/res.zip
"$BT/aapt2" link -o build/unsigned.apk \
  -I "$ANDROID_JAR" \
  --manifest build/AndroidManifest.xml \
  --java build/gen \
  --min-sdk-version 26 --target-sdk-version 34 \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  -A app/src/main/assets \
  build/res.zip

# 2) Kotlin -> .class -> classes.dex (com a stdlib do Kotlin)
find app/src/main/kotlin -name '*.kt' > build/sources.txt
"$KOTLINC" -classpath "$ANDROID_JAR" -jvm-target 1.8 \
  -d build/classes @build/sources.txt
"$BT/d8" --lib "$ANDROID_JAR" --min-api 26 --output build/dex \
  $(find build/classes -name '*.class') "$KOTLIN_STDLIB"

# 3) junta o dex no APK e alinha
cp build/dex/classes.dex build/classes.dex
cd build && zip -q unsigned.apk classes.dex && cd ..
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk

# 4) assinatura (credenciais só no keystore.properties local, ignorado)
STORE_FILE="registro.keystore"; STORE_PASS=""; KEY_ALIAS="registro"; KEY_PASS=""
if [ -f keystore.properties ]; then
  STORE_FILE=$(sed -n 's/^storeFile=//p' keystore.properties)
  STORE_PASS=$(sed -n 's/^storePassword=//p' keystore.properties)
  KEY_ALIAS=$(sed -n 's/^keyAlias=//p' keystore.properties)
  KEY_PASS=$(sed -n 's/^keyPassword=//p' keystore.properties)
fi
if [ ! -f "$STORE_FILE" ]; then
  STORE_PASS="${STORE_PASS:-zeradisco-dev}"
  KEY_PASS="${KEY_PASS:-$STORE_PASS}"
  keytool -genkeypair -keystore "$STORE_FILE" \
    -alias "$KEY_ALIAS" -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$STORE_PASS" -keypass "$KEY_PASS" \
    -dname "CN=ZeraDisco, C=BR"
  echo "Keystore de desenvolvimento gerada em $STORE_FILE (não versione)."
fi
if [ -z "$STORE_PASS" ]; then
  echo "Erro: defina storePassword em keystore.properties (veja o .example)." >&2
  exit 1
fi
"$BT/apksigner" sign --ks "$STORE_FILE" \
  --ks-pass "pass:$STORE_PASS" --key-pass "pass:${KEY_PASS:-$STORE_PASS}" \
  --out "$OUT_APK" build/aligned.apk

echo "APK pronto: $OUT_APK"
"$BT/apksigner" verify --verbose "$OUT_APK" | sed -n '1,5p'
"$BT/aapt2" dump badging "$OUT_APK" | sed -n '1,5p'
ls -lh "$OUT_APK"
