FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
COPY src src
COPY maven-central-mirror.xml ./
# Hosted builders can share an IP throttled by Central. Select a repository before running tests.
RUN if curl -fsS --max-time 10 https://repo.maven.apache.org/maven2/org/springframework/boot/spring-boot-starter-parent/4.1.0/spring-boot-starter-parent-4.1.0.pom -o /dev/null; then \
        mvn -B -ntp package; \
    else \
        mvn -B -ntp -s maven-central-mirror.xml package; \
    fi
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /src/target/companion-backend-*.jar app.jar
USER 10001
ENTRYPOINT ["java","-jar","/app/app.jar"]
