# Multi-stage build for Monolithic Mode
FROM gradle:9.9-jdk21 AS build

WORKDIR /app
COPY build.gradle.kts settings.gradle.kts gradle.properties ./
COPY src ./src

RUN gradle build -x test --no-daemon

FROM eclipse-temurin:27.0.1.1_4-jre-alpine

WORKDIR /app
COPY --from=build /app/build/libs/*.jar app.jar

ENV DEPLOYMENT_MODE=monolithic
ENV JAVA_OPTS="-Xmx512m -Xms256m -XX:+UseG1GC"
ENV SPRING_PROFILES_ACTIVE=monolithic

RUN addgroup -S -g 10001 app && adduser -S -D -H -u 10001 -G app app \
    && mkdir -p /app/plugins && chown -R 10001:10001 /app
USER 10001:10001
EXPOSE 8080 9090

HEALTHCHECK --interval=30s --timeout=10s --start-period=60s --retries=3 \
    CMD wget --no-verbose --tries=1 --spider http://localhost:8080/actuator/health || exit 1

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar app.jar"]
