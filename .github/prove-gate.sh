#!/bin/sh
# Shows on a copy of the demo system that the gate stops a new RSA key generator, and does not mind old findings.
set -eu
unset GITHUB_ACTIONS # the planted key must not show up as an error of the real change
root=$(cd "$(dirname "$0")/.." && pwd)
rm -rf "$1"
mkdir -p "$1"
cp -R "$root/lab" "$1/lab"
rm -rf "$1/lab/app/target" "$1/lab/crypto-kit/target"
cd "$1"
git init -q -b main
git config user.name Proof
git config user.email proof@localhost
git config commit.gpgSign false

expect() {
  code=0
  "$root/atlas.sh" gate lab --base main > answer.txt || code=$?
  cat answer.txt
  if [ "$code" != "$1" ] || ! grep -q "$2" answer.txt; then
    echo "The gate ended with $code. Expected $1 and the text: $2" >&2
    exit 1
  fi
}

git add -A
git commit -q -m "Fernway with its old findings"
git checkout -q -b change
echo 'class Note { String text = "no cryptography"; }' > lab/app/src/main/java/com/fernway/app/Note.java
git add -A
git commit -q -m "A harmless change"
echo "== A harmless change to a project full of old findings"
expect 0 "^Passed: no new cryptography"

cat > lab/app/src/main/java/com/fernway/app/NewKeys.java <<'JAVA'
package com.fernway.app;

import java.security.KeyPairGenerator;

class NewKeys {
    Object make() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }
}
JAVA
git add -A
git commit -q -m "Plant an RSA key generator"
echo "== The same change with an RSA key generator"
expect 1 "RSA-2048 .*NewKeys.java:7"
echo "== The gate works"
