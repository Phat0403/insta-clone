# syntax=docker/dockerfile:1
# Build context: backend/. CI passes --build-arg REVISION=<short sha>.
FROM eclipse-temurin:25-jdk-alpine AS build
WORKDIR /src
COPY . .
ARG REVISION=dev
RUN --mount=type=cache,target=/root/.m2 \
    sh ./mvnw -B -q -pl worker -am package -DskipTests -Drevision.sha=${REVISION}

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
