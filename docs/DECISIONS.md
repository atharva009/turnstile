# Decisions

## 2026-12-18: D1. "Signature-verified" amended
- Decision: signature-verified = valid HMAC, timestamp within 300 s, and `livemode` matches the configured `turnstile.mode` (test | live, no default; startup fails without it).
- Reason: open item #5 was resolved to a configured mode, but the locked /v0 text still said "livemode true" (DESIGN-CONTEXT K1/K12). The demo runs in test mode.
- Supersedes: locked /v0 definition "livemode true".

## 2026-12-18: D2. Scope simplified to 7 components
- Decision: build C1 Receiver, C2 Resolver, C3 Event Queue, C4 Worker, C5 Lifecycle, C6 Record (read-only view), C7 Forwarder. Removed from the design schema: `waiting` status; reasons `waiting: purchase blocked`, `waiting: release in progress`, `bypassed lifecycle check: manual release`; `purchases` columns `blocked`, `releasing`, `resume_state`, `released_at`, `released_by`; `event_queue` columns `bypass`, `revived_from_suspect`, `source`; tables `alerts` and `ops_log`. `turnstile_record` becomes a view over `event_queue WHERE reason IS NOT NULL`.
- Reason: the 12 → 7 cut removed the components (C8–C12) that cleared these states, leaving states with no exit.
- Supersedes: Boondoggle C8–C12; Step 28 DDL.

## 2026-12-18: D3. Retries never exhaust
- Decision: the head row stays `pending` and retries at 5 s × 2^attempt, ±20% jitter, capped at 5 min. At attempt ≥ 8, set reason `order service unreachable` (status stays `pending`) and log a warning.
- Reason: without a `blocked` state, an exhausted head moved to `held` stops blocking its purchase. The next row would then be held as premature and falsely flagged "machine suspect" after H (the #24 hole).
- Open: whether the reason is kept or cleared after eventual delivery. Decide at the V1 schema.
- Supersedes: exhaustion → blocked purchase + waiting cascade.

## 2026-12-18: D4. "Machine suspect" recovery without C9
- Decision: after correcting the transition table, re-queue affected rows with a documented SQL statement. Recorded as an accepted risk on the card (replaces N7).
- Supersedes: C9 Manual Release.

## 2026-12-18: D5. Renewal classification dropped
- Decision: subscriptions stay out of scope, enforced by `turnstile_scope=one_time`. E5 is replaced by a scope-allowlist test.
- Reason: renewal classification reversed a design decision and would change the resolver's rules for untagged PaymentIntents.
- Supersedes: Nov 24 film brief, appendix item 17 and E5. This is a change from what the film presented.

## 2026-12-18: D6. Evaluation thresholds
- E1: each event delivered 3×, 0 extra side effects.
- E2: 100% of permutations reach the in-order final state (all orderings if ≤ 7 events, else 5,000 samples); every delivery is a legal transition or a no-op; 0 rows left held.
- E3: invalid HMAC or a timestamp outside 300 s → 400 and 0 rows.
- E4: ack p99 < 1 s locally; 500 whenever the commit fails.
- E5 (replaced): an untagged PI and its later charge/refund/dispute events are all rejected "purchase out of scope"; 0 delivered.
- E6: ≤ R deliveries per 1-s window, 0 dropped, burst of 5×R for 60 s (R configurable).
- E7 (added): DB unavailable, or commit fails → 500, never 200.
- Validation additions: naive inline-handler baseline on the same inputs; mutation checks (no `ON CONFLICT` → E1 fails; transition row deleted → E2 fails).

## 2026-12-18: D7. Claim query
- Decision: lock `purchases` rows with `FOR UPDATE OF p SKIP LOCKED`, never queue rows. Only purchases whose head `pending` row is due (`next_attempt_at <= now()`) are eligible. Head-of-line stays strict per purchase.
- Reason: the Step 34 query as written keeps re-selecting a purchase whose head is in backoff, stalling other purchases.
- Supersedes: the Step 34 claim query.

## 2026-12-18: D8. Stack, hosting, test database
- Decision: Java 21, Spring Boot 3.5.16, PostgreSQL 16.16, on my laptop. Tests use embedded PostgreSQL (zonky), not Testcontainers.
- Reason: the audit container has no Docker; tests must run offline as a non-root user.
- Supersedes: free-tier cloud VM (design Q6/Q7); planned Testcontainers.