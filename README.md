# Turnstile

Status: ingest, lifecycle and delivery implemented and tested offline; two live honest runs in Stripe test mode passed (see How I validated it). Not deployed anywhere; runs on a laptop.

## What it is (purpose)

Turnstile is an inbound Stripe webhook gateway in Java (Spring Boot, PostgreSQL) that verifies each webhook's signature, stores every verified event once (duplicates by event id are acknowledged and dropped) and acknowledges only after the commit. A worker then delivers each one-time purchase's events to an order service in an order the audited lifecycle table allows, holding premature events, retrying failed deliveries with backoff, and sending at most R deliveries per second.

## How to run it

Everything below runs from a fresh clone, with JDK 21 (the build fails on any other JDK). On macOS with several JDKs, select 21 first: `export JAVA_HOME="$(/usr/libexec/java_home -v 21)"`.

### Install

1. Install JDK 21 and `unzip` (the Maven wrapper checks the SHA-256 of the Maven zip it downloads and needs `unzip` to use it), and Python 3.10 or newer for the script tests. On Debian or Ubuntu:

   ```sh
   sudo apt-get install -y openjdk-21-jdk unzip python3
   git clone https://github.com/atharva009/turnstile turnstile
   cd turnstile
   ./mvnw -B verify
   ```

   The first `./mvnw -B verify` needs network: it downloads Maven 3.9.16 and every dependency, including the embedded PostgreSQL 16 binaries. After that, every test is offline.

2. To run it the way the course auditor does: [Frictional](https://github.com/nikbearbrown/frictional) copies the project into a fresh Linux container and follows `frictional-run.json` (needs Docker and Python 3.10+):

   ```sh
   git clone https://github.com/nikbearbrown/frictional /tmp/frictional
   python3.12 /tmp/frictional/frictional_cli.py audit . --run --out /tmp/frictional-report-<label>
   ```

   What `frictional-run.json` does inside the container (`eclipse-temurin` 21 JDK, pinned by digest):

   - Setup, network on:
     - installs `unzip` and `python3`: `apt-get install -y --no-install-recommends unzip python3`
     - creates an unprivileged user `builder` and gives it `/work`, because PostgreSQL's `initdb` refuses to run as root: `useradd --create-home builder && chown -R builder:builder /work`
     - as `builder`, runs `./mvnw -B -Dmaven.repo.local=/work/.m2repo verify` once, to download Maven, every plugin and dependency, and the PostgreSQL binaries into `/work`
   - Test, network off: as `builder`, `./mvnw -B -o -Dmaven.repo.local=/work/.m2repo verify`
   - Test, network off: as `builder`, the Python script tests: `python3 -m unittest discover -s scripts -p 'test_*.py'`

   Commands run as `builder` through `setpriv`, with `MAVEN_USER_HOME=/work/.mvnhome` so the Maven distribution the wrapper downloads also stays in `/work`.

### Usage

Which steps need what:

- Offline, anywhere (a terminal, a container, an automated agent's environment): building, all tests, the stub order service, the evidence scripts.
- Docker: the local PostgreSQL for running the app by hand; the honest run.
- Network and a Stripe CLI test-mode login, from a normal user terminal: the webhook capture and the honest run. From an automated agent's environment `stripe listen` could not reach local ports, so run these yourself.

Run the app against a local PostgreSQL (Docker):

```sh
cp .env.example .env          # then replace every placeholder
docker compose up -d          # PostgreSQL 16, bound to 127.0.0.1
set -a; . ./.env; set +a
./mvnw spring-boot:run        # POST /webhooks/stripe on port 8080; GET /actuator/health
docker compose down           # when done
```

With the worker on (the default), the app needs `TURNSTILE_ORDER_SERVICE_URL` and `TURNSTILE_DELIVERY_SECRET`; with `TURNSTILE_WORKER_ENABLED=false` it only ingests. See `.env.example` for every variable.

Run the stub order service (one JDK-only file; the tests use the same class in-process). It verifies `X-Turnstile-Signature`, records each delivery and serves counts at `GET /stats`:

```sh
TURNSTILE_DELIVERY_SECRET=<same value as the app> java src/test/java/io/github/atharva009/turnstile/stub/StubOrderService.java --port 8090 --mode none
```

`--mode` is one of `none`, `down` (503), `error500`, `slow` (waits `--slow-ms`, then answers), `drop_after_process`; `--record-file PATH` appends one JSON line per delivery.

Capture Stripe test-mode webhook evidence (network, Stripe CLI test-mode login, normal terminal), then turn it into committed fixtures and reports offline. Pick a new run id each time and pass it explicitly:

```sh
scripts/capture/capture.sh <run_id>
python3.12 scripts/capture/capture_summary.py data/private/captures/<run_id>
python3.12 scripts/capture/sanitize.py --run-id <run_id>
python3.12 scripts/capture/extract_sequences.py --run-id <run_id>
python3.12 scripts/capture/findings.py --run-id <run_id>
python3.12 scripts/capture/append_run_log.py --run-id <run_id>
```

Derive and check the lifecycle table (offline). The candidate is reviewed, then promoted by copying it to `data/transitions/transitions.csv` in a separate commit; no script writes `transitions.csv`:

```sh
python3.12 scripts/lifecycle/derive_candidate.py --run-id <run_id>
python3.12 scripts/lifecycle/permute.py
python3.12 scripts/lifecycle/export_oracle.py
```

Honest run: the whole system live against Stripe TEST mode with deliberate break attempts (normal terminal, network, Docker, Stripe CLI test-mode login, JDK 21, python3.12). It writes `reports/honest-run-<run_id>.md`, a redacted transcript and a `RUN_LOG.md` entry, and stops everything it started on every exit path:

```sh
scripts/honest_run/honest_run.sh <run_id>
scripts/honest_run/honest_run.sh <run_id> --publish     # also copies both to docs/evidence/
scripts/honest_run/honest_run.sh --republish <run_id>   # report from saved data only; no Stripe
```

### Test

All offline; no network after the first build, no Docker, no Stripe account:

```sh
./mvnw -B verify                                            # Java tests on embedded PostgreSQL 16
python3.12 -m unittest discover -s scripts -p 'test_*.py'   # script tests (synthetic data where needed)
scripts/mutation/run_mutations.sh                           # M1-M3 in temporary copies
sh scripts/check-privacy.sh                                 # ethics gate, privacy half
python3.12 scripts/check-honesty.py                         # ethics gate, honesty half
```

Evidence writers: `python3.12 scripts/m4/write_baseline.py` (docs/evidence/BASELINE.md), `scripts/e6/run_e6.sh 20 60` (E6 for 60 s, about 6 minutes).

## How I validated it

Every number below is copied from the file named on its line. Laptop measurements are labelled.

### a. Known answers: the captured flows

Command: `scripts/capture/capture.sh 20261219-manual-1`, then the offline steps above. In this capture the six flows produced 36 events (docs/evidence/FINDINGS.md), and replaying each flow in arrival order through the audited table ends in the outcome docs/FLOWS.md expects:

| Flow | Expected outcome (docs/FLOWS.md) | Capture, arrival order (docs/evidence/SIMULATION.md) | Live honest run honest-4 (docs/evidence/HONEST-RUN.md) |
|---|---|---|---|
| F1 card payment | reaches a paid state | `paid` | `paid` |
| F2 decline, then retry | failure then paid, in legal order | `paid` | `paid` |
| F3 full refund | paid, then refunded | `refunded` | `refunded` |
| F4 partial refund | paid, then partially refunded | `refunded` (one coarse state, D10) | `refunded` |
| F5 dispute | paid, then disputed | `disputed` | `disputed` |
| F6 untagged | every event rejected "purchase out of scope"; none delivered | not simulated (no lifecycle); every ordering rejected in IngestE5ScopeTest | all rejected, none delivered |

F7 (3D Secure) was skipped in both: it needs a browser step (docs/evidence/FINDINGS.md).

### b. Consistency: every ordering

Command: `python3.12 scripts/lifecycle/permute.py` and `./mvnw -B verify` (LifecycleExhaustiveTest). At the decision level every ordering passes, exhaustively: F1 24/24, F2 720/720, F3 40320/40320, F4 40320/40320, F5 720/720 (docs/evidence/SIMULATION.md).

End to end (HTTP POST, database, worker, stub) the orderings are sampled, not exhaustive: 100 per flow with seed 20261219, 500 of 500 sampled orderings pass (docs/evidence/BASELINE.md).

The approved validation-limits statement (D18), verbatim from docs/evidence/TRANSITIONS-CANDIDATE.md:

<!-- source: docs/evidence/TRANSITIONS-CANDIDATE.md -->
> The permutation test shows the table is internally consistent on the captured flows: for each of F1–F5, every ordering of its events (32 events in total) converges to that flow's arrival-order final state. It does not show the table matches Stripe's behaviour on flows that were not captured. 12 of 27 rows in the table are inferred (11 of 26 in the candidate, before decision H added one); without them, exhaustive passes drop to F1 24/24, F2 150/720, F3 0/40320, F4 0/40320, F5 240/720. Independent evidence comes from the mutation tests, the naive-baseline comparison (listed in D6, not yet built), and my audit.

Since that statement was approved, the naive-baseline comparison has been built; its results are in section c (docs/evidence/BASELINE.md).

### c. Independent evidence

Mutation checks (`scripts/mutation/run_mutations.sh`; each mutation is applied in a temporary copy, never in the working tree; results in RUN_LOG.md):

- M1, `ON CONFLICT (event_id) DO NOTHING` removed: IngestE1Test fails, so E1 detects a missing dedup (RUN_LOG.md).
- M2, the claim query's due filter removed (the design's original query, from the Step-34 prompt): WorkerClaimTest fails, because purchase B is not delivered within the 3000 ms bound (RUN_LOG.md).
- M3, the row (paid, charge.refunded) deleted from the temporary copy's table: the end-to-end E2 test fails, 300 of 500 sampled orderings pass (RUN_LOG.md).

The naive baseline: the usual inline handler (verify, then forward at once; no dedup, no ordering, no rate cap) on the same inputs as Turnstile. Copied from docs/evidence/BASELINE.md (command: `./mvnw -B verify`, then `python3.12 scripts/m4/write_baseline.py`):

<!-- source: docs/evidence/BASELINE.md -->
| Count | Naive inline handler | Turnstile |
|---|---:|---:|
| Deliveries received by the order service | 96 | 32 |
| Unique side effects | 32 | 32 |
| Duplicate side effects (non-idempotent counter) | 64 | 0 |
| Purchases with an illegal step (of 5) | 5 | 0 |
| Final state mismatches (of 5) | 0 | 0 |

<!-- source: docs/evidence/BASELINE.md -->
| Count | Naive inline handler | Turnstile |
|---|---:|---:|
| Orderings | 500 | 500 |
| Orderings with an illegal step | 469 | 0 |
| Orderings with a final state mismatch | 299 | 0 |
| Orderings with neither | 31 | 500 |

The claim-query bug: the design's claim query kept re-selecting a purchase whose head row was in backoff. The confirming test, with one worker thread: with the fixed query B was delivered after 20 ms; with the due filter deleted, B was not delivered within the 3,000 ms bound (docs/AI-ERROR-LOG.md).

Two consecutive live honest runs (`scripts/honest_run/honest_run.sh honest-3`, then `honest-4`, Stripe test mode, on my laptop) both PASS with the same counts: 41 rows received, 36 delivered, 0 stub duplicate deliveries, max 4 sends per 1-s window; ack latency p99 17.4 ms and 18.5 ms (RUN_LOG.md). In break c the stub was stopped briefly: one failed delivery attempt, then delivery after the stub restarted (docs/evidence/HONEST-RUN.md is generated from honest-4; see the note in What the machine could not know).

### d. Metrics

- E1, duplicates: every F1-F5 event POSTed 3 times, 96 POSTs, 32 rows (RUN_LOG.md); end to end, 32 unique side effects and 0 duplicate side effects at the stub (docs/evidence/BASELINE.md).
- E3, signatures: a tampered body, a 301 s old timestamp and a missing header each get 400 and 0 rows; 300 s old is accepted (RUN_LOG.md).
- E4, ack latency (laptop measurement): 1000 POSTs from 16 clients, p50 2.7 ms, p95 7.1 ms, p99 10.8 ms, on an 8-CPU aarch64 Mac (RUN_LOG.md).
- E5, scope: all 24 orderings of the untagged flow F6 end with every row rejected 'purchase out of scope' (RUN_LOG.md).
- E6, rate (measured at the send, D31; laptop measurement): R 20, a burst of 100/s for 60 s, 6000 events, dropped 0, sends max 20 per half-open 1-s window (RUN_LOG.md).
- E6, receiver side (reported, not checked): stub arrivals max 20 per 1-s window in that run; the earlier run without the send limiter counted 21 (RUN_LOG.md). Arrival times include latency after the send, which Turnstile cannot control.
- E7, storage failure: with the database stopped the response is 500; a commit failure gives 500 with 0 rows visible (RUN_LOG.md).

### e. Where it does not work

The card lists the failure modes and known limitations: [docs/turnstile.card.md](docs/turnstile.card.md#failure-modes). In short:

- Order-service outages are retried without limit; strict head-of-line means one stuck purchase waits behind its head row, and a lost lease can deliver an event twice, so the order service must dedup by `X-Stripe-Event-Id`.
- Flows that were not captured (3D Secure, a decline with no retry, refund and dispute together, Checkout Sessions) have no rows, so their events would be held and flagged "machine suspect" after H.
- R and T are placeholders, not derived from an order service's capacity (D30); the rate bound holds at the send, not at the receiver.
- A signature-verified body that is not a usable event gets 400 and is not stored (D24); the 503 on shutdown is not implemented (docs/turnstile.card.md).

## Why I made these decisions

Summarised from [docs/DECISIONS.md](docs/DECISIONS.md); the wording follows that file.

- D1, "signature-verified": valid HMAC, timestamp within 300 s, and `livemode` matches the configured `turnstile.mode`. Rejected: the locked /v0 definition "livemode true". ([D1](docs/DECISIONS.md))
- D2, scope cut to seven components (C1-C7), with the states and columns only C8-C12 cleared removed from the schema. Rejected: the Boondoggle's C8-C12 and the Step 28 DDL, which would have left states with no exit. ([D2](docs/DECISIONS.md))
- D3 and D19, retries never exhaust: the head row stays pending with capped backoff and gets the reason 'order service unreachable' from attempt 8; the reason is kept as history after delivery. Rejected: exhaustion into a blocked purchase with a waiting cascade, and clearing the reason on delivery. ([D3, D19](docs/DECISIONS.md))
- D5, renewal classification dropped and E5 replaced with a `turnstile_scope=one_time` scope-allowlist test. Rejected: the Nov 24 film brief's renewal classification, because it reversed the design decision to keep subscriptions out of scope and changed what the resolver does with untagged PaymentIntents.
- D7, the claim query locks `purchases` rows with `FOR UPDATE OF p SKIP LOCKED` and only takes purchases whose head pending row is due. Rejected: the Step 34 claim query, which stalls other purchases. ([D7](docs/DECISIONS.md))
- D10, one coarse `refunded` state, so `decide()` stays `(state, type)`. Rejected: reading payload fields to tell full from partial refunds. ([D10](docs/DECISIONS.md))
- D25 and D31, E6 is measured at the send: a sliding-window send limiter before each HTTP call, with the 0.9 margin kept as headroom. Rejected: the token-side assertion, then the stub-side assertion, since Turnstile controls the send, not the receiver's arrival times. ([D25, D31](docs/DECISIONS.md))
- D32, the copy-promotion gate — the generator writes only `data/transitions/transitions.candidate.csv`, I promote it to `data/transitions/transitions.csv` by copying in a separate commit, no script writes `transitions.csv`, and the drift test catches divergence. Rejected: renaming the candidate file or having a script write directly to `transitions.csv`, which would break the audit trail.

## Example

The end of the honest run's transcript, from [docs/evidence/HONEST-RUN-TERMINAL.md](docs/evidence/HONEST-RUN-TERMINAL.md) (run honest-4, redacted):

```text
gate settle: PASS (no pending rows and no leases after 5s)
== report: 2026-12-20T01:37:32Z
report: reports/honest-run-honest-4.md (overall PASS)
postgres project turnstile-honest-honest-4 removed with its volume
nothing left listening on 18080, 18090, 55432
overall: PASS
```

## What the machine could not know

1. Business correctness at the order service: whether it deduplicates by `X-Stripe-Event-Id` and avoids treating `noop` deliveries (such as a late decline after payment) as state changes (`docs/turnstile.card.md`, "Contract violation", D15).
2. Uncaptured flows and edge cases: F7 (3D Secure) skipped, zero captured events for `checkout.session.*`, `payment_intent.canceled`, `refund.failed`, and dispute outcomes (`docs/evidence/FINDINGS.md`, "Not covered by this capture"), `charge.updated` after an abandoned decline (D11), refund and dispute together (D17), and a real second refund (D16 has a synthetic test only, not a captured Stripe sequence).
3. Stripe behaviour beyond these runs' events: other event types, older or future API versions, unseen orderings, retry timings, and live mode.
4. Order-service capacity and post-send rate: `R` and `T` are placeholders rather than measurements of a real order service (D30), and Turnstile controls the send rate, not receiver-side arrival timing after the send (`docs/turnstile.card.md`, "Known limitation: receiver-side rate", D31).
5. Sustained outages and timeout `H`: the outage break stopped the stub for 2.7 s with 1 failed attempt (`docs/evidence/HONEST-RUN.md`, break c); the backoff cap, attempt-8 threshold, and `H` sweeper were not exercised live.
6. Durability on this laptop: single container, no backups, and no restore drill.

## AI Use Disclosure

Tool(s) used:
- **Claude Code** — built repo code, scripts, and tests, ran checks, and extracted `docs/design/DESIGN-CONTEXT.md` (errors logged in `docs/AI-ERROR-LOG.md`, `FRICTIONAL.md`, and `RUN_LOG.md`).
- **Claude** — architecture planning, reviewing `docs/design/DESIGN-CONTEXT.md` (flagged the Step 34 claim-query stall and the Docker-in-container gap), and drafting/reviewing prompts and audit questions.
- **Gru** — the Week 2 Boondoggle design persona run inside Claude that produced `/v0`–`/v4`, `/s1`, and the 46-step Boondoggle Score.
- **Gemini** — not used to build or document this repository. During the earlier Oct/Nov pitch-film phase (outside this repo), it introduced design-state errors that were caught and logged there; see docs/design/DESIGN-CONTEXT.md §19.5.
- Not counted as an AI build tool: **Frictional** is the course audit tool (run without a model in `report.json`, where `model.name` is `null`). *(Earlier Oct/Nov pitch and explainer films outside this code repo also used **Kokoro** for narration via the Brutalist toolkit; those were not used to build the gateway itself.)*

Portions assisted: Claude Code wrote the code, scripts and tests and ran the checks; Claude planned the phases, drafted the Claude Code prompts, drafted first versions of DECISIONS D1–D8, FLOWS.md, the first AI-ERROR-LOG entries and the PREDICTIONS template, and reviewed every report; Gru (the Week 2 design persona) produced the original design and Boondoggle Score; I refined the wording of those drafts myself.

How used: AI output was a first draft or a proposal; every phase ended at a stop point where I reviewed the report, made the decisions (recorded verbatim in docs/DECISIONS.md), and ran or checked the gates before committing. Errors the tools made are logged in docs/AI-ERROR-LOG.md.

What I changed:
- Amended the locked `/v0` `"livemode true"` definition so verification checks `livemode` against configured `turnstile.mode` (D1).
- Cut scope from 12 components (`C1–C12`) to 7 (`C1–C7`) and removed `blocked`, `waiting`, `releasing`, `bypass`, `alerts`, and `ops_log` from the schema so no state was left without an exit (D2).
- Switched retries to never exhaust (`pending` with capped backoff, flagging `order service unreachable` from attempt 8, keeping `reason` as history after delivery) (D3, D19), and replaced C9 manual release with documented SQL recovery (D4).
- Dropped the Nov 24 film brief's renewal classification and replaced E5 with the `turnstile_scope=one_time` scope-allowlist test (D5).
- Fixed Gru's Step 34 claim query to filter for due head rows (`next_attempt_at <= now()`) so one backed-off purchase cannot starve the rest (D7).
- Replaced Testcontainers with embedded PostgreSQL (Zonky) for offline, Docker-free tests while keeping Docker Compose for local runs (D8).
- Moved the Phase 1 Stripe test-mode capture (`20261219-manual-1`) from the AI tool's environment to my own terminal after Attempt 2's preflight timed out (`FRICTIONAL.md`).
- During the Step 21 audit, added `(refunded, charge.refunded) -> refunded, noop` (D16) while recording refund-with-dispute as a known limitation instead of inventing precedence (D17).
- Changed E6 from token-side and stub-side assertions to a sliding-window send limiter measured at the send, keeping the 0.9 margin as headroom (D25, D31).

What the AI could not do: deciding D16 vs D17 (`docs/DECISIONS.md` lines 85 and 90). Both a second refund and a compound refund-with-dispute were absent from the captured test-mode flows, so no payload or simulation result in the repo could decide how to handle either one. I chose to add an inferred `noop` row for a second refund (D16) because one coarse `refunded` state would otherwise flag a realistic follow-up refund as `unplaceable: machine suspect`, while refusing to invent state precedence for refund-with-dispute and documenting it as a known limitation instead (D17). Deciding which gap gets an inferred rule and which becomes a documented limitation is a risk-and-contract judgment call I had to make myself.

## License

MIT (see [LICENSE](LICENSE)).
