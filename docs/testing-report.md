# Week 4 Testing Report

## What's covered

Week 2 already added `AuthorizationIntegrationTest`: a full `@SpringBootTest`
hitting real HTTP endpoints with real JWTs from real logins, covering
anonymous access, role-gated actions, both ownership rules (project
ownership, task assignment), and the self-approval rule.

Week 4 adds unit tests for the business logic that a full HTTP integration
test exercises only indirectly (through whatever specific scenario it
happens to drive), focused on the branching behavior the assignment and
code review flagged as worth locking down explicitly:

- `JwtServiceTest` — token issuance/parsing round-trips correctly, a token
  signed with a different key is rejected, an expired token is rejected, a
  malformed token is rejected, and a too-short signing key fails fast at
  construction rather than silently signing with a weak key.
- `ProjectServiceImplTest` — the case-insensitive duplicate-name check, the
  Week 2 auto-OWNER-membership fix (and that it's skipped correctly when
  there's no authenticated caller, e.g. a seeder or job creating a
  project).
- `TaskServiceImplTest` — the task status state machine: every documented
  legal transition, several illegal ones (including every attempted
  transition out of the terminal `DONE` state), and that moving to the
  same status is a no-op rather than an error.
- `ApprovalServiceImplTest` — approving actually moves the task to `DONE`
  and publishes the completion event (and manually evicts the task's cache
  entry, since that save bypasses `TaskServiceImpl`'s own `@CacheEvict` -
  see `docs/reliability-report.md`); rejecting does neither; self-approval
  is blocked; the ownership rule on who may request an approval (only an
  actively-assigned `DEVELOPER`, or any `ADMIN`/`MANAGER`) is enforced.
- `BulkTaskImportChunkServiceTest` — one failing item in a chunk doesn't
  stop the rest of the chunk, the per-item error message identifies which
  item failed and why, and the job's final status (`COMPLETED` vs.
  `COMPLETED_WITH_ERRORS`) matches whether anything actually failed.

All of these use Mockito (`@ExtendWith(MockitoExtension.class)`,
`@InjectMocks`) rather than a Spring context, so they run in milliseconds
and don't depend on H2, a security filter chain, or anything else being
wired up - appropriate for testing branching logic in one class in
isolation, as distinct from `AuthorizationIntegrationTest`'s job of testing
the whole stack wired together correctly.

JaCoCo (already configured in `pom.xml` from Week 1) generates a coverage
report under `target/site/jacoco/index.html` on every `mvn test` run.

## What's deliberately not covered

- **Controller-layer (`@WebMvcTest`) tests.** Every controller in this
  project uses method-level `@PreAuthorize`, which only takes effect with
  the full method-security configuration loaded - exercising that
  meaningfully from a `@WebMvcTest` slice would mean importing most of
  `SecurityConfig` anyway, at which point `AuthorizationIntegrationTest`'s
  full-stack approach already covers the same ground more realistically
  (real JWTs from real logins, not `@WithMockUser`). Request-body
  validation (`@Valid`/Bean Validation annotations) is exercised implicitly
  by `AuthorizationIntegrationTest`'s happy-path requests succeeding, but
  there's no dedicated test asserting a 400 on a specific invalid field -
  a reasonable next addition, not done here.
- **RabbitMQ/Redis/external-API behavior.** As documented in
  `docs/reliability-report.md`, there's no broker, cache, or reachable
  external endpoint in this environment, so `TaskCompletedMessageListener`,
  `DeadLetterReplayService`, and `ExternalNotificationClient`'s actual
  runtime behavior against real infrastructure remains unverified by any
  test - only by code review against each technology's documented
  contract.
- **Repository-layer tests (`@DataJpaTest`).** The new `@EntityGraph`
  annotations and `@Index` definitions added this week (see
  `docs/performance-report.md`) would ideally be verified against a real
  query plan or at least that the right number of SQL statements get
  issued (e.g. via a statement-count assertion). No JDK/Maven in this
  environment means none of this was actually run - like the schema and
  messaging code before it, it's written correctly against Spring Data
  JPA's documented behavior, not verified by executing it.
