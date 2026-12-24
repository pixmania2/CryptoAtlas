#!/bin/sh
here=$(cd "$(dirname "$0")" && pwd)
jar="$here/cli/target/atlas.jar"
if [ ! -f "$jar" ]; then
  echo "Crypto Atlas is not built yet. Run ./mvnw package in $here first." >&2
  exit 1
fi
java=java
[ -n "$JAVA_HOME" ] && java="$JAVA_HOME/bin/java"
exec "$java" --sun-misc-unsafe-memory-access=allow -jar "$jar" "$@"
