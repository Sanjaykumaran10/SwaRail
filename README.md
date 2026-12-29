# SwaRail

SwaRail is an original train journey planner and reservation-system learning project, rebuilt from scratch using Java 21, Spring Boot, Hibernate, PostgreSQL and Angular. It is not associated with any real railway operator. All sample service names, numbers, capacities and timetables are fictional.

## Phase 1 — Train search and timetable

- Search direct daily services by boarding station, destination and departure date (Indian local time).
- Compare scheduled departure/arrival, journey duration and configured train capacity.
- Sort by departure time or duration and inspect a complete route timetable.
- PostgreSQL relational schema, Flyway migrations, JPQL projection queries, validated REST APIs, API documentation, and health endpoint.
- Overnight journey math handles day-two boarding correctly.
- Containerised local development, backend unit and PostgreSQL integration tests, and CI configuration.

**Not yet implemented:** real-time seat availability, sign-in, ticket booking, payments, waitlists, real railway data, or admin editing. Configured capacity is not availability. All demo services run daily.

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

Ports intentionally bind only to the local machine. Docker Compose creates and persists a PostgreSQL volume. Stop with `docker compose down`. Use `docker compose down -v` only if you intentionally want to delete local database data.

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

Visit http://localhost:4200. The Angular dev proxy forwards /api to the backend. Set DATABASE_URL, DATABASE_USER and DATABASE_PASSWORD environment variables to override local defaults. If you already run PostgreSQL on port 5432, stop that instance before using the Compose database, or use your existing instance and native steps.

## REST API

| Method | Path | Result |
|---|---|---|
| GET | /api/stations | Stations sorted by city |
| GET | /api/trains/search?from=SMVB&to=TUP&date=YYYY-MM-DD | Direct trains on the journey date |
| GET | /api/trains/SR101/stops | Full route, minutes from the service-date midnight |
| GET | /actuator/health | Service health |

Search example: choose tomorrow's date in IST, SMVB → TUP (Bengaluru to Tiruppur). Three fictional services should appear. Invalid stations, duplicate station choices and dates outside today + 90 days return 400. No direct trains returns an empty list.

## Tests

```bash
cd backend
mvn verify
```

The unit tests use a fixed clock. The integration tests use Testcontainers with a real PostgreSQL 17 instance and are skipped when Docker is unavailable. GitHub Actions runs the integration tests on an Ubuntu runner with Docker.

```bash
cd frontend
npm ci
npm run build
```

With the stack running, execute `python3 scripts/smoke.py` from the project root to check the live API against the demo timetable.

See [architecture notes](docs/architecture.md) for the domain model and Phase 2 plan.

## Roadmap

1. **Phase 1:** Search and route foundation.
2. **Phase 2:** Authentication, per-service-date inventory, concurrent seat booking, cancellation, PNR and waitlist.
3. **Phase 3:** Redis cache, Kafka events, background workers, retries and load tests.
4. **Phase 4:** Docker deployment, AWS, observability and CI/CD.
5. **Phase 5:** Measure bottlenecks and selectively introduce distributed services, Kubernetes and Terraform.

This project's initial architecture deliberately uses a modular monolith. Additional infrastructure is introduced only when we have a concrete problem to solve.
