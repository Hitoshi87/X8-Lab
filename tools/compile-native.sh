#!/bin/sh
set -eu
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to an Android NDK (tested with r29)}"
case "$(uname -s)" in
    Darwin) host=darwin-x86_64 ;;
    Linux) host=linux-x86_64 ;;
    *) echo 'Use a macOS or Linux build host.' >&2; exit 1 ;;
esac
bin="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/$host/bin"
src=native/tawcroot
target=build/lib/arm64-v8a
flags=
if [ "${1:-}" = "--boot-lab" ]; then
    target=build/boot-local/lib/arm64-v8a
    flags=-DX8_BOOT_LAB
fi
out="$target/libtawcroot.so"
mkdir -p "$(dirname "$out")"
# Equivalent to Wayondroid tawcroot/build.sh production aarch64 target.
"$bin/aarch64-linux-android29-clang" -O2 -fno-strict-aliasing -fno-stack-protector \
  -fvisibility=hidden -fno-exceptions -fno-asynchronous-unwind-tables -ffreestanding \
  -mno-outline-atomics -Wall -Wextra -Wframe-larger-than=1024 $flags -I"$src/include" \
  "$src"/src/*.c "$src"/src/arch/aarch64_*.S -static -nostdlib -nostartfiles \
  -Wl,--build-id=none,-z,noexecstack,-z,relro,--image-base=0x2000000000,-soname,libtawcroot.so \
  -o "$out"
"$bin/llvm-strip" "$out"
"$bin/llvm-readelf" -h "$out" | grep -E 'Type:.*EXEC'

# Use the phone libc for the broker and guest Bionic for the IPC client.
for component in binderd static_binder_check; do
    dest="$target/lib$component.so"
    "$bin/aarch64-linux-android29-clang" -std=gnu11 -O2 -Wall -Wextra -fPIE -pie \
        $flags -I"$src/include" -Wl,-z,max-page-size=16384 -Wl,--build-id=none \
        "$src/binderd/$component.c" -o "$dest"
    "$bin/llvm-strip" "$dest"
done

# Project-built synthetic process for the bounded diagnostic runner. It is not
# the ROM servicemanager and uses no ROM code.
dest="$target/libsm_runner_probe.so"
"$bin/aarch64-linux-android29-clang" -std=gnu11 -O2 -Wall -Wextra -fPIE -pie \
    -Wl,-z,max-page-size=16384 -Wl,--build-id=none \
    native/sm_probe/sm_probe.c -o "$dest"
"$bin/llvm-strip" "$dest"
