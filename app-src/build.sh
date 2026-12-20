#!/bin/sh
set -e
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
cd "$ROOT"

ANDROID_JAR="${ANDROID_JAR:-/root/sdk/plt/android-35/android.jar}"
KEYSTORE="${KEYSTORE:-/root/sdk/debug.ks}"
KEY_ALIAS="${KEY_ALIAS:-androiddebugkey}"
KEYSTORE_PASS="${KEYSTORE_PASS:-android}"
KEY_PASS="${KEY_PASS:-android}"
AAPT2="${AAPT2:-aapt2}"
D8="${D8:-d8}"
ZIPALIGN="${ZIPALIGN:-zipalign}"
APKSIGNER="${APKSIGNER:-apksigner}"
OUT="${1:-QingFeng.apk}"
case "$OUT" in /*) ;; *) OUT="$ROOT/$OUT" ;; esac

rm -rf build gen assets/webui
mkdir -p build/classes gen assets/webui
cp "$ROOT/../webroot/index.html" assets/webui/index.html

echo "[1/5] aapt2"
"$AAPT2" compile --dir res -o build/res.zip
"$AAPT2" link -o build/base.apk -I "$ANDROID_JAR" --manifest AndroidManifest.xml \
  -R build/res.zip --auto-add-overlay --java gen -A assets \
  --min-sdk-version 26 --target-sdk-version 35

echo "[2/5] javac"
if ! javac -nowarn -source 8 -target 8 -bootclasspath "$ANDROID_JAR" \
  -d build/classes $(find src gen -name "*.java") > build/javac.log 2>&1; then
    cat build/javac.log
    exit 1
fi
grep -vi "^warning" build/javac.log | grep -v "^Note:" || true

echo "[3/5] d8"
(cd build/classes && zip -q -r ../classes.jar .)
"$D8" --lib "$ANDROID_JAR" --min-api 26 --output build build/classes.jar

echo "[4/5] package"
cp build/base.apk build/unsigned.apk
(cd build && zip -q -j unsigned.apk classes.dex)

echo "[5/5] align + sign"
"$ZIPALIGN" -f -p 4 build/unsigned.apk build/aligned.apk
"$APKSIGNER" sign --ks "$KEYSTORE" --ks-key-alias "$KEY_ALIAS" \
  --ks-pass "pass:$KEYSTORE_PASS" --key-pass "pass:$KEY_PASS" \
  --out "$OUT" build/aligned.apk
"$APKSIGNER" verify "$OUT"
ls -lh "$OUT"
