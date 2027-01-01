#!/bin/sh
# Standalone Android SDK build for macOS or Linux, no global Gradle cache.
set -eu
cd "$(dirname "$0")"
test ! -f ./local.env || . ./local.env
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK}"
if [ -n "${JAVA_HOME:-}" ]; then PATH="$JAVA_HOME/bin:$PATH"; export PATH; fi
BT="$ANDROID_HOME/build-tools/36.0.0"
API="$ANDROID_HOME/platforms/android-36/android.jar"
SRC=app/src/main
XZ=build/deps/xz-1.10.jar
OUT_APK="${OUT_APK:-build/X8-Lab-debug.apk}"
mkdir -p build/deps
if ! test -f "$XZ"; then
    curl -fLsS --retry 2 https://repo.maven.apache.org/maven2/org/tukaani/xz/1.10/xz-1.10.jar -o "$XZ.tmp"
    mv "$XZ.tmp" "$XZ"
fi
printf '%s  %s\n' 95c63c1a55b22dd6453890a419cc1a640f790bbf7d8ae82db1e30aefefb08888 "$XZ" | shasum -a 256 -c -
test -s "$SRC/assets/pkb110.map"
if [ ! -e build/lib/arm64-v8a/libtawcroot.so ] || [ ! -e build/lib/arm64-v8a/libbinderd.so ] ||
    [ ! -e build/lib/arm64-v8a/libstatic_binder_check.so ] || [ ! -e build/lib/arm64-v8a/libsm_runner_probe.so ] ||
    [ -n "$(find native tools/compile-native.sh -newer build/lib/arm64-v8a/libtawcroot.so -print -quit)" ]; then
    sh tools/compile-native.sh
fi
work=$(mktemp -d "${TMPDIR:-/tmp}/x8lab.XXXXXX")
trap 'python3 -c "import shutil,sys;shutil.rmtree(sys.argv[1])" "$work"' EXIT
mkdir -p "$work/classes" "$work/dex" "$work/assets"
cp "$SRC/assets/pkb110.map" "$SRC/assets/NOTICE.txt" "$work/assets/"
cp LICENSE "$work/assets/COPYING"
"$BT/aapt2" compile --dir "$SRC/res" -o "$work/res.zip"
"$BT/aapt2" link -o "$work/base.apk" --manifest "$SRC/AndroidManifest.xml" \
    -A "$work/assets" -I "$API" --min-sdk-version 29 --target-sdk-version 36 "$work/res.zip"
javac -encoding UTF-8 --release 11 -classpath "$API:$XZ" -d "$work/classes" "$SRC"/java/org/x8lab/*.java
jar cf "$work/code.jar" -C "$work/classes" .
# Only base bytecode is used. Ignore the optional Java 9+ multi-release classes.
unzip -qo "$XZ" 'org/*' -d "$work/xz"
jar cf "$work/xz.jar" -C "$work/xz" org
"$BT/d8" --min-api 29 --lib "$API" --output "$work/dex" "$work/code.jar" "$work/xz.jar"
(cd "$work/dex" && zip -q -0 "$work/base.apk" classes.dex)
(cd build && zip -q "$work/base.apk" lib/arm64-v8a/libtawcroot.so lib/arm64-v8a/libbinderd.so lib/arm64-v8a/libstatic_binder_check.so lib/arm64-v8a/libsm_runner_probe.so)
"$BT/zipalign" -f 4 "$work/base.apk" "$work/aligned.apk"
if ! test -e build/debug.jks; then
    keytool -genkeypair -alias lab -keystore build/debug.jks -storepass android -keypass android \
        -keyalg RSA -keysize 3072 -validity 3650 -dname 'CN=X8 Lab local test'
fi
"$BT/apksigner" sign --ks build/debug.jks --ks-pass pass:android --ks-key-alias lab \
    --v4-signing-enabled false --out "$OUT_APK" "$work/aligned.apk"
"$BT/apksigner" verify --verbose "$OUT_APK"
echo "Built $OUT_APK"
