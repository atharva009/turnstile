# Turnstile card

## Purpose

Turnstile sits between Stripe and an order service for one-time purchases. It accepts Stripe webhooks, verifies each signature, stores every verified event exactly once before acknowledging it, and delivers each purchase's events to the order service in an order its audited lifecycle table allows: premature events are held until their predecessor is delivered, failed deliveries are retried with capped backoff without ever giving up, and sends are limited to R per second. Every rejected or held event keeps a reason in the database (`turnstile_record`).

## What it can verify

- That a webhook body was signed with the endpoint secret within 300 s and matches the configured mode (D1); anything else gets 400 and no row (IngestE3SignatureTest; RUN_LOG.md).
- That an event id is stored once: a duplicate POST writes nothing and changes nothing (D23; IngestE1Test, EndToEndTest).
- That an event belongs to a tagged one-time purchase (`turnstile_scope=one_time` on the PaymentIntent); untagged purchases are rejected 'purchase out of scope', and so is a later tagged PaymentIntent for a purchase already out of scope (D5, D21; IngestE5ScopeTest).
- That each delivery is a legal step from the purchase's current state in the audited table (advance or noop); otherwise the event is held (LifecycleExhaustiveTest; EndToEndTest, sampled).
- That at most one delivery per purchase is in flight (lease, fencing by claim_version) and that sends stay within R per trailing second at the send (D31; E6RateCapTest, SendLimiterTest).
- In the evidence: the final state per captured flow, legal delivery sequences, duplicate counts and the naive-baseline comparison (docs/evidence/SIMULATION.md, docs/evidence/BASELINE.md, docs/evidence/HONEST-RUN.md).

## What it cannot verify

- Whether the order service processes a delivery correctly: a 2xx means "received", not "processed"; deduplication by `X-Stripe-Event-Id` and treating noop deliveries as stale are the order service's job (D15).
- Whether the transition table matches Stripe on flows that were not captured (3D Secure, a decline with no retry, Checkout Sessions, refund and dispute together); the table is internally consistent on the captured flows only (validation-limits statement, docs/evidence/TRANSITIONS-CANDIDATE.md).
- Arrival times at the order service: the rate bound holds at the send; latency after the send is outside Turnstile (D31).
- Live-mode behaviour, long outages, and an order service's real capacity (R and T are placeholders, D30).
- Events that never reached it: there is no recovery replay from the Stripe Events API (D2 removed C11), and a verified body that is not a usable event is not stored (D24).

## Dependencies

- Runtime: JDK 21 (enforced by the build), Spring Boot 3.5.16, PostgreSQL 16 (docker compose for local runs; Flyway migrations `V1__core.sql`, `V2__raw_body.sql`), an order-service URL and a shared delivery secret when the worker is on.
- Build and tests: the Maven wrapper (Maven 3.9.16, needs `unzip` on a clean machine), embedded PostgreSQL 16 binaries (io.zonky) for tests, Python 3.10+ standard library for the scripts. No Docker and no network for the tests after the first build.
- Live evidence only: the Stripe CLI logged in to a test-mode sandbox, network, and Docker (capture and honest run, from a normal user terminal).
- Data: the committed fixtures `data/fixtures/stripe/` (capture `20261219-manual-1`) and the audited table `data/transitions/transitions.csv`.

## Commands (annotated)

```sh
# Clean-machine audit: Frictional copies the project into a fresh Linux
# container and follows frictional-run.json (setup with network on; tests
# offline as an unprivileged user). Needs Docker and Python 3.10+.
# Use a new --out folder each time; Frictional never overwrites a report.
python3.12 /tmp/frictional/frictional_cli.py audit . --run --out /tmp/frictional-report-<label>
```

```sh
# Offline tests for the capture scripts (signature check, sanitizer).
# Standard library only; no network, no Stripe account. Run anywhere.
python3.12 -m unittest discover -s scripts -p 'test_*.py'

# Stripe test-mode capture. Needs network and a Stripe CLI test-mode login.
# Run from a normal user terminal: from an automated agent's environment
# `stripe listen` could not connect to the local capture server.
scripts/capture/capture.sh <run_id>
# Counts for the raw run: deliveries, sig_valid, livemode, events per flow.
python3.12 scripts/capture/capture_summary.py data/private/captures/<run_id>

# Offline, always with the run id passed explicitly:
python3.12 scripts/capture/sanitize.py --run-id <run_id>           # raw -> fixtures
python3.12 scripts/capture/extract_sequences.py --run-id <run_id>  # per-purchase order
python3.12 scripts/capture/findings.py --run-id <run_id>           # counts and lists
python3.12 scripts/capture/append_run_log.py --run-id <run_id>     # RUN_LOG.md entry

# Candidate lifecycle table (offline, from the committed fixtures):
python3.12 scripts/lifecycle/derive_candidate.py --run-id <run_id>   # table, states, explanation
python3.12 scripts/lifecycle/simulate.py --flow F3 --order arrival  # one purchase, step by step
python3.12 scripts/lifecycle/permute.py                              # E2 + exhaustive; exit 1 on failure
python3.12 scripts/lifecycle/append_run_log.py --run-id <run_id>     # RUN_LOG.md entry

# C5 in Java (offline). Oracle export, then the build runs the differential test,
# Java E2 over every ordering of F1-F5, the mutation check and the loading tests.
python3.12 scripts/lifecycle/export_oracle.py                       # data/transitions/decide-oracle.json
JAVA_HOME="$(/usr/libexec/java_home -v 21)" ./mvnw -B verify       # Java tests on JDK 21
python3.12 -m unittest discover -s scripts -p 'test_*.py'          # includes the drift and oracle tests
python3.12 scripts/lifecycle/append_c5_log.py                       # RUN_LOG.md entry from the test reports

# Ingest path (offline; embedded PostgreSQL 16, no Docker). The build runs the
# schema test and E1, E3, E5, E7, 413, wrong-mode and sticky-admission tests.
JAVA_HOME="$(/usr/libexec/java_home -v 21)" ./mvnw -B verify
# Mutation check: remove ON CONFLICT (event_id) in a temp copy; E1 must fail.
JAVA_HOME="$(/usr/libexec/java_home -v 21)" scripts/mutation/run_mutations.sh
python3.12 scripts/ingest/append_m2_log.py                          # RUN_LOG.md entry

# Worker path (offline; embedded PostgreSQL 16, in-process stub order service).
# The build runs the claim fix, head-of-line, SKIP LOCKED, fencing, never-exhaust,
# sweeper and forwarder tests, E1 and sampled E2 end to end, E4, E6 (10 s) and the
# naive baseline. /usr/bin/time only records the run time for the log.
JAVA_HOME="$(/usr/libexec/java_home -v 21)" /usr/bin/time -p -o target/m4/verify-time.txt ./mvnw -B verify
# Mutations M1-M3 in temp copies: no ON CONFLICT (E1 fails), no claim due filter
# (claim test fails), a transition row deleted (E2 end to end fails).
JAVA_HOME="$(/usr/libexec/java_home -v 21)" scripts/mutation/run_mutations.sh
python3.12 scripts/m4/write_baseline.py                             # docs/evidence/BASELINE.md
python3.12 scripts/m4/append_m4_log.py                              # RUN_LOG.md entry

# E6, full 60 s (5 x R events/s; about 5 minutes; not in the suite). Laptop measurement.
JAVA_HOME="$(/usr/libexec/java_home -v 21)" scripts/e6/run_e6.sh 20 60

# Honest run: live, Stripe TEST mode. Needs a normal user terminal, network, Docker,
# a Stripe CLI test-mode login, JDK 21 and python3.12. New run id each time. Exits 0
# only if every gate and check passes; on a gate failure it stops, cleans up and still
# writes the report. --publish copies the report and transcript to docs/evidence/.
scripts/honest_run/honest_run.sh <run_id> [--publish]
# Its report generator, redactor and helpers are tested offline (synthetic data):
python3.12 -m unittest discover -s scripts -p 'test_*.py'

# Stub order service for a demo (one JDK-only file; the tests use the same class).
# The secret comes from the environment only and is never printed.
TURNSTILE_DELIVERY_SECRET=<same value as the app> \
  java src/test/java/io/github/atharva009/turnstile/stub/StubOrderService.java --port 8090 --mode none
```

```sh
# Ethics gate, honesty half: every number in README "How I validated it" and
# docs/ATTESTATION.md must cite a record file that contains it. Exit 1 on any FAIL.
python3.12 scripts/check-honesty.py

# Regenerate a finished honest run's report from its saved data (no Stripe call,
# nothing started) and copy it to docs/evidence/HONEST-RUN.md. Transcript and
# RUN_LOG.md are left unchanged.
scripts/honest_run/honest_run.sh --republish <run_id>
```

## What it produces

- `data/private/captures/<run_id>/` (gitignored): one JSON file per delivery (arrival number, UTC receive time, raw body in base64, the Stripe-Signature header with any whsec_ token redacted, sig_valid), `manifest.json`, `server.log`, `listen.log`, and `diag.txt` when a capture stops at the probe or preflight.
- `data/fixtures/stripe/<flow>/<NNNN>.json`: sanitized event JSON, numbered by arrival; `data/fixtures/stripe/preflight/`, `manifest.json` and `sequences.json`.
- `docs/evidence/SANITIZE-REPORT.md` (replaced paths, a secret-shape scan of the written fixtures, and an Accepted items section, D20), `docs/evidence/SEQUENCES.md`, `docs/evidence/FINDINGS.md`.
- One `RUN_LOG.md` entry per capture run.
- `data/transitions/transitions.candidate.csv` (state_before,event_type,state_after,kind,evidence,confidence), `data/transitions/states.json`, `docs/evidence/TRANSITIONS-CANDIDATE.md`; candidate only, not the final table.
- `docs/evidence/SIMULATION.md` and `data/transitions/simulation-summary.json`: permutation results (E2 and exhaustive), table row counts (observed, inferred, added by a decision), the observed-rows-only exhaustive results, and the validation-limits statement (D18); plus one `RUN_LOG.md` entry per simulation run.
- Rows added by Step 21 audit decisions carry `confidence=inferred` and `evidence=decision:D<n>`; each has a synthetic (not captured) test in `scripts/lifecycle/test_lifecycle.py`.
- `data/transitions/transitions.csv`: the audited table, promoted by Atharva by copying the candidate; no script writes it. The build copies it and `states.json` onto the classpath as `turnstile/transitions.csv` and `turnstile/states.json`.
- `data/transitions/decide-oracle.json`: the decision for every state × fixture event type (plus one unknown type), exported from `transitions.csv`.
- `target/lifecycle-e2-java.json` (build output, not committed): Java E2 counts per flow, the mutation result and the CSV sha256 before and after.
- C5 (`io.github.atharva009.turnstile.lifecycle.Lifecycle`): `decide(state, eventType)` returns `Advance(nextState)`, `Noop` or `Hold`. The table loads at startup; an invalid table fails startup naming the row.
- `POST /webhooks/stripe` responses: 413 (body over 512 KB, before any DB work), 400 (bad signature, timestamp outside 300 s or missing header; no row), 200 (inserted, including rejection rows, after commit), 200 (duplicate event_id; nothing written), 200 (wrong mode, after the 'wrong mode' row commits), 500 (commit or storage failure; never 4xx or 200).
- PostgreSQL tables `purchases` and `event_queue` (V1__core.sql) and the view `turnstile_record` (rows with a reason).
- `target/mutation-results.txt` (build output): the mutation script's result lines.
- `V2__raw_body.sql`: `event_queue.raw_body` (bytea), the event body exactly as received; C7 forwards it (the `payload` column is jsonb, which does not keep the original bytes).
- Deliveries to the order service (C7): `POST <TURNSTILE_ORDER_SERVICE_URL>` with the original Stripe JSON bytes, `X-Stripe-Event-Id`, and `X-Turnstile-Signature: t=<unix seconds>,v1=<hex HMAC-SHA256 over "{t}.{event_id}.{raw_body}">`, signed again on every attempt. Timeout T; redirects are not followed (3xx = fail). Outcomes: ok (2xx), fail(status), timeout, conn_error. (D2 removed the bypass delivery mode, so the design's `X-Turnstile-Delivery` header and its `delivery_mode` term are not sent.)
- `event_queue` row changes by the worker: `delivered` + `delivered_at` on ok; `attempt + 1` and `next_attempt_at` = now + backoff on a failure (reason `order service unreachable` from attempt 8, status stays `pending`); `held` with `premature: awaiting predecessor` (lifecycle hold) or `purchase never admitted` (purchase not admitted yet); the H sweeper's `unplaceable: machine suspect` / `purchase never admitted`.
- `purchases.current_state` advanced by the outcome transaction; lease columns (`claimed_by`, `lease_expires_at`, `claim_version`) set by the claim and cleared by the outcome.
- Counter `worker.lease_lost` (Micrometer; not exposed over HTTP, only `health` is). Warning logs: `order service unreachable: ...` (attempt >= 8), `unplaceable: machine suspect: ...` (sweeper), `lease lost on purchase ...`.
- Honest run (`scripts/honest_run/honest_run.sh <run_id>`): `reports/honest-run-<run_id>.md` (phase gates, flows, break attempts a-e, plausibility audit with PASS/FAIL and numbers, metric readout, and a "What the machine could not know" section marked as a draft for Atharva) and `reports/honest-run-<run_id>-terminal.txt` (redacted transcript), both gitignored; with `--publish`, `docs/evidence/HONEST-RUN.md` and `docs/evidence/HONEST-RUN-TERMINAL.md`; one `RUN_LOG.md` entry per run (pass or fail); run data in `data/private/honest-runs/<run_id>/` (gitignored): `meta.json`, `phases.jsonl`, `db.json` (export of `event_queue` and `purchases`), `stub-deliveries.jsonl`, `app.log` and `listen.log` and `stub.log` (redacted), `access/access.log` (Tomcat access log: method, path, status, microseconds), `manifest.json`, `b1.json`, `breaks.jsonl`, `settle.json`, `summary.json`.
- Worker DEBUG log line per send, off by default: `send event=<id> nanos=<System.nanoTime()>` (logger `io.github.atharva009.turnstile.worker.sends`); the honest run enables it to count sends per 1-s window.
- `target/m4/*.json` (build output): E1/E2 end-to-end and naive-baseline counts, E4 latency percentiles and E6 window counts (laptop measurements, with the machine); `docs/evidence/BASELINE.md` (from `write_baseline.py`).

## Notes for the order service and operators

- Full vs partial refund details stay in the payload for the order service to interpret: the lifecycle has one coarse `refunded` state. (D10)
- The `order service unreachable` reason is kept as history when the row eventually reaches `delivered`. Queries for currently stuck rows must filter `status <> 'delivered'`. (D19)
- `repend` keeps a row's reason as history, so `turnstile_record` (rows with a reason) also lists rows that were held and later released or delivered. Rows that are still stuck are the ones with `status = 'held'` (or `pending` with `order service unreachable`). (D22)
- The order service must verify `X-Turnstile-Signature` (HMAC-SHA256 over `"{t}.{event_id}.{raw_body}"` with the delivery secret, timestamp tolerance, any matching `v1`) and deduplicate by `X-Stripe-Event-Id`. A 2xx means "received", not "processed".
- Turnstile sends at most R per second (D31): a send limiter shared by all worker threads, immediately before each HTTP call, admits at most R sends in any trailing second, so every half-open 1-second window [t, t + 1 s) holds at most R sends. The token bucket before each claim paces at `turnstile.worker.rate-margin` x R (default 0.9) as headroom, which caps throughput at 0.9 x R deliveries per second. E6 is measured at the send; the 60 s run on 2026-12-19 (`scripts/e6/run_e6.sh 20 60`, laptop measurement) gave sends max 20, stub arrivals max 20, token grants max 18 per half-open 1-second window (RUN_LOG.md).

## Failure modes

### Drift: run-spec source locators

frictional-run.json cites README line numbers, so editing the README without updating the spec makes those citations point at the wrong lines.

### Drift: candidate vs audited table

If the generator's output (`transitions.candidate.csv`) changes after an audit, `transitions.csv` no longer reflects what the generator proposes. Caught by the drift test (`scripts/lifecycle/test_drift.py`). Recovery: re-audit, then re-promote by copying the candidate to `transitions.csv` in a separate commit.

### Drift: evidence vs code and documents

A generated evidence file can fall behind the code that produces it, and a document can fall behind its evidence. Caught by: `test_oracle.py` (decide-oracle.json stale against transitions.csv), the drift test (above), `scripts/check-honesty.py` (a number in README "How I validated it" or docs/ATTESTATION.md that is not in its cited record), and the honest-run report, which names every source file. Recovery: rerun the generator named at the top of the evidence file (or `honest_run.sh --republish <run_id>` for a report), never hand-edit it.

### Contract violation

If the order service treats a noop delivery (e.g. a decline from a failed attempt delivered after the purchase is paid) as a state change, it violates Turnstile's delivery contract and can mark a paid order as failed; noop deliveries are stale information. (D15)

### Known limitation: decline with no retry (abandoned purchase)

A decline with no retry (abandoned purchase) was not captured. If Stripe sends `charge.updated` for a failed charge, it would stay held in `payment_failed` and become "unplaceable: machine suspect" after H. Whether Stripe sends it is not determined from the capture. (D11)

### Known limitation: refund and dispute together

The transition table has no rows for compound refund-and-dispute events: `charge.dispute.*` arriving in `refunded`, and refund events arriving in `disputed`. Such an event stays held and becomes "unplaceable: machine suspect" after H. Recovery is the documented SQL re-queue under D4, after correcting the transition table. (D17)

### Signature secret misconfigured

If `STRIPE_WEBHOOK_SECRET` does not match the endpoint's signing secret, every event fails signature verification and gets 400; nothing is stored. Stripe retries the deliveries. Recovery: fix the secret; retried deliveries are then accepted. (DESIGN-CONTEXT section 10 plans for the worse case, that 4xx responses are not retried; no recovery replay is built.)

### Order service down

The head row of each affected purchase stays `pending` and is retried at 5 s x 2^attempt (+/- 20%, capped at 5 min); retries never exhaust. Later rows of the same purchase wait behind it (strict head-of-line); other purchases are not blocked. From attempt 8 the row's reason is `order service unreachable` and each further failure logs a warning. When the service is back, the row is delivered and keeps the reason as history (D3, D19). There is no alert component (D2): the warning log and `turnstile_record` are the signals.

### Lease lost

If a delivery outlives the lease L (for example a stalled connection), another worker can claim the same purchase and deliver the same event again. The first worker's outcome is then discarded (fenced by `claim_version`) and `worker.lease_lost` increments. A duplicate delivery is possible; the order service must deduplicate by `X-Stripe-Event-Id`. A dropped connection after the order service processed the event (outcome conn_error) also leads to a retry and a duplicate delivery.

### Known limitation: receiver-side rate

The rate bound holds at the send, not at the order service's arrival times. Latency after the send (network, scheduling, garbage collection on either side) can bring sends closer together on arrival, so the order service can count more than R arrivals in a 1-second window, and Turnstile cannot control that. Measured stub-side maximum per half-open 1-second window with R = 20: 20 in the D31 60 s run; 21 in the earlier D25 60 s run, which had no send limiter (RUN_LOG.md).

### Known limitation: R and T are placeholders

R = 20 deliveries per second and T = 2 s in `application.yml` are placeholders. They were not derived from the stub's saturation rate (the method in DESIGN-CONTEXT section 9) and say nothing about a real order service's capacity or latency. Set them for the actual order service. (D30)

### Known limitation: verified body that is not a usable event

A body with a valid signature that is not a usable event (not JSON, or missing `id`, `type`, `created` or `livemode`) gets 400 and no row. Stripe may not retry a 4xx, so such an event can be lost. (D24)

### Not implemented yet: 503 on shutdown

The design's 503 for requests during shutdown is not implemented yet. On shutdown the worker threads stop first (waiting up to T + commit budget for an in-flight delivery); an outcome that cannot commit leaves the row pending with its lease, and the row is retried after L.

### Missing or invalid configuration

Startup fails with a message naming the setting when: `turnstile.mode` is missing or invalid; `STRIPE_WEBHOOK_SECRET` is missing; the worker is enabled and `TURNSTILE_ORDER_SERVICE_URL` or `TURNSTILE_DELIVERY_SECRET` is missing; or the lease L is not greater than T + commit budget. The secrets are never logged.

### Database unavailable

If PostgreSQL is down or a commit fails, `POST /webhooks/stripe` answers 500 and stores nothing; it never answers 200 or 4xx for a storage failure, so Stripe retries the event later (E7: IngestE7DatabaseDownTest gave 500 once the database stopped; IngestE7CommitFailureTest gave 500 with 0 rows visible; RUN_LOG.md). The worker's claim and outcome transactions fail too; an outcome that cannot commit leaves the row pending under its lease, and it is retried after L once the database is back. Stripe retries for up to 3 days in live mode (DESIGN-CONTEXT section 10); an outage longer than that loses events, and no recovery replay is built (D2).
