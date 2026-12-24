FROM eclipse-temurin:25
RUN keytool -genkey -noprompt -alias s -keyalg RSA -dname CN=x -keystore s.jks -storepass abcdef -keypass abcdef
RUN openssl req -newkey rsa:4096 -nodes -keyout k -x509 -days 1 -out c -subj "/CN=x" \
 && openssl ecparam -genkey -name secp384r1 | openssl ec -out e.pem
RUN openssl rand -hex 32 > /secret
ENV JDK_JAVA_OPTIONS "-Djdk.tls.namedGroups=secp256r1,ffdhe3072 -Dfile.encoding=UTF-8"
