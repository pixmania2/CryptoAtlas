#!/bin/sh
here=$(cd "$(dirname "$0")" && pwd)
jar="$here/cli/target/atlas.jar"
if [ ! -f "$jar" ]; then
  echo "Crypto Atlas is not built yet. Run ./mvnw package in $here first." >&2
  exit 1
fi
java=java
[ -n "$JAVA_HOME" ] && java="$JAVA_HOME/bin/java"
if ! "$java" --sun-misc-unsafe-memory-access=allow -version >/dev/null 2>&1; then
  echo "Crypto Atlas needs Java 25. Set JAVA_HOME to the folder of a JDK 25; it uses $java now." >&2
  exit 1
fi
exec "$java" --sun-misc-unsafe-memory-access=allow -jar "$jar" "$@"
