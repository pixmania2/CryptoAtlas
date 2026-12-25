#!/bin/sh
# Starts an SSH server with the changed algorithms and connects to it. Arguments: folder with the settings, then each removed name
# as Setting=name.
files=$1; shift
work=$(mktemp -d) && cd "$work" || exit 1
say() { echo "ATLAS|$1|$2|$3"; }
ssh-keygen -q -t ed25519 -N '' -f ed25519 && ssh-keygen -q -t rsa -b 3072 -N '' -f rsa
{ echo "Port 2222"; echo "ListenAddress 127.0.0.1"; echo "HostKey $work/ed25519"; echo "HostKey $work/rsa"; echo "PidFile none"; cat "$files/after.conf"; } > sshd.conf
if ! /usr/sbin/sshd -t -f "$work/sshd.conf" > test.out 2>&1; then
  say FAILED "The server accepts the new settings" "$(tr '\n' ' ' < test.out | cut -c1-300)"
  exit 0
fi
say PASSED "The server accepts the new settings" "Tested with $(ssh -V 2>&1 | cut -d, -f1) and sshd -t."
/usr/sbin/sshd -D -f "$work/sshd.conf" > sshd.out 2>&1 &
sleep 1

agree() { # options of ssh; prints the agreed algorithms once keys are in use on both sides
  timeout 10 ssh -v -F none -p 2222 -o BatchMode=yes -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null "$@" nobody@127.0.0.1 true > ssh.out 2>&1
  grep -q 'SSH2_MSG_NEWKEYS received' ssh.out && sed -n 's/^debug1: kex: algorithm: //p; s/^debug1: kex: server->client cipher: \([^ ]*\) MAC.*/and \1/p' ssh.out | tr -d '\r' | cut -c1-90 | tr '\n' ' '
}
result=$(agree)
[ -n "$result" ] && say PASSED "A current client agrees with the server" "They chose $(echo $result)." || say FAILED "A current client agrees with the server" "$(tail -1 ssh.out)"
result=$(agree -o KexAlgorithms=curve25519-sha256@libssh.org,diffie-hellman-group14-sha256 -o Ciphers=aes256-ctr,aes256-gcm@openssh.com -o MACs=hmac-sha2-256 -o HostKeyAlgorithms=ssh-ed25519,rsa-sha2-256)
[ -n "$result" ] && say PASSED "A client that was not upgraded still connects" "It offers only what OpenSSH had in 2016. They chose $(echo $result)." \
  || say FAILED "A client that was not upgraded still connects" "It offers only what OpenSSH had in 2016. $(tail -1 ssh.out)"
for pair in "$@"; do
  setting=${pair%%=*} name=${pair#*=}
  # Ciphers with a checksum of their own leave the MACs unused, so a test of a MAC needs another cipher.
  case "$setting" in [Mm][Aa][Cc]s) result=$(agree -o Ciphers=aes256-ctr,aes128-ctr -o "$setting=$name") ;; *) result=$(agree -o "$setting=$name") ;; esac
  if [ -z "$result" ]; then
    say PASSED "Refuses $name" "A client that offers only this cannot connect."
  else
    say FAILED "Refuses $name" "A client that offers only this could connect."
  fi
done
kill $! 2>/dev/null
exit 0
