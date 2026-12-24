#!/bin/sh
# Starts Crypto Atlas at http://localhost:8787. Build it first with ./mvnw package. Needs Java 25.
home=$(cd "$(dirname "$0")" && pwd)
java=${JAVA_HOME:+$JAVA_HOME/bin/}java
if [ ! -f "$home/server/target/atlas-server.jar" ]; then
  echo "Build Crypto Atlas first: ./mvnw package" >&2
  exit 1
fi
exec "$java" -jar "$home/server/target/atlas-server.jar" "--atlas.worker.jar=$home/worker/target/atlas-worker.jar" "$@"
