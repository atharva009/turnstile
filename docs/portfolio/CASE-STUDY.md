# Turnstile: making Stripe webhooks safe to act on

A case study of a webhook gateway I built for a course project. Every number below is copied from a generated evidence file in the repository; the source is in an HTML comment beside it, and `scripts/check-honesty.py` checks that each number appears in its source.

## The problem

Picture the one backend engineer at a small online store. Payments go through Stripe, and Stripe tells the store what happened by sending webhooks: "payment succeeded", "charge refunded", "dispute opened". The usual first version is an inline handler that verifies the signature and calls the order system straight away.

That works until Stripe behaves the way its documentation says it may. Webhooks are delivered at least once, so the same event can arrive twice and an order ships twice. They are not delivered in a fixed order, so a "payment succeeded" can arrive before the event it follows, and an order can be marked wrongly. And anyone who finds the endpoint can post a forged event unless every request is checked.

Out-of-order delivery is not hypothetical. In my own Stripe test-mode capture it happened once in 36 events: for the dispute flow, `payment_intent.succeeded` arrived before `charge.succeeded`, which Stripe had created two seconds earlier. <!-- source: docs/evidence/FINDINGS.md -->

## What I built

Turnstile sits between Stripe and the order service. It accepts each webhook, checks the signature and timestamp, stores the event exactly once before acknowledging it, and then delivers each purchase's events to the order service one at a time, in an order the purchase's lifecycle allows.

```mermaid
flowchart LR
  S[Stripe] -->|webhook| R[Receiver C1<br/>signature, timestamp, mode]
  R --> K[Resolver C2<br/>purchase key, scope tag]
  K --> Q[(Queue C3<br/>PostgreSQL, one row per event id)]
  Q --> W[Worker C4<br/>lease, retries, rate limit]
  W <--> L[Lifecycle C5<br/>audited transition table]
  W --> F[Forwarder C7<br/>signed POST]
  F --> O[Order service]
  Q -.-> V[Record view C6<br/>every rejected or held event, with its reason]
```

In plain terms:

- The receiver rejects anything with a bad signature, a stale timestamp (older than 300 s) or the wrong mode, and stores nothing for it. <!-- source: docs/DECISIONS.md -->
- Each event is stored once; a duplicate is acknowledged and dropped, and acknowledgement happens only after the database commit.
- A worker delivers events one purchase at a time. If an event arrives before its predecessor (a refund before the payment, say), it is held and released automatically once the predecessor is delivered.
- If the order service is down, delivery is retried with capped backoff and never given up; the event stays queued with a recorded reason.
- Every rejected or held event keeps a reason in the database, so "what happened to this event?" has an answer.

The scope is seven components (receiver, resolver, queue, worker, lifecycle, record view, forwarder), cut down from twelve in the original design, because the cut components were the only ones that cleared certain states, which would have left events stuck with no way out. <!-- source: docs/DECISIONS.md -->

Stack: Java 21, Spring Boot, PostgreSQL 16, tested offline against an embedded PostgreSQL. <!-- source: docs/turnstile.card.md -->

## The measurable improvement

I compared Turnstile with the usual inline handler (verify, then forward at once) on exactly the same inputs, both sending to the same stub order service.

Headline: across the same 500 sampled event orderings, the inline handler passed an illegal lifecycle step to the order service in 469 of them; Turnstile did in 0. <!-- source: docs/evidence/BASELINE.md -->

The full comparison, copied from the generated baseline report:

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

The first table sends every captured event three times; the second replays each captured flow in 100 sampled orderings per flow. <!-- source: docs/evidence/BASELINE.md -->

Supporting measurements, all on my laptop:

- Acknowledgement latency under a burst of 1000 POSTs from 16 clients: p99 10.8 ms. <!-- source: RUN_LOG.md -->
- Rate limit: a burst of 6000 events with R = 20, 0 dropped, and at most 20 sends in any one-second window, measured at the send. <!-- source: RUN_LOG.md -->
- Forged or stale requests: a tampered body, a 301 s old timestamp and a missing signature each got 400 and stored 0 rows. <!-- source: RUN_LOG.md -->

## How I know it works

Known answers. I captured six real payment flows in Stripe test mode (card payment, decline then retry, full refund, partial refund, dispute, and an untagged payment that should be ignored). Replaying each flow through the lifecycle table ends in the outcome I wrote down before the capture, and the live runs below end in the same states. <!-- source: docs/evidence/SIMULATION.md --> <!-- source: docs/evidence/HONEST-RUN.md -->

Every ordering. At the decision level, every possible ordering of each captured flow reaches the same final state, for example all 40320 orderings of the full-refund flow. End to end, through HTTP, the database, the worker and the stub, I sampled 500 orderings, and all 500 passed. <!-- source: docs/evidence/SIMULATION.md --> <!-- source: docs/evidence/BASELINE.md -->

What that does and doesn't show: it shows the table is consistent on the flows I captured, not that it matches Stripe on flows I didn't capture.

Mutation checks. To show the tests can actually catch the bugs they target, a script breaks the code in a temporary copy and confirms the right test fails:

- removing the database's duplicate guard makes the duplicate test fail;
- removing the "only take purchases whose next event is due" filter makes the worker test fail, because one purchase in backoff then blocks another for longer than the 3000 ms bound; <!-- source: RUN_LOG.md -->
- deleting one transition row makes the end-to-end ordering test fail, with only 300 of 500 sampled orderings passing. <!-- source: RUN_LOG.md -->

A real bug, caught. The original design's claim query kept re-selecting a purchase whose next event was waiting out a retry delay, starving every other purchase. With the fixed query, a test delivered the waiting-behind purchase after 20 ms; with the old query restored, it was not delivered within the 3,000 ms bound. <!-- source: docs/AI-ERROR-LOG.md -->

Two live runs. I ran the whole system twice against Stripe test mode on my laptop, with deliberate break attempts: a forged signature, a re-sent duplicate, a wrong-mode event, an untagged purchase, and stopping the order service. Both runs passed every check with the same counts: 41 events received, 36 delivered, 0 duplicate deliveries, at most 4 sends in any second. <!-- source: RUN_LOG.md --> To be precise about the outage test: the order service was stopped for 2.7 s, long enough for one failed delivery attempt, and the event was delivered after it restarted; it was not a sustained outage. <!-- source: docs/evidence/HONEST-RUN.md -->

## Verified vs inferred

What Turnstile records itself (HTTP responses, stored rows and their reasons, delivery records) is verified, and so are the counts the tests and scripts compute from those records. The latency and rate figures are real measurements, but on my laptop, not on production hardware. The transition table is partly inferred: 12 of its 27 rows were proposed to cover orderings the capture didn't show, and kept after my audit rather than observed from Stripe. <!-- source: docs/evidence/TRANSITIONS-CANDIDATE.md --> Some things are not measured at all: live-mode behaviour, long outages, and what a real order service can absorb. The full field-by-field boundary is in [ATTESTATION.md](../ATTESTATION.md).

## Failure modes, and the one limitation it cannot verify

From the project card ([turnstile.card.md](../turnstile.card.md)):

- Order service down: events stay queued and are retried with capped backoff, never dropped; later events of the same purchase wait behind the stuck one, while other purchases carry on.
- Database down: the webhook gets a 500 and nothing is stored, so Stripe retries it later; an outage longer than Stripe's retry window would lose events, and there is no replay from Stripe's API. <!-- source: docs/turnstile.card.md -->
- Uncaptured flows (3D Secure, Checkout Sessions, a refund and a dispute on the same charge): their events have no rows in the table, so they would be held and flagged for a human.
- Rate: the limit holds at the send; what the order service sees on arrival also depends on network latency after the send.

The one limitation it cannot verify, from the PR description ([PR.md](../PR.md)): whether the order service treats deliveries correctly. A 2xx means "received", not "processed", and after a lost lease or a dropped connection the same event can be delivered twice. If the order service doesn't deduplicate by event id, or treats a stale "no-op" delivery (such as a late decline after the purchase is paid) as a state change, it can double-apply an order or mark a paid order as failed.

## Where AI helped and where it didn't

Claude Code wrote the code, scripts and tests and ran the checks; Claude planned the phases, drafted the Claude Code prompts and first versions of decisions D1–D8, the flow list, the first AI-error-log entries and the predictions template, and reviewed every report; I refined the wording of those drafts myself. The original design came from Gru, a design persona run inside Claude. Gemini was not used to build or document this repository. The AI's mistakes, from a missing command-line flag to a script that hung on a terminal read, are logged with how each was caught in [AI-ERROR-LOG.md](../AI-ERROR-LOG.md), and every decision that changed the design is recorded in my words in [DECISIONS.md](../DECISIONS.md). The live Stripe runs were mine, from my own terminal.

## Demo

- Repository: [github.com/atharva009/turnstile](https://github.com/atharva009/turnstile)
- Pull request: [https://github.com/atharva009/turnstile/pull/1](https://github.com/atharva009/turnstile/pull/1)
- Live run transcript (redacted): [HONEST-RUN-TERMINAL.md](../evidence/HONEST-RUN-TERMINAL.md)
- Video: [explainer video](https://youtu.be/8j9wq3TmsTY)
