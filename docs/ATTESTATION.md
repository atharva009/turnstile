# Attestation

Drafted from the repository record for Atharva's review. Every number on a line below is followed by the record it was copied from; `python3.12 scripts/check-honesty.py` checks that rule for this file and for README.md's "How I validated it" section.

Labels: **record** (written by Turnstile itself: HTTP responses, database rows, stub delivery records); **script-output** (a generated evidence file or test report); **local-evidence** (a measurement or capture on this laptop); **external-source** (Stripe's events, the earlier design report); **model-inference** (proposed by a script or an AI tool and not independently confirmed); **your-input** (Atharva's decisions and audit); **missing** (not measured or not implemented).

## Verified-vs-inferred boundary

### What Turnstile emits

| Field | Emitted by | Label | Source |
|---|---|---|---|
| HTTP 200, 400, 413, 500 from `POST /webhooks/stripe` | C1 receiver | record, checked by tests (script-output) | docs/turnstile.card.md, RUN_LOG.md |
| HTTP 503 during shutdown | design only | missing (not implemented yet) | docs/turnstile.card.md |
| `event_queue.status`: pending, held, delivered, rejected | C3 queue, C4 worker | record | src/main/resources/db/migration/V1__core.sql |
| `event_queue.reason` vocabulary (wrong mode, event type out of scope, no PaymentIntent yet, purchase out of scope, purchase never admitted, unplaceable: machine suspect, order service unreachable, premature: awaiting predecessor) | C1-C5, H sweeper | record | src/main/resources/db/migration/V1__core.sql |
| `event_queue.raw_body`: the bytes Stripe signed | C3 | record | src/main/resources/db/migration/V2__raw_body.sql |
| `purchases.current_state`: new, created, payment_failed, paid, refunded, disputed | C5 via the outcome transaction | record; the state names are model-inference (proposed by `derive_candidate.py`), adopted by your-input (Step 21 audit) | data/transitions/states.json, docs/DECISIONS.md |
| Transition table rows: 12 of 27 inferred | C5 table | the observed rows are external-source (captured Stripe events, through script-output); the inferred rows are model-inference, kept by your-input (D9-D20) | docs/evidence/TRANSITIONS-CANDIDATE.md |
| Deliveries: original JSON bytes, `X-Stripe-Event-Id`, `X-Turnstile-Signature` | C7 forwarder | record (the stub's delivery records) | docs/turnstile.card.md |
| `worker.lease_lost` counter and warning logs | C4 | record (not exposed over HTTP) | docs/turnstile.card.md |
| Lease, backoff and sweeper parameters; R and T | configuration | your-input; R and T are placeholders (D30), not derived from an order service | docs/DECISIONS.md |

### What the reports emit

| Figure | Label | Source |
|---|---|---|
| Capture counts: 36 events across F1-F6, F7 skipped | local-evidence (Stripe test mode, through script-output) | docs/evidence/FINDINGS.md |
| E2 at the decision level: exhaustive, every ordering passes, F3 40320 orderings | script-output | docs/evidence/SIMULATION.md |
| E2 end to end: 500 sampled orderings, seed 20261219 | script-output (sampled) | docs/evidence/BASELINE.md |
| Baseline counts (naive vs Turnstile): 96 vs 32 deliveries, 64 vs 0 duplicate side effects | script-output | docs/evidence/BASELINE.md |
| E1, E3, E5, E7 counts | script-output (test reports, logged) | RUN_LOG.md |
| E4 ack latency p99 10.8 ms | local-evidence (laptop measurement) | RUN_LOG.md |
| E6: sends max 20 per 1-s window, 6000 events, dropped 0 | local-evidence (laptop measurement), checked at the send | RUN_LOG.md |
| E6 receiver side: stub arrivals max 20 (21 in the earlier run without the send limiter) | local-evidence, reported only; includes latency after the send | RUN_LOG.md |
| Mutation results M1-M3 | script-output | RUN_LOG.md |
| Honest-run audit checks (final states, legal sequences, 0 duplicates, reasons, settle) | script-output computed from records of a live test-mode run | docs/evidence/HONEST-RUN.md |
| Honest-run "What the machine could not know" list | model-inference (drafted by the report generator), for your-input to finalise | docs/evidence/HONEST-RUN.md |
| Expected final state per flow (F1, F2 paid; F3, F4 refunded; F5 disputed) | your-input (docs/FLOWS.md hypotheses; F4 as `refunded` by D10) | docs/FLOWS.md, docs/DECISIONS.md |
| The design the build follows | external-source (the Boondoggle Score report, extracted read-only) | docs/design/DESIGN-CONTEXT.md |
| R derived from the stub's saturation rate; a live outage longer than one failed attempt; live mode | missing (not measured) | docs/turnstile.card.md |

## Every number traces

Each figure the README reports, with the command that produced it and the record it is copied from.

| Figure in README | Section | Command | Record |
|---|---|---|---|
| 36 events in the capture | a | `python3.12 scripts/capture/findings.py --run-id 20261219-manual-1` | docs/evidence/FINDINGS.md |
| F1 24/24, F2 720/720, F3 40320/40320, F4 40320/40320, F5 720/720 | b | `python3.12 scripts/lifecycle/permute.py` | docs/evidence/SIMULATION.md |
| 500 of 500 sampled orderings, 100 per flow, seed 20261219 | b | `./mvnw -B verify`, then `python3.12 scripts/m4/write_baseline.py` | docs/evidence/BASELINE.md |
| 12 of 27 rows inferred; 11 of 26; F2 150/720; F5 240/720 | b | `python3.12 scripts/lifecycle/permute.py` | docs/evidence/TRANSITIONS-CANDIDATE.md |
| M2: not delivered within the 3000 ms bound | c | `scripts/mutation/run_mutations.sh` | RUN_LOG.md |
| M3: 300 of 500 sampled orderings pass | c | `scripts/mutation/run_mutations.sh` | RUN_LOG.md |
| Baseline E1: 96, 32, 64, 5 | c | `./mvnw -B verify`, then `python3.12 scripts/m4/write_baseline.py` | docs/evidence/BASELINE.md |
| Baseline E2: 469, 299, 31 | c | `./mvnw -B verify`, then `python3.12 scripts/m4/write_baseline.py` | docs/evidence/BASELINE.md |
| Claim fix: delivered after 20 ms; not within 3,000 ms with the mutation | c | `./mvnw -B verify` (WorkerClaimTest), `scripts/mutation/run_mutations.sh` | docs/AI-ERROR-LOG.md |
| Honest runs: 41 rows, 36 delivered, 0 duplicates, max 4 sends per window, p99 17.4 and 18.5 ms | c | `scripts/honest_run/honest_run.sh honest-3`, then `honest-4` | RUN_LOG.md |
| E1: 96 POSTs, 32 rows | d | `./mvnw -B verify` (IngestE1Test) | RUN_LOG.md |
| E3: 400 and 0 rows; 301 s rejected, 300 s accepted | d | `./mvnw -B verify` (IngestE3SignatureTest) | RUN_LOG.md |
| E4: 1000 POSTs, 16 clients, p50 2.7, p95 7.1, p99 10.8 ms | d | `./mvnw -B verify` (E4AckLatencyTest) | RUN_LOG.md |
| E5: 24 orderings of F6 | d | `./mvnw -B verify` (IngestE5ScopeTest) | RUN_LOG.md |
| E6: 6000 events, dropped 0, sends max 20, stub max 20 (earlier 21) | d | `scripts/e6/run_e6.sh 20 60` | RUN_LOG.md |
| E7: 500 with the database stopped or a failed commit | d | `./mvnw -B verify` (IngestE7DatabaseDownTest, IngestE7CommitFailureTest) | RUN_LOG.md |

## Ethics gate

Privacy half, `sh scripts/check-privacy.sh` (pasted output of the run on 2026-12-20):

```text
PASS: Stripe secret/restricted/publishable keys (sk_, rk_, pk_ + live/test)
PASS: Stripe webhook signing secrets (whsec_)
PASS: ANTHROPIC_API_KEY assignments
PASS: private-key headers
PASS: no .env files other than .env.example are tracked or staged
PASS: nothing under data/private/ is tracked or staged
privacy check: all checks passed
```

Honesty half, `python3.12 scripts/check-honesty.py` (pasted output of the run on 2026-12-20):

```text
== README.md#How I validated it: 25 lines with numbers checked, 0 exempt, 0 code-block lines skipped
PASS README.md:119 numbers 36 found in docs/evidence/FINDINGS.md, docs/FLOWS.md
PASS README.md:134 numbers 24, 24, 720, 720, 40320, 40320, 40320, 40320, 720, 720 found in docs/evidence/SIMULATION.md
PASS README.md:136 numbers 100, 20261219, 500, 500 found in docs/evidence/BASELINE.md
PASS README.md:141 numbers 32, 12, 27, 11, 26, 24, 24, 150, 720, 0, 40320, 0, 40320, 240, 720 found in docs/evidence/TRANSITIONS-CANDIDATE.md
PASS README.md:150 numbers 3000 found in RUN_LOG.md
PASS README.md:151 numbers 300, 500 found in RUN_LOG.md
PASS README.md:158 numbers 96, 32 found in docs/evidence/BASELINE.md
PASS README.md:159 numbers 32, 32 found in docs/evidence/BASELINE.md
PASS README.md:160 numbers 64, 0 found in docs/evidence/BASELINE.md
PASS README.md:161 numbers 5, 5, 0 found in docs/evidence/BASELINE.md
PASS README.md:162 numbers 5, 0, 0 found in docs/evidence/BASELINE.md
PASS README.md:167 numbers 500, 500 found in docs/evidence/BASELINE.md
PASS README.md:168 numbers 469, 0 found in docs/evidence/BASELINE.md
PASS README.md:169 numbers 299, 0 found in docs/evidence/BASELINE.md
PASS README.md:170 numbers 31, 500 found in docs/evidence/BASELINE.md
PASS README.md:172 numbers 20, 3,000 found in docs/AI-ERROR-LOG.md
PASS README.md:174 numbers 41, 36, 0, 4, 17.4, 18.5 found in RUN_LOG.md, docs/evidence/HONEST-RUN.md
PASS README.md:178 numbers 3, 96, 32, 32, 0 found in RUN_LOG.md, docs/evidence/BASELINE.md
PASS README.md:179 numbers 301, 400, 0, 300 found in RUN_LOG.md
PASS README.md:180 numbers 1000, 16, 2.7, 7.1, 10.8 found in RUN_LOG.md
PASS README.md:181 numbers 24 found in RUN_LOG.md
PASS README.md:182 numbers 20, 100, 60, 6000, 0, 20 found in RUN_LOG.md
PASS README.md:183 numbers 20, 21 found in RUN_LOG.md
PASS README.md:184 numbers 500, 500, 0 found in RUN_LOG.md
PASS README.md:193 numbers 400, 503 found in docs/turnstile.card.md
== docs/ATTESTATION.md: 28 lines with numbers checked, 1 exempt, 64 code-block lines skipped
PASS docs/ATTESTATION.md:13 numbers 200, 400, 413, 500 found in docs/turnstile.card.md, RUN_LOG.md
PASS docs/ATTESTATION.md:14 numbers 503 found in docs/turnstile.card.md
PASS docs/ATTESTATION.md:18 numbers 21 found in data/transitions/states.json, docs/DECISIONS.md
PASS docs/ATTESTATION.md:19 numbers 12, 27 found in docs/evidence/TRANSITIONS-CANDIDATE.md
PASS docs/ATTESTATION.md:28 numbers 36 found in docs/evidence/FINDINGS.md
PASS docs/ATTESTATION.md:29 numbers 40320 found in docs/evidence/SIMULATION.md
PASS docs/ATTESTATION.md:30 numbers 500, 20261219 found in docs/evidence/BASELINE.md
PASS docs/ATTESTATION.md:31 numbers 96, 32, 64, 0 found in docs/evidence/BASELINE.md
PASS docs/ATTESTATION.md:33 numbers 10.8 found in RUN_LOG.md
PASS docs/ATTESTATION.md:34 numbers 20, 6000, 0 found in RUN_LOG.md
PASS docs/ATTESTATION.md:35 numbers 20, 21 found in RUN_LOG.md
PASS docs/ATTESTATION.md:37 numbers 0 found in docs/evidence/HONEST-RUN.md
PASS docs/ATTESTATION.md:49 numbers 36 found in docs/evidence/FINDINGS.md
PASS docs/ATTESTATION.md:50 numbers 24, 24, 720, 720, 40320, 40320, 40320, 40320, 720, 720 found in docs/evidence/SIMULATION.md
PASS docs/ATTESTATION.md:51 numbers 500, 500, 100, 20261219 found in docs/evidence/BASELINE.md
PASS docs/ATTESTATION.md:52 numbers 12, 27, 11, 26, 150, 720, 240, 720 found in docs/evidence/TRANSITIONS-CANDIDATE.md
PASS docs/ATTESTATION.md:53 numbers 3000 found in RUN_LOG.md
PASS docs/ATTESTATION.md:54 numbers 300, 500 found in RUN_LOG.md
PASS docs/ATTESTATION.md:55 numbers 96, 32, 64, 5 found in docs/evidence/BASELINE.md
PASS docs/ATTESTATION.md:56 numbers 469, 299, 31 found in docs/evidence/BASELINE.md
PASS docs/ATTESTATION.md:57 numbers 20, 3,000 found in docs/AI-ERROR-LOG.md
PASS docs/ATTESTATION.md:58 numbers 41, 36, 0, 4, 17.4, 18.5 found in RUN_LOG.md
PASS docs/ATTESTATION.md:59 numbers 96, 32 found in RUN_LOG.md
PASS docs/ATTESTATION.md:60 numbers 400, 0, 301, 300 found in RUN_LOG.md
PASS docs/ATTESTATION.md:61 numbers 1000, 16, 2.7, 7.1, 10.8 found in RUN_LOG.md
PASS docs/ATTESTATION.md:62 numbers 24 found in RUN_LOG.md
PASS docs/ATTESTATION.md:63 numbers 6000, 0, 20, 20, 21, 20, 60 found in RUN_LOG.md
PASS docs/ATTESTATION.md:64 numbers 500 found in RUN_LOG.md
EXEMPT docs/ATTESTATION.md:142 (signature date)
honesty check: all checks passed
```

[ATHARVA: I attest that the above is accurate to the best of my knowledge. Signed: Atharva H Date: 12/19/2026] <!-- honesty-exempt: signature date -->
