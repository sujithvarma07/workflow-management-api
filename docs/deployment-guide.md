# Deployment Guide

## Running locally without Docker

The `dev` profile (default) needs no external services - an in-memory H2
database, and the RabbitMQ/Redis connection beans are created but never
actually used unless something tries to publish/consume a message or hit
the cache (and the `dev`/`test` cache manager is in-memory anyway, see
`docs/reliability-report.md` and `docs/performance-report.md`). Just:

```bash
mvn spring-boot:run
```

## Running locally with Docker Compose

`docker-compose.yml` brings up the app alongside real Postgres, RabbitMQ,
and Redis instances, under the `postgres` Spring profile. Copy `.env.example`
to `.env` and fill in real values first - `.env` is gitignored and must
never be committed:

```bash
cp .env.example .env
# edit .env with real values, especially JWT_SECRET and the DB/RabbitMQ passwords
docker compose up --build
```

The app becomes reachable at `http://localhost:8080` once the healthchecks
on `postgres`, `rabbitmq`, and `redis` pass (Compose's `depends_on:
condition: service_healthy` waits for this). RabbitMQ's management UI is at
`http://localhost:15672` with the credentials from `.env`.

This stack has not been run end-to-end in the environment this project was
built in (no Docker runtime reachable there); it's written against each
image's documented configuration and the application's own documented
environment variables (`application.yml`), not verified by actually
starting it. See `docs/reliability-report.md` for the same caveat applied
to the RabbitMQ/Redis/external-API code itself.

## Building a standalone image

```bash
docker build -t workflow-management-api:latest .
docker run --rm -p 8080:8080 \
  -e SPRING_PROFILES_ACTIVE=postgres \
  -e DB_HOST=... -e DB_PORT=5432 -e DB_NAME=... -e DB_USERNAME=... -e DB_PASSWORD=... \
  -e RABBITMQ_HOST=... -e RABBITMQ_PORT=5672 -e RABBITMQ_USERNAME=... -e RABBITMQ_PASSWORD=... \
  -e REDIS_HOST=... -e REDIS_PORT=6379 \
  -e JWT_SECRET=... \
  -e ADMIN_BOOTSTRAP_USERNAME=... -e ADMIN_BOOTSTRAP_EMAIL=... -e ADMIN_BOOTSTRAP_PASSWORD=... \
  -e EXTERNAL_API_BASE_URL=... \
  workflow-management-api:latest
```

The image is a multi-stage build (`Dockerfile`): Maven/JDK only exist in
the build stage, and the runtime stage is a plain JRE image running the
built jar as a dedicated non-root user.

## Production readiness checklist

What's already in place, and what's explicitly still a gap:

- [x] No secret has a default value anywhere a real deployment would use it
      (`JWT_SECRET`, `DB_PASSWORD`, `ADMIN_BOOTSTRAP_PASSWORD`,
      `RABBITMQ_PASSWORD`, `EXTERNAL_API_BASE_URL`, etc. - all required,
      none defaulted, in the `postgres` profile).
- [x] Liveness/readiness probes (`/actuator/health/liveness`,
      `/actuator/health/readiness`) for a container orchestrator to use.
- [x] Connection pool sized and bounded (HikariCP), async job execution
      bounded (a fixed-size thread pool, not Spring's unbounded default).
- [x] Structured logging with correlation IDs for tracing a request across
      log lines (and across services, if the caller forwards the same
      header).
- [ ] **Database migrations.** `ddl-auto: validate` on the `postgres`
      profile assumes the schema already exists and matches - there is no
      Flyway/Liquibase migration set in this project yet to actually create
      or evolve that schema (including the indexes added in
      `docs/performance-report.md`). This needs to exist before a real
      Postgres deployment.
- [ ] **TLS termination.** This app expects to sit behind a reverse proxy
      or load balancer that terminates TLS; it doesn't do so itself.
- [ ] **Centralized log/metric shipping.** Logs currently go to stdout in a
      structured console pattern; nothing ships them anywhere, and
      `/actuator/metrics` is exposed but nothing scrapes it. Wiring either
      up is infrastructure outside this application's own code.
- [ ] **Load testing.** Noted in `docs/performance-report.md` - no load
      test has actually been run against this application in any
      environment.
