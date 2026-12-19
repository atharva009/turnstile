# FRICTIONAL Log

Process log for Turnstile. Each entry records something unexpected, a constraint, or a decision point, separating what tools produced from what I decided and verified.

## Entry template

- **Date:**
- **What I tried and expected:**
- **What happened:**
- **What I did next:**
- **Who contributed what:**
- **What I understand now:**
- **Evidence:**

## Entries

### 2026-12-18 — Environment drift: JDK 22/23 instead of JDK 21

- **Date:** 2026-12-18
- **What I tried and expected:** Checked the local build environment before scaffolding Turnstile, expecting JDK 21 to be the active runtime for both the shell and Maven.
- **What happened:** The default Java version on the machine was JDK 22, and Maven was running on JDK 23.
- **What I did next:** Installed JDK 21 and pinned the Maven build to require Java 21 using the Maven Enforcer plugin.
- **Who contributed what:** Claude Code ran the Phase 0 environment check and reported the mismatch; I ensured JDK 21 was used and enforced in the build.
- **What I understand now:** Having a newer JDK installed does not guarantee the build matches the target runtime (Java 21). Without an explicit enforcer rule, local runs and container runs can silently diverge on JDK version.
- **Evidence:** `pom.xml` (Java 21 enforcer configuration) and Phase 0 environment check output.

### 2026-12-18 — Stripe CLI auto-updated during version check

- **Date:** 2026-12-18
- **What I tried and expected:** Ran a version check on the Stripe CLI to record the installed version before Phase 0 scaffolding, expecting a read-only check.
- **What happened:** Checking the version triggered an auto-update of the Stripe CLI from `1.55.15` to `1.57.0`.
- **What I did next:** Turned off Stripe CLI auto-updates so the version stays pinned for future captures and runs.
- **Who contributed what:** Claude Code ran the version check that triggered the update; I disabled auto-update afterward.
- **What I understand now:** Even a supposedly read-only version command can mutate a tool when auto-update is enabled, which undermines reproducible local setups and version pinning.
- **Evidence:** Phase 0 environment check output showing `1.55.15` updating to `1.57.0`.

### 2026-12-18 — Replaced Testcontainers with embedded PostgreSQL for tests

- **Date:** 2026-12-18
- **What I tried and expected:** Planned in the initial Prompt 0 draft to use Testcontainers with `postgres:16.x` for integration tests, expecting tests to run cleanly anywhere Docker is installed.
- **What happened:** Reviewing the capstone submission rubric showed that Frictional's `--run` audits inside a container without Docker access, and skipped tests count as no validation. Docker-backed Testcontainers tests would fail or skip in that environment.
- **What I did next:** Switched the test database to Zonky's embedded PostgreSQL (`io.zonky.test`, PostgreSQL 16 binaries) so tests run offline against real Postgres without Docker. Kept Docker Compose (`postgres:16.16`) strictly for running the app locally. Recorded this in `docs/DECISIONS.md` (D8).
- **Who contributed what:** Claude flagged the Docker-in-container gap after reading the rubric and proposed embedded Postgres; I decided to switch; Claude Code implemented the scaffold update.
- **What I understand now:** Test tooling has to match the cleanest execution environment it will be audited in. H2 would have weakened Postgres-specific checks (such as locking and `ON CONFLICT`), while embedded Postgres preserves real PostgreSQL 16 behavior without requiring Docker.
- **Evidence:** `docs/DECISIONS.md` (D8), `pom.xml`, and `docker-compose.yml`.

### 2026-12-18 — Maven wrapper checksum failure without `unzip` (Phase 0b)

- **Date:** 2026-12-18
- **What I tried and expected:** Ran `./mvnw` inside the audit container image, expecting the committed Maven wrapper to verify and bootstrap Maven automatically.
- **What happened:** The audit container image did not have `unzip` installed. Without `unzip`, `mvnw` fell back from the `.zip` Maven distribution to the `.tar.gz` archive, which could not match the pinned `.zip` SHA-256 checksum, causing `./mvnw` to fail.
- **What I did next:** Installed `unzip` in the run-spec setup, listed `unzip` as a prerequisite in `README.md`, and logged the failure in `docs/AI-ERROR-LOG.md`.
- **Who contributed what:** Claude Code generated the Maven wrapper configuration during Phase 0; the failure surfaced during the Phase 0b container test; the prerequisite fix went into the run spec and `README.md`.
- **What I understand now:** Bootstrapping scripts can have hidden OS-level tool dependencies (`unzip`) whose fallback path breaks checksum pinning on a minimal Linux image. Testing inside the clean target image caught a failure that passed on my laptop.
- **Evidence:** `docs/AI-ERROR-LOG.md` (2026-12-18 Maven wrapper checksum entry) and `README.md`.

### 2026-12-18 — PostgreSQL `initdb` refused to run as root in the audit container

- **Date:** 2026-12-18
- **What I tried and expected:** Executed the embedded-PostgreSQL test suite inside the Linux audit container, expecting it to start Postgres and pass as it did locally.
- **What happened:** All tests failed because the container ran as `root`, and PostgreSQL's `initdb` refuses to initialize a cluster as `root`.
- **What I did next:** Updated the container execution step to drop privileges with `setpriv` and run the test suite as a non-root user.
- **Who contributed what:** Surfacing the failure happened during the audit-container run; I captured the non-root execution requirement in D8 and the run workflow.
- **What I understand now:** Embedded Postgres inherits real PostgreSQL runtime rules, including refusing `initdb` as `root`. A test harness running in CI or audit containers must run as a non-root user, not assume laptop permissions.
- **Evidence:** `docs/DECISIONS.md` (D8) and the container run command output.

### 2026-12-18 — Frictional network-off check failed on Docker Desktop

- **Date:** 2026-12-18
- **What I tried and expected:** Ran Frictional's built-in network-disabled audit check to prove the test suite passes offline with no Stripe or external network access.
- **What happened:** Frictional's network-off check failed on Docker Desktop.
- **What I did next:** Verified offline test execution manually instead of treating the failed check as skipped or assuming offline behavior worked.
- **Who contributed what:** Docker Desktop and Frictional caused the check limitation; I verified offline execution manually and kept this logged rather than hiding the failing check.
- **What I understand now:** Tooling failures in an automated auditor do not prove or disprove the property being tested—they have to be recorded transparently and backed by an explicit manual check of the same claim.
- **Evidence:** Manual offline test run output (to be linked once committed).

### 2026-12-18 — Settled design decisions D1–D8 before writing schema or code

- **Date:** 2026-12-18
- **What I tried and expected:** Extracted the existing Week 2 Boondoggle design and November film planning into `docs/design/DESIGN-CONTEXT.md` so Turnstile's schema and code would match what was actually decided.
- **What happened:** The extraction surfaced unresolved conflicts across older documents: the locked `livemode: true` text conflicted with test-mode `#5` (K1/K12); the Oct 23 `12 → 7` scope cut removed components C8–C12 while leaving `blocked`, `waiting`, `releasing`, and `bypass` states with no exits; the Nov 24 film brief added `2025-03-31.basil` renewal classification and different E1–E6 thresholds from the Oct 3 design (N1–N8); and Gru's Step 34 claim query ordered purchases by oldest `pending` row without checking `next_attempt_at <= now()`, allowing one backed-off purchase to stall other purchases for up to ~15 minutes.
- **What I did next:** Wrote decisions D1–D8 into `docs/DECISIONS.md`: amended `livemode` to match configured `turnstile.mode` (D1); stripped `blocked`/`releasing`/`bypass` and cut-component tables from the schema (D2); set retries to never exhaust, flagging `order service unreachable` at attempt ≥ 8 while keeping `status = 'pending'` (D3); replaced C9 manual release with documented SQL recovery (D4); dropped renewal classification and replaced E5 with a scope-allowlist test, noting the reversal from the Nov 24 film (D5); locked E1–E6 + E7 DB-kill + baseline/mutation checks (D6); fixed the claim query to filter for due head rows (D7); and confirmed stack, laptop hosting, and embedded Postgres (D8). Logged the Step 34 claim-query bug in `docs/AI-ERROR-LOG.md`.
- **Who contributed what:** Claude Code extracted `docs/design/DESIGN-CONTEXT.md` read-only from the older repo and corrected its own earlier "10-step plan" inventory error. Claude reviewed `DESIGN-CONTEXT.md`, corrected its earlier summary conflating the Boondoggle design with `2025-03-31.basil`, flagged the Step 34 claim-query stall and the #24 exhaustion hole, and drafted `DECISIONS.md`. I made the final calls for D1–D8.
- **What I understand now:** Scope cuts and unedited "locked" text silently leave broken invariants in a design (states with no exits, stale definitions, cross-purchase starvation in the claim query). Auditing the actual source record line-by-line before writing `V1__core.sql` caught those bugs before any implementation existed.
- **Evidence:** `docs/design/DESIGN-CONTEXT.md`, `docs/DECISIONS.md` (D1–D8), and `docs/AI-ERROR-LOG.md` (Step 34 claim-query entry).
