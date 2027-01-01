#!/bin/sh
# Offline host functional check of the synthetic fixture sources. macOS uses
# dyld, so this proves fixture logic only, not Android linker behavior.
set -eu
cd "$(dirname "$0")/.."
CC="${HOST_CC:-/usr/bin/clang}"
OUT=build/dlfixture-host
mkdir -p "$OUT"
CFLAGS="-std=c11 -O2 -Wall -Wextra -Werror"
"$CC" $CFLAGS -fPIC -dynamiclib -Wl,-install_name,@rpath/libdlfixture_dep.dylib \
    dlfixture/native/dlfixture_dep.c -o "$OUT/libdlfixture_dep.dylib"
"$CC" $CFLAGS dlfixture/native/dlfixture_direct.c -L"$OUT" -ldlfixture_dep \
    -Wl,-rpath,@loader_path -o "$OUT/dlfixture_direct"
"$CC" $CFLAGS dlfixture/native/dlfixture_dlopen.c -ldl -o "$OUT/dlfixture_dlopen"

"$OUT/dlfixture_direct" > "$OUT/direct.log"
cat "$OUT/direct.log"
grep -q '^DLFIXTURE_DIRECT_OK$' "$OUT/direct.log"

DYLD_LIBRARY_PATH="$OUT" "$OUT/dlfixture_dlopen" libdlfixture_dep.dylib > "$OUT/name.log"
cat "$OUT/name.log"
grep -q '^DLFIXTURE_DLOPEN_NAME_OK$' "$OUT/name.log"
grep -q '^DLFIXTURE_DLOPEN_OK mode=name$' "$OUT/name.log"

cp "$OUT/libdlfixture_dep.dylib" "$OUT/libdlfixture_fallback.dylib"
"$OUT/dlfixture_dlopen" libdlfixture_fallback.dylib > "$OUT/fallback.log"
cat "$OUT/fallback.log"
grep -q '^DLFIXTURE_DLOPEN_NAME_FAIL' "$OUT/fallback.log"
grep -q '^DLFIXTURE_DLOPEN_ABS_OK$' "$OUT/fallback.log"
grep -q '^DLFIXTURE_DLOPEN_OK mode=absolute$' "$OUT/fallback.log"
echo 'PASS host dyld fixture logic (not Android bionic).'
