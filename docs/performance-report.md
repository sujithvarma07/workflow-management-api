# Week 4 Performance Report

Scope: identify and fix concrete performance issues in the existing codebase
rather than add new features. Three categories were looked at: N+1 queries,
missing indexes, and connection-pool sizing. Caching (the fourth lever) was
already addressed in Week 3 and is not repeated here beyond a cross-
reference.

## 1. N+1 queries on list endpoints

`TaskResponse`/`ApprovalResponse` are built by reading fields off LAZY
`@ManyToOne` associations (`Task.project`, `Approval.task`/`requestedBy`/
`decidedBy`). Before this week, every list endpoint that paginates
tasks or approvals (`GET /api/v1/tasks`, `GET /api/v1/approvals`, and their
project/status/task-filtered variants) fetched a page of rows in one query
and then lazily triggered one additional `SELECT` per *distinct* associated
entity not already in the persistence context while mapping each row to its
response DTO - for a page of 20 tasks spread across, say, 15 different
projects, that's 1 + 15 queries instead of 2.

Fixed with `@EntityGraph(attributePaths = ...)` on every paginated finder in
`TaskRepository` (`project`) and `ApprovalRepository` (`task`, `requestedBy`,
`decidedBy`), including an explicit override of the inherited
`findAll(Pageable)` so the unfiltered "list everything" path gets the same
fix - a query-method name doesn't exist for Spring Data to attach the
annotation to in that case, so it has to be declared directly. This turns
each of those endpoints into exactly one query (an outer join) regardless of
how many distinct projects/users the page's rows reference.

Single-resource endpoints (`GET /tasks/{id}`, `GET /approvals/{id}`) were
not touched - one row means at most one extra lookup per association,
which isn't worth the added query complexity, and `getById` on both is
already cached (Week 3) for the common case of repeated lookups of the
same id.

## 2. Missing indexes

No table other than the ones with an explicit unique constraint
(`project.name`, `app_user.username`/`email`, `project_member.(project_id,
user_id)`, `refresh_token.token_hash`) had any index before this week -
every foreign-key lookup and status filter was a full table scan once a
table grew past what fits in a buffer cache. Added via `@Table(indexes =
...)`, matched directly to the query methods that use each column:

- `task`: `project_id` alone, `(project_id, status)` together, `status`
  alone, and `due_date` (the overdue-count query filters on it).
- `approval`: `task_id` alone, `(task_id, status)` together, `status`
  alone.
- `assignment`: `task_id`, and `(task_id, user_id, active)` together - the
  three-column one backs `existsByTaskIdAndUserIdAndActiveTrue`, which runs
  on every task-status-change and approval-request request as part of
  `AuthorizationService`'s ownership check, making it one of the hottest
  queries in the whole API.
- `job`: `type`, `status`, and `(type, status)` together, for
  `JobServiceImpl.getAll`'s filtering.
- `audit_log`: `username`, `action`, and `timestamp`.
- `refresh_token`: `user_id` - backs the lookup done on every login (to
  enforce single-refresh-token rotation) and on account suspension
  (revoking every token for a user).

These are declared on the entities so they apply identically whichever
profile creates the schema - Hibernate's `ddl-auto: update` (dev) or
`create-drop` (test) picks them up automatically; a real migration tool
(Flyway/Liquibase) generating `CREATE INDEX` statements for the `postgres`
profile's `ddl-auto: validate` schema is listed as a known gap below.

## 3. Connection pooling

Already tuned in Week 1/2 for the `postgres` profile (HikariCP: max pool
size 20, min idle 5, 20s connection timeout, 5 minute idle timeout, 20
minute max lifetime, 30s leak-detection threshold) and left unchanged this
week - reviewed again here for completeness, and no issue was found. The
leak-detection threshold in particular is what would have surfaced a
connection genuinely being held too long, which the N+1 fix above
(replacing N+1 round trips with fewer, longer-lived connections per
request) makes slightly less likely to matter in the first place.

## 4. Caching (cross-reference)

Project/Task/User lookups by id are cached (`CacheConfig`, Week 3), which is
the other half of the "fewer round trips to the database" story - the fixes
in this report reduce the cost of a cache miss or of operations caching
doesn't cover (lists, not single-id lookups); caching reduces how often
those operations run at all for the hottest individual records.

## 5. What was not done, and why

- **No query execution plans were captured.** There is no running Postgres
  instance in this environment to run `EXPLAIN ANALYZE` against (the `dev`
  profile's H2 in-memory database doesn't reflect Postgres's planner or
  index usage). The fixes above are based on reading the generated SQL
  shape from the repository method signatures and entity mappings, not on
  measured query plans or timings - this is an analysis against the known
  cause of N+1 queries and the known effect of an index on an
  equality/range filter, not a benchmarked-before/after result. Treat the
  specific index list as a reviewed starting point, not a tuned one.
- **No load/throughput testing was run**, for the same reason Week 3's
  RabbitMQ/Redis/external-API code couldn't be live-tested - no JDK/Maven,
  no database, no broker reachable from this environment. A JMeter/Gatling
  pass against a real deployment is a reasonable next step, not something
  claimed here.
- **Schema migrations.** Indexes are currently applied by Hibernate's
  `ddl-auto`, which is fine for `dev`/`test` but is not how the `postgres`
  profile's schema is meant to evolve (`ddl-auto: validate` assumes the
  schema already matches). A production rollout of these indexes needs an
  actual Flyway/Liquibase migration, which is out of scope for this pass
  and flagged here as a gap rather than silently left for later.
