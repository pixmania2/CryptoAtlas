FROM debian AS keys
RUN set -eux; \
    openssl req -x509 -nodes -newkey ec:<(openssl ecparam -name secp521r1) -sha384 -keyout k -out c; \
    keytool -importkeystore -srckeystore a.p12 -destkeystore b.jks -deststorepass x; \
    keytool -genkeypair -keyalg DSA -keysize 2048 -alias z -storepass x
RUN echo "openssl is installed"
RUN openssl genrsa -aes256 -passout pass:x -out ca.key 4096
FROM eclipse-temurin:25
ENV SERVER_SSL_CIPHERS=TLS_AES_256_GCM_SHA384 LOG=1
ENTRYPOINT ["java","-Dhttps.protocols=TLSv1.1,TLSv1.2","-jar","a.jar"]
