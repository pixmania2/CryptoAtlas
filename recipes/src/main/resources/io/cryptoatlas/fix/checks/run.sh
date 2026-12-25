#!/bin/sh
# Runs inside a container. Arguments: what to do with the build (fetch, test or none), the project's folder in the
# copy, and the one module to build with those it needs, or nothing for the whole project.
set -u
mkdir -p /tmp/out/tests /tmp/home
status=0
if [ "$1" != none ]; then
  cp -r /src /tmp/work
  chmod -R u+w /tmp/work
  cd "/tmp/work/$2" || exit 3
  paths="org.apache.maven.plugins:maven-dependency-plugin:3.8.1:build-classpath"
  common="-B -ntp -Dmaven.repo.local=/m2 -Dmdep.outputFile=target/atlas.classpath -Dstyle.color=never"
  mode=$1
  module=${3:-}
  set --
  [ -n "$module" ] && set -- -pl "$module" -am
  if [ "$mode" = fetch ]; then
    # No test has this name, so the libraries for tests are fetched but no test runs while there is a network.
    mvn $common "$@" -Dtest='*#atlasFetchesOnly' -Dsurefire.failIfNoSpecifiedTests=false -DfailIfNoTests=false test $paths
    exit $?
  fi
  mvn -o $common "$@" -Dmaven.test.failure.ignore=true test $paths
  status=$?
  n=0
  find . -path '*/target/surefire-reports/TEST-*.xml' | while IFS= read -r report; do
    n=$((n + 1))
    cp "$report" "/tmp/out/tests/$n.xml"
  done
fi
if [ "$status" = 0 ] && [ -f /atlas/checks.list ]; then
  while IFS='|' read -r number program module; do
    set --
    while IFS= read -r argument; do
      set -- "$@" "$argument"
    done < "/atlas/arguments-$number"
    case "$program" in
      *.java)
        classes=/tmp/home
        if [ "$module" != - ] && [ -d /tmp/work ]; then
          cd "$(cat /atlas/project)/$module" || exit 3
          classes="target/classes:$(cat target/atlas.classpath)"
        fi
        java -cp "$classes" "/atlas/$program" "$@" ;;
      *) cd /tmp && sh "/atlas/$program" "/atlas/files-$number" "$@" ;;
    esac > "/tmp/out/check-$number.txt" 2>&1
  done < /atlas/checks.list
fi
exit "$status"
