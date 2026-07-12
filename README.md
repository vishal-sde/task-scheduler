# Distributed Task Scheduler

A Spring Boot job scheduler built as a staged learning project — see
[`docs/DESIGN.md`](docs/DESIGN.md) for the full 9-phase architecture and the
reasoning behind each decision.

**Status:** Phase 1 (MVP) complete. Phase 2 (retry & DLQ) complete, including
DLQ inspection/replay. Phases 3–9 are designed but not yet built.

## What's here

- User registration/login (JWT, stateless)
- Job CRUD, run-now, cancel
- One-shot scheduling (`scheduledAt`) — cron/recurring jobs are not yet implemented
- A DB-poller scheduler using `SELECT ... FOR UPDATE SKIP LOCKED`, so it's
  safe to run more than one scheduler instance against the same table
- An in-process worker pool (bounded thread pool, backpressure via
  `CallerRunsPolicy`) that executes jobs through a pluggable `JobHandler` SPI
- Retry with a configurable backoff schedule, moving exhausted jobs to a
  dead-letter table (`failed_jobs`)
- DLQ inspection (`GET /api/failed-jobs`) and replay
  (`POST /api/failed-jobs/{id}/replay`)
- Append-only execution history per job

## Running it

```bash
docker compose up --build
```

This starts MySQL, Redis (unused until Phase 4, harmless to run now), and the
app on `:8080`. Flyway runs the schema migration automatically on boot.

To run locally against your own MySQL instead, set `DB_URL`, `DB_USERNAME`,
`DB_PASSWORD`, and `APP_JWT_SECRET` as environment variables (see
`application.yml` for the full list of overridable settings) and run:

```bash
mvn spring-boot:run
```

Tests run against an in-memory H2 database and don't need Docker or MySQL:

```bash
mvn test
```

## ⚠️ Before you push this anywhere public

`application.yml` currently ships with a **real-looking default DB password**
and a hardcoded default JWT secret baked in as fallback values
(`${DB_PASSWORD:76952915}`, `${APP_JWT_SECRET:...}`). These are fine for
local dev against a throwaway MySQL container, but:

- If `76952915` is a password you use anywhere else, rotate it.
- Don't rely on the defaults in any shared or deployed environment — always
  set `DB_PASSWORD` and `APP_JWT_SECRET` explicitly via env vars there.
- Consider removing the default values from `application.yml` entirely (make
  them required, no fallback) so a misconfigured deploy fails loudly instead
  of silently running with a known secret.

## API overview

All endpoints except `/api/auth/**` and `/api/health` require
`Authorization: Bearer <jwt>`.

| Method | Path | Purpose |
|---|---|---|
| POST | `/api/auth/register` | Create a user, returns a JWT |
| POST | `/api/auth/login` | Returns a JWT |
| POST | `/api/jobs` | Create a job |
| GET | `/api/jobs` | List your jobs (paginated) |
| GET | `/api/jobs/{id}` | Get one job |
| PUT | `/api/jobs/{id}` | Edit a job (not while RUNNING) |
| DELETE | `/api/jobs/{id}` | Delete a job |
| POST | `/api/jobs/{id}/run` | Run immediately on the next poll tick |
| POST | `/api/jobs/{id}/cancel` | Cancel a pending/failed job |
| GET | `/api/jobs/{id}/history` | Paginated execution attempts |
| GET | `/api/failed-jobs` | List your DLQ'd jobs |
| POST | `/api/failed-jobs/{id}/replay` | Requeue a DLQ'd job for another attempt |

## Job lifecycle

```
PENDING ──claim──▶ RUNNING ──success──▶ SUCCESS
                      │
                      └─fail─▶ attempt < max_attempts ─▶ PENDING (backoff delay)
                               attempt == max_attempts ─▶ DLQ (failed_jobs row)
```

Replaying a DLQ entry resets `attempt_count` to 0, clears `last_error`, sets
`status = PENDING`, and removes the row from `failed_jobs`. If it fails again
it will earn a fresh DLQ entry — `failed_jobs` reflects jobs that are
*currently* dead, not a permanent audit log (that's what
`job_execution_history` is for).

## Job types (handlers)

New job types are added by dropping a `@Component implements JobHandler` —
`HandlerRegistry` auto-discovers it by `type()`. Currently registered:

- `LOG` — logs `payload.message`, always succeeds. Useful for demos/tests.
- `HTTP_CALL` — makes an HTTP request per the payload.

## Testing notes

- `JobExecutionServiceTest` covers the success path, the retry-with-backoff
  path, and full retry exhaustion into the DLQ.
- `DlqServiceTest` covers DLQ listing (scoped per-user), replay, replay of a
  job that's no longer in `DLQ` status, and replay across user boundaries.
- `AuthAndJobFlowTest` is an end-to-end HTTP test: register → create job →
  list → auth enforcement.
- Retry/DLQ tests use a test-only `AlwaysFailJobHandler`
  (`src/test/.../support/AlwaysFailJobHandler.java`, job type
  `ALWAYS_FAIL`) instead of relying on flaky external calls.

## What's next (Phase 3)

Extract the worker pool into its own process/module. The `WorkerPool` /
`JobHandler` boundary was deliberately kept stable so this is an extraction,
not a rewrite — see the Phase 3 section of `docs/DESIGN.md` for the planned
`QUEUED` status, heartbeat/lease mechanism, and `worker_nodes` table.
