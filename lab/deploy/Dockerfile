FROM eclipse-temurin:27-jre
COPY app.jar /app.jar
ENV JAVA_TOOL_OPTIONS="-Djdk.tls.namedGroups=X25519MLKEM768,x25519"
EXPOSE 8443
ENTRYPOINT ["java", "-jar", "/app.jar"]
