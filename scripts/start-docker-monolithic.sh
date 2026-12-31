#!/bin/bash

# Start Arcana Cloud in Monolithic Mode using Docker Compose
set -e

echo "Starting Arcana Cloud in Monolithic Mode with Docker..."

cd "$(dirname "$0")/../deployment/monolithic"

# Build and start all services
echo "Building and starting services..."
# .env at the repository root holds JWT_SECRET (see .env.example)
ENV_FILE=()
if [ -f ../../.env ]; then ENV_FILE=(--env-file ../../.env); fi
docker compose ${ENV_FILE[@]+"${ENV_FILE[@]}"} up --build -d

echo "Services started successfully!"
echo ""
echo "Services:"
echo "  - Application: http://localhost:8080 (gRPC: localhost:9090)"
echo "  - MySQL:       localhost:3306"
echo "  - Redis:       localhost:6379"
echo ""
echo "API Documentation: http://localhost:8080/swagger-ui.html"
echo ""
echo "To view logs: docker compose -p monolithic logs -f"
echo "To stop: docker compose -p monolithic down"
