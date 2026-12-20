# CLAUDE.md

## Executive summary

Turnstile is an inbound Stripe webhook gateway (Java 21, Spring Boot 3.5, PostgreSQL 16) built for a course project, by Atharva with Claude Code. It verifies each webhook's signature, stores every verified event once, acknowledges only after the commit, and delivers each one-time purchase's events to an order service in an order the audited lifecycle table allows, with holds, retries that never exhaust, fencing and a send-side rate limit. Everything is tested offline (embedded PostgreSQL, synthetic data, captured Stripe test-mode fixtures); live work against Stripe test mode is run by Atharva in a normal user terminal.

Your job in this repository: change code and documents only as asked, keep every number traceable to a generated file, never fabricate a result, and stop at the conditions below. Atharva commits; you never run a state-changing git command.

## Required reads

Read these, in this order, before changing anything:

1. This file.
2. `docs/DECISIONS.md`: decisions D1-D32 in Atharva's words. They override the design.
3. `docs/turnstile.card.md`: what Turnstile does, its commands, outputs, failure modes and limitations.
4. `README.md`: how to run, test and validate it; "How I validated it" is checked by the honesty gate.
5. `docs/design/DESIGN-CONTEXT.md`: the original design (extracted read-only); sections 4 (flow), 7 (state machine), 8 (claim, lease) and 9 (delivery).
6. `docs/AI-ERROR-LOG.md`: past AI errors and how each was caught. Do not repeat them.
7. `RUN_LOG.md`: the latest entries for the phase you are working on.
8. `docs/evidence/` for the evidence a task touches (SIMULATION.md, BASELINE.md, HONEST-RUN.md, TRANSITIONS-CANDIDATE.md).

Never read or modify `PREDICTIONS.md`. Never write `data/transitions/transitions.csv`.

## Phase gates

Each gate lists what must hold and what happens on failure.

Test phase (any change):

1. Build: `./mvnw -B verify` on JDK 21 passes. Failure path: stop; report the failing tests with their output; do not weaken an assertion to make it pass without Atharva's approval (see the E6 entry in docs/AI-ERROR-LOG.md).
2. Script tests: `python3.12 -m unittest discover -s scripts -p 'test_*.py'` passes. Failure path: stop and report.
3. Mutations: `scripts/mutation/run_mutations.sh` exits 0. Failure path: a mutation that is not detected means the test it targets no longer proves its claim; report it, do not edit the mutation.
4. Ethics gate: `sh scripts/check-privacy.sh` and `python3.12 scripts/check-honesty.py` pass. Failure path: stop; fix the leak or the unsourced number before anything else (lines beside an `[ATHARVA: …]` placeholder are reported, not filled).
5. Locators: every `source` in `frictional-run.json` points at the README line holding its command. Failure path: update `frictional-run.json`, re-check, report.

Honest run (`scripts/honest_run/honest_run.sh <run_id> [--publish]`, run by Atharva only). On any gate failure the script stops, stops everything it started (bounded), exports the database if it was up, writes the report with the failure and a RUN_LOG.md entry, runs `docker compose -p turnstile-honest-<run_id> down -v`, and exits non-zero. An interrupt (Ctrl-C/SIGINT, SIGTERM, SIGHUP; the wrapper forwards them to the run as SIGTERM) or an unexpected command failure takes the same path; the report's termination is `failed` or `interrupted (<signal>)`, with the last phase reached. The run's stdin is /dev/null and every external command that can block runs under a time limit with a progress line first. If the run's cleanup has not finished 420 s after a signal, the wrapper kills it and does a minimal cleanup itself.

1. Preflight: `scripts/check-privacy.sh` passes; Stripe CLI in TEST mode (`stripe get /v1/balance` gives livemode=false); Docker running; JDK 21; ports 18080/18090/55432 free (overridable: HONEST_APP_PORT, HONEST_STUB_PORT, HONEST_DB_PORT); no docker volume for the run's compose project; a fresh run id (checked by the wrapper before anything is written; a used run id exits 2 with no report).
2. Start: jar built; PostgreSQL up within 60 s (compose project `turnstile-honest-<run_id>`, fresh volume, generated password); webhook secret from `stripe listen --print-secret` within 30 s; stub answers within 60 s; app health UP within 120 s; `stripe listen` prints Ready within 60 s.
3. Flows: `scripts/capture/run_flows.sh` (CAPTURE_DIR = the run dir) exits 0 within 1200 s and F1-F6 report outcome ok.
4. Breaks: each of a-d could be carried out (failure: no delivered F1 event to re-post, B1 not created, B1's first event not at attempt >= 1 within 120 s, stub not back within 60 s). Whether each gave the expected result is judged in the report, not at the gate.
5. Settle: no pending row and no lease within 300 s (HONEST_SETTLE_TIMEOUT).
6-9. On exit: `report.py` (audit, metrics, draft "could not know" section), `append_honest_log.py`, `docker compose down -v`, leftover-port check; `--publish` copies the report and transcript to docs/evidence/. Exit 0 only if every gate and check passes.

Capture (`scripts/capture/capture.sh <run_id>`, run by Atharva only): exits 2 if the run dir exists or the Stripe CLI is not in test mode, 3 if `stripe listen` is not Ready within 60 s, 4 if the preflight event is not captured with a valid signature within 30 s, 5 if the capture server does not accept a TCP connection; each failure writes `diag.txt` where relevant.

## Primary stored tools

Run every command from the repository root.

- Build and Java tests (JDK 21; embedded PostgreSQL 16, no Docker):

  ```sh
  JAVA_HOME="$(/usr/libexec/java_home -v 21)" ./mvnw -B verify
  ```

- Script tests (offline, standard library Python; run anywhere, including this environment and the audit container):

  ```sh
  python3.12 -m unittest discover -s scripts -p 'test_*.py'
  ```

- Ethics gate, privacy half: `sh scripts/check-privacy.sh` (secret-shaped values, .env files, data/private in tracked or staged files).
- Ethics gate, honesty half: `python3.12 scripts/check-honesty.py` (every number in README.md "How I validated it", docs/ATTESTATION.md and docs/portfolio/CASE-STUDY.md cites a record file that contains it; `<!-- source: PATH -->` marks the source of a copied table; tests in `scripts/test_check_honesty.py`).
- Mutations: `scripts/mutation/run_mutations.sh` (M1 no `ON CONFLICT` -> IngestE1Test fails; M2 no claim due filter -> WorkerClaimTest fails; M3 a transition row deleted in a temp copy -> EndToEndTest fails; checks the working tree's transitions.csv sha256 before and after; writes `target/mutation-results.txt`).
- Frictional audit (Frictional cloned to /tmp/frictional; a new output folder each time):

  ```sh
  python3.12 /tmp/frictional/frictional_cli.py audit . --run --out /tmp/frictional-report-<label>
  ```

- Capture (Phase 1; Atharva only, normal terminal, network, Stripe test-mode login): `scripts/capture/capture.sh <run_id>`; then, offline and with the run id explicit: `python3.12 scripts/capture/capture_summary.py data/private/captures/<run_id>`, `python3.12 scripts/capture/sanitize.py --run-id <run_id>`, `python3.12 scripts/capture/extract_sequences.py --run-id <run_id>`, `python3.12 scripts/capture/findings.py --run-id <run_id> [--section <name>]`, `python3.12 scripts/capture/append_run_log.py --run-id <run_id> [--note TEXT]`.
- Lifecycle table (Phase M3a; offline, reads committed fixtures only): `python3.12 scripts/lifecycle/derive_candidate.py --run-id <run_id>` (candidate CSV, states.json, TRANSITIONS-CANDIDATE.md; decision rows live in `DECISION_ROWS`, never as hand edits), `python3.12 scripts/lifecycle/simulate.py --flow <F1..F5> [--order arrival|created] [--table PATH]`, `python3.12 scripts/lifecycle/permute.py [--seed N] [--table PATH]` (SIMULATION.md, simulation-summary.json; exits 1 if any ordering fails), `python3.12 scripts/lifecycle/append_run_log.py --run-id <run_id>`, `python3.12 scripts/lifecycle/export_oracle.py` (decide-oracle.json), `python3.12 scripts/lifecycle/append_c5_log.py`. Tests: `test_drift.py` (transitions.csv equals the candidate), `test_oracle.py` (oracle fresh), `test_lifecycle.py` (decision rows and their mutation checks).
- C5 in Java (Phase M3b): `io.github.atharva009.turnstile.lifecycle` (`Decision`, `TransitionTable`, `Lifecycle`); the build copies `data/transitions/transitions.csv` and `states.json` onto the classpath, never into `src/`. Tests: `LifecycleOracleTest`, `LifecycleExhaustiveTest`, `TransitionTableLoadingTest`.
- Ingest (Phase M2): `V1__core.sql`, `V2__raw_body.sql`; `io.github.atharva009.turnstile.ingest` (C1 `StripeWebhookController`, `StripeSignatureVerifier`, C2 `PurchaseKeyResolver`, C3 `IngestService`/`IngestRepository` with `repend`). Tests: `SchemaMigrationTest`, `IngestE1Test`, `IngestE3SignatureTest`, `IngestE5ScopeTest`, `IngestResponseCodesTest`, `IngestE7DatabaseDownTest`, `IngestE7CommitFailureTest`. Log: `python3.12 scripts/ingest/append_m2_log.py`.
- Worker (Phase M4): `io.github.atharva009.turnstile.worker` (`WorkerProperties`, `WorkerRepository`, `Worker`, `SendLimiter`, `TokenBucket`, `Forwarder`, `HoldSweeper`, `DeliveryListener`). Tests: `WorkerClaimTest`, `WorkerRepositoryTest`, `NeverExhaustTest`, `ForwarderTest`, `EndToEndTest`, `NaiveBaselineTest`, `E4AckLatencyTest`, `E6RateCapTest`, `SendLimiterTest`, `WorkerConfigStartupTests` (shared inputs in `M4Inputs`, seed 20261219). Evidence: `python3.12 scripts/m4/write_baseline.py` (BASELINE.md), `python3.12 scripts/m4/append_m4_log.py`, `scripts/e6/run_e6.sh [R] [seconds]` (60 s by default; not in the suite).
- Stub order service (one implementation, JDK only): `TURNSTILE_DELIVERY_SECRET=... java src/test/java/io/github/atharva009/turnstile/stub/StubOrderService.java --port 8090 --mode none [--record-file PATH]`.
- Honest run (Phase M5a; Atharva only): `scripts/honest_run/honest_run.sh <run_id> [--publish]`; `scripts/honest_run/honest_run.sh --republish <run_id>` regenerates the report from saved run data and copies it to docs/evidence/HONEST-RUN.md without any Stripe call (transcript and RUN_LOG.md unchanged). Helpers: `scripts/honest_run/tools.py`, `report.py`, `append_honest_log.py`, `append_build_log.py`; offline tests `scripts/honest_run/test_honest_run.py`.

## Workflow

1. Read the required reads. Restate the task's hard rules to yourself before the first tool call.
2. Stripe work (anything that uses `stripe listen` or a Stripe API call): Atharva runs it in a normal user terminal and reports the run id. You never run the capture, the honest run, `stripe listen` or a Stripe call; you build and test their offline parts (bash -n, unit tests with synthetic data, fake CLIs on PATH).
3. After a capture, offline, with the run id explicit: `sanitize.py`, `extract_sequences.py`, `findings.py`, `append_run_log.py`, then `sh scripts/check-privacy.sh`.
4. Lifecycle changes: `derive_candidate.py`, then `permute.py`, then `append_run_log.py`. Atharva audits the candidate and promotes it by copying `transitions.candidate.csv` to `transitions.csv` in a separate commit; then run `export_oracle.py`. Mutation checks never edit the CSV on disk.
5. Code changes: run the test-phase gates in order (build, script tests, mutations, ethics gate, locators); append one RUN_LOG.md entry with the phase's log script.
6. Failure injection uses test-only configuration; there is no failure switch in shipped code.
7. The Frictional container test is checked with the manual container method (network disconnected and confirmed off), because Frictional's own network-off check fails on Docker Desktop. Copy the repo into the container with `COPYFILE_DISABLE=1` so macOS adds no `._*` files.
8. Documents: copy numbers from generated files with their source path beside them; leave every `[ATHARVA: …]` placeholder exactly as it is; run `python3.12 scripts/check-honesty.py`.
9. Report, then stop. Atharva reviews and commits.

## Output contract

- Every number in a document, report or log is copied from a generated file, test report or script output, with its source path beside it. Missing evidence is written "not measured" or "not implemented yet"; never estimated.
- Laptop measurements are labelled "laptop measurement"; sampled results say "sampled"; claims are scoped to "in this capture" or "in these runs". No "always", "guarantees", "robust", "production-ready".
- Evidence files in `docs/evidence/` and RUN_LOG.md entries are written by scripts that name their own command; never hand-edit a generated file (fix the generator and regenerate).
- Human-only fields stay as visible placeholders: `[ATHARVA: …]` with a one-line prompt. Never fill them, never sign.
- No AI attribution lines, trailers or footers in commits, PRs or documents (naming tools in the AI Use Disclosure and in FRICTIONAL.md "Who contributed what" is required content).
- Secrets never appear in files, logs, transcripts or command lines; transcripts pass through `scripts/honest_run/tools.py redact`.
- Final reports to Atharva: what was done, every test result with its numbers, every mismatch or failure, and anything not finished.

## Verification checks

- `./mvnw -B verify` under JDK 21 passes.
- `python3.12 -m unittest discover -s scripts -p 'test_*.py'` passes.
- `sh scripts/check-privacy.sh` passes.
- `python3.12 scripts/check-honesty.py` passes (any FAIL beside an `[ATHARVA: …]` placeholder is reported).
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
- `scripts/mutation/run_mutations.sh` exits 0 (baseline passes; M1, M2 and M3 are detected; the working tree's `transitions.csv` is unchanged).
- Claim fix: `WorkerClaimTest` delivers purchase B within 3 s while purchase A's head row is in backoff, and never claims A's later rows.
- E1 end to end: 96 POSTs (32 events x 3) give 32 unique side effects and 0 duplicate side effects at the stub (`EndToEndTest`).
- E2 end to end (sampled, 100 orderings per flow, seed 20261219): every ordering passes: legal delivery sequence, final state equals the reference, 0 held, 0 pending (`EndToEndTest`).
- E4: ack p99 < 1 s under a burst of 1,000 POSTs (`E4AckLatencyTest`; laptop measurement).
- E6 (10 s, R = 20, D31): 0 dropped and at most R sends in every half-open 1-s window [t, t + 1 s) (`E6RateCapTest`, `SendLimiterTest`). Stub-side and token-side maxima are reported, not asserted.
- `docs/evidence/BASELINE.md` is regenerated by `scripts/m4/write_baseline.py` after the build.
- Honest-run offline tests pass (`scripts/honest_run/test_honest_run.py`), and `bash -n` passes on every shell script.

## Logging rules

- One RUN_LOG.md entry per verification run or live run, appended by the phase's log script (`append_run_log.py`, `append_c5_log.py`, `append_m2_log.py`, `append_m4_log.py`, `append_build_log.py`, `append_honest_log.py`). Never edit or delete an earlier entry, including FAIL entries; add a new one.
- Every AI error that reached a test, a run or a review goes into docs/AI-ERROR-LOG.md: tool, what it produced, what was wrong, how it was caught, fix. Facts only.
- Decisions go into docs/DECISIONS.md as D<n>, dated, in Atharva's words as given; record only what Atharva states.
- In FRICTIONAL.md, name every tool that contributed to the work an entry describes, including drafting. FRICTIONAL.md entries are Atharva's.

## Stop conditions

- Stop if `scripts/check-privacy.sh` fails.
- Stop if the build is not running on JDK 21.
- Stop if the drift test fails; the table needs re-audit before any further work.
- Stop before any state-changing git command; Atharva commits.
- Stop before running anything that calls Stripe (`stripe listen`, the capture, the honest run); hand it to Atharva.
- Stop and ask before changing an assertion, a threshold or a decision's effect to make a test pass.
- Stop at the end of each phase, after the report.
