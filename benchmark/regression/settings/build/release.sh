#!/usr/bin/env bash
set -euo pipefail
echo "Signing with RSA"
openssl ecparam -name prime256v1 -genkey -noout -out sign.pem
openssl dgst -sha256 -sign sign.pem -out app.sig app.jar
openssl enc -aes-256-cbc -pbkdf2 -in app.jar -out app.enc
ssh-keygen -t rsa -b 4096 -N "" -f deploy_key
openssl pkcs12 -export -in cert.pem -out bundle.p12
sha1sum app.jar > app.sha1
