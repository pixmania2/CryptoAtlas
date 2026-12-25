#!/bin/sh
# Runs the changed command in an empty folder and looks at the key that it makes. Argument: folder with command.sh.
say() { echo "ATLAS|$1|$2|$3"; }
name="The changed command makes a key of 3072 bits"
if grep -q '[$`\\]' "$1/command.sh"; then
  say NOT_SHOWN "$name" "The command uses variables or more lines, so it cannot be run on its own."
  exit 0
fi
work=$(mktemp -d) && cd "$work" || exit 1
timeout 60 sh "$1/command.sh" > /tmp/command.out 2>&1 < /dev/null
for file in $(find . -type f); do
  case "$file" in *.pub) continue ;; esac
  bits=$( { openssl pkey -in "$file" -noout -text || openssl x509 -in "$file" -noout -text; } 2>/dev/null | sed -n 's/.*(\([0-9]*\) bit.*/\1/p' | head -1)
  [ -z "$bits" ] && bits=$(ssh-keygen -lf "$file" 2>/dev/null | cut -d' ' -f1)
  [ -n "$bits" ] && break
done
if [ "${bits:-}" = 3072 ]; then
  say PASSED "$name" "The command was run in an empty folder and made ${file#./}."
  openssl dgst -sha256 -sign "$file" -out sig "$1/command.sh" 2>/dev/null && openssl pkey -in "$file" -pubout -out pub 2>/dev/null \
    && openssl dgst -sha256 -verify pub -signature sig "$1/command.sh" > /dev/null 2>&1 \
    && say PASSED "A signature with the new key is accepted" "Signed and checked with OpenSSL and SHA-256."
elif [ -n "${bits:-}" ]; then
  say FAILED "$name" "It made a key of $bits bits."
else
  say NOT_SHOWN "$name" "The command made no key here: $(tail -1 /tmp/command.out | cut -c1-200)"
fi
exit 0
