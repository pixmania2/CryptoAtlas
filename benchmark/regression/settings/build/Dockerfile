FROM eclipse-temurin:21
# RUN openssl genrsa 512
RUN apk add openssl && \
    openssl genrsa -out /tls/key.pem 3072 && \
    openssl req -new -x509 -sha512 -key /tls/key.pem -out /tls/cert.pem -subj /CN=x
RUN keytool -genkeypair -alias app \
      -keyalg EC -groupname secp384r1 \
      -sigalg SHA384withECDSA -keystore /tls/app.p12 -storepass changeit
ENV JAVA_OPTS="-Dhttps.protocols=TLSv1.2 -Djdk.tls.client.protocols=TLSv1.3"
CMD java $JAVA_OPTS -jar app.jar
