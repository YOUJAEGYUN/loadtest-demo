FROM --platform=linux/amd64 eclipse-temurin:23-jdk

WORKDIR /app

COPY target/loadtest-demo-0.0.1-SNAPSHOT.jar app.jar

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "app.jar"]