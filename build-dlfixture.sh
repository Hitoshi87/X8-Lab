#!/bin/sh
# Build the isolated dynamic-linking fixture APK for org.x8lab.dlfixture.
# Uses only the existing SDK, JDK, NDK and signing key; never touches ROM data.
set -eu
cd "$(dirname "$0")"
test ! -f ./local.env || . ./local.env
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK}"
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to an Android NDK}"
if [ -n "${JAVA_HOME:-}" ]; then PATH="$JAVA_HOME/bin:$PATH"; export PATH; fi
case "$(uname -s)" in
    Darwin) host=darwin-x86_64 ;;
    Linux) host=linux-x86_64 ;;
    *) echo 'Use a macOS or Linux build host.' >&2; exit 1 ;;
esac
NDKBIN="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/$host/bin"
CC="$NDKBIN/aarch64-linux-android29-clang"
BT="$ANDROID_HOME/build-tools/36.0.0"
API="$ANDROID_HOME/platforms/android-36/android.jar"
SRC=dlfixture-app/src/main
NATIVE=build/dlfixture-native/arm64-v8a
OUT_APK="${OUT_APK:-build/X8-DL-Fixture-debug.apk}"
for input in "$CC" "$API" "$BT/aapt2" "$BT/d8" "$BT/zipalign" "$BT/apksigner" \
    app/src/main/java/org/x8lab/SmRunner.java build/debug.jks; do
    test -e "$input" || { echo "Missing build input: $input" >&2; exit 1; }
done
mkdir -p "$NATIVE"
COMMON="-std=c11 -O2 -Wall -Wextra -Werror -Wl,-z,max-page-size=16384"
"$CC" $COMMON -fPIC -shared -Wl,-soname,libdlfixture_dep.so \
    dlfixture/native/dlfixture_dep.c -o "$NATIVE/libdlfixture_dep.so"
"$CC" $COMMON -fPIE -pie dlfixture/native/dlfixture_direct.c -L"$NATIVE" -ldlfixture_dep \
    -Wl,-rpath,'$ORIGIN' -Wl,--enable-new-dtags -o "$NATIVE/libdlfixture_direct.so"
"$CC" $COMMON -fPIE -pie dlfixture/native/dlfixture_dlopen.c -ldl -o "$NATIVE/libdlfixture_dlopen.so"
work=$(mktemp -d "${TMPDIR:-/tmp}/x8dlfixture.XXXXXX")
trap 'python3 -c "import shutil,sys;shutil.rmtree(sys.argv[1])" "$work"' EXIT
mkdir -p "$work/classes" "$work/dex" "$work/apk/lib/arm64-v8a"
"$BT/aapt2" compile --dir "$SRC/res" -o "$work/res.zip"
"$BT/aapt2" link -o "$work/base.apk" --manifest "$SRC/AndroidManifest.xml" \
    -I "$API" --min-sdk-version 29 --target-sdk-version 36 "$work/res.zip"
# Deliberately no Firmware, Probe, MainActivity, tawcroot, binderd, assets or ROM data.
javac -encoding UTF-8 --release 11 -classpath "$API" -d "$work/classes" \
    "$SRC/java/org/x8lab/dlfixture/DlFixtureActivity.java" \
    app/src/main/java/org/x8lab/SmRunner.java
jar cf "$work/code.jar" -C "$work/classes" .
"$BT/d8" --min-api 29 --lib "$API" --output "$work/dex" "$work/code.jar"
(cd "$work/dex" && zip -q -0 "$work/base.apk" classes.dex)
cp "$NATIVE/libdlfixture_dep.so" "$NATIVE/libdlfixture_direct.so" "$NATIVE/libdlfixture_dlopen.so" \
    "$work/apk/lib/arm64-v8a/"
(cd "$work/apk" && zip -q "$work/base.apk" \
    lib/arm64-v8a/libdlfixture_dep.so \
    lib/arm64-v8a/libdlfixture_direct.so \
    lib/arm64-v8a/libdlfixture_dlopen.so)
"$BT/zipalign" -f 4 "$work/base.apk" "$work/aligned.apk"
"$BT/apksigner" sign --ks build/debug.jks --ks-pass pass:android --ks-key-alias lab \
    --v4-signing-enabled false --out "$OUT_APK" "$work/aligned.apk"
"$BT/apksigner" verify --verbose "$OUT_APK"
echo "Built $OUT_APK"
