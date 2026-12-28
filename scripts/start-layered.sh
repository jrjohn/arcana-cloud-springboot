#!/bin/bash

# Start Arcana Cloud in Layered Mode using Docker Compose
set -e

echo "Starting Arcana Cloud in Layered Mode..."

cd "$(dirname "$0")/../deployment/layered"

# COMMUNICATION_PROTOCOL=http|grpc selects how the layers talk to each other
case "${COMMUNICATION_PROTOCOL:-grpc}" in
    grpc) export COMPOSE_FILE=docker-compose.yml ;;
    http)
        export COMPOSE_FILE=docker-compose-http.yml
        export INTERNAL_SERVICE_TOKEN="${INTERNAL_SERVICE_TOKEN:-$(openssl rand -hex 32)}"
        ;;
    *) echo "COMMUNICATION_PROTOCOL must be http or grpc" >&2; exit 1 ;;
esac

# Build and start all services
echo "Building and starting services..."
# .env at the repository root holds JWT_SECRET (see .env.example)
ENV_FILE=()
if [ -f ../../.env ]; then ENV_FILE=(--env-file ../../.env); fi
docker-compose ${ENV_FILE[@]+"${ENV_FILE[@]}"} up --build -d

echo "Services started successfully!"
echo ""
echo "Services:"
if [ "${COMPOSE_FILE}" = docker-compose-http.yml ]; then
    echo "  - Controller: http://localhost:8090"
    echo "  - Service:    not published (HTTP, port 8091 inside the network)"
    echo "  - MySQL:      localhost:3307"
    echo "  - Redis:      localhost:6380"
    echo ""
    echo "API Documentation: http://localhost:8090/swagger-ui.html"
else
    echo "  - Controller: http://localhost:8080"
    echo "  - Service:    http://localhost:8081 (gRPC: localhost:9090)"
    echo "  - Repository: http://localhost:8082 (gRPC: localhost:9091)"
    echo "  - MySQL:      localhost:3306"
    echo "  - Redis:      localhost:6379"
    echo ""
    echo "API Documentation: http://localhost:8080/swagger-ui.html"
fi
echo ""
echo "To view logs: docker compose -p layered logs -f"
echo "To stop: docker compose -p layered down"
