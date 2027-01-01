#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
dir=$(mktemp -d "${TMPDIR:-/tmp}/x8-map.XXXXXX")
trap 'python3 -c "import sys,shutil;shutil.rmtree(sys.argv[1])" "$dir"' EXIT
case "$(uname -s)" in
  Darwin) platform=darwin ;;
  Linux) platform=linux ;;
  *) exit 2 ;;
esac
cc -std=c11 -fPIC -shared -pthread -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/$platform" \
    boot-lab/offline_maps.c -o "$dir/tables.so"
"$JAVA_HOME/bin/javac" -d "$dir" tests/offline/BpfMap.java
"$JAVA_HOME/bin/java" -ea -Xcheck:jni -cp "$dir" android.net.connectivity.com.android.net.module.util.BpfMap "$dir/tables.so"
cc -std=c11 -Wall -Werror -Inative/tawcroot/include tests/offline/guest-policy.c -o "$dir/guest-policy"
"$dir/guest-policy"
"$JAVA_HOME/bin/javac" -d "$dir" boot-lab/guest/GuestUser.java tests/offline/GuestUserTest.java
"$JAVA_HOME/bin/java" -ea -cp "$dir" org.x8lab.guest.GuestUserTest
"$JAVA_HOME/bin/javac" -d "$dir" boot-lab/DnsReply.java boot-lab/Nv21.java tests/offline/BridgeTest.java
"$JAVA_HOME/bin/java" -ea -cp "$dir" org.x8lab.boot.BridgeTest
cc -std=gnu11 -Wall -Werror -pthread tests/offline/pcm.c -o "$dir/pcm"
"$dir/pcm"
