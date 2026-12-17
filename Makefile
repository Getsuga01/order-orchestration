# Makefile for Order Orchestration (Java Spring Boot)
# Usage: make <target>

.PHONY: help build test test-unit test-integration lint fmt security docker-up docker-down clean verify

help:
	@echo "Order Orchestration - Available targets:"
	@echo "  build              - Build with Maven"
	@echo "  test               - Run all tests"
	@echo "  test-unit          - Run unit tests only"
	@echo "  test-integration   - Run integration tests (requires Testcontainers)"
	@echo "  lint               - Run Spotless check"
	@echo "  fmt                - Format code with Spotless"
	@echo "  security           - Run OWASP Dependency Check"
	@echo "  docker-up          - Start services with docker-compose"
	@echo "  docker-down        - Stop services"
	@echo "  clean              - Clean build artifacts"
	@echo "  verify             - Run all CI checks locally"

build:
	mvn -B clean compile

test: test-unit test-integration

test-unit:
	mvn -B test -Dtest=!*IntegrationTest

test-integration:
	mvn -B test -Dtest=*IntegrationTest

lint:
	mvn -B spotless:check

fmt:
	mvn -B spotless:apply

security:
	mvn -B org.owasp:dependency-check-maven:check -DfailBuildOnCVSS=7

docker-up:
	docker compose up -d
	@echo "Waiting for services..."
	@sleep 15
	@curl -sf http://localhost:8080/actuator/health || (echo "Health check failed" && exit 1)
	@echo "Services ready!"

docker-down:
	docker compose down -v

clean:
	mvn -B clean
	docker compose down -v --remove-orphans 2>/dev/null || true

verify: lint fmt test security
	@echo "All checks passed!"