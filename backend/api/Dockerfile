# syntax=docker/dockerfile:1
# Build context: backend/. CI passes --build-arg REVISION=<short sha>.
FROM eclipse-temurin:25-jdk-alpine AS build
WORKDIR /src
COPY . .
ARG REVISION=dev
RUN --mount=type=cache,target=/root/.m2 \
    sh ./mvnw -B -q -pl api -am package -DskipTests -Drevision.sha=${REVISION}

FROM eclipse-temurin:25-jre-alpine
RUN addgroup -S app && adduser -S app -G app
WORKDIR /app
COPY --from=build /src/api/target/api.jar app.jar
USER app
# 8080 = public API, 8081 = internal management (never published by the reverse proxy).
EXPOSE 8080 8081
# Heap follows the container memory limit.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
