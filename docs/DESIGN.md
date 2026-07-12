# Distributed Task Scheduler — 9-Phase Architecture

A single reference doc for the whole journey. Phase 1 is implemented end-to-end in this repo; Phases 2–9 are described with the same level of detail so you can execute (or discuss in interviews) each one confidently.

---

## Guiding principles

1. **DB is the source of truth until it can't be.** We keep job state in PostgreSQL through Phase 4. Redis and Kafka are *accelerators*, not stores.
2. **Every phase is additive.** No rewrites. The `JobHandler` SPI, the `jobs` table shape, and the `PENDING → RUNNING → SUCCESS/FAILED/DLQ` state machine stay stable throughout.
3. **Correctness before scale.** Idempotency keys, optimistic locking (`@Version`) and `FOR UPDATE SKIP LOCKED` come in *first*. Kafka comes in *last*.
4. **Observability from day one.** History table + Actuator now; Prometheus/Grafana in Phase 6.

---

## Phase 1 — Basic Scheduler (MVP) ✅ implemented

### Architecture

```
        ┌──────────────┐
Client ─▶│ REST API     │─┐
        └──────────────┘ │
                         ▼
                  ┌──────────────┐   poll (2s)   ┌────────────────┐
                  │ PostgreSQL   │──────────────▶│ JobPoller       │
                  │  jobs        │               │ (Spring @Sched) │
                  │  history     │◀──────────────│                 │
                  │  failed_jobs │   claim+write └────────┬───────┘
                  └──────────────┘                        │ submit
                                                          ▼
                                                 ┌────────────────┐
                                                 │ WorkerPool     │
                                                 │ (ThreadPool)   │
                                                 └────────┬───────┘
                                                          │
                                                          ▼
                                                 ┌────────────────┐
                                                 │ JobHandler     │
                                                 │ (LOG, HTTP...) │
                                                 └────────────────┘
```

### Data model (implemented)

| Table | Purpose |
|-------|---------|
| `users` | Auth |
| `jobs` | Job definitions + live state |
| `job_execution_history` | Append-only attempt log |
| `failed_jobs` | Dead-letter queue |

Key columns on `jobs`: `status`, `scheduled_at`, `attempt_count`, `max_attempts`, `retry_delay_sec`, `version` (optimistic lock), `locked_by`, `locked_until`.

### Critical query (poller)

```sql
SELECT * FROM jobs
 WHERE status='PENDING'
   AND (scheduled_at IS NULL OR scheduled_at <= now())
 ORDER BY COALESCE(scheduled_at, created_at)
 LIMIT :batch
 FOR UPDATE SKIP LOCKED;
```

`FOR UPDATE SKIP LOCKED` is the crucial primitive: multiple scheduler instances can poll the same table concurrently and never fight over rows. This is what lets Phase 3+ scale horizontally without changing the query.

### Interview talking points
- Why polling? Simpler than an in-JVM timer wheel, survives restarts, and is idempotent.
- Why JWT (stateless)? No session table, no sticky sessions when we scale API nodes.
- Why not `@Scheduled` per job? That's per-JVM; wouldn't survive a restart and can't be distributed.

---

## Phase 2 — Retry & Reliability ✅ implemented (baked into Phase 1)

The schema and code for this phase are already active. What Phase 2 formally *adds*:

- **Backoff schedule** (`app.retry.backoff-seconds: [10, 30, 60]`)
- **DLQ table** (`failed_jobs`)
- **Structured error capture** in `jobs.last_error` and `job_execution_history.error_message`

State machine:

```
PENDING ──claim──▶ RUNNING ──✓──▶ SUCCESS
                       │
                       ✗
                       ▼
                 attempt++, last_error saved
                       │
        attempt<max ◀──┴──▶ attempt==max
              │                    │
        scheduled_at +=            move row to failed_jobs
        backoff[attempt-1]         status = DLQ
              │
              ▼
           PENDING
```

### Design decisions
- **Exponential-ish, not exact exponential.** A fixed schedule is easier to reason about and tune than a formula.
- **DLQ as a separate table**, not just a status flag. Operators inspect/replay it independently, and it can be purged without touching live jobs.
- **`last_error` truncated to 4KB** to keep rows small.

---

## Phase 3 — Worker System

Move execution out of the scheduler process.

```
┌──────────────┐   claim   ┌────────────┐    push    ┌──────────┐
│ Scheduler    │──────────▶│ jobs table │───────────▶│ In-DB    │
│ (poller)     │           │ status=Q'd │            │ queue    │
└──────────────┘           └────────────┘            └────┬─────┘
                                                          │ pull
                                              ┌───────────┼───────────┐
                                              ▼           ▼           ▼
                                         ┌────────┐  ┌────────┐  ┌────────┐
                                         │Worker 1│  │Worker 2│  │Worker 3│
                                         └────────┘  └────────┘  └────────┘
```

### Changes
- Extract `worker/` package into its own Spring Boot module (`worker-service`). Same `JobHandler` SPI, same DB.
- Scheduler no longer calls `WorkerPool.submit()`; it just marks jobs `QUEUED` (new status). Workers poll `WHERE status='QUEUED'` with the same `SKIP LOCKED` trick.
- Introduce **heartbeat**: workers periodically UPDATE `locked_until` while running so a crashed worker's jobs can be reclaimed by another after the lease expires.

### Concurrency knobs
- Per-worker `pool-size` (thread count)
- Global fairness: use `ORDER BY priority DESC, scheduled_at ASC` (add `priority` column)

### Interview talking points
- **Producer/consumer through a DB is fine at moderate scale** (~thousands/sec). PG can absorb it.
- **Why lease-based locking?** Crashed workers must not leave jobs stuck in RUNNING forever.

---

## Phase 4 — Redis

Redis is introduced as a **coordination layer**, not as the primary store.

### Uses

| Use | Key | TTL |
|-----|-----|-----|
| Distributed lock for `claim()` | `lock:job:{id}` | 60s |
| Idempotency for `runNow` clicks | `idem:job:{id}:{version}` | 5m |
| Hot job metadata cache | `job:{id}` (Hash) | 10m |
| Rate limits per user | `ratelimit:user:{uid}` | 1m sliding |

### Implementation notes
- Use **Redisson** for `RLock` (fair, reentrant, TTL-based) rather than hand-rolling `SETNX + Lua`.
- Cache invalidation: write-through on any `JobService` mutation. On cache miss, load from DB and set TTL.
- **Do NOT use Redis as the queue itself yet** — that's Phase 5's job (Kafka).

### Failure modes to think about
- Redis down → fall back to DB-only coordination (system slows but keeps working). Never make Redis a hard dependency for correctness in this phase.

---

## Phase 5 — Kafka

Now execution flows through an event log instead of a DB poll.

```
┌───────────┐   produce   ┌─────────────────────┐   consume   ┌──────────┐
│ Scheduler │────────────▶│ Kafka topic         │────────────▶│ Workers  │
│ (poller)  │             │ scheduler.jobs.v1   │             │ (CG=wg1) │
└───────────┘             └─────────────────────┘             └──────────┘
                                                                    │
                          ┌─────────────────────┐                   │
                          │ scheduler.events.v1 │◀──────────────────┘
                          │ (outcomes)          │
                          └─────────────────────┘
```

### Topic design
- `scheduler.jobs.v1` — partitioned by `job_id % N`. Key = `job_id`. Guarantees ordering per-job.
- `scheduler.events.v1` — success/failure/retry events. Consumed by notifications (Phase 7) and dashboard (Phase 6).
- **DLQ topic** `scheduler.jobs.dlq.v1` for messages that fail schema validation.

### Consumer groups
- Workers form one consumer group so partitions are load-balanced across replicas.
- Notification service is a *separate* consumer group on `scheduler.events.v1` — same events, independent progress.

### Exactly-once? No — idempotent-once.
- Enable idempotent producer.
- Store consumed `offset` alongside job outcome in the DB in the same tx (outbox pattern in reverse).
- Handler execution is idempotent via `attempt_number` — replaying a message is safe.

### Interview talking points
- **Why Kafka over RabbitMQ/SQS?** Replayability, high throughput, and multiple independent consumers of the same event stream.
- **Ordering vs parallelism trade-off:** partition by `job_id` for per-job ordering; increase partition count for parallelism.

---

## Phase 6 — Monitoring Dashboard

### Metrics (Micrometer → Prometheus → Grafana)

| Metric | Type | Labels |
|--------|------|--------|
| `scheduler_jobs_total`         | counter | `status` |
| `scheduler_job_duration_ms`    | histogram | `job_type`, `status` |
| `scheduler_queue_depth`        | gauge | (pending jobs) |
| `scheduler_workers_active`     | gauge | `node` |
| `scheduler_retries_total`      | counter | `job_type` |
| `scheduler_dlq_total`          | counter | `job_type` |

### Dashboard tiles
- Running vs pending vs failed (last hour, last 24h)
- P50/P95/P99 execution latency per `job_type`
- Success rate (rolling 5m)
- DLQ size + rate of new arrivals
- Worker heartbeat freshness

### API endpoints
Extend `/api/stats` with:
- `GET /api/stats/timeseries?metric=throughput&from=&to=` — hourly buckets
- `GET /api/stats/workers` — per-worker snapshot from Redis

---

## Phase 7 — Notifications

Event-driven; **do not** call notifications synchronously from the execution path.

```
Worker ──outcome event──▶ Kafka(scheduler.events.v1)
                                   │
                                   ▼
                          NotificationService
                          ├─ Email (SES / SMTP)
                          ├─ Webhook (user-registered URL)
                          └─ Slack (optional)
```

### Rules
- User sets preferences (`notify_on_success`, `notify_on_fail`, `notify_on_retry_after_n`).
- **Deduplicate** with a Redis SETNX on `notif:{jobId}:{attempt}:{channel}` — protects against Kafka replays.
- Webhook delivery gets its own retry policy (jobs about jobs 🙂).

---

## Phase 8 — Production

### Deployment topology (AWS)
```
Route53 ─▶ ALB ─▶ EC2 (API + Scheduler)         ─▶ RDS Postgres (Multi-AZ)
                    │
                    └─▶ EC2 (Workers, ASG)       ─▶ ElastiCache Redis
                                                 ─▶ MSK (Kafka)
                                                 ─▶ SES (email)
                                                 ─▶ CloudWatch (logs, metrics)
```

### CI/CD (GitHub Actions)
1. **Test** — `mvn verify` on every PR
2. **Build image** — `docker build`, push to ECR with SHA tag
3. **Deploy** — Elastic Beanstalk deploy on `main` merge, blue/green
4. **Migrate** — Flyway runs at boot; failure = deploy fails cleanly

### Secrets
- `APP_JWT_SECRET`, DB creds, Kafka creds → AWS Secrets Manager, injected via env

### Alarms
- API 5xx > 1% for 5m
- DLQ growth > N/min
- Worker heartbeat gap > 60s
- RDS CPU > 80%

---

## Phase 9 — Microservices (optional)

The package boundaries in Phase 1 were chosen to make this split painless:

| Package (now) | Service (later) | Owns |
|--------------|-----------------|------|
| `controller`, `security`, `service/AuthService`, `service/JobService` | **api-service** | User-facing REST, auth |
| `scheduler`, `service/JobExecutionService::claim` | **scheduler-service** | Polls DB, emits `scheduler.jobs` |
| `worker`, handlers | **worker-service** | Consumes `scheduler.jobs`, runs handlers |
| (new) | **notification-service** | Consumes `scheduler.events`, dispatches emails/webhooks |

### Service boundaries
- **Sync (HTTP):** only the API service is externally reachable.
- **Async (Kafka):** scheduler ↔ workers ↔ notifications communicate exclusively via topics.
- **Shared DB is banished:** each service gets its own schema; cross-service reads happen via events, not JOINs.

### What you'll be asked in interviews
- "Why not one monolith?" — Independent scaling of workers (heavy) vs API (light).
- "How do you avoid distributed transactions?" — Outbox pattern: write DB + insert into `outbox` table in one tx, relayer publishes to Kafka.
- "How do you version events?" — Topic name suffix (`v1`, `v2`) + schema registry.

---

## DB evolution summary

| Phase | Tables added |
|------:|--------------|
| 1 | `users`, `jobs`, `job_execution_history`, `failed_jobs` |
| 3 | `worker_nodes` (heartbeats) |
| 5 | `outbox` (Kafka relay), `event_offsets` |
| 6 | `metrics_snapshots` (optional; usually Prometheus) |
| 7 | `notifications`, `notification_preferences` |

---

## Cheat sheet: what to say in an interview

- "It's a **polling scheduler with a pluggable handler SPI**. State lives in Postgres; `FOR UPDATE SKIP LOCKED` lets me scale schedulers horizontally with zero coordination."
- "Retries use a **fixed backoff schedule with a DLQ**. Retries are just re-scheduled rows — nothing exotic."
- "Workers are **decoupled through a stable `JobHandler` interface**, so moving them behind a queue in Phase 3 and Kafka in Phase 5 doesn't touch handler code."
- "Redis is **coordination only** — distributed locks and hot metadata cache. It's never the source of truth."
- "Events are on Kafka with **partition-by-job-id for per-job ordering** and multiple consumer groups for workers vs notifications."
- "Notifications are **async and idempotent** — deduplicated in Redis so Kafka replays don't spam users."
