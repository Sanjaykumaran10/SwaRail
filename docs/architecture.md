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

## Phase 2 model proposal (not yet implemented)

TrainServiceInstance (train, serviceDate) -> Inventory -> Booking -> Passenger/Ticket. Decide whether to reserve class-based capacity or specific seats before implementing booking. Use a database transaction and conditional update or row lock; add a unique seat/service/segment constraint suited to the chosen model. Concurrent test: a fixed number of available seats, 100 attempts, exactly the available number succeed, with no overselling. Model idempotency to prevent retries from creating duplicate bookings.

Begin with a modular monolith and separate packages for users, trains, inventory and bookings. Introduce messaging only once there are genuinely asynchronous operations such as notifications.
