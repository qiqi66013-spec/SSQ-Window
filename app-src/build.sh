#!/bin/sh
set -e
export PATH=/root/sdk/bin:$PATH
AJ=/root/sdk/plt/android-35/android.jar
KS=/root/sdk/debug.ks
OUT=${1:-QingFeng.apk}

rm -rf build gen assets/webui
mkdir -p build/classes gen assets/webui
if [ -f ../flymewin-module/webroot/index.html ]; then
    cp ../flymewin-module/webroot/index.html assets/webui/index.html
fi

echo "[1/5] aapt2"
aapt2 compile --dir res -o build/res.zip
aapt2 link -o build/base.apk -I "$AJ" --manifest AndroidManifest.xml \
  -R build/res.zip --auto-add-overlay --java gen -A assets \
  --min-sdk-version 26 --target-sdk-version 35

echo "[2/5] javac"
if ! javac -nowarn -source 8 -target 8 -bootclasspath "$AJ" \
  -d build/classes $(find src gen -name "*.java") > build/javac.log 2>&1; then
    cat build/javac.log
    exit 1
fi
grep -vi "^warning" build/javac.log | grep -v "^Note:" || true

echo "[3/5] d8"
(cd build/classes && zip -q -r ../classes.jar .)
d8 --lib "$AJ" --min-api 26 --output build build/classes.jar

echo "[4/5] package"
cp build/base.apk build/unsigned.apk
(cd build && zip -q -j unsigned.apk classes.dex)

echo "[5/5] align + sign"
zipalign -f -p 4 build/unsigned.apk build/aligned.apk
apksigner sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
  --out "$OUT" build/aligned.apk
apksigner verify "$OUT"
ls -lh "$OUT"
