#!/bin/sh
# Shows how the lab's keys were made. They protect nothing.
openssl req -x509 -newkey rsa:2048 -sha256 -days 3650 -nodes -keyout server.key -out server.pem -subj "/CN=pay.fernway.example"
openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-384 -out partner-ec.pem
keytool -genkeypair -alias old -keyalg DSA -keysize 1024 -keystore partners.jks -storetype JKS
openssl genrsa -out backup.key 1024
