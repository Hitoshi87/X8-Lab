#!/bin/sh
# Build the isolated synthetic-only diagnostic APK for package org.x8lab.smrunner.
# Uses only the existing SDK, JDK and prebuilt project synthetic executable.
set -eu
cd "$(dirname "$0")"
test ! -f ./local.env || . ./local.env
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK}"
if [ -n "${JAVA_HOME:-}" ]; then PATH="$JAVA_HOME/bin:$PATH"; export PATH; fi
BT="$ANDROID_HOME/build-tools/36.0.0"
API="$ANDROID_HOME/platforms/android-36/android.jar"
SRC=synthetic-app/src/main
PROBE=build/lib/arm64-v8a/libsm_runner_probe.so
OUT_APK="${OUT_APK:-build/X8-Synthetic-Runner-debug.apk}"
for input in "$API" "$BT/aapt2" "$BT/d8" "$BT/zipalign" "$BT/apksigner" \
    "$PROBE" app/src/main/java/org/x8lab/SmRunner.java build/debug.jks; do
    test -s "$input" || { echo "Missing build input: $input" >&2; exit 1; }
done
work=$(mktemp -d "${TMPDIR:-/tmp}/x8synthetic.XXXXXX")
trap 'python3 -c "import shutil,sys;shutil.rmtree(sys.argv[1])" "$work"' EXIT
mkdir -p "$work/classes" "$work/dex"
"$BT/aapt2" compile --dir "$SRC/res" -o "$work/res.zip"
"$BT/aapt2" link -o "$work/base.apk" --manifest "$SRC/AndroidManifest.xml" \
    -I "$API" --min-sdk-version 29 --target-sdk-version 36 "$work/res.zip"
# Deliberately no Firmware, Probe, MainActivity, tawcroot, binderd, assets or ROM data.
javac -encoding UTF-8 --release 11 -classpath "$API" -d "$work/classes" \
    "$SRC/java/org/x8lab/smrunner/SyntheticActivity.java" \
    app/src/main/java/org/x8lab/SmRunner.java
jar cf "$work/code.jar" -C "$work/classes" .
"$BT/d8" --min-api 29 --lib "$API" --output "$work/dex" "$work/code.jar"
(cd "$work/dex" && zip -q -0 "$work/base.apk" classes.dex)
mkdir -p "$work/apk/lib/arm64-v8a"
cp "$PROBE" "$work/apk/lib/arm64-v8a/libsm_runner_probe.so"
(cd "$work/apk" && zip -q "$work/base.apk" lib/arm64-v8a/libsm_runner_probe.so)
"$BT/zipalign" -f 4 "$work/base.apk" "$work/aligned.apk"
"$BT/apksigner" sign --ks build/debug.jks --ks-pass pass:android --ks-key-alias lab \
    --v4-signing-enabled false --out "$OUT_APK" "$work/aligned.apk"
"$BT/apksigner" verify --verbose "$OUT_APK"
echo "Built $OUT_APK"
