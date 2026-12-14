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
# libvips for image processing (called through the FFM API); the base package covers JPEG, PNG and WebP.
RUN apk add --no-cache vips && addgroup -S app && adduser -S app -G app
WORKDIR /app
COPY --from=build /src/worker/target/worker.jar app.jar
USER app
# Internal management port only.
EXPOSE 8081
# VIPS_CONCURRENCY: one libvips thread per image; the worker renders two images at once
# (app.media.processing.concurrency), which fills the VM's two vCPUs.
ENV SERVER_PORT=8081 \
    VIPS_CONCURRENCY=1 \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["java", "--enable-native-access=ALL-UNNAMED", "-jar", "/app/app.jar"]
