# Changelog - Order Orchestration

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [1.0.0] - 2026-12-12

### Added
- Modular monolith architecture with bounded contexts (orders, payments, inventory, notifications)
- Saga pattern for distributed order-to-payment orchestration (choreography-based)
- Transactional outbox pattern for reliable event publishing
- Idempotent order creation via `idempotency-key` header
- Circuit breaker (Resilience4j) on payment gateway calls
- Distributed tracing with OpenTelemetry + Zipkin (W3C TraceContext)
- PostgreSQL as single source of truth; Kafka for events only
- ArchUnit architecture tests (14 rules enforcing layer boundaries)
- OpenAPI contract tests (9 tests verifying API schema and behavior)
- Comprehensive unit and integration tests with Testcontainers

### Security
- No secrets in code; configuration via environment variables
- Input validation on all endpoints
- Dependency scanning with OWASP Dependency Check

### Observability
- Structured JSON logging with trace correlation
- Prometheus metrics exposed at `/actuator/prometheus`
- Distributed traces to Zipkin
- Health checks at `/actuator/health` and `/actuator/health/liveness`

---

## [Unreleased]

### Planned
- Event replay API for debugging
- Dead letter queue for poison-pill events
- Multi-region deployment support
- Performance benchmarks