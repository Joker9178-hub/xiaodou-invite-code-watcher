#!/usr/bin/env bash
# 构建「小豆邀请码」安卓 APK（无 Gradle，直接使用 Android SDK build-tools）
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}"
ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
BT="$ANDROID_HOME/build-tools/35.0.0"
AJ="$ANDROID_HOME/platforms/android-35/android.jar"
KS="${KS_PATH:-$ROOT/keystore/xiaodou-release.jks}"
KS_PASS="${KS_PASS:-change-me-local-only}"
OUT="$ROOT/xiaodou_invite_watch_v1.0.0.apk"

cd "$ROOT"
rm -rf build
mkdir -p build/gen build/classes build/dex

"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/app-unsigned.apk -I "$AJ" \
  --manifest AndroidManifest.xml --java build/gen \
  --min-sdk-version 24 --target-sdk-version 34 \
  --version-code 1 --version-name 1.0.0 \
  build/res.zip --auto-add-overlay

"$JAVA_HOME/bin/javac" -encoding UTF-8 --release 8 -classpath "$AJ" \
  -d build/classes $(find build/gen src -name '*.java')

"$BT/d8" --lib "$AJ" --min-api 24 --output build/dex $(find build/classes -name '*.class')
( cd build/dex && zip -q -u ../app-unsigned.apk classes.dex )

"$BT/zipalign" -f 4 build/app-unsigned.apk build/app-aligned.apk

if [ ! -f "$KS" ]; then
  mkdir -p "$(dirname "$KS")"
  "$JAVA_HOME/bin/keytool" -genkeypair -noprompt -keystore "$KS" -alias xiaodou \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KS_PASS" -keypass "$KS_PASS" \
    -dname "CN=Xiaodou Invite Watch, OU=Personal, O=Personal, L=Wenzhou, ST=Zhejiang, C=CN"
fi

"$BT/apksigner" sign --ks "$KS" --ks-key-alias xiaodou \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --out "$OUT" build/app-aligned.apk

"$BT/apksigner" verify --verbose --print-certs "$OUT"
"$BT/zipalign" -c -v 4 "$OUT" >/dev/null
echo "OK: $OUT"
