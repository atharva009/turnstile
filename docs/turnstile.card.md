# Turnstile card

## Purpose

Not written yet.

## What it can verify

Not written yet.

## What it cannot verify

Not written yet.

## Dependencies

Not written yet.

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
```

Other commands: not written yet.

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
- Gateway outputs beyond ingest (worker, delivery): not written yet.

## Notes for the order service and operators

- Full vs partial refund details stay in the payload for the order service to interpret: the lifecycle has one coarse `refunded` state. (D10)
- The `order service unreachable` reason is kept as history when the row eventually reaches `delivered`. Queries for currently stuck rows must filter `status <> 'delivered'`. (D19)

## Failure modes

### Drift: run-spec source locators

frictional-run.json cites README line numbers, so editing the README without updating the spec makes those citations point at the wrong lines.

### Drift: candidate vs audited table

If the generator's output (`transitions.candidate.csv`) changes after an audit, `transitions.csv` no longer reflects what the generator proposes. Caught by the drift test (`scripts/lifecycle/test_drift.py`). Recovery: re-audit, then re-promote by copying the candidate to `transitions.csv` in a separate commit.

### Drift

Not written yet.

### Contract violation

If the order service treats a noop delivery (e.g. a decline from a failed attempt delivered after the purchase is paid) as a state change, it violates Turnstile's delivery contract and can mark a paid order as failed; noop deliveries are stale information. (D15)

### Known limitation: decline with no retry (abandoned purchase)

A decline with no retry (abandoned purchase) was not captured. If Stripe sends `charge.updated` for a failed charge, it would stay held in `payment_failed` and become "unplaceable: machine suspect" after H. Whether Stripe sends it is not determined from the capture. (D11)

### Known limitation: refund and dispute together

The transition table has no rows for compound refund-and-dispute events: `charge.dispute.*` arriving in `refunded`, and refund events arriving in `disputed`. Such an event stays held and becomes "unplaceable: machine suspect" after H. Recovery is the documented SQL re-queue under D4, after correcting the transition table. (D17)

### Signature secret misconfigured

If `STRIPE_WEBHOOK_SECRET` does not match the endpoint's signing secret, every event fails signature verification and gets 400; nothing is stored. Stripe retries the deliveries. Recovery: fix the secret; retried deliveries are then accepted. (DESIGN-CONTEXT section 10 plans for the worse case, that 4xx responses are not retried; no recovery replay is built.)

### Missing or invalid configuration

Not written yet.

### Database unavailable

Not written yet.
