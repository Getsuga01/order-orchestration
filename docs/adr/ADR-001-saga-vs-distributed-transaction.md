# ADR-001: Saga Pattern vs Distributed Transaction (Two-Phase Commit)

**Date:** 2026-12-12
**Status:** Accepted
**Context:** Order-to-payment orchestration backend

## Context

The order-to-payment flow spans multiple bounded contexts (Order, Payment, Inventory) within a modular monolith. When an order is created, it triggers:

1. Payment authorization/charge (external gateway)
2. Inventory reservation
3. Notification sending

These operations must either all succeed or all be rolled back (compensated). We need a consistency mechanism that works across service boundaries without a single global transaction.

## Decision

We will use **choreographed Saga with transactional outbox** as the primary consistency pattern, not distributed two-phase commit (2PC).

### Choreographed Saga with Outbox

- **Order creation**: Saves order + `OrderCreated` event in single PostgreSQL transaction (outbox table)
- **Outbox relay**: Polls outbox table and publishes events to Kafka
- **Payment saga**: Consumes `OrderCreated`, calls payment gateway, publishes `PaymentCompleted` or `PaymentFailed`
- **Inventory**: Consumes `OrderCreated` → reserves stock; consumes `OrderCancelled` → releases stock
- **Notifications**: Consumes `PaymentCompleted`, `PaymentFailed`, `OrderCancelled` → sends email/SMS

Each step is a local transaction. Failures trigger compensating actions (cancellation, release).

## Alternatives Considered

### 1. Two-Phase Commit (2PC) / XA Transactions

| Pros | Cons |
|------|------|
| Atomic commit across all participants | Requires all participants to support XA (payment gateway, Kafka, external APIs don't) |
| Strong consistency | Coordinator is single point of failure |
| Simple mental model | Blocks resources during prepare phase (long-held locks) |
| | Does not work with external systems (HTTP APIs, message brokers) |
| | Poor scalability and availability |

**Verdict:** Rejected. Payment gateways and Kafka do not support XA. 2PC is designed for homogeneous database clusters, not heterogeneous service orchestration.

### 2. Orchestration-based Saga (Central Coordinator)

| Pros | Cons |
|------|------|
| Explicit flow control | Central coordinator becomes a bottleneck and single point of failure |
| Easy to understand/visualize | More coupling: coordinator knows about all participants |
| Better for complex workflows | Harder to evolve independently |

**Verdict:** Considered but not chosen for this scope. The current flow is linear enough that choreography is simpler. May migrate to orchestration if workflows become more complex (e.g., parallel branches, human-in-the-loop).

### 3. Choreographed Saga (Chosen)

| Pros | Cons |
|------|------|
| No central coordinator | Implicit flow - harder to visualize end-to-end |
| Services remain decoupled | Cyclic dependencies possible if not careful |
| Works with any participant (HTTP, Kafka, DB) | Compensation logic distributed |
| Scales horizontally | Eventual consistency window visible to users |

**Verdict:** Chosen. The modular monolith architecture naturally supports choreography via shared database (outbox) + Kafka events. Each context owns its data and reacts to events.

## Trade-offs

| Aspect | 2PC | Choreographed Saga (Chosen) |
|--------|-----|----------------------------|
| Consistency | Strong (linearizable) | Eventual (seconds) |
| Availability | Low (coordinator down = stuck) | High (no coordinator) |
| External systems | Not supported | Fully supported |
| Complexity | Low (framework handles) | Medium (compensation logic) |
| Latency | High (prepare phase) | Low (async) |
| Debugging | Easier (single transaction) | Harder (distributed trace needed) |

## Implementation Details

### Transactional Outbox
- `outbox_events` table in PostgreSQL (same DB as order)
- Single transaction: `INSERT INTO orders ...; INSERT INTO outbox_events ...`
- Relay: Spring `@Scheduled` poller → Kafka `KafkaTemplate.send()`
- Guarantees: At-least-once delivery; consumers must be idempotent

### Idempotency
- Order creation: `idempotency-key` unique constraint
- Event consumers: In-memory deduplication by `eventId` (Redis in production)
- Payment: Gateway reference + order ID dedup

### Compensation
- `PaymentFailed` → Order status = CANCELLED + Inventory release
- Already cancelled orders are no-ops (idempotent compensation)

### Observability
- OpenTelemetry + Zipkin for distributed traces
- W3C `traceparent` propagation across Kafka headers
- Trace ID included in all event payloads

## Consequences

1. **Eventual consistency**: Order may show `CREATED` briefly before `PAID` or `CANCELLED`. UI must handle pending states.
2. **No distributed locks**: Higher throughput, but requires idempotent consumers.
3. **Compensation is async**: Inventory release happens after payment failure is detected.
4. **Monitoring critical**: Need alerts for stuck sagas (orders in `CREATED` > 5 min).

## References

- [Saga Pattern (Microservices.io)](https://microservices.io/patterns/data/saga.html)
- [Transactional Outbox (Microservices.io)](https://microservices.io/patterns/data/transactional-outbox.html)
- [Distributed Sagas: A Protocol for Orchestrating Microservices (Caitie McCaffrey)](https://www.youtube.com/watch?v=9nFV4rZghzg)
- [Why Two-Phase Commit Doesn't Work (Pat Helland)](https://www.cidrdb.org/cidr2017/papers/p29-helland-cidr17.pdf)