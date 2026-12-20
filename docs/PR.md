# Pull request description (draft)

## The gap it closes

Stripe delivers webhooks at least once and in no fixed order, and a handler that forwards each event inline passes duplicates and out-of-order lifecycle events straight to the order service. On the same inputs, the naive inline handler delivered 96 events for 32 distinct ones and produced an illegal lifecycle step in 469 of 500 sampled orderings; Turnstile delivered 32 and had 0 (docs/evidence/BASELINE.md). Turnstile closes that gap for one-time purchases: signature check, exactly-once storage before the acknowledgement, delivery in an order the audited lifecycle table allows, holds for premature events, retries that never exhaust, and a send-side rate limit.

## Course chapters it draws on

- *Computational Skepticism for AI*, Chapter 1: *The Skeptic's Toolkit* — "The Five Supervisory Capacities" (human audits D9–D20, executive integration on decisions) and Popper falsifiability (fail conditions written upfront, E1–E7, and mutation checks).
- *Conducting AI*, Chapter 3: *Three Levels of AI Usage* — separating tool roles across Claude Code, Claude, Gru, and Gemini in `FRICTIONAL.md`.
- *Conducting AI*, Chapters 4–5: *Plausibility Auditing* — checking Gru's Step 34 claim query and `AUDIT-CHECKS.md` before trusting passing results.
- *Conducting AI*, Chapters 6–7: *Problem Formulation* — the `/v0` formulation, D1 (`livemode`), D2 (12→7 cut), and D5 (scope allowlist over renewals).
- *Conducting AI*, Chapter 8: *Tool Orchestration (Part 1: The Capability Stack)* — offline embedded Postgres and deterministic scripts for tests/reports instead of model judgment.
- *Conducting AI*, Chapter 9: *Tool Orchestration (Part 2: Every Handoff Explicit)* — explicit handoffs and D32's copy-promotion gate with the drift test between `transitions.candidate.csv` and `transitions.csv`.

## Verified vs inferred

The full boundary table is in [docs/ATTESTATION.md](ATTESTATION.md). In short:

- Verified (record and script-output): HTTP responses, stored rows and reasons, delivery records, the E1-E7 tests, the mutation checks and the naive-baseline counts, each traced to a generated file; two live Stripe test-mode runs on my laptop with the same counts.
- Inferred (model-inference, kept by my audit): 12 of 27 transition-table rows are inferred, not observed (docs/evidence/TRANSITIONS-CANDIDATE.md); the "what the machine could not know" list is a draft for my judgment.
- Missing: R derived from an order service's capacity, live mode, long outages, the 503 on shutdown (docs/turnstile.card.md).

## The one limitation it cannot verify

Whether the order service treats deliveries correctly: Turnstile can show that each delivery is a legal step and that each event id is sent once in normal operation, but a 2xx means "received", not "processed", and after a lost lease or a dropped connection the same event can be delivered twice. If the order service does not deduplicate by `X-Stripe-Event-Id`, or treats a noop delivery (for example a late decline after the purchase is paid) as a state change, it can double-apply an order or mark a paid order as failed (docs/turnstile.card.md, Contract violation and Lease lost; D15).

## How to run the checks

All offline, from the repository root, on JDK 21 (pom.xml):

```sh
./mvnw -B verify
python3.12 -m unittest discover -s scripts -p 'test_*.py'
scripts/mutation/run_mutations.sh
sh scripts/check-privacy.sh
python3.12 scripts/check-honesty.py
```

The live honest run needs a normal terminal, network, Docker and a Stripe test-mode login: `scripts/honest_run/honest_run.sh <run_id>` (README.md, How to run it).
