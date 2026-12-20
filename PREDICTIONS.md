Questions and table drafted by Claude; the predictions and confidence values are my own.
# PREDICTIONS.md

Pre-registered numeric predictions written **before** running the Stripe test-mode capture (flows F1–F6 in `docs/FLOWS.md`; optional F7 excluded from denominators). Do not edit a prediction or confidence percentage after the capture runs—record outcomes in the Resolution section below.

- **Date:** 2026-12-18
- **Baseline commit:** `d9be410f23f626058ce087bc38ef7022a14e5a95`
- **Target step:** Stripe test-mode capture (F1–F6; Score Steps 14–19)

## Predictions

### P1 — Same-second `created` timestamp collisions
- **Prediction:** Across the 6 core flows (F1–F6), at least **4 of 6 flows** will contain at least one pair of distinct Stripe events sharing the exact same Unix `created` second.
- **Confidence:** **75%**
- **Basis:** The Stripe `created` field has 1-second resolution (`docs/design/DESIGN-CONTEXT.md` §2, Q4). Distinct events emitted during the same payment, retry, or refund step may share a timestamp, though pacing or API latency can push some pairs across a second boundary.
- **How to measure:** Group captured events from F1–F6 by `purchase_key` and count flows where `total_events > distinct_created_seconds`.
- **Pass/hit condition:** Count `>= 4` (out of 6).

### P2 — Metadata tag absent on `refund.*` and `charge.dispute.*` payloads
- **Prediction:** Across F3–F5, **0** of the captured `refund.*` and `charge.dispute.*` events (**0%**) will carry `data.object.metadata.turnstile_scope = "one_time"`. (Check `charge.*` separately in `FINDINGS.md`.)
- **Confidence:** **75%**
- **Basis:** Open Item #7 / Step 19 leaves metadata carry-through unverified (`docs/design/DESIGN-CONTEXT.md` §§6, 11, 16, 18). Because `turnstile_scope=one_time` is placed on the PaymentIntent, downstream refund and dispute objects may not copy it automatically.
- **How to measure:** Inspect `data.object.metadata.turnstile_scope` on every captured `refund.*` and `charge.dispute.*` event in F3–F5 (requires at least 1 captured event in that set for a non-vacuous check).
- **Pass/hit condition:** `0` matching events (and `>= 1` `refund.*` or `charge.dispute.*` event captured).

### P3 — Receipt-order inversion between `charge.*` and `payment_intent.*`
- **Prediction:** Across the 6 core flows (F1–F6), at least **1 of 6 flows** will receive a `charge.*` event at the local capture server **before** its paired `payment_intent.succeeded`, `payment_intent.payment_failed`, or `payment_intent.created` event for the same `purchase_key` (comparing by server receipt sequence, not `created`).
- **Confidence:** **50%**
- **Basis:** Stripe does not guarantee webhook delivery order (`docs/design/DESIGN-CONTEXT.md` §2, Q4), so a `charge.*` event can overtake its paired `payment_intent.*` event—though a small sequential capture of 6 flows in test mode may or may not trigger an inversion.
- **How to measure:** In the arrival-ordered capture log for F1–F6, check per `purchase_key` whether any `charge.succeeded` arrives before `payment_intent.succeeded`, any `charge.failed` arrives before `payment_intent.payment_failed`, or any `charge.*` arrives before `payment_intent.created`.
- **Pass/hit condition:** Count `>= 1` (out of 6).

## Resolution (fill in after capture — do not edit predictions above)

| ID | Predicted | Confidence | Observed | Hit? (Y/N) | Notes / Evidence path |
|---|---|---|---|---|---|
| P1 | `>= 4 / 6` flows with same-second `created` collision | 75% | Pending | Pending | Pending |
| P2 | `0` `refund.*`/`charge.dispute.*` events with `turnstile_scope=one_time` | 75% | Pending | Pending | Pending |
| P3 | `>= 1 / 6` flows with `charge.*` arriving before paired `payment_intent.*` | 50% | Pending | Pending | Pending |

## Post-capture calibration note
- **Date resolved:** Pending
- **Capture commit / run path:** Pending
- **What surprised me and why:** Pending
