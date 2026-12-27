# Build context: parent banking directory.
FROM maven:3.9.12-eclipse-temurin-25@sha256:4f82a03a7d6679281952d628131299b1be88d7030a49c6a2b7d2ba2642e44e3e AS maven
FROM eclipse-temurin:25.0.5.1_2-jdk@sha256:a3004be8af9de358fb952d3535a3c3475d16d32430b9dff29f91a6fb8f9c8677 AS build
COPY --from=maven /usr/share/maven /usr/share/maven
ENV PATH="/usr/share/maven/bin:${PATH}"
WORKDIR /workspace
COPY obs-tls/pom.xml obs-tls/pom.xml
COPY obs-tls/src obs-tls/src
RUN mvn -B -ntp -f obs-tls/pom.xml install -DskipTests
COPY obs-messaging-contract/pom.xml obs-messaging-contract/pom.xml
COPY obs-messaging-contract/src obs-messaging-contract/src
COPY obs-messaging/pom.xml obs-messaging/pom.xml
COPY obs-messaging/src obs-messaging/src
RUN mvn -B -ntp -f obs-messaging-contract/pom.xml install -DskipTests
RUN mvn -B -ntp -f obs-messaging/pom.xml install -DskipTests
COPY obs-audit-service/pom.xml obs-audit-service/pom.xml
COPY obs-audit-service/api obs-audit-service/api
RUN mvn -B -ntp -N -f obs-audit-service/pom.xml install -DskipTests
RUN mvn -B -ntp -f obs-audit-service/api/pom.xml install -DskipTests
COPY obs-ticket-service/pom.xml obs-ticket-service/pom.xml
COPY obs-ticket-service/src obs-ticket-service/src
RUN mvn -B -ntp -f obs-ticket-service/pom.xml -DskipTests package

FROM eclipse-temurin:25.0.5.1_2-jre@sha256:daac5882d913911e9e6a8636545b89fa774963a97a2f18f57825d288246ff15a
WORKDIR /app
COPY --from=build /workspace/obs-ticket-service/target/obs-ticket-service-0.1.0-SNAPSHOT.jar /app/service.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", \
            "-Dio.netty.handler.ssl.noOpenSsl=true", \
            "-Dio.grpc.netty.shaded.io.netty.handler.ssl.noOpenSsl=true", \
            "-Djdk.tls.client.protocols=TLSv1.3", \
            "-Djdk.tls.server.protocols=TLSv1.3", \
            "-Djdk.tls.namedGroups=X25519MLKEM768", \
            "-jar", "/app/service.jar"]
