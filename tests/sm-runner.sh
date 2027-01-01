#!/bin/sh
# Offline test: compile the project synthetic probe for the host and exercise
# the pure-Java bounded runner with it. No Android device or ROM binary is used.
set -eu
cd "$(dirname "$0")/.."
if [ -n "${JAVA_HOME:-}" ]; then PATH="$JAVA_HOME/bin:$PATH"; fi
CC="${HOST_CC:-/usr/bin/clang}"
mkdir -p build/test-sm build/tmp
export TMPDIR="$PWD/build/tmp"
"$CC" -std=c11 -O2 -Wall -Wextra -Werror native/sm_probe/sm_probe.c \
    -o build/test-sm/sm_probe_host
javac --release 11 -d build/test-sm app/src/main/java/org/x8lab/SmRunner.java tests/SmRunnerTest.java
java -Xmx96m -cp build/test-sm SmRunnerTest "$PWD/build/test-sm/sm_probe_host"
