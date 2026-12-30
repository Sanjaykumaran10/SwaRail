# SwaRail

SwaRail is an original train journey planner and reservation-system learning project, rebuilt from scratch using Java 21, Spring Boot, Hibernate, PostgreSQL and Angular. It is not associated with any real railway operator. All sample service names, numbers, capacities and timetables are fictional.

## Phase 1 — Train search and timetable

- Search direct daily services by boarding station, destination and departure date (Indian local time).
- Compare scheduled departure/arrival, journey duration and configured train capacity.
- Sort by departure time or duration and inspect a complete route timetable.
- PostgreSQL relational schema, Flyway migrations, JPQL projection queries, validated REST APIs, API documentation, and health endpoint.
- Overnight journey math handles day-two boarding correctly.
- Containerised local development, backend unit and PostgreSQL integration tests, and CI configuration.

## Phase 2 — Passenger reservations

- Register and sign in with a test account; Spring Security protects reservation endpoints, BCrypt hashes passwords, and 30-minute signed JWTs authorize requests.
- Segment-aware availability and seat allocation (1–6 seats), PNR, booking history and cancellation.
- Database transactions, deterministic account/service row locking, a unique seat/leg constraint, idempotent booking retries, and oldest-eligible waitlist promotion.
- Live inventory for the **fictional demo** train timetable. A non-overlapping passenger may reuse the same seat after disembarkation.
- No real passengers, payment, live railway integration, passenger identity verification, or admin editing. Use fictional account details. This is a local development project, not a production-ready ticketing service.

## Phase 3 — Cache and asynchronous booking events

- Redis stores static route segments for five minutes; date-specific results are calculated per request. Availability and seat reservations always use PostgreSQL. Cache misses or Redis failures fall back to the database.
- Every booking, cancellation and waitlist promotion writes a transactional outbox event in the same PostgreSQL transaction as the booking. A scheduled publisher leases pending events, sends them to Kafka with acknowledgments, and retries failures with backoff.
- A Kafka consumer stores in-app booking notifications using the event ID as a unique key. It acknowledges after the database transaction succeeds; duplicate delivery is safe. Invalid event JSON is sent to a dead-letter topic for inspection.
- Notifications are eventually consistent. Open **Notifications** and refresh after a booking; no SMS, real email or external delivery is configured. Single-node Kafka and Redis are for local learning, not a highly available production deployment.

## Run locally

### Docker Compose (recommended)

Prerequisites: Docker Engine / Docker Desktop with the Compose plugin.

```bash
docker compose up --build
```

Open:
- Passenger app: http://localhost:4200
- Swagger UI: http://localhost:8080/swagger-ui/index.html
- Health check: http://localhost:8080/actuator/health

Ports intentionally bind only to the local machine. Docker Compose starts PostgreSQL, Redis, Kafka, the API, the independent notification worker and the web app. It persists PostgreSQL and Kafka data in named volumes; Redis is an ephemeral cache. Stop with `docker compose down`. Use `docker compose down -v` only if you intentionally want to delete local database data.

### Windows setup notes

Use Docker Desktop with the WSL 2 Linux-container backend. On a machine with limited memory, build the two images sequentially:

```powershell
docker compose build api
docker compose build web
docker compose up -d --no-build --wait
docker compose ps
```

The API and worker share the same image. All six containers should become healthy. The repository preserves LF endings for Linux shell scripts, including the Nginx startup script, even when Git on Windows uses CRLF elsewhere.

If port 5432 is occupied by an existing PostgreSQL instance, keep it running and put this machine-specific override in a new `compose.override.yaml` (Compose 2.24.4+; do not overwrite an existing override without reviewing it):

```yaml
services:
  db:
    ports: !override
      - "127.0.0.1:5433:5432"
```

The default Compose command automatically loads this ignored local file. Applications inside Docker still use `db:5432`; SQL clients on Windows use `localhost:5433`. When explicitly selecting additional Compose files, include the local override as well. Validate with `docker compose config --quiet` before startup. Never remove database volumes to fix a port conflict.

If an older Windows checkout failed with Nginx's `invalid parameter ":8080"`, first ensure you have this revision, then check `git ls-files --eol frontend/15-swarail-resolver.envsh`. If it still reports `w/crlf`, restore LF locally without altering the script's content:

```powershell
$p = (Resolve-Path .\frontend\15-swarail-resolver.envsh).Path
[System.IO.File]::WriteAllText($p, ([System.IO.File]::ReadAllText($p) -replace "`r`n","`n"), [System.Text.UTF8Encoding]::new($false))
docker compose build web
docker compose up -d --no-deps --force-recreate --wait web
```

### Native development

Prerequisites: Java 21, Maven 3.9+, Node.js 24 LTS with npm, and PostgreSQL 17 (or start just the database with Docker Compose).

Create a PostgreSQL user/database from a privileged PostgreSQL session:
```sql
CREATE ROLE swarail LOGIN PASSWORD 'swarail_local';
CREATE DATABASE swarail OWNER swarail;
```

Run in terminal 1:
```bash
cd backend
mvn spring-boot:run
```

Run in terminal 2:
```bash
cd frontend
npm ci
npm start
```

Native development starts with cache and messaging disabled; bookings still create pending outbox events. To use Phase 3 services, set `SWARAIL_CACHE_ENABLED=true`, `SWARAIL_MESSAGING_ENABLED=true`, `REDIS_HOST`, `REDIS_PORT` and `KAFKA_BOOTSTRAP_SERVERS` for your running Redis/Kafka instances. Compose enables caching in the API and messaging in the independently deployed worker by default.

Visit http://localhost:4200. The Angular dev proxy forwards /api to the backend. Set DATABASE_URL, DATABASE_USER and DATABASE_PASSWORD environment variables to override local defaults. If you already run PostgreSQL on port 5432, use the local Compose override above (or your existing instance for the native steps).

## REST API

| Method | Path | Result |
|---|---|---|
| GET | /api/stations | Stations sorted by city |
| GET | /api/trains/search?from=SMVB&to=TUP&date=YYYY-MM-DD | Direct trains on the journey date |
| GET | /api/trains/SR101/stops | Full route, minutes from the service-date midnight |
| GET | /actuator/health | Service health |
| POST | /api/auth/register | Create demo account and return JWT |
| POST | /api/auth/login | Authenticate and return JWT |
| GET | /api/availability?trainNumber=SR101&from=SMVB&to=TUP&date=YYYY-MM-DD | Segment seat count |
| POST | /api/bookings | Reserve seats or waitlist (Bearer JWT, client-generated UUID requestId) |
| GET | /api/bookings | Own booking history |
| GET | /api/notifications | Own in-app booking notifications (Bearer JWT) |
| POST | /api/notifications/{id}/read | Mark own notification read (Bearer JWT) |
| GET | /api/bookings/{pnr} | Own booking and PNR |
| POST | /api/bookings/{pnr}/cancel | Cancel own reservation; releases seats and promotes eligible waitlist |

Search example: choose tomorrow's date in IST, SMVB → TUP (Bengaluru to Tiruppur). Three fictional services should appear. Invalid stations, duplicate station choices and dates outside today + 90 days return 400. No direct trains returns an empty list.

## Tests

```bash
cd backend
mvn verify
```

The unit tests use a fixed clock. The integration tests use Testcontainers with a real PostgreSQL 17, Redis and Kafka containers and are skipped when Docker is unavailable. GitHub Actions runs the integration tests on an Ubuntu runner with Docker.

```bash
cd frontend
npm ci
npm run build
```

With the stack running, execute `python3 scripts/smoke.py` from the project root to check the live API against the demo timetable.

For booking, open a result's **Check seats** panel, create a demo account, reserve seats, and view/cancel the PNR under **My bookings**. The token lives only in browser memory; refreshing the page requires sign-in again. A random temporary key is generated at startup unless `SWARAIL_JWT_SECRET` is set to a Base64-encoded secret with at least 32 random bytes. Never commit a real signing key. Public deployment additionally requires HTTPS, proper secret storage, abuse/rate limiting, and an authentication lifecycle.

Run `python3 scripts/reservation_smoke.py` against a started local stack to exercise registration, booking, identical retry, ownership and cancellation. The script creates unique fictional test accounts and cancels its reservation.

### Compare search latency

With Compose running, execute:

```bash
SWARAIL_CACHE_ENABLED=false docker compose up -d --no-deps --force-recreate api
python3 scripts/benchmark_search.py --label uncached
SWARAIL_CACHE_ENABLED=true docker compose up -d --no-deps --force-recreate api
python3 scripts/benchmark_search.py --label cached
```

Wait for the API health check after each restart. The script warms up the route, measures concurrent HTTP requests, verifies equivalent responses, and reports throughput, p50 and p95. CI also prints a small service-level benchmark from real Redis/PostgreSQL; neither is a production capacity estimate. Local metrics: `/actuator/metrics/swarail.search.cache`, `/actuator/metrics/swarail.outbox.publish`, `/actuator/metrics/swarail.notification.consume`. Metrics appear after activity. Restrict metrics and broker access before exposing any services publicly.

#### Measured results

[Phase 3 CI run (29 Dec 2026)](https://github.com/Sanjaykumaran10/SwaRail/actions/runs/52464342493), real PostgreSQL and Redis, 100 alternating warmed service-level calls per mode:

| Search | p50 | p95 |
|---|---:|---:|
| Database only | 2.491 ms | 3.144 ms |
| Warm Redis | 0.590 ms | 0.854 ms |

The p95 reduction was about 73% in this controlled demo workload. Results are environment-dependent, use the small seeded timetable and exclude HTTP overhead. CI also passed all 17 tests (including 100 competing booking requests using 24 workers for 10 seats, verifying 10 confirmed and 90 waitlisted). Native HTTP baseline without Redis: 200 requests, 10 workers, 0 errors, 118.29 requests/second; p50 75.378 ms and p95 132.341 ms. This HTTP run is not a cached/uncached comparison.

See [architecture notes](docs/architecture.md) for the domain model, invariants and event delivery design.

## Phase 4 — Deployment and observability

- Docker Compose deployment overlay with a Caddy HTTPS public entry point, private application/data ports, readiness probes and persistent volumes.
- Optional Prometheus and Grafana monitoring, a provisioned ten-panel dashboard, outbox lag metrics and alert rules. Admin interfaces remain loopback-only.
- Build-and-test CI validates the full container stack, API and Kafka notifications, monitoring, database backup/restore and AWS CloudFormation configuration.
- AWS EC2 infrastructure template and an explicitly manual, OIDC-authenticated SSM deployment workflow for a configured account.

See [the deployment and operations runbook](docs/deployment.md) for the local monitoring commands, secure host preparation, CI/CD setup, cost caveats and recovery steps. The project is not hosted on AWS yet: provisioning and deployment require explicit account/domain configuration and cost approval.

## Phase 5 — Distributed systems lab

- Stateless API replicas and independently scalable booking-event workers from one Spring Boot artifact (shared transactional PostgreSQL; not database-per-service microservices).
- DNS-aware Nginx load balancing, stable shared JWT signing, worker outage/recovery and cross-replica booking concurrency checks.
- Kubernetes deployments, readiness/liveness probes, ClusterIP services and single-replica stateful dependencies with persistent volume claims.
- Terraform provisions the namespace and quota in a disposable local kind cluster, not AWS infrastructure. CI exercises real pod replacement and the multi-replica workload.
- [Distributed systems runbook](docs/distributed-systems.md): local scaling, controlled benchmark, fault injection, Terraform and Kubernetes commands.

## Roadmap

1. **Phase 1:** Search and route foundation.
2. **Phase 2 (implemented):** Authentication, per-service-date inventory, concurrent seat booking, cancellation, PNR and waitlist.
3. **Phase 3 (implemented):** Redis cache, Kafka events, background workers, retries and load tests.
4. **Phase 4:** Docker deployment readiness, AWS infrastructure and manual deployment workflow, observability and CI/CD (cloud execution pending configuration).
5. **Phase 5:** Independently scalable API and notification worker, load balancing, recovery tests, Kubernetes and Terraform local lab.

This project's initial architecture deliberately uses a modular monolith. Additional infrastructure is introduced only when we have a concrete problem to solve.
