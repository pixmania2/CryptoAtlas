#!/bin/sh
# Starts nginx with the changed settings and connects to it. Arguments: folder with the settings, recipe, removed ciphers.
files=$1 recipe=$2 removed=${3:-}
work=$(mktemp -d) && cd "$work" || exit 1
say() { echo "ATLAS|$1|$2|$3"; }
openssl req -x509 -newkey rsa:2048 -sha256 -days 2 -nodes -keyout rsa.key -out rsa.pem -subj /CN=localhost 2>/dev/null
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:P-256 -sha256 -days 2 -nodes -keyout ec.key -out ec.pem -subj /CN=localhost 2>/dev/null

start() { # name, port
  {
    echo "pid $work/$1.pid; error_log $work/$1.log; events {}"
    echo "http { access_log off; client_body_temp_path $work/b; proxy_temp_path $work/p; fastcgi_temp_path $work/f; uwsgi_temp_path $work/u; scgi_temp_path $work/s;"
    echo "server { listen 127.0.0.1:$2 ssl; ssl_certificate $work/rsa.pem; ssl_certificate_key $work/rsa.key;"
    echo "ssl_certificate $work/ec.pem; ssl_certificate_key $work/ec.key;"
    cat "$files/$1.conf"
    echo "} }"
  } > "$1.nginx"
  nginx -c "$work/$1.nginx" > "$1.out" 2>&1
}
connect() { # port, options of s_client
  port=$1; shift
  echo | timeout 10 openssl s_client -connect "127.0.0.1:$port" "$@" 2>&1 | grep -E '^(New, TLS|Negotiated TLS1.3 group|Peer Temp Key|Server Temp Key)' | grep -v NONE
}
version=$(openssl version | cut -d' ' -f2)
if start after 9443; then
  say PASSED "nginx starts with the new settings" "$(nginx -v 2>&1 | sed 's/.*: //') with OpenSSL $version."
else
  say FAILED "nginx starts with the new settings" "$(tr '\n' ' ' < after.out | cut -c1-300)"
  exit 0
fi
start before 9444 || true

result=$(connect 9443 -tls1_3)
[ -n "$result" ] && say PASSED "Accepts a client with TLS 1.3" "$(echo "$result" | head -1)." || case "$recipe" in
  nginx-protocols) say FAILED "Accepts a client with TLS 1.3" "The connection failed." ;;
esac
if [ "$recipe" = nginx-hybrid ]; then
  result=$(connect 9443 -tls1_3 -groups X25519MLKEM768)
  old=$(connect 9444 -tls1_3 -groups X25519MLKEM768)
  [ -n "$old" ] && then="This worked before the change too." || then="Before the change this failed."
  [ -n "$result" ] && say PASSED "Uses the post-quantum key exchange" "The client offered nothing but X25519MLKEM768. $then" \
    || say FAILED "Uses the post-quantum key exchange" "The connection failed."
fi
result=$(connect 9443 -tls1_2 -groups X25519:P-256)
if [ -n "$result" ]; then
  say PASSED "Accepts a client that was not upgraded" "It knows only TLS 1.2 and the key exchange of today. $(echo "$result" | head -1)."
elif grep -q 'ssl_protocols TLSv1.3;' "$files/after.conf"; then
  say NOT_SHOWN "Accepts a client that was not upgraded" "These settings allow only TLS 1.3, as before."
else
  say FAILED "Accepts a client that was not upgraded" "A client with TLS 1.2 could not connect."
fi
if [ "$recipe" = nginx-protocols ]; then
  [ -z "$(connect 9443 -tls1_1 -cipher ALL:@SECLEVEL=0)" ] && say PASSED "Refuses TLS 1.1" "The connection failed, as it should." || say FAILED "Refuses TLS 1.1" "The connection worked."
fi
for cipher in $(echo "$removed" | tr ':' ' '); do
  if ! openssl ciphers "$cipher:@SECLEVEL=0" > /dev/null 2>&1; then
    say PASSED "Refuses $cipher" "OpenSSL $version does not even contain it any more."
  elif [ -z "$(connect 9443 -tls1_2 -cipher "$cipher:@SECLEVEL=0")" ]; then
    say PASSED "Refuses $cipher" "The connection failed, as it should."
  else
    say FAILED "Refuses $cipher" "The connection worked."
  fi
done
nginx -c "$work/after.nginx" -s stop 2>/dev/null
exit 0
