if ! openssl x509 -checkend 86400 -in cert.pem; then
  sudo openssl req -x509 -newkey ed25519 -nodes -out cert.pem
fi
HASH=$(md5sum backup.tar | cut -d' ' -f1)
openssl dhparam -out dh.pem 4096
gpg --symmetric --cipher-algo AES256 backup.tar
keytool -genkeypair -keyalg RSA -keysize 2048 -alias a -storepass x
keytool -list -keystore a.jks # was RSA 1024
