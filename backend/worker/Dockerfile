# syntax=docker/dockerfile:1
# Build context: backend/. CI passes --build-arg REVISION=<short sha>.
FROM eclipse-temurin:25-jdk-alpine AS build
WORKDIR /src
ENV MAVEN_USER_HOME=/m2/wrapper
# Dependency layer: only build files, so Maven and all dependencies stay cached until a pom changes.
COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY common/pom.xml common/
COPY api/pom.xml api/
COPY worker/pom.xml worker/
COPY datagen/pom.xml datagen/
RUN sh ./mvnw -B -q -ntp -Dmaven.repo.local=/m2/repository -pl worker -am package -DskipTests -Dspring-boot.repackage.skip=true
COPY . .
ARG REVISION=dev
RUN sh ./mvnw -B -q -ntp -Dmaven.repo.local=/m2/repository -pl worker -am package -DskipTests -Drevision.sha=${REVISION}

FROM eclipse-temurin:25-jre-alpine
RUN addgroup -S app && adduser -S app -G app
WORKDIR /app
COPY --from=build /src/worker/target/worker.jar app.jar
USER app
# Internal management port only.
EXPOSE 8081
ENV SERVER_PORT=8081 \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
