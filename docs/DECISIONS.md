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

## 2026-12-19: D9. Success events in either order (Step 21 audit, Q1)
- Decision: "Keep the candidate: either event advances to `paid`, and the other is a `noop`. Both arrival orders were captured, and treating the second event for the same transition as a `noop` matches the existing no-op decision (#23) without forcing an artificial hold."
- Option: TRANSITIONS-CANDIDATE.md Question 1, option A.
- Supersedes: none.

## 2026-12-19: D10. One coarse refunded state (Step 21 audit, Q2)
- Decision: "Keep one coarse `refunded` state so `decide()` stays `(state, type)` instead of reading payload fields. That matches C5's `(purchase.current_state, event.type)` contract and avoids schema and interface churn. Record on `docs/turnstile.card.md` that full vs partial refund details stay in the payload for the order service to interpret."
- Option: TRANSITIONS-CANDIDATE.md Question 2, option A.
- Supersedes: none.

## 2026-12-19: D11. charge.updated (Step 21 audit, Q3)
- Decision (conditional answer): "Conditional on `SIMULATION.md`. Check that no `charge.updated` is left held in `created` or `payment_failed` at the end of any F2–F5 ordering (exhaustive), and report the held counts. I will confirm whether to keep `charge.updated` as a `noop` in `paid`/`refunded`/`disputed` after I see those counts."
- Decision (confirmation): "C confirmed: keep charge.updated as a noop in paid, refunded and disputed only; no row in created or payment_failed. Reason: in F2 the charge.updated belongs to the successful charge, so delivering it as a noop in payment_failed would pass it to the order service ahead of the success event. Holding is correct, and the counts show 0 left held at the end in every ordering. Add to the card's known limitations: a decline with no retry (abandoned purchase) was not captured. If Stripe sends charge.updated for a failed charge, it would stay held in payment_failed and become "unplaceable: machine suspect" after H. Whether Stripe sends it is not determined from the capture."
- Option: TRANSITIONS-CANDIDATE.md Question 3, option A.
- Supersedes: none.

## 2026-12-19: D12. The four refund events (Step 21 audit, Q4)
- Decision: "Keep the candidate: `charge.refunded` advances to `refunded`, and `refund.created`, `refund.updated`, and `charge.refund.updated` are `noop` in `refunded`. Check in `SIMULATION.md` that when any of those three arrives before `charge.refunded`, it is held, re-pended on advance, and ends with `0` rows left held."
- Option: TRANSITIONS-CANDIDATE.md Question 4, option A.
- Supersedes: none.

## 2026-12-19: D13. charge.dispute.funds_withdrawn (Step 21 audit, Q5)
- Decision: "Keep as `noop` in `disputed` with no separate state, because there is no captured need for extra state-table surface for a secondary dispute step. Check in `SIMULATION.md` that if it arrives before `charge.dispute.created`, it is held, re-pended on advance, and ends with `0` rows left held."
- Option: TRANSITIONS-CANDIDATE.md Question 5, option A.
- Supersedes: none.

## 2026-12-19: D14. Decline then retry (Step 21 audit, Q6)
- Decision: "Keep the `payment_failed` state from F2 so failed attempts stay distinct from `created` and retries advance cleanly to `paid`. Check in `TRANSITIONS-CANDIDATE.md` that both orderings of `payment_intent.payment_failed` and `charge.failed` behave consistently."
- Option: TRANSITIONS-CANDIDATE.md Question 6, option A.
- Supersedes: none.

## 2026-12-19: D15. The 11 inferred rows (Step 21 audit, Q7)
- Decision: "G: keep all 11 rows. Rows 1–3: symmetric counterparts of observed F2 rows (either decline or success event can come first). Rows 6 and 9: already decided in D and C. Rows 7, 8, 10, 11: the second success event arriving after the purchase moved to refunded or disputed; without them those orderings strand an event. Rows 4–5: keep, with a card note: a noop is still delivered with state unchanged, so the order service can receive a decline from the failed attempt after the purchase is paid. The order service must treat noop deliveries as stale information, not as state changes (consistent with #11: business state belongs to the order service). Without these rows the late decline would be held forever and become a false "machine suspect"."
- Card wording for the rows 4–5 note: "put G's note under the card's "Failure modes" as the contract-violation failure mode, worded as: if the order service treats a noop delivery (e.g. a decline from a failed attempt delivered after the purchase is paid) as a state change, it violates Turnstile's delivery contract and can mark a paid order as failed; noop deliveries are stale information."
- Option: keep rows 1–11; cut none.
- Supersedes: none.

## 2026-12-19: D16. A second refund (Step 21 audit, Gap 1)
- Decision: "Add inferred `noop` self-loop rows for `charge.refunded` and the other refund events arriving in `refunded` (`confidence=inferred`, `evidence="decision:D<n>"`), plus the synthetic test sequence and mutation check. Because B uses one coarse `refunded` state, a second refund should not trigger `unplaceable: machine suspect` with SQL-only recovery (D4)."
- Option: add the refund self-loop rows that do not already exist. Only `(refunded, charge.refunded) → refunded, noop` was missing; it is added with `evidence=decision:D16`.
- Supersedes: none.

## 2026-12-19: D17. Refund and dispute together (Step 21 audit, Gap 2)
- Decision: "Option (1) — record Gap 2 as a known limitation on `docs/turnstile.card.md`, stating the compound events (`charge.dispute.*` in `refunded`, and refund events in `disputed`), the `unplaceable: machine suspect` consequence after H, and the SQL recovery under D4."
- Option: (1), known limitation on the card.
- Supersedes: none.

## 2026-12-19: D18. Validation-limits statement (Step 21 audit)
- Decision (request): "Check every number in the proposed text against `SIMULATION.md` (`11 of 26`, `36` events, and the observed-only exhaustive pass counts: F1 `24/24`, F2 `150/720`, F3 `0/40320`, F4 `0/40320`, F5 `240/720`), confirm whether "the naive-baseline comparison (M4)" is accurate, show me the verified or corrected text, and wait for my approval."
- Decision (approval): "J approved as corrected. Apply your Step 4 plan: permute.py computes the row counts (total, observed, inferred) and the observed-only exhaustive counts, and SIMULATION.md includes them, so every number in the statement is script-generated. After applying, check the final numbers against the statement; if any differs, update the statement from the generated values and tell me."
- Option: the corrected statement as approved; generated by `scripts/lifecycle/permute.py` and `scripts/lifecycle/derive_candidate.py`.
- Supersedes: none.

## 2026-12-19: D19. `order service unreachable` reason after delivery
- Decision: "Keep the `reason` as history when the row eventually reaches `delivered`. Because D2 dropped `ops_log`, that column is the only durable record that the event hit an outage; `status` and `delivered_at` separate recovered rows from still-pending ones, so `turnstile_record` (`WHERE reason IS NOT NULL`) tells the full story. Note on `docs/turnstile.card.md` that queries for currently stuck rows must filter `status <> 'delivered'`."
- Option: keep the reason as history.
- Supersedes: none; adds to D3.

## 2026-12-19: D20. Fixture IDs
- Decision: "Keep the fixture IDs and add an "Accepted items" section to `SANITIZE-REPORT.md` noting that the test-mode account segment is an object identifier, not a credential. First verify in `SANITIZE-REPORT.md` that no secret-shaped value slipped through."
- Option: keep the IDs; add an "Accepted items" section.
- Supersedes: none.

## 2026-12-19: D21. Tagged PaymentIntent on an out-of-scope purchase
- Decision: a tagged PaymentIntent for a purchase already marked `out_of_scope` is rejected `purchase out of scope`.
- Reason: out-of-scope is sticky, symmetric with sticky admission; admitting would violate the CHECK and return 500 on every retry.
- Supersedes: none.

## 2026-12-19: D22. repend keeps the reason
- Decision: `repend` keeps the row's `reason` as history (consistent with D19); `turnstile_record` therefore includes rows that were held and later released or delivered.
- Supersedes: none.

## 2026-12-19: D23. A duplicate rolls back the whole transaction
- Decision: a duplicate event rolls back the whole transaction, so a duplicate cannot change purchase state or re-pend rows.
- Supersedes: none.

## 2026-12-19: D24. Verified body that is not a usable event
- Decision: a signature-verified body that is not a usable event returns 400 with no row; accepted as a known limitation (Stripe may not retry a 4xx).
- Supersedes: none.

## 2026-12-19: D25. E6 is measured at the order service
- Decision: E6 is measured at the order service. Implement a configurable pacing margin (`turnstile.worker.rate-margin`, default 0.9) so the worker paces at margin × R; the E6 test asserts the stub-side count ≤ R in every 1-s window, and also reports the token-side count. Revert the token-only assertion. Use half-open 1-s windows and state the window definition in the test and the report.
- Supersedes: the token-side E6 assertion made during M4.

## 2026-12-19: D26. V2__raw_body.sql
- Decision: `V2__raw_body.sql` accepted (jsonb does not preserve the original bytes; forwarding needs them).
- Supersedes: none.

## 2026-12-19: D27. Holds inside the claim transaction
- Decision: holds are decided inside the claim transaction under the purchase lock (closes the admission race).
- Supersedes: none.

## 2026-12-19: D28. Stub location and DeliveryListener
- Decision: the stub lives in test sources and is launched standalone for the demo; the `DeliveryListener` hook is accepted as observe-only.
- Supersedes: none.

## 2026-12-19: D29. Worker default and delivery header
- Decision: the worker is on by default; the design's `X-Turnstile-Delivery` header and `delivery_mode` signature term are dropped per D2.
- Supersedes: none.

## 2026-12-19: D30. R and T are placeholders
- Decision: R = 20 and T = 2 s are placeholders, not derived from the stub's saturation rate; the card states this as a limitation.
- Supersedes: none.

## 2026-12-19: D31. E6 is measured at the send
- Decision: Turnstile controls the send, not the receiver's arrival times. Implement a shared sliding-window limiter immediately before the HTTP call: at most R sends in any trailing 1 s across all worker threads (record send timestamps; block until the oldest of the last R is more than 1 s old). Keep 4 threads and the 0.9 margin as headroom.
- E6 asserts send-side ≤ R in every half-open 1-s window (strict). It also measures and REPORTS, without asserting, the stub-side max per window and the token-side max, stating that receiver-side counts include latency after the send, which Turnstile cannot control.
- Supersedes: D25's stub-side E6 assertion (the rate margin from D25 stays).

## 2026-12-19: D32. Copy-promotion gate for the transition table
- Decision: The generator script writes only `data/transitions/transitions.candidate.csv`. I promote an audited table to `data/transitions/transitions.csv` by copying it in a separate commit (done in `8a76785`), never by renaming it. No script writes `data/transitions/transitions.csv`. A drift test compares the two files and catches divergence.
- Reason: Copying keeps the audited candidate file and the scripts and evidence that reference it intact, separates automated generation from the human promotion gate, and relies on the drift test to prevent silent mismatch between the two files.
- Supersedes: None (records the promotion rule already stated in `CLAUDE.md` Workflow).
