#!/bin/sh
# Default build contains no firmware. --standalone requires pinned local files.
set -eu
cd "$(dirname "$0")"
test ! -f ./local.env || . ./local.env
if [ -n "${JAVA_HOME:-}" ]; then PATH="$JAVA_HOME/bin:$PATH"; export PATH; fi
BT="$ANDROID_HOME/build-tools/36.0.0"
API="$ANDROID_HOME/platforms/android-36/android.jar"
OUT=build/boot-local
mkdir -p "$OUT"
if ! test -s build/boot-local/lib/arm64-v8a/libtawcroot.so || ! test -s build/boot-local/lib/arm64-v8a/libbinderd.so ||
    [ -n "$(find native/tawcroot tools/compile-native.sh -newer build/boot-local/lib/arm64-v8a/libtawcroot.so -print -quit)" ]; then
    sh tools/compile-native.sh --boot-lab
fi
work=$(mktemp -d "${TMPDIR:-/tmp}/x8boot.XXXXXX")
trap 'python3 -c "import shutil,sys;shutil.rmtree(sys.argv[1])" "$work"' EXIT
manifest=boot-lab/AndroidManifest.xml
output="$OUT/X8-Boot-Lab.apk"
case "${1:-}" in
    --standalone)
        output="${X8_OUTPUT:-$OUT/X8-Lab-0.2.1-arm64.apk}"
        manifest="$work/AndroidManifest.xml"
        sed -e 's/android:debuggable="true"/android:debuggable="false"/' \
            -e 's/android:versionCode="2"/android:versionCode="3"/' \
            -e 's/0.2.0-dev/0.2.1/' -e '/<activity android:name=".TestActivity"/d' boot-lab/AndroidManifest.xml > "$manifest"
        ;;
    "") ;;
    *) echo 'Usage: sh build-boot-lab.sh [--standalone]' >&2; exit 2 ;;
esac
mkdir -p "$work/classes" "$work/dex" "$work/assets"
cp boot-lab/NOTICE.txt "$work/assets/"
cp LICENSE "$work/assets/COPYING"
cp boot-lab/zygote.rc boot-lab/init.rc boot-lab/graphics.rc boot-lab/composer.xml boot-lab/devices.xml "$work/assets/"
case "$(uname -s)" in
    Darwin) host=darwin-x86_64 ;;
    Linux) host=linux-x86_64 ;;
esac
bin="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/$host/bin"
wl="$OUT/lib/arm64-v8a/libvine_wl.so"
"$bin/aarch64-linux-android29-clang" -O2 -fPIE -pie -Wl,-z,max-page-size=16384 \
    boot-lab/check_driver.c -ldl -o "$OUT/lib/arm64-v8a/libdriver_check.so"
"$bin/aarch64-linux-android29-clang" -O2 -fPIC -shared -Wl,-soname,libx8_mapper.so,-z,max-page-size=16384 \
    boot-lab/mapper.c -ldl -o "$OUT/lib/arm64-v8a/libx8_mapper.so"
"$bin/aarch64-linux-android29-clang" -O2 -fPIC -shared -Wl,-soname,libx8_server.so,-z,max-page-size=16384 \
    boot-lab/server_jni.c -ldl -llog -o "$OUT/lib/arm64-v8a/libx8_server.so"
"$bin/aarch64-linux-android29-clang" -O2 -fPIC -shared -Wl,-soname,libservice-connectivity.so,-z,max-page-size=16384 \
    boot-lab/offline_stats.c -llog -o "$OUT/lib/arm64-v8a/libx8_offline.so"
"$bin/aarch64-linux-android29-clang" -O2 -fPIC -shared -Wl,-soname,libandroid_net_connectivity_com_android_net_module_util_jni.so,-z,max-page-size=16384 \
    boot-lab/offline_maps.c -o "$OUT/lib/arm64-v8a/libx8_maps.so"
"$bin/aarch64-linux-android29-clang" -O2 -fPIC -shared -Wl,-soname,libtinyalsav2.so,-z,max-page-size=16384 \
    boot-lab/x8_tinyalsa.c -o "$OUT/lib/arm64-v8a/libx8_tinyalsa.so"
if [ ! -s "$wl" ] || [ -n "$(find boot-lab/wayland build-boot-lab.sh -newer "$wl" -print -quit)" ]; then
    "$bin/aarch64-linux-android29-clang++" -std=c++17 -O2 -DNDEBUG -D_FILE_OFFSET_BITS=64 \
        -fstack-protector-strong -fPIE -pie -static-libstdc++ -Wl,-z,max-page-size=16384 \
        boot-lab/wayland/*.cpp -o "$wl"
    "$bin/llvm-strip" "$wl"
fi
if ! test -e build/debug.jks; then
    keytool -genkeypair -alias lab -keystore build/debug.jks -storepass android -keypass android \
        -keyalg RSA -keysize 3072 -validity 3650 -dname 'CN=X8 Lab local test'
fi
# The guest camera UI runs as an ordinary APK inside ColorOS.
mkdir -p "$work/cam" "$work/camdex"
javac -encoding UTF-8 --release 11 -classpath "$API" -d "$work/cam" boot-lab/camera/*.java
jar cf "$work/cam.jar" -C "$work/cam" .
"$BT/d8" --min-api 35 --lib "$API" --output "$work/camdex" "$work/cam.jar"
"$BT/aapt2" link -o "$work/camera.apk" --manifest boot-lab/camera/AndroidManifest.xml -I "$API" --min-sdk-version 35 --target-sdk-version 35
(cd "$work/camdex" && zip -q -0 "$work/camera.apk" classes.dex)
"$BT/zipalign" -f 4 "$work/camera.apk" "$work/camera-aligned.apk"
"$BT/apksigner" sign --ks build/debug.jks --ks-pass pass:android --ks-key-alias lab --v4-signing-enabled false \
    --out "$work/assets/x8-camera.apk" "$work/camera-aligned.apk"
mkdir -p "$work/guest-classes"
javac -encoding UTF-8 --release 11 -classpath "$API" -d "$work/guest-classes" boot-lab/guest/*.java
jar cf "$work/guest.jar" -C "$work/guest-classes" .
"$BT/d8" --min-api 29 --lib "$API" --output "$work/assets/volumes.jar" "$work/guest.jar"
"$BT/aapt2" link -o "$work/base.apk" --manifest "$manifest" \
    -A "$work/assets" -I "$API" --min-sdk-version 29 --target-sdk-version 36
javac -encoding UTF-8 --release 11 -classpath "$API" -d "$work/classes" boot-lab/*.java
jar cf "$work/code.jar" -C "$work/classes" .
"$BT/d8" --min-api 29 --lib "$API" --output "$work/dex" "$work/code.jar"
(cd "$work/dex" && zip -q -0 "$work/base.apk" classes.dex)
(cd build/boot-local/lib/arm64-v8a
 set --
 for so in tawcroot binderd vine_wl driver_check x8_mapper x8_server x8_offline x8_maps x8_tinyalsa; do
     test -s "lib$so.so"
     set -- "$@" "lib/arm64-v8a/lib$so.so"
 done
 cd ../..
 zip -q "$work/base.apk" "$@")
if [ "${1:-}" = --standalone ]; then
    python3 tools/embed_boot.py "$work/base.apk" "${X8_BUNDLES:-$OUT}"
fi
"$BT/zipalign" -f 4 "$work/base.apk" "$work/aligned.apk"
"$BT/apksigner" sign --ks build/debug.jks --ks-pass pass:android --ks-key-alias lab \
    --v4-signing-enabled false --out "$work/signed.apk" "$work/aligned.apk"
"$BT/apksigner" verify "$work/signed.apk"
mv "$work/signed.apk" "$output"
shasum -a 256 "$output"
