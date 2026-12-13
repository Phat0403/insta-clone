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
RUN sh ./mvnw -B -q -ntp -Dmaven.repo.local=/m2/repository -pl api -am package -DskipTests -Dspring-boot.repackage.skip=true
COPY . .
ARG REVISION=dev
RUN sh ./mvnw -B -q -ntp -Dmaven.repo.local=/m2/repository -pl api -am package -DskipTests -Drevision.sha=${REVISION}

FROM eclipse-temurin:25-jre-alpine
RUN addgroup -S app && adduser -S app -G app
WORKDIR /app
COPY --from=build /src/api/target/missing.jar app.jar
USER app
# 8080 = public API, 8081 = internal management (never published by the reverse proxy).
EXPOSE 8080 8081
# Heap follows the container memory limit.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
