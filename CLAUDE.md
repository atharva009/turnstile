# CLAUDE.md

## Executive summary

Not written yet.

## Required reads

Not written yet.

## Phase gates

Honest run (`scripts/honest_run/honest_run.sh <run_id> [--publish]`, Phase M5a). On any gate failure the script stops, stops everything it started (bounded), exports the database if it was up, writes the report with the failure and a RUN_LOG.md entry, runs `docker compose -p turnstile-honest-<run_id> down -v`, and exits non-zero. An interrupt (Ctrl-C/SIGINT, SIGTERM, SIGHUP; the wrapper forwards them to the run as SIGTERM) or an unexpected command failure takes the same path; the report's termination is `failed` or `interrupted (<signal>)`, with the last phase reached. The run's stdin is /dev/null (a command reading the terminal under job control hung run honest-2), and every external command that can block runs under a time limit with a progress line first. If the run's cleanup has not finished 420 s after a signal, the wrapper kills it and does a minimal cleanup itself.

1. Preflight: `scripts/check-privacy.sh` passes; Stripe CLI in TEST mode (`stripe get /v1/balance` gives livemode=false); Docker running; JDK 21; ports 18080/18090/55432 free (overridable: HONEST_APP_PORT, HONEST_STUB_PORT, HONEST_DB_PORT); no docker volume for the run's compose project; a fresh run id (checked by the wrapper before anything is written; a used run id exits 2 with no report).
2. Start: jar built; PostgreSQL up within 60 s (compose project `turnstile-honest-<run_id>`, fresh volume, generated password); webhook secret from `stripe listen --print-secret`; stub answers within 60 s; app health UP within 120 s; `stripe listen` prints Ready within 60 s.
3. Flows: `scripts/capture/run_flows.sh` (CAPTURE_DIR = the run dir) exits 0 and F1-F6 report outcome ok.
4. Breaks: each of a-d could be carried out (failure: no delivered F1 event to re-post, B1 not created, B1's first event not at attempt >= 1 within 120 s, stub not back within 60 s). Whether each gave the expected result is judged in the report, not at the gate.
5. Settle: no pending row and no lease within 300 s (HONEST_SETTLE_TIMEOUT).
6-9. On exit: `report.py` (audit, metrics, draft "could not know" section), `append_honest_log.py`, `docker compose down -v`, leftover-port check; `--publish` copies the report and transcript to docs/evidence/. Exit 0 only if every gate and check passes.

## Primary stored tools

- `scripts/check-privacy.sh`: privacy gate over tracked and staged files. Command, from the repository root:

  ```sh
  sh scripts/check-privacy.sh
  ```

- `frictional-run.json`: run spec the Frictional auditor follows in a fresh Linux container (setup with network, then tests offline as a non-root user). Command, from the repository root, with Frictional cloned to /tmp/frictional and a new output folder each time:

  ```sh
  python3.12 /tmp/frictional/frictional_cli.py audit . --run --out /tmp/frictional-report-<label>
  ```

- `scripts/capture/` (Phase 1, Stripe test-mode evidence). Standard library Python, run with `python3.12` locally; every step after the capture takes the run id explicitly, never "the latest" folder:
  - `capture.sh <run_id>`: one capture run (capture server on 127.0.0.1, `stripe listen --all-snapshot`, preflight event, `run_flows.sh`). Needs network and a Stripe test-mode login. **Must be run by Atharva from a normal user terminal**, not from Claude Code's environment, where `stripe listen` could not connect to the local capture server.
  - `capture_summary.py data/private/captures/<run_id>`: counts for a raw run (deliveries, sig_valid, livemode, events per flow, orphan keys).
  - `sanitize.py --run-id <run_id>`: raw run -> `data/fixtures/stripe/<flow>/<NNNN>.json`, report in `docs/evidence/SANITIZE-REPORT.md`.
  - `extract_sequences.py --run-id <run_id>`: `data/fixtures/stripe/sequences.json` and `docs/evidence/SEQUENCES.md`.
  - `findings.py --run-id <run_id> [--section <name>]`: `docs/evidence/FINDINGS.md`.
  - `append_run_log.py --run-id <run_id> [--note TEXT]`: one RUN_LOG.md entry.
- `scripts/lifecycle/` (Phase M3a, candidate lifecycle table). Offline, standard library Python; reads the committed fixtures only:
  - `derive_candidate.py --run-id <run_id>`: writes `data/transitions/transitions.candidate.csv`, `data/transitions/states.json` and `docs/evidence/TRANSITIONS-CANDIDATE.md`. The rows and state names are a proposal in the script; evidence and confidence are computed.
  - `simulate.py --flow <F1..F5> [--order arrival|created] [--table PATH]`: one purchase through the C5 semantics (advance, noop, hold; held events re-evaluated after every advance). Reads the audited `data/transitions/transitions.csv` by default; `--table data/transitions/transitions.candidate.csv` reads the candidate.
  - `permute.py [--seed N] [--table PATH]`: E2 and exhaustive orderings for F1-F5 (audited table by default); writes `docs/evidence/SIMULATION.md` and `data/transitions/simulation-summary.json`, including the table row counts, the observed-rows-only exhaustive results and the validation-limits statement (D18, built by `statement.py`, the same text as in TRANSITIONS-CANDIDATE.md). Exits 1 if any ordering fails.
  - `append_run_log.py --run-id <run_id>`: one RUN_LOG.md entry for a simulation run.
  - `export_oracle.py`: writes `data/transitions/decide-oracle.json`, the decision for every state × every fixture event type (plus one made-up unknown type) from a plain lookup on `transitions.csv`. Deterministic.
  - `test_drift.py`: fails unless `transitions.csv` equals `transitions.candidate.csv` byte for byte.
  - `test_oracle.py`: fails if `decide-oracle.json` is stale against `transitions.csv`.
  - `append_c5_log.py`: one RUN_LOG.md entry for a C5 (M3b) verification run, from the Maven surefire reports and `target/lifecycle-e2-java.json`.
- C5 in Java (Phase M3b): `io.github.atharva009.turnstile.lifecycle` (`Decision`, `TransitionTable`, `Lifecycle`). The build copies `data/transitions/transitions.csv` and `states.json` onto the classpath as `turnstile/transitions.csv` and `turnstile/states.json` (maven-resources-plugin, never into `src/`). Tests under `src/test/java/.../lifecycle/`: `LifecycleOracleTest` (differential test against `decide-oracle.json`), `LifecycleExhaustiveTest` (Java E2 over every ordering of F1-F5 plus an in-memory mutation; writes `target/lifecycle-e2-java.json`), `TransitionTableLoadingTest` (loading failures from temp files).
  - The candidate table is not the final table. Atharva audited it on 2026-12-19 (design Step 21; decisions D9-D20). Rows added by a decision live in `DECISION_ROWS` in `derive_candidate.py`, never as hand edits to the CSV, and carry `confidence=inferred`, `evidence=decision:D<n>`. Each needs a synthetic test plus a mutation check in `test_lifecycle.py`. Atharva promotes the audited table by copying transitions.candidate.csv to transitions.csv in a separate commit; no script writes transitions.csv.
- Ingest path (Phase M2): `src/main/resources/db/migration/V1__core.sql` (schema, D2-simplified) and `io.github.atharva009.turnstile.ingest` (C1 `StripeWebhookController` at POST /webhooks/stripe, `StripeSignatureVerifier`, C2 `PurchaseKeyResolver`, C3 `IngestService`/`IngestRepository` with the shared `repend`). Tests under `src/test/java/.../ingest/`: `SchemaMigrationTest`, `IngestE1Test`, `IngestE3SignatureTest`, `IngestE5ScopeTest` (also sticky admission and repend), `IngestResponseCodesTest` (413, wrong mode, unknown type, null key), `IngestE7DatabaseDownTest`, `IngestE7CommitFailureTest` (test-only failing transaction manager). Fixtures are replayed byte for byte, re-signed with a test secret.
- `scripts/mutation/run_mutations.sh`: copies the repo to a temp dir, removes `ON CONFLICT (event_id) DO NOTHING` with an inline patch, and expects `IngestE1Test` to fail (and to pass unmodified). Offline; writes `target/mutation-results.txt`.
- `scripts/ingest/append_m2_log.py`: one RUN_LOG.md entry for an ingest verification run, from the surefire reports and `target/mutation-results.txt`.
- Worker path (Phase M4): `io.github.atharva009.turnstile.worker`: `WorkerProperties` (`turnstile.worker.*`, validated at startup; L > T + commit budget; URL and delivery secret required when enabled), `WorkerRepository` (claim transaction with the D7 query and C5 inside it; fenced outcome transaction; `worker.lease_lost`), `Worker` (token bucket at rate-margin x R before every claim, thread pool), `SendLimiter` (at most R sends in any trailing 1 s, immediately before the HTTP call; D31), `Forwarder` (C7), `HoldSweeper` (H sweeper), `TokenBucket`, `DeliveryListener` (observer only; no bean in the app). `V2__raw_body.sql` adds `event_queue.raw_body`, which ingest fills and C7 forwards.
- `src/test/java/.../stub/StubOrderService.java`: the ONE stub order service (JDK only). Tests use it in-process; demo: `TURNSTILE_DELIVERY_SECRET=... java src/test/java/io/github/atharva009/turnstile/stub/StubOrderService.java --port 8090 --mode none`.
- Worker tests under `src/test/java/.../worker/`: `WorkerClaimTest` (claim fix, head-of-line; one worker thread), `WorkerRepositoryTest` (SKIP LOCKED, fencing, holds, repend, sweeper, backoff), `NeverExhaustTest`, `ForwarderTest`, `EndToEndTest` (E1, sampled E2), `NaiveBaselineTest`, `E4AckLatencyTest`, `E6RateCapTest`, `WorkerConfigStartupTests`. Shared inputs in `M4Inputs` (seed 20261219). Results in `target/m4/*.json`.
- `scripts/m4/write_baseline.py`: `docs/evidence/BASELINE.md` from `target/m4/{naive,turnstile}-e{1,2}.json`.
- `scripts/m4/append_m4_log.py`: one RUN_LOG.md entry for a worker verification run (surefire reports, `target/m4/`, `target/mutation-results.txt`).
- `scripts/e6/run_e6.sh [R] [seconds]`: E6 for 60 s by default (not in the suite; for the honest run).
- `scripts/mutation/run_mutations.sh` now also runs M2 (claim due filter removed -> `WorkerClaimTest` fails) and M3 (a transition row deleted from the temp copy's table -> `EndToEndTest` fails), and checks the working tree's `transitions.csv` sha256 before and after.
- Honest run (Phase M5a): `scripts/honest_run/honest_run.sh <run_id> [--publish]`. **Must be run by Atharva from a normal user terminal** (network, Docker, Stripe CLI test-mode login); Claude does not run it. Helpers: `scripts/honest_run/tools.py` (redact, sign, wrong-mode, note, b64decode, now-ms), `report.py` (report and `summary.json` from a run dir), `append_honest_log.py --run-id <run_id>` (RUN_LOG.md entry). Offline tests: `scripts/honest_run/test_honest_run.py` (synthetic run dirs; each plausibility check passes on a good state and fails on a planted bad one; the redactor masks whsec_/sk_/rk_/pk_ values and keeps prose prefixes).
- Python tests (offline; can run anywhere, including Claude Code's environment and the audit container):

  ```sh
  python3.12 -m unittest discover -s scripts -p 'test_*.py'
  ```

## Workflow

- Stripe capture (anything that uses `stripe listen`): Atharva runs `scripts/capture/capture.sh <run_id>` in a normal user terminal and reports the run id. Claude does not run the capture.
- After the capture, offline, with that run id passed explicitly: `sanitize.py`, `extract_sequences.py`, `findings.py`, `append_run_log.py`, then `sh scripts/check-privacy.sh`.
- Offline tests (Maven `./mvnw verify` on JDK 21 and the Python tests) can run anywhere. The Frictional container test is checked with the manual container method (network disconnected and confirmed off), because Frictional's own network-off check fails on Docker Desktop.
- Lifecycle candidate (offline, run id explicit): `derive_candidate.py`, then `permute.py`, then `append_run_log.py`. Mutation checks live in `scripts/lifecycle/test_lifecycle.py` and never edit the CSV on disk.
- Promotion: after an audit, Atharva copies `transitions.candidate.csv` to `transitions.csv` in a separate commit; then `export_oracle.py` regenerates `decide-oracle.json`. The drift test keeps the two tables equal.
- C5 verification: `./mvnw -B verify` (oracle, Java E2, mutation and loading tests), the Python tests (drift and oracle freshness), then `append_c5_log.py`.
- Ingest verification (M2): `./mvnw -B verify` (schema, E1, E3, E5, E7, 413, wrong mode, sticky admission), then `scripts/mutation/run_mutations.sh`, then `python3.12 scripts/ingest/append_m2_log.py`. Failure injection uses test-only configuration only; there is no failure switch in shipped code.
- Worker verification (M4): `/usr/bin/time -p -o target/m4/verify-time.txt ./mvnw -B verify`, then `scripts/mutation/run_mutations.sh`, then `python3.12 scripts/m4/write_baseline.py`, then `python3.12 scripts/m4/append_m4_log.py`. The worker is disabled (`turnstile.worker.enabled=false`) in the ingest and startup tests; worker tests set their own stub URL and test-only delivery secret.
- Honest run (M5a): Atharva runs `scripts/honest_run/honest_run.sh <run_id>` in a normal user terminal and reports the run id; the run writes its own report, transcript and RUN_LOG.md entry. Claude builds and tests the offline parts only (bash -n, `test_honest_run.py`) and never runs the live script, `stripe listen` or a Stripe API call.
- Other workflow: not written yet.

## Output contract

Not written yet.

## Verification checks

- `./mvnw verify` under JDK 21 passes.
- `python3.12 -m unittest discover -s scripts -p 'test_*.py'` passes.
- `sh scripts/check-privacy.sh` passes.
- Every `source` locator in `frictional-run.json` points at the README line that holds its command.
- Every number in `docs/evidence/` is produced by the script and command named in that file.
- `python3.12 scripts/lifecycle/permute.py` exits 0 (every E2 and exhaustive ordering of F1-F5 passes against the audited table).
- The drift test passes: `transitions.csv` equals `transitions.candidate.csv`.
- `LifecycleOracleTest` reports 0 mismatches over every oracle pair, and `test_oracle.py` passes.
- `LifecycleExhaustiveTest` per-flow counts equal the exhaustive counts in `data/transitions/simulation-summary.json`, and `transitions.csv` has the same sha256 before and after the run.
- Every decision row has a synthetic test that passes, and a mutation check showing that deleting the row makes it fail (`scripts/lifecycle/test_lifecycle.py`).
- `sanitize.py` re-runs leave the fixtures byte-identical; SANITIZE-REPORT.md shows 0 secret-shaped matches.
- E1: every F1-F5 event POSTed 3 times gives one row per event_id, all responses 200 (`IngestE1Test`).
- E3: tampered body, 301 s old timestamp and missing header give 400 and 0 rows; 300 s and a second non-matching v1 are accepted (`IngestE3SignatureTest`).
- E5: all 24 orderings of F6 end with every row rejected 'purchase out of scope', 0 pending, 0 held (`IngestE5ScopeTest`).
- E7: database unreachable gives 500; a commit failure gives 500 and 0 rows visible (`IngestE7*Test`).
- `scripts/mutation/run_mutations.sh` exits 0 (baseline passes; M1 ON CONFLICT, M2 claim due filter and M3 transition-row mutations are detected; the working tree's `transitions.csv` is unchanged).
- Claim fix: `WorkerClaimTest` delivers purchase B within 3 s while purchase A's head row is in backoff, and never claims A's later rows.
- E1 end to end: 96 POSTs (32 events x 3) give 32 unique side effects and 0 duplicate side effects at the stub (`EndToEndTest`).
- E2 end to end (sampled, 100 orderings per flow, seed 20261219): every ordering passes: legal delivery sequence, final state equals the reference, 0 held, 0 pending (`EndToEndTest`).
- E4: ack p99 < 1 s under a burst of 1,000 POSTs (`E4AckLatencyTest`; laptop measurement).
- E6 (10 s, R = 20, D31): Turnstile sends at most R per second: 0 dropped and at most R sends in every half-open 1-s window [t, t + 1 s) (`E6RateCapTest`, `SendLimiterTest`). Stub-side and token-side maxima are reported, not asserted (receiver-side counts include latency after the send).
- `docs/evidence/BASELINE.md` is regenerated by `scripts/m4/write_baseline.py` after the build.

## Logging rules

- In FRICTIONAL.md, name only tools that actually contributed to the work an entry describes.

## Stop conditions

- Stop if scripts/check-privacy.sh fails.
- Stop if the build is not running on JDK 21.
- Stop if the drift test fails; the table needs re-audit before any further work.
