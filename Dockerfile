FROM eclipse-temurin:27.0.1.1_4-jre-alpine

# Install wget for healthchecks (alpine: busybox provides it;
# ubuntu/debian variants: install explicitly)
RUN apk add --no-cache wget 2>/dev/null || \
    (apt-get update -qq && apt-get install -y --no-install-recommends wget && rm -rf /var/lib/apt/lists/*)

WORKDIR /app
COPY build/libs/arcana-cloud-java-1.0.0-SNAPSHOT.jar app.jar

# Default to monolithic mode - K8s ConfigMaps will override for layered
ENV DEPLOYMENT_MODE=monolithic
ENV JAVA_OPTS="-Xmx256m -Xms128m -XX:+UseG1GC"

RUN addgroup -S -g 10001 app && adduser -S -D -H -u 10001 -G app app \
    && mkdir -p /app/plugins && chown -R 10001:10001 /app
USER 10001:10001
EXPOSE 8080 9090

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar app.jar"]
