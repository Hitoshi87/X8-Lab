#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
: "${1:?Pass the path to the OTA and the private pack}"
: "${2:?Pass the path to the private pack}"
if [ -n "${JAVA_HOME:-}" ]; then PATH="$JAVA_HOME/bin:$PATH"; fi
dep=build/deps/xz-1.10.jar
mkdir -p build/test
javac --release 11 -classpath "$dep" -d build/test app/src/main/java/org/x8lab/Firmware.java tests/ImportTest.java
java -Xmx96m -cp "build/test:$dep" org.x8lab.ImportTest "$1" "$2"
