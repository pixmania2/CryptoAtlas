#!/bin/sh
# Starts Crypto Atlas at http://localhost:8787. Build it first with ./mvnw package. Needs Java 25.
home=$(cd "$(dirname "$0")" && pwd)
java=${JAVA_HOME:+$JAVA_HOME/bin/}java
if [ ! -f "$home/server/target/atlas-server.jar" ]; then
  echo "Build Crypto Atlas first: ./mvnw package" >&2
  exit 1
fi
if ! "$java" --sun-misc-unsafe-memory-access=allow -version >/dev/null 2>&1; then
  echo "Crypto Atlas needs Java 25. Set JAVA_HOME to the folder of a JDK 25; it uses $java now." >&2
  exit 1
fi
exec "$java" -jar "$home/server/target/atlas-server.jar" "--atlas.worker.jar=$home/worker/target/atlas-worker.jar" "$@"
