# Architecture and learning notes

## Phase 1

```mermaid
flowchart LR
  U[Passenger] --> W[Angular]
  W -->|HTTP REST| A[Spring MVC]
  A --> S[Train search service]
  S --> R[Spring Data JPA repositories]
  R --> P[(PostgreSQL)]
  F[Flyway] --> P
```

### Entities

- **Station:** code, name, city.
- **Train:** number, name, service type, configured seat capacity.
- **RouteStop:** train, station, ordinal position, arrival and departure as minutes from the first service-date midnight.
- Foreign keys and unique constraints prevent duplicate station/stop identifiers within the same route. The demo assumes no loops, strictly ordered stops and daily schedules.

Search joins two route stops belonging to the same train and requires origin stop order to be lower than destination stop order. A composite index supports lookup by station, train and stop order. JPQL projects only requested fields into records, avoiding lazy loading during JSON serialization.

Arrival and departure offsets can exceed 1440 minutes. If a passenger boards at a day-two station, the underlying service date is the previous calendar day. This distinction will be crucial for booking the correct inventory.

## Phase 2 — implemented reservation model

```mermaid
flowchart LR
  P[Passenger] --> A[Angular]
  A -->|JWT bearer| C[Spring Security]
  C --> B[Booking service]
  B -->|Transaction| D[(PostgreSQL)]
  D --- R[Service instance]
  D --- S[Seat / leg reservation]
  D --- W[Booking + waitlist]
```

Each daily train run is identified by its number and service date (the first-stop date). A passenger's departure date can differ on an overnight route. The service instance stores a capacity snapshot. Each seat occupies a row for every traversed leg: `(service_id, seat_number, leg_order)` is a primary key. A reservation for SMVB → SA and another for SA → TUP can share the same seat on the same run; overlapping trips cannot.

### Transaction and lock ordering

1. Lock the passenger account row, then check the unique account/request UUID for an idempotent retry.
2. Resolve and validate the route and service date. Insert the service row on conflict do nothing, then lock it with `SELECT ... FOR UPDATE`.
3. Re-evaluate departure time and find seats free across all requested legs; allocate the lowest available seat numbers.
4. Insert the booking and all seat/leg rows atomically, or join the waitlist if requested. Roll back on error.
5. Cancellation takes the same account → service lock order. Release occupied legs, then inspect eligible waitlisted bookings in creation order and promote those that fit (no partial group allocation).

The database constraint is the final defense, while the per-service lock avoids conflicting allocations in normal operation. A coarse per-run lock is intentionally simple and can become a bottleneck for very hot trains. The next phase can measure throughput and investigate finer-grained inventory locks. Waitlist is oldest-eligible rather than strict FIFO so an unfillable group does not block all subsequent journeys.

### Authentication

Passwords use BCrypt (cost 12), accounts have normalized unique emails, and credentials are never returned. Spring Security verifies HMAC-SHA256 JWT signatures, issuer and expiry. Tokens are short-lived (30 minutes) and kept in frontend memory. This is a local demo: no password reset, email verification, refresh tokens, account revocation or rate limiting. Explicit JWT authorization headers are required for all booking mutations and reads, with account ownership checked for every PNR.

### Tests

The integration suite uses PostgreSQL Testcontainers. It checks 100 concurrent attempts for ten seats (exactly ten confirmed, ninety waitlisted), segment non-overlap, waitlist promotion, identical request retries, authorization, ownership, login and cancellation. Phase 1 tests remain active.

## Phase 3: Redis and Kafka

```mermaid
flowchart LR
  Passenger --> API
  API --> Cache[Redis route cache]
  API --> DB[(PostgreSQL)]
  DB --> Publisher[Leased outbox publisher]
  Publisher --> Kafka[Kafka booking events]
  Kafka --> Consumer[Notification consumer]
  Consumer --> DB
  API --> Passenger
```

Search keys contain the normalized origin and destination, not dates or accounts. Cached values are static route segments with a five-minute TTL; the API computes the requested dates per search. Timetable data changes may be stale for up to that TTL; seat availability is never cached.

A transaction writes both the booking state and the outbox record. A publisher claims work with `FOR UPDATE SKIP LOCKED` and a 30-second lease; it releases locks before network calls. Kafka acknowledgment precedes marking the row published. Failed delivery is retried with exponential backoff capped at 60 seconds; a crashed publisher's lease expires. This protocol gives at-least-once delivery, not exactly-once Kafka publishing. SQL primary-key deduplication gives one notification per event ID. The listener acknowledges only after its database write returns. An invalid message goes to a DLT; transient consumer failures are retried.

An outage can leave pending events, but booking/cancellation commits remain independent of Kafka and seat consistency remains in PostgreSQL. Notifications are historical events sorted by occurrence time, not a live booking-status projection; retry may reorder delivery. Check My bookings for the current state. The local broker has one replica and is not a production durability guarantee; monitor backlog and DLT, define retention/replay policy, enable broker security and replication before production.

The Phase 3 integration test checks cache equivalence across journey dates, TTL and hits, booking/cancellation/promotion delivery, idempotent duplicate consumption and account isolation. It prints service-level p50/p95 (100 alternating warmed cached/uncached calls on the same test runner). The separate HTTP benchmark can compare concurrent requests on the same local stack.
