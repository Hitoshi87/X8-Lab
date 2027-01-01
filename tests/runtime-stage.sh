#!/bin/sh
# Synthetic check of Firmware.extract's runtime APEX materialization; no OTA needed.
set -eu
cd "$(dirname "$0")/.."
if [ -n "${JAVA_HOME:-}" ]; then PATH="$JAVA_HOME/bin:$PATH"; fi
dep=build/deps/xz-1.10.jar
mkdir -p build/test
javac --release 11 -classpath "$dep" -d build/test \
    app/src/main/java/org/x8lab/Firmware.java tests/RuntimeStageTest.java
java -Xmx96m -cp "build/test:$dep" org.x8lab.RuntimeStageTest
