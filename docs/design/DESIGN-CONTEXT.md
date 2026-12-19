# Turnstile — Design Context

A faithful record of what this repository says about Turnstile's design. It is not a redesign, a cleanup, or a recommendation. Every factual line cites `path:line`. "NOT SPECIFIED IN REPO" marks anything the repository does not state.

**Reading conventions**

- **Authorship.** The report states that Part 1 reproduces Gru's output unedited, and that the only text written by Atharva inside Part 1 is the Personal Addition (`assignment-2/Turnstile_Boondoggle_Report.md:9`). So every design text in sections 2–18 is **Gru's output** unless marked otherwise. Where Gru's text records that the user decided, confirmed, or reasoned something ("You decided", "DECIDED BY: user", "Your reasoning", "user decision"), this file says **user decision (recorded by Gru)** and cites that line. Where Gru proposed something and the source does not show the user accepting it, this file says **Gru proposal (acceptance not shown)**.
- **Status labels.** These come from the source's own words: LOCKED, PROVISIONAL, [PROPOSED], OPEN, Decided, Resolved, Closed, accepted, confirmed. Where the source gives none, this file writes "status not stated".
- **Verbatim blocks.** These are copied from source lines by script, in ```text fences, with the source range written above each one. Inside tables, the only change made to verbatim text is escaping `|` as `\|` so the table renders.
- **Execution.** Nothing in the design was ever executed. No step output named in the Boondoggle Score exists anywhere in the repository (filesystem search on 2026-12-18 for HYPOTHESIS.md, SCHEMA.md, transitions.csv, sequences.md, V1__core.sql, events.csv, FLOWS.md, FINDINGS.md, EXIT.md, VERDICTS.md, BUILD-NOTES.md, and `spikes/`, `stub-order-service/`, `acceptance/`, `turnstile/` directories returned no Turnstile matches).

---

## 1. Source index

| Path | Modified | What it is | Used for |
|---|---|---|---|
| `assignment-2/Turnstile_Boondoggle_Report.md` | 2026-10-03 20:53 | Week 2 Boondoggle Report. Part 1 holds Gru's output unedited: /v0, /v1, Personal Addition, /v2, /v3, /v4 (Attempts 1–3), /s1 (Attempts 1–4), Boondoggle Score Attempts 1–2. Part 2 holds the reflection (`assignment-2/Turnstile_Boondoggle_Report.md:5-11`). | S1, primary source for everything |
| `"assignment-2/Turnstile — Assembled SDD (all attempts, all flags).md"` | 2026-10-03 20:32 | Gru's `/assemble` output, a condensed record of all sections (`"assignment-2/Turnstile — Assembled SDD (all attempts, all flags).md":1-7`) | S2: Formulation Ledger, /s1 Attempts 3–4, cross-checks. Its REFLECTION placeholder (`"assignment-2/Turnstile — Assembled SDD (all attempts, all flags).md":305-317`) is ignored. |
| `"assignment-2/Turnstile — Boondoggle Score (Attempt 1, partial).md"` | 2026-10-03 19:33 | Score Attempt 1 (25 steps). Byte-identical to `assignment-2/Turnstile_Boondoggle_Report.md:1806-2571` apart from a trailing newline (diff run 2026-12-18). | S3: Score merge, early-table check |
| `"assignment-2/Turnstile — Boondoggle Score (Attempt 2, full).md"` | 2026-10-03 20:12 | Score Attempt 2 (46 steps). Byte-identical to `assignment-2/Turnstile_Boondoggle_Report.md:2590-3688` apart from a trailing newline (diff run 2026-12-18); line N here equals report line N+2589. | S3: DDL copy, Score merge |
| `"assignment-2/Turnstile — _s1 Core Components (Attempt 1).md"` | 2026-10-03 19:58 | /s1 Attempt 1. Identical to `assignment-2/Turnstile_Boondoggle_Report.md:1073-1607` (diff run 2026-12-18). | Not cited; the report is preferred (S3) |
| `"assignment-2/Turnstile — _s1 Core Components (Attempt 2) + _v4 Attempt 3.md"` | 2026-10-03 20:02 | /s1 Attempt 2 and /v4 Attempt 3. Identical to `assignment-2/Turnstile_Boondoggle_Report.md:1625-1717` (diff run 2026-12-18). | Not cited; the report is preferred (S3) |
| `final-project-pitch-film/turnstile-film/BUILT-VS-PLANNED.md` | 2026-11-24 18:08 | Film audit of what exists versus what is planned | §19 only (plus one fact in §5) |
| `final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md` | 2026-11-24 19:26 | Final explainer-film project brief | §19 only |
| `final-project-pitch-film/turnstile-film/FRICTIONAL.md` | 2026-11-24 19:27 | Film friction log, with Part A carried over from the pitch film (2026-10-23) | §19 only |
| `final-project-pitch-film/turnstile-film/FACTCHECK.md` | 2026-11-24 18:08 | Film fact check | §19 only |

Not used (S5): `assignment-2/Gru.md`, `assignment-2/week2-gru-sdd-raw.md`, `brutalist.art/`, render artifacts, the PDF, pitch-level copies, and the instructor's gru-session example.

---

## 2. Problem statement and scope

**Locked /v0 formulation.** Status: **LOCKED**. Locked by the user with the words "Locked. This is the thing I'm building." (`assignment-2/Turnstile_Boondoggle_Report.md:478`, `assignment-2/Turnstile_Boondoggle_Report.md:269`). Source field: "User-written" (`assignment-2/Turnstile_Boondoggle_Report.md:481`). Verbatim, `assignment-2/Turnstile_Boondoggle_Report.md:480-487`:

```text
LOCKED FORMULATION: "Turnstile is an inbound webhook gateway that acts the moment Stripe POSTs an event to it, and produces, for each purchase, a stream of signature-verified events delivered at least once with Stripe's duplicates removed, only in legal lifecycle order, and at a capped rate the order service can absorb during a flash-sale burst, plus a reasoned record of every event it held back or rejected, for the backend engineer at a small online store."
Source: User-written
Thing: inbound webhook gateway | Insertion point: Stripe POSTs an event | Output: a per-purchase stream of verified, deduplicated, lifecycle-ordered, rate-capped events, plus a reasoned hold/reject record | User: the one backend engineer at a small online store, who owns and is on call for the order service
Definitions: purchase = one PaymentIntent, with the purchase key = `pi_...` ID used for the partition, the state machine, and the mapping | signature-verified = valid HMAC, timestamp within 5-minute tolerance, livemode true | duplicate = same Stripe event ID | legal lifecycle order = legal transition from the purchase's current state | capped rate = consumer token bucket, with order-service backpressure out of scope for v1
Domain fact (Q4): Stripe doesn't guarantee delivery order. The `created` field has one-second resolution, so distinct events can share a timestamp, which makes time-sorting and timestamp-dedup wrong. Events for one purchase span several object types and have to be mapped to one key before ordering.
Initial component list (Q5): (1) Receiver with signature, tolerance, and livemode checks; (2) Purchase Key Resolver; (3) Event ID store; (4) Kafka topic partitioned by purchase key; (5) Rate-limited consumer; (6) Lifecycle state machine plus purchase state table; (7) Holding table with timeout; (8) Held/rejected record with reasons; (9) Forwarder passing the event ID
Scope decisions recorded: subscriptions are out of scope for v1 (user decision, goes to /p2)
Overrides: none
```

Earlier, unlocked formulations exist at `assignment-2/Turnstile_Boondoggle_Report.md:59` (Attempt 1, "not locked"), `assignment-2/Turnstile_Boondoggle_Report.md:111` (Attempt 2, "not locked"), `assignment-2/Turnstile_Boondoggle_Report.md:180` (Attempt 3, "not locked (pending the purchase-key definition)"), and `assignment-2/Turnstile_Boondoggle_Report.md:256` (Attempt 4, "(pending user confirmation)"). They are not reproduced here.

**Target user.** "the one backend engineer at a small online store, who owns and is on call for the order service" (`assignment-2/Turnstile_Boondoggle_Report.md:482`). The user model is a persona, not an observed client (`assignment-2/Turnstile_Boondoggle_Report.md:357`).

**Confirmed problem summary** (/v1 Attempt 2). The gate exchange "Summary confirmed with that change. Ready to close /v1." is recorded as user confirmation (`assignment-2/Turnstile_Boondoggle_Report.md:452`). Summary text: `assignment-2/Turnstile_Boondoggle_Report.md:450`. The operator alert appears only in the success condition, because the user ruled it a secondary signal (`assignment-2/Turnstile_Boondoggle_Report.md:436-437`).

**What is new, per the user's /v1 Q4 answer.** Lifecycle-aware admission, plus a per-purchase record of held and rejected events with reasons. Verification, dedup, buffering and the rate cap are explicitly **not** claimed as new (`assignment-2/Turnstile_Boondoggle_Report.md:315`).

**In scope**, as stated in the design:
- Event families mapped to a purchase key: `payment_intent.*`, `charge.*`, `checkout.session.*`, `refund.*`, `charge.dispute.*` (`assignment-2/Turnstile_Boondoggle_Report.md:684-686`)
- One-time PaymentIntents tagged `turnstile_scope=one_time`. Status: Decided (`assignment-2/Turnstile_Boondoggle_Report.md:1079`, `assignment-2/Turnstile_Boondoggle_Report.md:1602`)
- Test and live as separate deployments with a configured mode (`assignment-2/Turnstile_Boondoggle_Report.md:802`)

**Out of scope**, as stated in the design:
- Subscriptions for v1. User decision, goes to /p2 (`assignment-2/Turnstile_Boondoggle_Report.md:486`, `assignment-2/Turnstile_Boondoggle_Report.md:262`)
- Order-service backpressure for v1 (`assignment-2/Turnstile_Boondoggle_Report.md:483`, in the locked "capped rate" definition)
- Multi-process workers for v1. Goes to /p2 (`assignment-2/Turnstile_Boondoggle_Report.md:806`)
- Multi-provider routing, transformations, multi-tenancy, and a config UI. User's Q9 answer (`assignment-2/Turnstile_Boondoggle_Report.md:384`)
- Legacy charges with no PaymentIntent (#29). Status: Closed, out of scope (`assignment-2/Turnstile_Boondoggle_Report.md:1641`, `assignment-2/Turnstile_Boondoggle_Report.md:1710`)
- Order-service business state. The order service owns it; Turnstile's state means "handed over and acknowledged". User leaning, to be tested in /s3 (`assignment-2/Turnstile_Boondoggle_Report.md:382`)

**Deployment target.** One free-tier VM running Turnstile and Postgres. The Q6 answer (Compose with single-broker Kafka) was superseded for Q7 reasons (`assignment-2/Turnstile_Boondoggle_Report.md:339`, `assignment-2/Turnstile_Boondoggle_Report.md:341`). The build is solo, 3 weeks, free tiers (`assignment-2/Turnstile_Boondoggle_Report.md:339`).

---

## 3. Components

**One-line list.** Gru's /v4 Attempt 1 text, marked [PROPOSED] there (`assignment-2/Turnstile_Boondoggle_Report.md:895`). "C1–C12: confirmed" in /v4 Attempt 2 (`assignment-2/Turnstile_Boondoggle_Report.md:1007`). Verbatim, `assignment-2/Turnstile_Boondoggle_Report.md:896`:

```text
C1 Receiver (signature, tolerance, mode, signature-failure counter) · C2 Purchase Key Resolver · C3 Event Queue (dedup, persistence, `held`/`waiting` status) · C4 Worker (token bucket, lease, fencing, scheduled retries) · C5 Lifecycle State Machine + purchase state table (including no-ops) · C6 Record · C7 Forwarder · C8 Operator Alert (per-cause alerts, rate alerts, dead-man's heartbeat) · C9 Manual Release · C10 Redrive · C11 Recovery Job (replay entry path) · C12 Backup Job
```

**Status of the whole /s1 component set.** /s1 Attempt 2 states: "Components and sections not listed below are unchanged from Attempt 1, with every [PROPOSED] marker accepted" (`assignment-2/Turnstile_Boondoggle_Report.md:1627`). Phase 2 closed (`assignment-2/Turnstile_Boondoggle_Report.md:1774`). Language and runtime are **[PROVISIONAL — /p3]** (`assignment-2/Turnstile_Boondoggle_Report.md:2594`). No component is labelled LOCKED anywhere in the source.

**Latest attempts.** /s1 Attempt 4 is the latest (`assignment-2/Turnstile_Boondoggle_Report.md:1748-1757`). Attempt 4 = Attempt 3 + two changes. Attempt 3 = Attempt 2 + the claim rule. Attempt 2 = Attempt 1 + the listed deltas (`assignment-2/Turnstile_Boondoggle_Report.md:1627`, `assignment-2/Turnstile_Boondoggle_Report.md:1737`, `assignment-2/Turnstile_Boondoggle_Report.md:1757`). Dependencies below come from the component summary table (`assignment-2/Turnstile_Boondoggle_Report.md:1570-1583`).

**Verbatim component summary**, `assignment-2/Turnstile_Boondoggle_Report.md:1570-1583`:

```text
| Component | Needs served | Inputs from | Outputs to |
| --- | --- | --- | --- |
| C1 Receiver | N1, N2, N4, N5 | Stripe via proxy; C11 (replay) | Stripe (HTTP status); C2; C8 (counter) |
| C2 Resolver | N3, N5 | C1; purchase scope columns | C3 (insert/reject); purchase scope columns |
| C3 Event Queue | N1, N2, N3, N6, N8 | C1/C2, C4, C5, C9, C10, C11 | C4 (claims); C6 (view) |
| C4 Worker | N1, N3, N4, N6 | C3; token bucket; purchases | C5; C7; C3 and purchases (fenced); C8 |
| C5 Lifecycle | N3, N6, N7 | C4; transition table; sweeper tick | C4 (decision); C3 (sweeper reasons); C8 |
| C6 Record | N5 | C3; `ops_log` writers | Engineer (CLI/SQL); C8 (counters) |
| C7 Forwarder | N1, N2, N3 | C4 | Order service; C4 (outcome) |
| C8 Operator Alert | N5, N6 | C1, C4, C5, C6, C12 | Alert channel; dead-man's switch; `ops_log` |
| C9 Manual Release | N7 | Engineer (CLI) | C3; purchases; `ops_log` |
| C10 Redrive | N6 | Engineer (CLI) | C3; purchases; `ops_log` |
| C11 Recovery Job | N8 (N5) | Engineer; Stripe Events API | C1 (replay path); `ops_log` |
| C12 Backup Job | N8, N5 | Schedule | Object storage; `ops_log`; C8 |
```

### C1 — Receiver
- **Responsibility:** authenticate a Stripe POST and make it durable before acknowledging; the P1 boundary (`assignment-2/Turnstile_Boondoggle_Report.md:1102`).
- **Inputs:** `POST /webhooks/stripe` raw body and `Stripe-Signature`; config for secret, mode, and a 512 KB max body; replay entries from C11 that skip HMAC and join at the mode check (`assignment-2/Turnstile_Boondoggle_Report.md:1106-1109`).
- **Outputs:** HTTP 200/400/413/500/503; parsed event plus `source` to C2; signature-failure counter to C8 (`assignment-2/Turnstile_Boondoggle_Report.md:1110-1113`).
- **State:** none of its own. It opens the single synchronous-commit transaction and responds only after commit (`assignment-2/Turnstile_Boondoggle_Report.md:1114`).
- **Dependencies:** see summary row (`assignment-2/Turnstile_Boondoggle_Report.md:1572`).
- **Status:** the three [PROPOSED] markers (512 KB, raw-byte proxy, 413 into the spike alert) were accepted in /s1 Attempt 2 (`assignment-2/Turnstile_Boondoggle_Report.md:1635`).

### C2 — Purchase Key Resolver
- **Responsibility:** map events from different object types to one key and one scope decision, from the payload alone (`assignment-2/Turnstile_Boondoggle_Report.md:1146`).
- **Inputs:** parsed event; tag config `turnstile_scope=one_time`; mapping table as a code constant; the purchase row's scope columns (`assignment-2/Turnstile_Boondoggle_Report.md:1150-1154`).
- **Outputs:** exactly one of admit / candidate / reject(reason) (`assignment-2/Turnstile_Boondoggle_Report.md:1155-1158`).
- **State:** writes only the purchase row's scope columns (`assignment-2/Turnstile_Boondoggle_Report.md:1159-1161`).
- **Dependencies:** see summary row (`assignment-2/Turnstile_Boondoggle_Report.md:1573`).
- **Status:** held-candidate cascade and sticky admission accepted; #29 closed out of scope (`assignment-2/Turnstile_Boondoggle_Report.md:1639-1641`).

### C3 — Event Queue (dedup + persistence + held status)
- **Responsibility:** exactly one durable row per acknowledged event, serving as dedup key, work item, and fate record (`assignment-2/Turnstile_Boondoggle_Report.md:1189`).
- **Inputs:** inserts from C1/C2 and C11; status transitions from C4, C5, C9, C10 (`assignment-2/Turnstile_Boondoggle_Report.md:1193-1195`).
- **Outputs:** claimable rows to C4; query surface for C6 (`assignment-2/Turnstile_Boondoggle_Report.md:1196`).
- **State:** owns `event_queue`; shape [PROPOSED], final schema belongs to /s3 (`assignment-2/Turnstile_Boondoggle_Report.md:1197`).
- **Attempt 4 change:** adds a `seq bigserial` column; claim index `(purchase_key, status, received_at, seq)` carried to /s3 (`assignment-2/Turnstile_Boondoggle_Report.md:1755`).
- **Dependencies:** see summary row (`assignment-2/Turnstile_Boondoggle_Report.md:1574`).
- **Status:** "The shape is accepted, including rejected events as rows in the queue" (`assignment-2/Turnstile_Boondoggle_Report.md:1645`).

### C4 — Worker
- **Responsibility:** move events to the order service at a capped rate, with at most one in-flight transition per purchase and no lock held across HTTP (`assignment-2/Turnstile_Boondoggle_Report.md:1226`).
- **Inputs:** in-process token bucket at R; due `pending` rows; purchase rows for the lease; config L, T, N, backoff (`assignment-2/Turnstile_Boondoggle_Report.md:1230-1234`).
- **Outputs:** decision request to C5; delivery request to C7; fenced commit; outage cause to C8 (`assignment-2/Turnstile_Boondoggle_Report.md:1235-1239`).
- **State:** claim transaction and fenced outcome transaction (`assignment-2/Turnstile_Boondoggle_Report.md:1240-1247`).
- **Attempt 3 change:** per-purchase head-of-line claim rule. Status: "decided" (`assignment-2/Turnstile_Boondoggle_Report.md:1736`). See §8.
- **Dependencies:** see summary row (`assignment-2/Turnstile_Boondoggle_Report.md:1575`).
- **Status:** waiting cascade, token-before-claim, and backoff accepted (`assignment-2/Turnstile_Boondoggle_Report.md:1649`).

### C5 — Lifecycle State Machine + purchase state table
- **Responsibility:** decide whether an event is placeable now for its purchase; "the part of Turnstile that is new" (`assignment-2/Turnstile_Boondoggle_Report.md:1279`).
- **Inputs:** `(purchase.current_state, event.type)`; the transition table; a sweeper tick (`assignment-2/Turnstile_Boondoggle_Report.md:1283-1286`).
- **Outputs:** `advance(next_state)`, `noop`, or `hold(premature)` (`assignment-2/Turnstile_Boondoggle_Report.md:1287-1290`).
- **State:** owns `purchases`; shape [PROPOSED] for /s3 (`assignment-2/Turnstile_Boondoggle_Report.md:1295`).
- **Attempt 2 change:** returns `deliver, state unchanged` for any row carrying the bypass flag (`assignment-2/Turnstile_Boondoggle_Report.md:1653`).
- **Dependencies:** see summary row (`assignment-2/Turnstile_Boondoggle_Report.md:1576`).
- **Status:** H sweeper accepted as part of C5 (`assignment-2/Turnstile_Boondoggle_Report.md:1653`). Table content NOT SPECIFIED IN REPO (see §7).

### C6 — Record
- **Responsibility:** one place to answer "what happened to this event or purchase, and why?" (`assignment-2/Turnstile_Boondoggle_Report.md:1324`).
- **Inputs:** `event_queue` rows with non-null `reason`; an `ops_log` table [PROPOSED] (`assignment-2/Turnstile_Boondoggle_Report.md:1328-1330`).
- **Outputs:** read-only view `turnstile_record` [PROPOSED]; CLI queries; counters to C8 (`assignment-2/Turnstile_Boondoggle_Report.md:1331-1333`).
- **State:** `ops_log` inserts by C8–C12 (`assignment-2/Turnstile_Boondoggle_Report.md:1334`).
- **Dependencies:** see summary row (`assignment-2/Turnstile_Boondoggle_Report.md:1577`).
- **Status:** `ops_log` and the view accepted (`assignment-2/Turnstile_Boondoggle_Report.md:1657`).

### C7 — Forwarder
- **Responsibility:** hand an event to the order service under a fixed contract and report exactly one outcome (`assignment-2/Turnstile_Boondoggle_Report.md:1356`).
- **Inputs:** payload, `event_id`, endpoint URL, timeout T (`assignment-2/Turnstile_Boondoggle_Report.md:1360`).
- **Outputs:** `POST <endpoint>` with `X-Stripe-Event-Id`; `X-Turnstile-Delivery: normal | bypass`; one of `ok`/`fail`/`timeout`/`conn_error` to C4 (`assignment-2/Turnstile_Boondoggle_Report.md:1361-1364`).
- **State:** none (`assignment-2/Turnstile_Boondoggle_Report.md:1365`).
- **Attempt 2 change:** every delivery is signed (#28) (`assignment-2/Turnstile_Boondoggle_Report.md:1662-1668`).
- **Dependencies:** see summary row (`assignment-2/Turnstile_Boondoggle_Report.md:1578`).
- **Status:** header and no-redirect rule accepted; #28 resolved (`assignment-2/Turnstile_Boondoggle_Report.md:1661-1662`).

### C8 — Operator Alert
- **Responsibility:** make sure every condition that needs a human reaches one, once per cause (`assignment-2/Turnstile_Boondoggle_Report.md:1389`).
- **Inputs:** the list of causes (`assignment-2/Turnstile_Boondoggle_Report.md:1393-1400`).
- **Outputs:** channel messages (Slack webhook or SMTP, a persona assumption); heartbeat ping to an external dead-man's switch (`assignment-2/Turnstile_Boondoggle_Report.md:1401-1403`).
- **State:** `alerts` table [PROPOSED]; `ops_log` entries for send failures (`assignment-2/Turnstile_Boondoggle_Report.md:1404`).
- **Dependencies:** see summary row (`assignment-2/Turnstile_Boondoggle_Report.md:1579`).
- **Status:** alerts table, 10-minute damping, and health-based heartbeat accepted (`assignment-2/Turnstile_Boondoggle_Report.md:1673`).

### C9 — Manual Release
- **Responsibility:** unstick a paid purchase when the machine is wrong, without a deploy and without permanently switching off checking (`assignment-2/Turnstile_Boondoggle_Report.md:1431`).
- **Inputs:** `turnstile release <purchase_key> --resume-state <state>`, run as a CLI over SSH (`assignment-2/Turnstile_Boondoggle_Report.md:1435-1437`).
- **Attempt 2 redesign:** the release-long lease was rejected; a `releasing` flag replaces it (`assignment-2/Turnstile_Boondoggle_Report.md:1677-1684`).
- **Outputs:** stuck rows delivered with the bypass reason and the bypass header; an `ops_log` entry (`assignment-2/Turnstile_Boondoggle_Report.md:1438-1440`).
- **Attempt 4 change:** `ops_log` records `ambiguous_order: true` for replayed rows that share a `created` second (`assignment-2/Turnstile_Boondoggle_Report.md:1754`).
- **Dependencies:** see summary row (`assignment-2/Turnstile_Boondoggle_Report.md:1580`).
- **Status:** redesigned in Attempt 2; CLI-over-SSH accepted (`assignment-2/Turnstile_Boondoggle_Report.md:1675`, `assignment-2/Turnstile_Boondoggle_Report.md:1684`).

### C10 — Redrive
- **Responsibility:** restore every purchase blocked by an outage with one command, bypassing nothing (`assignment-2/Turnstile_Boondoggle_Report.md:1471`).
- **Inputs:** `turnstile redrive --reason "order service unreachable" --since <t> --until <t>` (`assignment-2/Turnstile_Boondoggle_Report.md:1475`).
- **Outputs:** rows to `pending`; `blocked = false`; waiting rows re-pended; an `ops_log` entry (`assignment-2/Turnstile_Boondoggle_Report.md:1476`).
- **Dependencies:** see summary row (`assignment-2/Turnstile_Boondoggle_Report.md:1581`).
- **Status:** CLI and `attempt` reset accepted (`assignment-2/Turnstile_Boondoggle_Report.md:1688`).

### C11 — Recovery Job
- **Responsibility:** recover acknowledged-then-lost events from Stripe (`assignment-2/Turnstile_Boondoggle_Report.md:1502`).
- **Inputs:** restored database; restricted read-only Events key; `--since`; the configured mode (`assignment-2/Turnstile_Boondoggle_Report.md:1506-1510`).
- **Attempt 2 change:** margin is 3 days instead of 5 min (`assignment-2/Turnstile_Boondoggle_Report.md:1692`).
- **Outputs:** Events API events with `created ≥ since`, sent into C1's replay path with `source = replay`; an `ops_log` entry (`assignment-2/Turnstile_Boondoggle_Report.md:1511`).
- **Attempt 4 change:** collects the full window, then inserts in ascending `created` order (`assignment-2/Turnstile_Boondoggle_Report.md:1753`).
- **Dependencies:** see summary row (`assignment-2/Turnstile_Boondoggle_Report.md:1582`).
- **Status:** the margin [PROPOSED] was rejected and replaced with 3 days; ascending insert added in Attempt 4 (`assignment-2/Turnstile_Boondoggle_Report.md:1692`, `assignment-2/Turnstile_Boondoggle_Report.md:1750`).

### C12 — Backup Job
- **Responsibility:** make recovery state survive the volume it lives on (`assignment-2/Turnstile_Boondoggle_Report.md:1539`).
- **Inputs:** a schedule (6 h [PROPOSED], ≤ 24 h, well under 30 days); object-storage credentials (`assignment-2/Turnstile_Boondoggle_Report.md:1543-1545`).
- **Outputs:** `pg_dump -Fc` uploaded off the VM; an `ops_log` entry (`assignment-2/Turnstile_Boondoggle_Report.md:1546`).
- **Dependencies:** see summary row (`assignment-2/Turnstile_Boondoggle_Report.md:1583`).
- **Status:** 6 h interval, 15-minute retry, weekly restore test, off-peak scheduling, and concurrent backup in the disk measurement accepted (`assignment-2/Turnstile_Boondoggle_Report.md:1696`).

**Boundary overlaps.** One shared `repend(purchase_key, reason_filter)` function is called by C2, C4/C5, C9 and C10. Status: accepted (`assignment-2/Turnstile_Boondoggle_Report.md:1700`).

---

## 4. End-to-end flow

Primary flow, /v3 Attempt 1 (`assignment-2/Turnstile_Boondoggle_Report.md:670-725`), with the /v3 Attempt 2 changes (`assignment-2/Turnstile_Boondoggle_Report.md:796-808`), the /s1 claim rule (`assignment-2/Turnstile_Boondoggle_Report.md:1736`), and the order of operations Gru wrote into the Step 30 prompt (`assignment-2/Turnstile_Boondoggle_Report.md:3008-3041`). The Step 30 prompt is Gru-generated text and was never executed.

1. **Stripe POSTs** `POST /webhooks/stripe` with raw JSON and `Stripe-Signature`. A TLS reverse proxy forwards the raw bytes unchanged (`assignment-2/Turnstile_Boondoggle_Report.md:672-673`). Replayed events enter through a separate path and join at step 3 (`assignment-2/Turnstile_Boondoggle_Report.md:800`).
2. **Signature check.** HMAC-SHA256 over `"{t}.{raw_body}"`, with |now − t| ≤ 300 s (`assignment-2/Turnstile_Boondoggle_Report.md:677`).
3. **Mode check.** The configured mode (`test`/`live`) is compared with `livemode`. A mismatch writes a record row "wrong mode" (`assignment-2/Turnstile_Boondoggle_Report.md:802`).
4. **Resolver** extracts the purchase key from the payload, with no Stripe call (`assignment-2/Turnstile_Boondoggle_Report.md:683-691`).
5. **Persist** in one Postgres transaction with synchronous commit: `INSERT ... ON CONFLICT (event_id) DO NOTHING` (`assignment-2/Turnstile_Boondoggle_Report.md:695-697`, accepted `assignment-2/Turnstile_Boondoggle_Report.md:804`).
6. **Acknowledge** (see the contract below) (`assignment-2/Turnstile_Boondoggle_Report.md:700-703`).
7. **Worker** takes a rate token from an in-process bucket (`assignment-2/Turnstile_Boondoggle_Report.md:705`, `assignment-2/Turnstile_Boondoggle_Report.md:806`).
8. **Claim** under a lease (short transaction 1) (`assignment-2/Turnstile_Boondoggle_Report.md:708-710`). From /s1 Attempt 3 on, only the purchase's earliest due `pending` row is claimable (`assignment-2/Turnstile_Boondoggle_Report.md:1736`).
9. **Lifecycle check.** The transition table gives advance, no-op, or hold (`assignment-2/Turnstile_Boondoggle_Report.md:712-715`, no-op added `assignment-2/Turnstile_Boondoggle_Report.md:807`).
10. **Forwarder** POSTs to the order service with `X-Stripe-Event-Id`, timeout T (`assignment-2/Turnstile_Boondoggle_Report.md:717-718`), signed per #28 (`assignment-2/Turnstile_Boondoggle_Report.md:1662-1668`).
11. **Fenced commit** (short transaction 2) advances state, marks the row delivered, and re-pends held rows (`assignment-2/Turnstile_Boondoggle_Report.md:720-722`, accepted `assignment-2/Turnstile_Boondoggle_Report.md:808`).
12. **Output.** The event is delivered, or a record row with a reason exists (`assignment-2/Turnstile_Boondoggle_Report.md:724-725`).

Failure branches: `assignment-2/Turnstile_Boondoggle_Report.md:729-735` (Attempt 1) and `assignment-2/Turnstile_Boondoggle_Report.md:830-834` (Attempt 2).

**Response-code contract.** Who sends what, and when relative to the DB commit:

| Condition | Code | Timing vs commit | Source |
|---|---|---|---|
| Body over the size limit (512 KB) | 413 | before any DB work; increments counter | `assignment-2/Turnstile_Boondoggle_Report.md:1134`, `assignment-2/Turnstile_Boondoggle_Report.md:3009-3011` |
| Bad signature or timestamp outside 300 s | 400 | no DB row written | `assignment-2/Turnstile_Boondoggle_Report.md:1116`, `assignment-2/Turnstile_Boondoggle_Report.md:3012-3015` |
| Verified event inserted, including rejection rows | 200 | only after the transaction commits | `assignment-2/Turnstile_Boondoggle_Report.md:1114`, `assignment-2/Turnstile_Boondoggle_Report.md:693`, `assignment-2/Turnstile_Boondoggle_Report.md:701` |
| Duplicate (conflict on `event_id`) | 200 | no record row | `assignment-2/Turnstile_Boondoggle_Report.md:702`, `assignment-2/Turnstile_Boondoggle_Report.md:805` |
| Mode mismatch | 200 | after the "wrong mode" row commits | `assignment-2/Turnstile_Boondoggle_Report.md:1136` |
| Commit or storage failure | 500 | the commit did not complete; never a 4xx | `assignment-2/Turnstile_Boondoggle_Report.md:703`, `assignment-2/Turnstile_Boondoggle_Report.md:885`, `assignment-2/Turnstile_Boondoggle_Report.md:1118`, `assignment-2/Turnstile_Boondoggle_Report.md:3039-3041` |
| Shutdown in progress | 503 | — | `assignment-2/Turnstile_Boondoggle_Report.md:1119` |

The Step 30 prompt orders it as: size check, signature check, parse, then one transaction, then commit, then respond (`assignment-2/Turnstile_Boondoggle_Report.md:3008-3041`). P1: "nothing is acknowledged before it is durable" (`assignment-2/Turnstile_Boondoggle_Report.md:570`).

---

## 5. Data model

### 5.1 V1__core.sql DDL (verbatim)

- **Label:** Gru-generated text inside the **Step 28** Claude-task prompt (`assignment-2/Turnstile_Boondoggle_Report.md:2842-2854`). It was never executed.
- **Status:** Step 27 requires the schema document to be marked **[PROVISIONAL — /s3, /p3]** (`assignment-2/Turnstile_Boondoggle_Report.md:2836`). The score calls the Step 27 schema "[PROVISIONAL]" (`assignment-2/Turnstile_Boondoggle_Report.md:3684`).
- **No file:** no `.sql` file exists. `final-project-pitch-film/turnstile-film/BUILT-VS-PLANNED.md:34` lists "Database schema / `V1__core.sql` migration" under Planned, and the repo search on 2026-12-18 found no `V1__core*` file.

Copied from `"assignment-2/Turnstile — Boondoggle Score (Attempt 2, full).md":265-341`. The request named 265-340, but line 341 is the final line of the `CREATE VIEW` statement, so it is included.

```text
FLYWAY MIGRATION V1__core.sql — create exactly this:

CREATE TABLE purchases (
  purchase_key     text PRIMARY KEY,
  admitted         boolean NOT NULL DEFAULT false,
  out_of_scope     boolean NOT NULL DEFAULT false,
  current_state    text NOT NULL DEFAULT '<INITIAL_STATE>',
  blocked          boolean NOT NULL DEFAULT false,
  releasing        boolean NOT NULL DEFAULT false,
  resume_state     text,
  released_at      timestamptz,
  released_by      text,
  claimed_by       text,
  lease_expires_at timestamptz,
  claim_version    bigint NOT NULL DEFAULT 0,
  CHECK (NOT (admitted AND out_of_scope))
);

CREATE TABLE event_queue (
  seq                  bigserial NOT NULL UNIQUE,
  event_id             text PRIMARY KEY,
  purchase_key         text REFERENCES purchases(purchase_key),
  type                 text NOT NULL,
  stripe_created       bigint NOT NULL,
  api_version          text,
  livemode             boolean NOT NULL,
  payload              jsonb NOT NULL,
  source               text NOT NULL CHECK (source IN ('webhook','replay')),
  received_at          timestamptz NOT NULL DEFAULT now(),
  status               text NOT NULL CHECK (status IN ('pending','held','waiting','delivered','rejected')),
  reason               text CHECK (reason IN (
                         'wrong mode','event type out of scope','no PaymentIntent yet',
                         'purchase out of scope','purchase never admitted',
                         'unplaceable: machine suspect','order service unreachable',
                         'waiting: purchase blocked','waiting: release in progress',
                         'bypassed lifecycle check: manual release',
                         '<PREMATURE_REASON>')),
  bypass               boolean NOT NULL DEFAULT false,
  revived_from_suspect boolean NOT NULL DEFAULT false,
  attempt              int NOT NULL DEFAULT 0,
  next_attempt_at      timestamptz NOT NULL DEFAULT now(),
  held_since           timestamptz,
  delivered_at         timestamptz,
  CHECK (status NOT IN ('held','waiting','rejected') OR reason IS NOT NULL),
  CHECK (status <> 'rejected' OR bypass = false)
);
CREATE INDEX eq_claim  ON event_queue (purchase_key, status, received_at, seq);
CREATE INDEX eq_due    ON event_queue (status, next_attempt_at);
CREATE INDEX eq_reason ON event_queue (reason, received_at);

CREATE TABLE ops_log (
  id           bigserial PRIMARY KEY,
  at           timestamptz NOT NULL DEFAULT now(),
  kind         text NOT NULL CHECK (kind IN ('backup ok','backup failed','restore test ok',
                 'restore test failed','release','redrive','recovery run','alert send failed',
                 'resolved without release: late predecessor','revived machine suspect')),
  actor        text,
  purchase_key text,
  detail       jsonb NOT NULL DEFAULT '{}'
);

CREATE TABLE alerts (
  cause_key    text PRIMARY KEY,
  opened_at    timestamptz NOT NULL,
  last_sent_at timestamptz,
  resolved_at  timestamptz,
  count        int NOT NULL DEFAULT 0,
  send_failing_since timestamptz,
  last_error   text
);

CREATE VIEW turnstile_record AS
  SELECT 'event' AS source_kind, received_at AS at, purchase_key, event_id, type, status, reason,
         NULL::text AS actor, NULL::jsonb AS detail
  FROM event_queue WHERE reason IS NOT NULL
  UNION ALL
  SELECT 'ops', at, purchase_key, NULL, NULL, NULL, kind, actor, detail FROM ops_log;
```

**Diff result.** `"assignment-2/Turnstile — Boondoggle Score (Attempt 2, full).md":265-341` against `assignment-2/Turnstile_Boondoggle_Report.md:2854-2930`: **identical**. `diff` printed no output; run 2026-12-18.

### 5.2 Early `event_queue`-only table (Score Attempts 1 and 2, disk-spike benchmark)

This table appears inside the Step 4 disk-benchmark prompt as "TABLE UNDER TEST". It is Gru-generated and never executed.

- Score Attempt 1: `"assignment-2/Turnstile — Boondoggle Score (Attempt 1, partial).md":75-85` = `assignment-2/Turnstile_Boondoggle_Report.md:1880-1890`
- Score Attempt 2 (full replacement of Step 4): `"assignment-2/Turnstile — Boondoggle Score (Attempt 2, full).md":36-46` = `assignment-2/Turnstile_Boondoggle_Report.md:2625-2635`

All four copies are identical (diff run 2026-12-18). Verbatim, `assignment-2/Turnstile_Boondoggle_Report.md:1880-1890`:

```text
CREATE TABLE event_queue (
  event_id        text PRIMARY KEY,
  purchase_key    text NOT NULL,
  type            text NOT NULL,
  stripe_created  bigint NOT NULL,
  payload         jsonb NOT NULL,
  received_at     timestamptz NOT NULL DEFAULT now(),
  status          text NOT NULL DEFAULT 'pending',
  attempt         int NOT NULL DEFAULT 0,
  next_attempt_at timestamptz NOT NULL DEFAULT now()
);
```

### 5.3 /s1 Attempt 1 proposed shapes (C3, C5)

`event_queue` columns from C3, marked [PROPOSED shape; the final schema belongs to /s3]. Verbatim, `assignment-2/Turnstile_Boondoggle_Report.md:1197-1201`:

```text
- **STATE CHANGES:** It owns `event_queue` \[PROPOSED shape; the final schema belongs to /s3\]:
  - Columns: `event_id` (PK), `purchase_key`, `type`, `stripe_created`, `api_version`, `payload` (jsonb), `source`, `received_at`, `status`, `reason`, `attempt`, `next_attempt_at`, `held_since`, and `delivered_at`.
  - `status` ∈ {`pending`, `held`, `waiting`, `delivered`, `rejected`}.
  - **Rejected events are also rows here** \[PROPOSED\]. Every acknowledged event, delivered or not, has exactly one row keyed by `event_id`. This makes P1 checkable with a single query.
  - A CHECK constraint requires `reason` to be non-null when `status` ∈ {`held`, `waiting`, `rejected`}, and restricts `reason` to the /v3 vocabulary.
```

`purchases` columns from C5, marked [PROPOSED shape for /s3]. The request cited `assignment-2/Turnstile_Boondoggle_Report.md:1290`; the column list is at `assignment-2/Turnstile_Boondoggle_Report.md:1295-1298`. Verbatim:

```text
- **STATE CHANGES:** C5 owns `purchases` \[PROPOSED shape for /s3\]:
  - Columns: `purchase_key` (PK), `admitted`, `out_of_scope`, `current_state`, `blocked`, `claimed_by`, `lease_expires_at`, `claim_version`, `released_at`, `released_by`, and `resume_state`.
  - C5 writes lifecycle columns *only through C4's fenced transaction*.
  - C2 writes only the scope columns.
```

`alerts` table, C8 [PROPOSED]. Verbatim, `assignment-2/Turnstile_Boondoggle_Report.md:1404`:

```text
- **STATE CHANGES:** An `alerts` table \[PROPOSED\] with columns `cause_key`, `opened_at`, `last_sent_at`, `resolved_at`, and `count`, used to deduplicate by cause. `ops_log` entries for every send failure.
```

### 5.4 Tables and columns described in prose but not in the DDL

- **`purchases`:** every C5 column is in the DDL, plus `releasing` (added by the C9 redesign, `assignment-2/Turnstile_Boondoggle_Report.md:1679`). Nothing from prose is missing.
- **`event_queue`:** `sig_valid` is referred to in Step 31 ("every row's `sig_valid` path passed", `assignment-2/Turnstile_Boondoggle_Report.md:3094`) but is not a DDL column. The capture tool's `sig_valid` field (`assignment-2/Turnstile_Boondoggle_Report.md:2228-2229`) belongs to the spike, not to `event_queue`. One-time bypass flag (`assignment-2/Turnstile_Boondoggle_Report.md:1443`) = DDL `bypass`. `revived_from_suspect` exists only in the DDL and Step 30 (`assignment-2/Turnstile_Boondoggle_Report.md:2892`, `assignment-2/Turnstile_Boondoggle_Report.md:3051`).
- **Transition table:** designed as `transitions.csv` on the classpath, with columns `state_before, event_type, state_after, kind, evidence, confidence` (`assignment-2/Turnstile_Boondoggle_Report.md:2369-2371`, `assignment-2/Turnstile_Boondoggle_Report.md:2834`). It is not a database table, and its rows are NOT SPECIFIED IN REPO.
- **Claim index:** carried to /s3 as `(purchase_key, status, received_at, seq)` (`assignment-2/Turnstile_Boondoggle_Report.md:1755`); present in the DDL as `eq_claim`.
- **C6 edge-case indexes:** `(reason, received_at)` and `(purchase_key)` (`assignment-2/Turnstile_Boondoggle_Report.md:1344`). The DDL has `eq_reason (reason, received_at)`. No standalone `(purchase_key)` index exists; `eq_claim` leads with `purchase_key`.
- **Retention / purge tables or jobs:** NOT SPECIFIED IN REPO. Retention goes to /s3 (`assignment-2/Turnstile_Boondoggle_Report.md:1216`, `assignment-2/Turnstile_Boondoggle_Report.md:1346`, `assignment-2/Turnstile_Boondoggle_Report.md:3684`).
- **Metrics counters** `ingest.rejected{cause}` and `worker.lease_lost` (`assignment-2/Turnstile_Boondoggle_Report.md:3055`, `assignment-2/Turnstile_Boondoggle_Report.md:3242-3243`) are Micrometer counters, not tables.

---

## 6. Purchase-key resolver

**Locked definitions of purchase and purchase key.** They are in the `Definitions:` field of the locked formulation (`assignment-2/Turnstile_Boondoggle_Report.md:483`, reproduced verbatim in §2). The exact text is "purchase = one PaymentIntent, with the purchase key = `pi_...` ID used for the partition, the state machine, and the mapping".

**Mapping table, /v3 Attempt 1.** Status: accepted in /v3 Attempt 2 ("4 | Accepted", `assignment-2/Turnstile_Boondoggle_Report.md:803`). Verbatim, `assignment-2/Turnstile_Boondoggle_Report.md:683-693`:

```text
**4. Resolver extracts the purchase key from the payload.** It makes no Stripe call, per P2.
It looks up `type` in the mapping table:
- `payment_intent.*` → `data.object.id`
- `charge.*`, `checkout.session.*`, `refund.*`, `charge.dispute.*` → `data.object.payment_intent`

The outcomes are:
- `type` is not in the table → record row, reason "event type out of scope."
- The key field is null → record row, reason "no PaymentIntent yet."
- A `payment_intent.*` event whose `metadata` lacks the one-time tag → record row, reason "purchase out of scope." The purchase row is marked `out_of_scope` so that later charge, refund, and dispute events for that key are rejected rather than held. **[OPEN #7, tag name]** and **[PROPOSED, the out-of-scope marking; see #17]**.

→ Rejections return 200 after the record row commits, per P1.
```

**C2 outputs, /s1 Attempt 1.** Verbatim, `assignment-2/Turnstile_Boondoggle_Report.md:1155-1161`:

```text
- **OUTPUTS:** Exactly one of three results, passed to C3 inside C1's transaction:
  - **admit:** a tagged `payment_intent.*` event. The key is `data.object.id`.
  - **candidate:** a `charge.*`, `checkout.session.*`, `refund.*`, or `charge.dispute.*` event with a non-null `data.object.payment_intent`, for a purchase that is not `out_of_scope`.
  - **reject(reason):** one of "event type out of scope," "no PaymentIntent yet," "purchase out of scope," or "wrong mode" (the last is passed through from C1).
- **STATE CHANGES:** C2 writes only the scope columns of the purchase row, in the same transaction:
  - A tagged PaymentIntent sets `admitted = true`. Rows for that purchase held as never-admitted go back to `pending` (#17).
  - An untagged PaymentIntent sets `out_of_scope = true`. That purchase's held candidate rows become rejected with the reason "purchase out of scope" \[PROPOSED\].
```

**Tag decision #7.** Status: **Decided** (`assignment-2/Turnstile_Boondoggle_Report.md:1079`, `assignment-2/Turnstile_Boondoggle_Report.md:1602`). Carry-through to charge, refund and dispute payloads is pending Step 19 (`assignment-2/Turnstile_Boondoggle_Report.md:1602`). Fallback: the "admitted?" lookup (`assignment-2/Turnstile_Boondoggle_Report.md:1079`). User decision (recorded by Gru): "#7 and #13 are applied as you decided them" (`assignment-2/Turnstile_Boondoggle_Report.md:1611`).

**Unmapped and edge cases:**
- type not in table → "event type out of scope" (`assignment-2/Turnstile_Boondoggle_Report.md:689`)
- key field null → "no PaymentIntent yet" (`assignment-2/Turnstile_Boondoggle_Report.md:690`)
- untagged PaymentIntent → "purchase out of scope", and the purchase is marked `out_of_scope` (`assignment-2/Turnstile_Boondoggle_Report.md:691`, accepted `assignment-2/Turnstile_Boondoggle_Report.md:803`)
- sticky admission: an admitted purchase is never set back to `out_of_scope` (`assignment-2/Turnstile_Boondoggle_Report.md:1175`, accepted `assignment-2/Turnstile_Boondoggle_Report.md:1640`)
- tag key present with a different value → out of scope (`assignment-2/Turnstile_Boondoggle_Report.md:1176`)
- new lifecycle-relevant type outside the mapped prefixes → rejected silently, no alert; goes to /s4 (`assignment-2/Turnstile_Boondoggle_Report.md:1178`, `assignment-2/Turnstile_Boondoggle_Report.md:1594`)
- replayed events in older API versions (#12a) → to be verified at Step 19 (`assignment-2/Turnstile_Boondoggle_Report.md:1179`)
- a charge before its PaymentIntent is admitted → held, not rejected (#9) (`assignment-2/Turnstile_Boondoggle_Report.md:735`, `assignment-2/Turnstile_Boondoggle_Report.md:1084`)

**Step 30 prompt resolver logic** (Gru-generated, never executed). Verbatim, `assignment-2/Turnstile_Boondoggle_Report.md:3016-3038`:

```text
3. Parse the JSON. Read id, type, created, api_version, livemode, data.object.
4. In ONE database transaction:
   a. Mode: if livemode != (mode == live), insert an event_queue row with
      status='rejected', reason='wrong mode', purchase_key NULL.
   b. Otherwise resolve the purchase key by type prefix:
        payment_intent.*                                   -> data.object.id
        charge.* | checkout.session.* | refund.* | charge.dispute.* -> data.object.payment_intent
        any other type -> rejected, reason 'event type out of scope', key NULL
        mapped field null -> rejected, reason 'no PaymentIntent yet', key NULL
   c. For a non-null key: INSERT INTO purchases (purchase_key) VALUES (?) ON CONFLICT DO NOTHING.
   d. Scope:
      - payment_intent.* with data.object.metadata[tag-key] == tag-value: set admitted=true
        (only if not already admitted), then call repend(key, ['purchase never admitted',
        '<PREMATURE_REASON>']) [see REPEND below]. Insert the row with status 'pending'.
      - payment_intent.* without the tag: if purchases.admitted is true, the purchase stays
        admitted (sticky admission) and the row is inserted 'pending'. Otherwise set
        out_of_scope=true, insert this row as rejected 'purchase out of scope', and update
        every held or pending row of this purchase to status 'rejected',
        reason 'purchase out of scope'.
      - other mapped types: if purchases.out_of_scope, insert rejected 'purchase out of scope';
        otherwise insert 'pending'.
   e. Every insert is INSERT ... ON CONFLICT (event_id) DO NOTHING. Detect whether a row was
      inserted.
```

---

## 7. State machine

**No transition table exists in the repository.** C5's input is "The transition table, including no-op rows. It is derived from the lifecycle spike (score Steps 20–24) and finalized in /d1" (`assignment-2/Turnstile_Boondoggle_Report.md:1285`). /d1 is never produced; it is in the missing-sections list (`assignment-2/Turnstile_Boondoggle_Report.md:11`). At the Phase 2 gate, Gru lists "What are the actual rows of the transition table?" as a known gap (`assignment-2/Turnstile_Boondoggle_Report.md:1763`). Step 20 would produce a candidate `transitions.csv` (`assignment-2/Turnstile_Boondoggle_Report.md:2369`), and no such file exists (repo search, 2026-12-18). State names: NOT SPECIFIED IN REPO; Step 21 is where they would be chosen (`assignment-2/Turnstile_Boondoggle_Report.md:2406`). `<INITIAL_STATE>`: NOT SPECIFIED IN REPO; it is a placeholder (`assignment-2/Turnstile_Boondoggle_Report.md:2804`, `assignment-2/Turnstile_Boondoggle_Report.md:2860`).

**event_queue status values.** The DDL CHECK (verbatim, `"assignment-2/Turnstile — Boondoggle Score (Attempt 2, full).md":294` = `assignment-2/Turnstile_Boondoggle_Report.md:2883`):

```text
  status               text NOT NULL CHECK (status IN ('pending','held','waiting','delivered','rejected')),
```

C3 statement, verbatim, `assignment-2/Turnstile_Boondoggle_Report.md:1199`:

```text
  - `status` ∈ {`pending`, `held`, `waiting`, `delivered`, `rejected`}.
```

**C5 decisions and H sweeper**, /s1 Attempt 1. Verbatim, `assignment-2/Turnstile_Boondoggle_Report.md:1287-1294`:

```text
- **OUTPUTS:** One of three decisions, returned to C4:
  - `advance(next_state)`
  - `noop`
  - `hold(premature)`
- **H SWEEPER** \[PROPOSED: part of C5, running every 60 s\]:
  - `held` rows older than H on a purchase with `admitted = true` → reason "unplaceable: machine suspect," and a cause sent to C8.
  - `held` rows older than H on a purchase that was never admitted → reason "purchase never admitted," with no alert (#17).
  - The sweeper does not run on `waiting` rows (#24).
```

Attempt 2 addition: "C5 returns `deliver, state unchanged` for any row that carries the bypass flag" (`assignment-2/Turnstile_Boondoggle_Report.md:1653`). Step 32's Java decision enum, Gru-generated: `DELIVER_UNCHANGED`, `ADVANCE(state_after)`, `NOOP`, `HOLD` (`assignment-2/Turnstile_Boondoggle_Report.md:3114-3118`).

**Reason vocabulary, /v3 Attempt 2.** Verbatim, `assignment-2/Turnstile_Boondoggle_Report.md:814-826`:

```text
### Record-reason vocabulary (carried to /d1)

| Reason | Written when | Alerts? |
|---|---|---|
| wrong mode | `livemode` doesn't match the configured mode | no |
| event type out of scope | `type` is not in the mapping table | no |
| no PaymentIntent yet | the key field is null | no |
| purchase out of scope | the PaymentIntent is untagged, or the event belongs to an `out_of_scope` purchase | no |
| purchase never admitted | a held row times out and no tagged PaymentIntent has been seen; revivable | no (see #25) |
| unplaceable: machine suspect | a held row times out on an *admitted* purchase | yes, naming the purchase |
| order service unreachable | retries are exhausted | yes, one alert per cause |
| bypassed lifecycle check: manual release | a delivery after a manual release | no (the release itself is recorded) |
| backup failed | the backup job fails | yes |
```

**Later vocabulary, /s1 Attempt 2, "now 12 reasons".** Verbatim, `assignment-2/Turnstile_Boondoggle_Report.md:1645`:

```text
The shape is accepted, including rejected events as rows in the queue. P1 can be checked with one query: every acknowledged `event_id` has exactly one row. **CHECK-constraint vocabulary (now 12 reasons; /d1 becomes canonical):** wrong mode · event type out of scope · no PaymentIntent yet · purchase out of scope · purchase never admitted · unplaceable: machine suspect · order service unreachable · waiting: purchase blocked · **waiting: release in progress (new)** · bypassed lifecycle check: manual release · backup failed *(ops_log)* · resolved without release: late predecessor *(ops_log)*
```

**Final count statement.** Verbatim, `assignment-2/Turnstile_Boondoggle_Report.md:3704`:

```text
Step 27 and Step 34 recorded. `<PREMATURE_REASON>` = `premature: awaiting predecessor` in the DDL and everywhere else. Vocabulary is now 13 reasons.
```

**Reason count comparison:**
- `assignment-2/Turnstile_Boondoggle_Report.md:814-826` lists **9** reasons (table rows `assignment-2/Turnstile_Boondoggle_Report.md:818-826`). It lacks "waiting: purchase blocked", which /v4 recorded later (`assignment-2/Turnstile_Boondoggle_Report.md:881`), "waiting: release in progress" (from /s1 Attempt 2, `assignment-2/Turnstile_Boondoggle_Report.md:1645`), and "premature: awaiting predecessor" (`assignment-2/Turnstile_Boondoggle_Report.md:3704`).
- `assignment-2/Turnstile_Boondoggle_Report.md:1645` lists **12**: 10 event reasons + 2 marked *(ops_log)*.
- `assignment-2/Turnstile_Boondoggle_Report.md:3704` makes it **13** by adding `premature: awaiting predecessor`.
- The DDL reason CHECK lists 10 named reasons plus `<PREMATURE_REASON>` (`assignment-2/Turnstile_Boondoggle_Report.md:2884-2890`), which is 11 event reasons. `backup failed` and `resolved without release: late predecessor` appear only as `ops_log.kind` values (`assignment-2/Turnstile_Boondoggle_Report.md:2907-2909`). Step 29 states this split (`assignment-2/Turnstile_Boondoggle_Report.md:2986`).
- `"assignment-2/Turnstile — Assembled SDD (all attempts, all flags).md":193` lists **13** reasons, but places them under **/v3 Attempt 2**.

So the totals agree at 13. The placement disagrees: the report's /v3 Attempt 2 has 9, while the Assembled SDD gives 13 for the same attempt. Recorded as conflict K3 in §17.

**Premature events, timeouts, unplaceable events, redrive, and release**, as specified:
- **Held as premature:** no transition → `status='held'`, `held_since=now()`, lease released (`assignment-2/Turnstile_Boondoggle_Report.md:715`). The held row's reason was missing from the vocabulary until `<PREMATURE_REASON>` = `premature: awaiting predecessor` (`assignment-2/Turnstile_Boondoggle_Report.md:2832`, `assignment-2/Turnstile_Boondoggle_Report.md:3704`).
- **Re-evaluation:** on a state advance, held rows return to `pending` (#21) (`assignment-2/Turnstile_Boondoggle_Report.md:721`, `assignment-2/Turnstile_Boondoggle_Report.md:808`), including machine-suspect rows (#26) (`assignment-2/Turnstile_Boondoggle_Report.md:1041`, `assignment-2/Turnstile_Boondoggle_Report.md:1087`).
- **Timeout H = 1 h**, an estimate (`assignment-2/Turnstile_Boondoggle_Report.md:1005`). The sweeper runs every 60 s [PROPOSED], accepted (`assignment-2/Turnstile_Boondoggle_Report.md:1291`, `assignment-2/Turnstile_Boondoggle_Report.md:1653`). Admitted → "unplaceable: machine suspect" plus alert. Never admitted → "purchase never admitted", no alert, revivable (`assignment-2/Turnstile_Boondoggle_Report.md:1292-1293`, `assignment-2/Turnstile_Boondoggle_Report.md:832`).
- **Waiting rows** have no H clock: "waiting: purchase blocked" (#24) (`assignment-2/Turnstile_Boondoggle_Report.md:881`) and "waiting: release in progress" (`assignment-2/Turnstile_Boondoggle_Report.md:1682`).
- **Retry exhaustion:** row held "order service unreachable", purchase `blocked`, other pending rows → waiting (`assignment-2/Turnstile_Boondoggle_Report.md:1246`, `assignment-2/Turnstile_Boondoggle_Report.md:3247-3249`).
- **Redrive:** C10, only for "order service unreachable" and waiting rows (`assignment-2/Turnstile_Boondoggle_Report.md:849`, `assignment-2/Turnstile_Boondoggle_Report.md:1475-1477`, `assignment-2/Turnstile_Boondoggle_Report.md:1494`).
- **Manual release:** C9, only for "unplaceable: machine suspect" rows. The bypass flag gives delivery with state unchanged; the last bypass row's fenced commit sets `current_state = resume_state` (`assignment-2/Turnstile_Boondoggle_Report.md:1679-1683`).
- **Late predecessor after H:** revival plus follow-up "resolved without release: late predecessor" (`assignment-2/Turnstile_Boondoggle_Report.md:1312`).
- **What a human does on a "machine suspect" alert beyond release:** a deploy plus a reproducing /d1 test flow (`assignment-2/Turnstile_Boondoggle_Report.md:630`). The deploy procedure is NOT SPECIFIED IN REPO.

---

## 8. Queue, worker and concurrency

**Queue.** A Postgres table replaced the Kafka topic (`assignment-2/Turnstile_Boondoggle_Report.md:340`, `assignment-2/Turnstile_Boondoggle_Report.md:342`). One row per acknowledged event, with rejections also stored as rows (`assignment-2/Turnstile_Boondoggle_Report.md:1200`).

**Claim-rule history** (details in §15 and §17):
1. /v1: "Postgres event queue table, claimed with `FOR UPDATE SKIP LOCKED`" (`assignment-2/Turnstile_Boondoggle_Report.md:342`).
2. /v3 step 8: the oldest `pending` row with `next_attempt_at ≤ now()` whose purchase has no unexpired lease, `FOR UPDATE SKIP LOCKED` (`assignment-2/Turnstile_Boondoggle_Report.md:709`).
3. /s1 Attempt 3, decided. Verbatim, `assignment-2/Turnstile_Boondoggle_Report.md:1736`:

```text
C4 claim rule (decided): a row is claimable only if it is the earliest `pending` row for its purchase, ordered by `received_at`, and its `next_attempt_at ≤ now()`. Rows with status `held`, `waiting`, `delivered`, or `rejected` never block the head. Your stated cost: one slow row delays that purchase's later rows by up to its backoff, which is about 15 minutes before it blocks and alerts. That's the same bound as an outage. #30: closed.
```

4. /s1 Attempt 4 tiebreak. Verbatim, `assignment-2/Turnstile_Boondoggle_Report.md:1753-1755`:

```text
* C11: collects the full replay window, then inserts it in ascending `created` order. Pagination direction gets verified at build time. Your residual: replayed events for one purchase that share a `created` second have no reliable order between them. Lifecycle checking covers normal rows.
* C9: when a release covers replayed rows that share a `created` second, the `ops_log` entry records `ambiguous_order: true`. The engineer makes the choice knowing the order is ambiguous, and the record shows that.
* C3: adds a `seq bigserial` column. The claim index `(purchase_key, status, received_at, seq)` is carried to /s3.
```

The Assembled SDD's version of the Attempt 3 rule (verbatim, `"assignment-2/Turnstile — Assembled SDD (all attempts, all flags).md":257`) already includes `seq`. That disagrees with the report: see conflict K5.

```text
C4 claim rule (decided): a row is claimable only if it is the earliest pending row for its purchase by (received_at, seq), and its next_attempt_at ≤ now(). Rows with status held, waiting, delivered, or rejected never block the head. #30: closed.
```

**Claim query.** Gru-generated, inside the Step 34 prompt, never executed. It locks the purchase row with SKIP LOCKED, never a queue row. Verbatim, `assignment-2/Turnstile_Boondoggle_Report.md:3190-3210`:

```text
CLAIM (short transaction 1). Lock the PURCHASE row, never a queue row:
  SELECT p.* FROM purchases p
  WHERE (p.lease_expires_at IS NULL OR p.lease_expires_at < now())
    AND EXISTS (SELECT 1 FROM event_queue e
                WHERE e.purchase_key = p.purchase_key AND e.status = 'pending')
  ORDER BY (SELECT min(e.received_at) FROM event_queue e
            WHERE e.purchase_key = p.purchase_key AND e.status = 'pending')
  LIMIT 1
  FOR UPDATE OF p SKIP LOCKED;
Then, in the same transaction, the HEAD row:
  SELECT * FROM event_queue WHERE purchase_key = ? AND status = 'pending'
  ORDER BY received_at, seq LIMIT 1;
- If p.blocked: set every pending row of p to status='waiting', reason='waiting: purchase
  blocked'; commit; no delivery.
- Else if p.releasing and the head row has bypass=false: set every pending non-bypass row of p
  to 'waiting', reason 'waiting: release in progress'; commit; no delivery.
- Else if head.next_attempt_at > now(): commit without leasing; the purchase is not claimable
  yet. Later rows of p must NOT be claimed. Head-of-line is strict.
- Else: set claimed_by=<thread id>, lease_expires_at = now() + lease,
  claim_version = claim_version + 1; commit; keep v = the new claim_version.
Only status='pending' rows are ever candidates or the head.
```

**Explicit prohibition** in the same prompt: "Do NOT lock queue rows with SKIP LOCKED to find the head. Lock the purchase row." (`assignment-2/Turnstile_Boondoggle_Report.md:3265-3266`). This is the Score's highest-risk handoff, Step 34 → 35 (`assignment-2/Turnstile_Boondoggle_Report.md:3631-3636`).

**Lease and fencing:**
- `claimed_by`, `lease_expires_at = now() + L`, `claim_version` incremented; one attempt per lease; retries are scheduled rows (`assignment-2/Turnstile_Boondoggle_Report.md:381`, `assignment-2/Turnstile_Boondoggle_Report.md:1241-1252`)
- Startup invariant L > T + commit budget, default L = 10 × T. Status: Decided (`assignment-2/Turnstile_Boondoggle_Report.md:1080`, `assignment-2/Turnstile_Boondoggle_Report.md:1603`)
- Lease and expiry times use the DB clock (`assignment-2/Turnstile_Boondoggle_Report.md:1247`)
- A lost lease means discard and increment a counter; the duplicate delivery is accepted (`assignment-2/Turnstile_Boondoggle_Report.md:1249`, `assignment-2/Turnstile_Boondoggle_Report.md:3242-3243`)

**Process model:** one process, a thread pool, an in-process token bucket, token taken before claiming (`assignment-2/Turnstile_Boondoggle_Report.md:806`, `assignment-2/Turnstile_Boondoggle_Report.md:1267`, `assignment-2/Turnstile_Boondoggle_Report.md:3184-3188`).

**Per-purchase ordering:** head-of-line is strict. Later rows of a purchase are not claimed while the head row waits out its backoff (`assignment-2/Turnstile_Boondoggle_Report.md:1736`, `assignment-2/Turnstile_Boondoggle_Report.md:3206-3207`). The cost the user stated: one slow row delays that purchase by up to about 15 minutes (`assignment-2/Turnstile_Boondoggle_Report.md:1736`). Replayed rows that share a `created` second have no reliable order; that residual is the user's (`assignment-2/Turnstile_Boondoggle_Report.md:1753`).

---

## 9. Delivery to the order service

- **Rate limiting:** token bucket at R tokens/s (`assignment-2/Turnstile_Boondoggle_Report.md:705`). R = 50% of the stub order service's saturation rate, the rate where its p99 starts climbing; method recorded beside R (`assignment-2/Turnstile_Boondoggle_Report.md:1000`). R is a config value (`assignment-2/Turnstile_Boondoggle_Report.md:1043`). Step 13 records "R is derived from a stub; the method is validated, the number is not" (`assignment-2/Turnstile_Boondoggle_Report.md:2191`). Numeric value of R: NOT SPECIFIED IN REPO.
- **Timeout T:** config value (`assignment-2/Turnstile_Boondoggle_Report.md:1080`). Numeric value: NOT SPECIFIED IN REPO.
- **Retries and backoff:** 5 s × 2^attempt, ±20% jitter, capped at 5 min, N = 8 attempts. Proposed in /s1 Attempt 1 (`assignment-2/Turnstile_Boondoggle_Report.md:1253`) and accepted in Attempt 2 (`assignment-2/Turnstile_Boondoggle_Report.md:1649`). Recorded consequence (user's): retries run out after roughly 15 minutes (`assignment-2/Turnstile_Boondoggle_Report.md:1649`).
- **Outcome classes:** `ok(2xx)`, `fail(status)`, `timeout`, `conn_error`; 3xx counts as fail; redirects are never followed (`assignment-2/Turnstile_Boondoggle_Report.md:1364`, `assignment-2/Turnstile_Boondoggle_Report.md:1366`, accepted `assignment-2/Turnstile_Boondoggle_Report.md:1661`).
- **Failure handling:** exhaustion → held "order service unreachable", purchase blocked, waiting cascade, one outage alert carrying the redrive command (`assignment-2/Turnstile_Boondoggle_Report.md:1246`, `assignment-2/Turnstile_Boondoggle_Report.md:834`).
- **Delivery contract:** `POST` with the original Stripe JSON, `X-Stripe-Event-Id`, and `X-Turnstile-Delivery: normal | bypass`. 2xx means "received", not "processed" (`assignment-2/Turnstile_Boondoggle_Report.md:368`, `assignment-2/Turnstile_Boondoggle_Report.md:1362-1363`).
- **Delivery signing (#28).** Status: Decided. Verbatim, `assignment-2/Turnstile_Boondoggle_Report.md:1662-1668`:

```text
- **#28 resolved: every delivery is signed.**
  - Header: `X-Turnstile-Signature: t=<timestamp>,v1=<hmac>`
  - HMAC-SHA256 with a Turnstile-owned secret that only the order service shares, computed over `"{t}.{event_id}.{delivery_mode}.{raw_body}"`. Here `raw_body` is the exact bytes C7 sends. A change to `X-Stripe-Event-Id` or `X-Turnstile-Delivery` invalidates the signature.
  - Each retry attempt is signed again with a fresh `t`.
  - The order service verifies the signature and a timestamp tolerance, and it accepts multiple `v1` values during secret rotation.
  - **Defense in depth:** the order-service endpoint is reachable only from Turnstile's network. Isolation is not trusted on its own.
  - Details go to /security.
```

- **Consumer-side idempotency:** "Delivery is idempotent from the order service's side through the event ID" (`assignment-2/Turnstile_Boondoggle_Report.md:1254`). Duplicates can still reach the order service after a lost lease or a dropped connection (`assignment-2/Turnstile_Boondoggle_Report.md:722`, `assignment-2/Turnstile_Boondoggle_Report.md:1266`, `assignment-2/Turnstile_Boondoggle_Report.md:1375`). How the order service deduplicates: NOT SPECIFIED IN REPO, apart from carrying the event ID.
- **Order-service backpressure:** out of scope for v1 (`assignment-2/Turnstile_Boondoggle_Report.md:483`).

---

## 10. Security and verification

**Locked definitions of "signature-verified" and "duplicate".** They are in the `Definitions:` field of the locked formulation (`assignment-2/Turnstile_Boondoggle_Report.md:483`, verbatim in §2). The exact texts are "signature-verified = valid HMAC, timestamp within 5-minute tolerance, livemode true" and "duplicate = same Stripe event ID". The Assembled SDD words the signature-verified definition differently: see conflict K1.

- **Signature verification:** HMAC-SHA256 over `"{t}.{raw_body}"` with the endpoint signing secret, compared to the header's `v1` signature(s); |now − t| ≤ 300 s (`assignment-2/Turnstile_Boondoggle_Report.md:677`). Any matching `v1` is accepted during rotation (`assignment-2/Turnstile_Boondoggle_Report.md:1133`). Raw bytes, never re-encoded, per the Step 30 prompt (`assignment-2/Turnstile_Boondoggle_Report.md:3009-3015`). The proxy must forward raw bytes; this is a /p3 deployment requirement, accepted (`assignment-2/Turnstile_Boondoggle_Report.md:1132`, `assignment-2/Turnstile_Boondoggle_Report.md:1635`).
- **Livemode / test mode:** the receiver originally rejected any event where `livemode` was false (`assignment-2/Turnstile_Boondoggle_Report.md:443`). Resolved by #5: a configured mode (`test`/`live`), with a mismatch recorded as "wrong mode"; test and live are separate deployments (`assignment-2/Turnstile_Boondoggle_Report.md:802`). The locked definition text was not updated after that resolution (`assignment-2/Turnstile_Boondoggle_Report.md:483`).
- **Signature failures:** 400, counter increments, no record row (#16) (`assignment-2/Turnstile_Boondoggle_Report.md:801`, `assignment-2/Turnstile_Boondoggle_Report.md:1116`). A spike alert reads "possible lost events — run recovery replay after fixing the secret" (`assignment-2/Turnstile_Boondoggle_Report.md:1117`). 4xx responses are assumed not to be retried by Stripe (worse-case design) (`assignment-2/Turnstile_Boondoggle_Report.md:991`).
- **Replay windows:**
  - Signature tolerance: 300 s (`assignment-2/Turnstile_Boondoggle_Report.md:677`)
  - Stripe retry: up to 3 days in live mode, 3 times over a few hours in sandbox; user's docs check, closed (`assignment-2/Turnstile_Boondoggle_Report.md:884`)
  - Events API retention: 30 days, confirmed (`assignment-2/Turnstile_Boondoggle_Report.md:536`)
  - Recovery margin: 3 days (`assignment-2/Turnstile_Boondoggle_Report.md:1692`)
  - Recovery refuses a `since` older than 30 days (`assignment-2/Turnstile_Boondoggle_Report.md:1514`)
- **Replay entry path:** skips HMAC because the API call authenticates it; joins at the mode check (`assignment-2/Turnstile_Boondoggle_Report.md:757`, `assignment-2/Turnstile_Boondoggle_Report.md:800`, `assignment-2/Turnstile_Boondoggle_Report.md:1109`).
- **Credentials:**
  - Endpoint signing secret (`assignment-2/Turnstile_Boondoggle_Report.md:368`)
  - Restricted read-only Events key, loaded only by the recovery job. Scope "plausible per integration docs", still open (`assignment-2/Turnstile_Boondoggle_Report.md:383`, `assignment-2/Turnstile_Boondoggle_Report.md:538`)
  - Turnstile delivery HMAC secret (`assignment-2/Turnstile_Boondoggle_Report.md:1664`)
  - Object-storage credentials (`assignment-2/Turnstile_Boondoggle_Report.md:1545`)
  - "secrets for the four credentials" goes to /security (`assignment-2/Turnstile_Boondoggle_Report.md:1774`)
  - Startup refusal if `STRIPE_RECOVERY_KEY` is set in the web/worker profile (Step 28 prompt, `assignment-2/Turnstile_Boondoggle_Report.md:2947-2948`)
- **Local testing secret:** for `stripe listen` forwarding, `STRIPE_WEBHOOK_SECRET` must be the `whsec_…` secret the CLI prints, not the dashboard secret (`assignment-2/Turnstile_Boondoggle_Report.md:2790`).
- **Admin surface (#15):** manual release and redrive are CLI over SSH (`docker compose exec`), not HTTP. Authentication is SSH access to the VM (`assignment-2/Turnstile_Boondoggle_Report.md:1436`, accepted `assignment-2/Turnstile_Boondoggle_Report.md:1684`). The threat model is left to /security (`assignment-2/Turnstile_Boondoggle_Report.md:3688`).
- **Not specified:** secrets storage, rotation procedure, delivery-HMAC tolerance value. NOT SPECIFIED IN REPO (/security never produced, `assignment-2/Turnstile_Boondoggle_Report.md:11`, `assignment-2/Turnstile_Boondoggle_Report.md:1765`).

---

## 11. Subscriptions and the Stripe API change

- **What the design decided.** Subscriptions are out of scope for v1. User decision (`assignment-2/Turnstile_Boondoggle_Report.md:486`). Status: recorded scope decision, goes to /p2.
- **Leak flag (#7).** Gru flagged, hedged as "I'm not certain about this", that subscription invoices may be collected through PaymentIntents and would pass the resolver. Gru told the user to check "against the docs for your pinned API version" (`assignment-2/Turnstile_Boondoggle_Report.md:209-211`). This is a Gru claim, not a verified fact (`assignment-2/Turnstile_Boondoggle_Report.md:211`).
- **Metadata allowlist.** User direction: enforce scope with a metadata allowlist instead of detecting subscriptions (`assignment-2/Turnstile_Boondoggle_Report.md:272`). Status in /v1: "User direction, docs check pending" (`assignment-2/Turnstile_Boondoggle_Report.md:417`).
- **Payment-intent tagging decision.** `turnstile_scope=one_time`, set on the PaymentIntent through `payment_intent_data.metadata` at Checkout Session creation. Status: **Decided** (`assignment-2/Turnstile_Boondoggle_Report.md:1079`, `assignment-2/Turnstile_Boondoggle_Report.md:1602`). Whether charge, refund and dispute payloads carry the tag: OPEN, pending Step 19 (`assignment-2/Turnstile_Boondoggle_Report.md:1079`, `assignment-2/Turnstile_Boondoggle_Report.md:2330`, `assignment-2/Turnstile_Boondoggle_Report.md:2803`).
- **False-alert handling for subscription charges.** "purchase never admitted": silent, revivable (`assignment-2/Turnstile_Boondoggle_Report.md:832`). Misconfiguration alerts: (1) ≥ 10 `payment_intent.*` in 30 min with 0 admitted; (2) > 5 never-admitted timeouts in 30 min (`assignment-2/Turnstile_Boondoggle_Report.md:1001`). Condition (1) is a [PERSONA] assumption that can be disabled (`assignment-2/Turnstile_Boondoggle_Report.md:1042`).
- **"The Stripe API change."** The design names no specific Stripe API version change. Its only API-version concerns are:
  - #12a: replayed events are rendered in the API version they were created under; open for /s1, to be verified at Step 19 (`assignment-2/Turnstile_Boondoggle_Report.md:537`, `assignment-2/Turnstile_Boondoggle_Report.md:1179`)
  - Gru's hedge that "the shape of invoice payments has changed across Stripe API versions" (`assignment-2/Turnstile_Boondoggle_Report.md:211`)
  
  The `2025-03-31.basil` change and renewal classification appear only in post-design planning (§19, `final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:23`, `final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:47`). The pinned API version is NOT SPECIFIED IN REPO.

---

## 12. Observability and the record of rejected/held events

- **What is recorded:**
  - every non-delivered event as an `event_queue` row with a non-null reason (`assignment-2/Turnstile_Boondoggle_Report.md:1200-1201`, `assignment-2/Turnstile_Boondoggle_Report.md:1329`)
  - non-event actions in `ops_log` (releases, redrives, recovery runs, backup results, alert-send failures, auto-resolves) (`assignment-2/Turnstile_Boondoggle_Report.md:1330`)
- **Tables:** `ops_log` and `alerts` DDL in §5.1 (`assignment-2/Turnstile_Boondoggle_Report.md:2904-2923`).
- **View:** `turnstile_record` unions both sources (`assignment-2/Turnstile_Boondoggle_Report.md:1332`, DDL `assignment-2/Turnstile_Boondoggle_Report.md:2925-2930`). It is queried by CLI or SQL, by purchase, reason and time window (`assignment-2/Turnstile_Boondoggle_Report.md:754`, `assignment-2/Turnstile_Boondoggle_Report.md:1332`).
- **Counters:** `ingest.rejected{cause}`, where cause is `size` or `signature` (`assignment-2/Turnstile_Boondoggle_Report.md:3010`, `assignment-2/Turnstile_Boondoggle_Report.md:3015`, `assignment-2/Turnstile_Boondoggle_Report.md:3055`), and `worker.lease_lost` (`assignment-2/Turnstile_Boondoggle_Report.md:3242-3243`). These come from Gru's Step 30 and 34 prompts.
- **Alert causes**, with Step 37 prompt wording, Gru-generated: outage (with the redrive command), `suspect:<purchase_key>`, backup, signature-spike, misconfig-untagged, misconfig-never-admitted, plus late-predecessor follow-ups (`assignment-2/Turnstile_Boondoggle_Report.md:3331-3350`). P4 wording rule: "machine suspect", never "Stripe sent an illegal event" (`assignment-2/Turnstile_Boondoggle_Report.md:1413`).
- **Damping:** one alert per cause; minimum re-open interval 10 min (`assignment-2/Turnstile_Boondoggle_Report.md:1408`, accepted `assignment-2/Turnstile_Boondoggle_Report.md:1673`).
- **Heartbeat:** a ping to an external dead-man's switch, sent only when the DB round-trip succeeds, a worker has cycled recently, and no alert send has been failing for over 15 min (`assignment-2/Turnstile_Boondoggle_Report.md:1407`, accepted `assignment-2/Turnstile_Boondoggle_Report.md:1673`).
- **N5 alert bounds:** 5 min with a working channel; 15 min of failed sends plus the dead-man grace period when the channel is down (`assignment-2/Turnstile_Boondoggle_Report.md:1717`).
- **Log lines:** NOT SPECIFIED IN REPO beyond the counters and the `ops_log` kinds.
- **Channel and dead-man service:** Slack-compatible webhook [PROVISIONAL] (`assignment-2/Turnstile_Boondoggle_Report.md:3321`, `assignment-2/Turnstile_Boondoggle_Report.md:3683`). Provider choice is NOT SPECIFIED IN REPO (/s2 never produced, `assignment-2/Turnstile_Boondoggle_Report.md:1766`).

---

## 13. Testing and evaluation plan, as in the design

**Needs N1–N8** (latest: /v4 Attempt 2 with Attempt 3 for N5). Statements: `assignment-2/Turnstile_Boondoggle_Report.md:900-956`. Thresholds: `assignment-2/Turnstile_Boondoggle_Report.md:995-1005`. N5 revision: `assignment-2/Turnstile_Boondoggle_Report.md:1717`.

| Need | Pass threshold (latest) | Fail | Source |
|---|---|---|---|
| N1 own every acknowledged event | K = 1,000 events, `kill -9` and forced VM reboot at random points; 100% delivered or recorded | any acked `event_id` in neither place | `assignment-2/Turnstile_Boondoggle_Report.md:903-904`, `assignment-2/Turnstile_Boondoggle_Report.md:997` |
| N2 no Stripe duplicates | same event 5×, within the 5-min tolerance or via CLI resend; exactly 1 delivery | > 1 delivery without lease loss | `assignment-2/Turnstile_Boondoggle_Report.md:911-912`, `assignment-2/Turnstile_Boondoggle_Report.md:998` |
| N3 lifecycle order | every permutation per /d1 flow, or a 200-sample for flows > 5 events; every delivery log is a path through the table | any delivery not legal or no-op (excluding bypass) | `assignment-2/Turnstile_Boondoggle_Report.md:918-919`, `assignment-2/Turnstile_Boondoggle_Report.md:999` |
| N4 burst at capped rate | B = 2,000 in 10 s; all 200; ≤ R per 1-s window; receiver p99 < 1 s; within VM memory | non-2xx, window > R, OOM | `assignment-2/Turnstile_Boondoggle_Report.md:925-926`, `assignment-2/Turnstile_Boondoggle_Report.md:1000` |
| N5 no silent failures | each induced condition gives exactly one alert within the N5 bounds; record row for every non-delivered event | missing or duplicate alert, missing row | `assignment-2/Turnstile_Boondoggle_Report.md:932-933`, `assignment-2/Turnstile_Boondoggle_Report.md:1001`, `assignment-2/Turnstile_Boondoggle_Report.md:1717` |
| N6 one-command outage recovery | 90-min outage across 300 purchases; 0 "machine suspect" alerts; one redrive at ≤ R; 0 bypass | any false alert, leftover row, bypass, window > R | `assignment-2/Turnstile_Boondoggle_Report.md:939-940`, `assignment-2/Turnstile_Boondoggle_Report.md:1002` |
| N7 unstick without deploy | one release delivers stuck rows; the next event is checked from the resume state | deploy needed, other purchases affected, later events skip checks | `assignment-2/Turnstile_Boondoggle_Report.md:946-947`, `assignment-2/Turnstile_Boondoggle_Report.md:1003` |
| N8 recover from volume loss | backup < 24 h; every event at or after checkpoint − margin delivered or deduped; duplicates only in the gap | missed event, or duplicates outside the gap | `assignment-2/Turnstile_Boondoggle_Report.md:954-955`, `assignment-2/Turnstile_Boondoggle_Report.md:1004` |

**N4 fallback, if the disk is slow.** Rewrite the claim to "absorbs bursts up to the measured commit rate; Stripe's retries carry the excess", keeping B = 2,000 (`assignment-2/Turnstile_Boondoggle_Report.md:1045`, `assignment-2/Turnstile_Boondoggle_Report.md:1780`, `assignment-2/Turnstile_Boondoggle_Report.md:1861`).

**Named tests and fault injections in the Score** (Gru-generated prompts; none executed):
- **Disk falsification:** ≥ 200 commits/s at concurrency `<C>` for 60 min, including a concurrent `pg_dump`; any 10-s interval below 200 after the first 60 s falsifies (`assignment-2/Turnstile_Boondoggle_Report.md:1859-1860`, `assignment-2/Turnstile_Boondoggle_Report.md:2608`)
- **Acceptance plans N1–N8** with Falsifier sections; [BLOCKED ON /s1] markers (`assignment-2/Turnstile_Boondoggle_Report.md:1957-2037`); N5 text replaced in Attempt 2 (`assignment-2/Turnstile_Boondoggle_Report.md:2682-2696`)
- **Stub order service fault modes:** none, down (503), error500, slow, drop_after_process (`assignment-2/Turnstile_Boondoggle_Report.md:2108-2113`); signature tests in Attempt 2 (`assignment-2/Turnstile_Boondoggle_Report.md:2762-2764`)
- **Lifecycle permutation simulator and mutation mode** (`assignment-2/Turnstile_Boondoggle_Report.md:2434-2446`)
- **DB kill mid-POST:** expect a 500, never a 200 (`assignment-2/Turnstile_Boondoggle_Report.md:3095`)
- **Differential test**, Java `decide()` against the Python sim export: 0 mismatches (`assignment-2/Turnstile_Boondoggle_Report.md:3130-3137`, `assignment-2/Turnstile_Boondoggle_Report.md:3153`)
- **Worker tests:** strict head-of-line, the two-connection SKIP-LOCKED trap, fencing, release completion, exhaustion cascade, wire signature (`assignment-2/Turnstile_Boondoggle_Report.md:3251-3262`)
- **Concurrency fault run:** 8 threads, 200 purchases × 5 events, `drop_after_process`/`slow` alternating every 30 s, ≥ 10 random `docker kill`, then four checks (`assignment-2/Turnstile_Boondoggle_Report.md:3286-3292`)
- **End-to-end** across both signature hops, with delivery-secret rotation and zero 401s (`assignment-2/Turnstile_Boondoggle_Report.md:3302-3305`)
- **Alert tests** (`assignment-2/Turnstile_Boondoggle_Report.md:3365-3367`), **admin command tests** (`assignment-2/Turnstile_Boondoggle_Report.md:3436-3438`), **recovery and backup tests**, including reverse-page ordering and fake-rclone failure (`assignment-2/Turnstile_Boondoggle_Report.md:3506-3509`)
- **Volume-loss drill** (`assignment-2/Turnstile_Boondoggle_Report.md:3534-3537`)
- **Acceptance harness mutation checks:** N2 disable `ON CONFLICT`, N3 drop a transitions row, N6 sweeper on waiting rows (`assignment-2/Turnstile_Boondoggle_Report.md:3578`)
- **Weekly automated restore test** with a row-count check (`assignment-2/Turnstile_Boondoggle_Report.md:1560`, `assignment-2/Turnstile_Boondoggle_Report.md:3501-3503`)
- **Deferred to /s4 (never produced):** dedicated fault tests for #26, the 4xx/413 replay path, rejected lifecycle-relevant types, same-second replay ambiguity (`assignment-2/Turnstile_Boondoggle_Report.md:3685`)

---

## 14. Boondoggle Score

The table merges Score Attempt 1 (`assignment-2/Turnstile_Boondoggle_Report.md:1808-2571`) with Attempt 2. Attempt 2 says Steps 1, 2, 6, 8, 11, 13, 14, 16, 17, 18, 19, 20, 21, 23, 24 are unchanged; that Steps 3, 4, 5, 7, 9, 10, 12, 15, 22 and 25 changed (`assignment-2/Turnstile_Boondoggle_Report.md:2604`, `assignment-2/Turnstile_Boondoggle_Report.md:2606-2808`); and it adds Steps 26–46 (`assignment-2/Turnstile_Boondoggle_Report.md:2812-3619`).

- Phase legend: F Foundation, C Core skeleton, I Integration, B Full build, H Hardening, R Release (`assignment-2/Turnstile_Boondoggle_Report.md:2596`).
- Labor: "Claude" = AI-executable, "Human" = human judgment, per the step's LABOR field.
- Claude tasks per `assignment-2/Turnstile_Boondoggle_Report.md:3625`: Steps 4, 7, 10, 12, 15, 18, 20, 22, 28, 30, 32, 34, 37, 39, 41, 43.
- Run column: no step output exists in the repository (see Reading conventions), and no source records any step being run.

| # | Short title | Phase | Labor | Change | Run? |
|---|---|---|---|---|---|
| 1 | Confirm the /v0 formulation [PF] | F | Human | unchanged | not run (no record) |
| 2 | Create four context directories [TO] | F | Human | unchanged | not run (no record) |
| 3 | Write disk HYPOTHESIS.md [PF] | F | Human | edited in Attempt 2 (`assignment-2/Turnstile_Boondoggle_Report.md:2606-2608`) | not run (no record) |
| 4 | Disk durability benchmark (Context A) | F | Claude | edited in Attempt 2: full replacement (`assignment-2/Turnstile_Boondoggle_Report.md:2610-2674`) | not run (no record) |
| 5 | Run benchmark on the real VM [PA] | F | Human | edited in Attempt 2 (`assignment-2/Turnstile_Boondoggle_Report.md:2676-2678`) | not run (no record) |
| 6 | Decide what the disk result means [IJ] | F | Human | unchanged | not run (no record) |
| 7 | Acceptance-test plans N1–N8 (Context B) | F | Claude | edited in Attempt 2 (`assignment-2/Turnstile_Boondoggle_Report.md:2680-2696`) | not run (no record) |
| 8 | Audit the acceptance plans [PA] | F | Human | unchanged | not run (no record) |
| 9 | Write stub SPEC.md [PF] | F | Human | edited in Attempt 2: full replacement (`assignment-2/Turnstile_Boondoggle_Report.md:2698-2711`) | not run (no record) |
| 10 | Build stub order service (Context C) | F | Claude | edited in Attempt 2: full replacement (`assignment-2/Turnstile_Boondoggle_Report.md:2713-2782`) | not run (no record) |
| 11 | Check stub under faults [PA] | F | Human | unchanged | not run (no record) |
| 12 | k6 saturation-knee load test | F | Claude | edited in Attempt 2 (`assignment-2/Turnstile_Boondoggle_Report.md:2784-2786`) | not run (no record) |
| 13 | Set R [IJ] | F | Human | unchanged | not run (no record) |
| 14 | Settle #7, write FLOWS.md [PF] | F | Human | unchanged | not run (no record) |
| 15 | Evidence-capture server (Context D) | F | Claude | edited in Attempt 2: handoff (`assignment-2/Turnstile_Boondoggle_Report.md:2788-2790`) | not run (no record) |
| 16 | Confirm capture fidelity [PA] | F | Human | unchanged | not run (no record) |
| 17 | Run six test-mode flows [PF] | F | Human | unchanged | not run (no record) |
| 18 | Extract per-purchase sequences | F | Claude | unchanged | not run (no record) |
| 19 | Check mapping and tag against payloads, FINDINGS.md [PA] | F | Human | unchanged | not run (no record) |
| 20 | Derive candidate transition table | F | Claude | unchanged | not run (no record) |
| 21 | Audit the transition table [PA] | F | Human | unchanged | not run (no record) |
| 22 | Lifecycle simulator and permutation tester | F | Claude | edited in Attempt 2 (`assignment-2/Turnstile_Boondoggle_Report.md:2792-2794`) | not run (no record) |
| 23 | Confirm the tester can fail [PA] | F | Human | unchanged | not run (no record) |
| 24 | Spike exit call, EXIT.md [IJ] | F | Human | unchanged | not run (no record) |
| 25 | Integrate Phase F threads [EI] | F | Human | edited in Attempt 2: full replacement, re-scoped (`assignment-2/Turnstile_Boondoggle_Report.md:2796-2808`) | not run (no record) |
| 26 | Plan contexts E/F/G [TO] | C | Human | new in Attempt 2 | not run (no record) |
| 27 | Freeze SCHEMA.md [PF] | C | Human | new in Attempt 2 | not run (no record) |
| 28 | Skeleton, V1__core.sql, config | C | Claude | new in Attempt 2 | not run (no record) |
| 29 | Audit schema against decisions [PA] | C | Human | new in Attempt 2 | not run (no record) |
| 30 | Ingest path C1/C2/C3 | C | Claude | new in Attempt 2 | not run (no record) |
| 31 | Audit P1 boundary with live traffic [PA] | C | Human | new in Attempt 2 | not run (no record) |
| 32 | Lifecycle C5, sweeper, differential test | C | Claude | new in Attempt 2 | not run (no record) |
| 33 | Judge the differential agreement [PA] | C | Human | new in Attempt 2 | not run (no record) |
| 34 | Worker C4 and forwarder C7 | C | Claude | new in Attempt 2 | not run (no record) |
| 35 | Break concurrency under faults [PA] | C | Human | new in Attempt 2 | not run (no record) |
| 36 | End-to-end across both signature hops [PA] | I | Human | new in Attempt 2 | not run (no record) |
| 37 | Operator alerting C8 | B | Claude | new in Attempt 2 | not run (no record) |
| 38 | Read alerts as the engineer [PA] | B | Human | new in Attempt 2 | not run (no record) |
| 39 | Release C9 and redrive C10 | B | Claude | new in Attempt 2 | not run (no record) |
| 40 | Run admin commands against a live worker [PA] | B | Human | new in Attempt 2 | not run (no record) |
| 41 | Recovery C11 and backup C12 | B | Claude | new in Attempt 2 | not run (no record) |
| 42 | Verify recovery against Stripe [PA] | B | Human | new in Attempt 2 | not run (no record) |
| 43 | Executable acceptance procedures | H | Claude | new in Attempt 2 | not run (no record) |
| 44 | Run acceptance suite on the real VM [PA] | H | Human | new in Attempt 2 | not run (no record) |
| 45 | VERDICTS.md and accepted risks [IJ] | H | Human | new in Attempt 2 | not run (no record) |
| 46 | Release decision; commits by the human [EI] | R | Human | new in Attempt 2 | not run (no record) |

Supervisory labels in brackets come from `assignment-2/Turnstile_Boondoggle_Report.md:3656-3660`. Step headings: Steps 1–25 at `assignment-2/Turnstile_Boondoggle_Report.md:1827-2490`; Steps 26–46 at `assignment-2/Turnstile_Boondoggle_Report.md:2812-3610`.

**Count check.** Rows above: **46**. Source: "Total steps: 46 **Claude tasks:** 16 (35%) … **Human tasks:** 30 (65%)" (`assignment-2/Turnstile_Boondoggle_Report.md:3625`). The counts match, and no row was padded.

**Steps that reference files existing nowhere in the repository** (repo search, 2026-12-18). Each is an output that an unrun step would create:
- **HYPOTHESIS.md:** Step 3 (`assignment-2/Turnstile_Boondoggle_Report.md:1855`; edit `assignment-2/Turnstile_Boondoggle_Report.md:2608`), Step 4 (`assignment-2/Turnstile_Boondoggle_Report.md:1869`, `assignment-2/Turnstile_Boondoggle_Report.md:2612`), Step 6 (`assignment-2/Turnstile_Boondoggle_Report.md:1943`)
- **SCHEMA.md:** Step 27 (`assignment-2/Turnstile_Boondoggle_Report.md:2830`), Step 28 (`assignment-2/Turnstile_Boondoggle_Report.md:2844`), Step 29 (`assignment-2/Turnstile_Boondoggle_Report.md:2985`)
- **transitions.csv:**
  - Step 20 (`assignment-2/Turnstile_Boondoggle_Report.md:2369`, `assignment-2/Turnstile_Boondoggle_Report.md:2390`), Step 22 (`assignment-2/Turnstile_Boondoggle_Report.md:2419`, `assignment-2/Turnstile_Boondoggle_Report.md:2449`)
  - Step 25 (`assignment-2/Turnstile_Boondoggle_Report.md:2804`), Step 27 (`assignment-2/Turnstile_Boondoggle_Report.md:2834`), Step 28 (`assignment-2/Turnstile_Boondoggle_Report.md:2940`)
  - Step 32 (`assignment-2/Turnstile_Boondoggle_Report.md:3105`, `assignment-2/Turnstile_Boondoggle_Report.md:3111`), Step 35 (`assignment-2/Turnstile_Boondoggle_Report.md:3289`)
  - Step 39 (`assignment-2/Turnstile_Boondoggle_Report.md:3415`), Step 40 (`assignment-2/Turnstile_Boondoggle_Report.md:3459`)
- **sequences.md:** Step 18 (`assignment-2/Turnstile_Boondoggle_Report.md:2300`), Step 20 (`assignment-2/Turnstile_Boondoggle_Report.md:2342`, `assignment-2/Turnstile_Boondoggle_Report.md:2347`)

---

## 15. Decisions log

**Dates.** The repository gives no per-decision timestamps. The design session's only date is "Score generated: 2026-10-03" (`assignment-2/Turnstile_Boondoggle_Report.md:1810`, `assignment-2/Turnstile_Boondoggle_Report.md:2594`), and every assignment-2 file is dated 2026-10-03. The Date column therefore reads "2026-10-03 (session)" for every row: that is the session date, not a recorded decision date.

| # | Decision | Who (per R6) | Attempt / section | Source |
|---|---|---|---|---|
| D1 | /v0 formulation locked | user ("Locked. This is the thing I'm building.") | /v0 Att 4 → /v1 | `assignment-2/Turnstile_Boondoggle_Report.md:269`, `assignment-2/Turnstile_Boondoggle_Report.md:478` |
| D2 | "at most once" → "at least once with Stripe's duplicates removed" | user correction, after Gru's flag | /v0 Att 2 → 3 | `assignment-2/Turnstile_Boondoggle_Report.md:88`, `assignment-2/Turnstile_Boondoggle_Report.md:173` |
| D3 | Capped-rate pacing restored; the earlier cut was accidental | user | /v0 Att 3 | `assignment-2/Turnstile_Boondoggle_Report.md:173` |
| D4 | Purchase = one PaymentIntent; `pi_...` is the single key | user | /v0 Att 4 | `assignment-2/Turnstile_Boondoggle_Report.md:249`, `assignment-2/Turnstile_Boondoggle_Report.md:190` |
| D5 | Purchase Key Resolver added (payload-only); keyless events rejected | user | /v0 Att 4 | `assignment-2/Turnstile_Boondoggle_Report.md:249` |
| D6 | Subscriptions out of scope for v1 | user decision | /v0 Att 4 | `assignment-2/Turnstile_Boondoggle_Report.md:262`, `assignment-2/Turnstile_Boondoggle_Report.md:486` |
| D7 | 200 only after durable commit; error on write failure | user position | /v0 Att 4; /v2 P1 | `assignment-2/Turnstile_Boondoggle_Report.md:217`, `assignment-2/Turnstile_Boondoggle_Report.md:411`, `assignment-2/Turnstile_Boondoggle_Report.md:570` |
| D8 | Enforce scope by metadata allowlist (#7) | user direction | /v1 | `assignment-2/Turnstile_Boondoggle_Report.md:272` |
| D9 | Split "no purchase key" into two reasons (#8) | source says "Resolved"; actor not stated | /v1 | `assignment-2/Turnstile_Boondoggle_Report.md:273`, `assignment-2/Turnstile_Boondoggle_Report.md:418` |
| D10 | Hold, not reject, a charge before admission (#9) | user leaning → carried decision | /v1 → /s1 Att 1 | `assignment-2/Turnstile_Boondoggle_Report.md:289`, `assignment-2/Turnstile_Boondoggle_Report.md:1084` |
| D11 | "late" cut from the Q2 problem sentence | user revision after Gru's Rule 6 flag | /v1 | `assignment-2/Turnstile_Boondoggle_Report.md:302-303` |
| D12 | Operator Alert added as component 10 | user reasoning | /v1 | `assignment-2/Turnstile_Boondoggle_Report.md:304` |
| D13 | Alert is a secondary signal; summary drops it from the mechanism | user ruling | /v1 Att 2 | `assignment-2/Turnstile_Boondoggle_Report.md:437`, `assignment-2/Turnstile_Boondoggle_Report.md:494` |
| D14 | Kafka out; Postgres-backed queue in | user decision | /v1 | `assignment-2/Turnstile_Boondoggle_Report.md:340` |
| D15 | Instance death not accepted; volume loss accepted for v1 | user (recorded) | /v1 | `assignment-2/Turnstile_Boondoggle_Report.md:338` |
| D16 | Off-VM backup plus `created >= checkpoint − margin` replay (#12) | user (Gru: "You named the gap yourself") | /v1 | `assignment-2/Turnstile_Boondoggle_Report.md:365` |
| D17 | Lease plus fencing claim rule; no lock across HTTP (#13) | user | /v1 | `assignment-2/Turnstile_Boondoggle_Report.md:366`, `assignment-2/Turnstile_Boondoggle_Report.md:381` |
| D18 | Q8 integrations: registered endpoint, delivery contract 2xx = received, alert channel | user | /v1 | `assignment-2/Turnstile_Boondoggle_Report.md:368` |
| D19 | Turnstile state = "handed over and acknowledged" (#11) | user leaning | /v1 | `assignment-2/Turnstile_Boondoggle_Report.md:382` |
| D20 | Restricted read-only Events key for recovery | user plan, scope check pending | /v1 | `assignment-2/Turnstile_Boondoggle_Report.md:383` |
| D21 | Reject Hookdeck-style generality (Q9) | user | /v1 | `assignment-2/Turnstile_Boondoggle_Report.md:384` |
| D22 | Events API retention 30 days confirmed; backup interval constraint | user check (recorded) | /v2 preamble | `assignment-2/Turnstile_Boondoggle_Report.md:536` |
| D23 | Principles P1–P4 chosen; candidate 5 folded into P1 | user choice (Gru assessed it) | /v2 Att 1 | `assignment-2/Turnstile_Boondoggle_Report.md:559`, `assignment-2/Turnstile_Boondoggle_Report.md:565` |
| D24 | P1 PRIMARY over P4; manual release added | DECIDED BY: user | /v2 Att 2 | `assignment-2/Turnstile_Boondoggle_Report.md:630-631`, `assignment-2/Turnstile_Boondoggle_Report.md:639` |
| D25 | Release clears stuck rows only; resume from a confirmed state (#14) | user leaning → applied in C9 | /v3 Att 1 → /s1 | `assignment-2/Turnstile_Boondoggle_Report.md:666`, `assignment-2/Turnstile_Boondoggle_Report.md:1604` |
| D26 | /v3 Att 1 [PROPOSED] markers accepted or modified; #2, #5, #16–#22 resolved | user review | /v3 Att 2 | `assignment-2/Turnstile_Boondoggle_Report.md:789-790` |
| D27 | No-op transitions in the table (#23) | user found it; "Your fix is recorded as a design decision" | /v3 Att 2 | `assignment-2/Turnstile_Boondoggle_Report.md:790-792` |
| D28 | Redrive action separate from release (#19) | user (via the Att 2 tear-apart) | /v3 Att 2 | `assignment-2/Turnstile_Boondoggle_Report.md:849` |
| D29 | Dead-man's-switch heartbeat (#20) | user (via the Att 2 tear-apart) | /v3 Att 2 | `assignment-2/Turnstile_Boondoggle_Report.md:845` |
| D30 | "waiting: purchase blocked", no H clock (#24) | user (recorded) | /v4 preamble | `assignment-2/Turnstile_Boondoggle_Report.md:881` |
| D31 | Misconfiguration rate alert instead of per-row alerts (#25) | user (recorded) | /v4 preamble | `assignment-2/Turnstile_Boondoggle_Report.md:882` |
| D32 | Merges 3+4 and 7 → queue status confirmed | user (recorded) | /v4 preamble | `assignment-2/Turnstile_Boondoggle_Report.md:883` |
| D33 | Storage failure always 500, never 4xx | user rule (recorded) | /v4 preamble | `assignment-2/Turnstile_Boondoggle_Report.md:885` |
| D34 | 4xx assumed not retried (worse case); spike alert wording | user (Gru: "You traced the claim…") | /v4 Att 2 | `assignment-2/Turnstile_Boondoggle_Report.md:991` |
| D35 | Thresholds set: R method, H = 1 h, N2 procedure, N5 conditions | user | /v4 Att 2 | `assignment-2/Turnstile_Boondoggle_Report.md:988-1005` |
| D36 | Phase 1 gate passed | user | /v4 | `assignment-2/Turnstile_Boondoggle_Report.md:1037` |
| D37 | Disk is a verification risk; P1 wins; synchronous commit stays on | user (recorded) | /v4 | `assignment-2/Turnstile_Boondoggle_Report.md:1040` |
| D38 | Machine-suspect rows revivable; follow-up alert (#26) | user (recorded) | /v4 | `assignment-2/Turnstile_Boondoggle_Report.md:1041` |
| D39 | R is a config value | user (recorded) | /v4 | `assignment-2/Turnstile_Boondoggle_Report.md:1043` |
| D40 | Tag `turnstile_scope=one_time` on the PaymentIntent (#7) | user ("as you decided them") | /s1 Att 1 | `assignment-2/Turnstile_Boondoggle_Report.md:1079`, `assignment-2/Turnstile_Boondoggle_Report.md:1611` |
| D41 | L, T config values; invariant L > T + commit budget; default L = 10 × T (#13) | user ("as you decided them") | /s1 Att 1 | `assignment-2/Turnstile_Boondoggle_Report.md:1080`, `assignment-2/Turnstile_Boondoggle_Report.md:1611` |
| D42 | /s1 Att 1 [PROPOSED] markers accepted | user review | /s1 Att 2 | `assignment-2/Turnstile_Boondoggle_Report.md:1625`, `assignment-2/Turnstile_Boondoggle_Report.md:1627` |
| D43 | Turnstile HMAC on deliveries plus network isolation (#28) | user answer to Gru's question | /s1 Att 2 | `assignment-2/Turnstile_Boondoggle_Report.md:1621`, `assignment-2/Turnstile_Boondoggle_Report.md:1625`, `assignment-2/Turnstile_Boondoggle_Report.md:1709` |
| D44 | Release-long lease rejected; `releasing` flag design | user rejection (Gru: "Your C9 and C11 rejections were both correct") | /s1 Att 2 | `assignment-2/Turnstile_Boondoggle_Report.md:1677-1683`, `assignment-2/Turnstile_Boondoggle_Report.md:1721` |
| D45 | Recovery margin 5 min → 3 days | user ("The reason is yours") | /s1 Att 2 | `assignment-2/Turnstile_Boondoggle_Report.md:1692` |
| D46 | #29 legacy charges out of scope | user (recorded) | /s1 Att 2 | `assignment-2/Turnstile_Boondoggle_Report.md:1641`, `assignment-2/Turnstile_Boondoggle_Report.md:1710` |
| D47 | Backoff accepted; ~15-min exhaustion is intended | user ("Recorded consequence (yours)") | /s1 Att 2 | `assignment-2/Turnstile_Boondoggle_Report.md:1649` |
| D48 | N5 bound split into working-channel and channel-down | user raised it | /v4 Att 3 | `assignment-2/Turnstile_Boondoggle_Report.md:1673`, `assignment-2/Turnstile_Boondoggle_Report.md:1715` |
| D49 | One shared `repend` function | accepted (user review) | /s1 Att 2 | `assignment-2/Turnstile_Boondoggle_Report.md:1700` |
| D50 | Per-purchase head-of-line claim rule (#30) | user ("Your stated cost") | /s1 Att 3 | `assignment-2/Turnstile_Boondoggle_Report.md:1736` |
| D51 | Ascending-`created` replay insert; `seq` tiebreak | user accepted the two markers ("Your residual") | /s1 Att 4 | `assignment-2/Turnstile_Boondoggle_Report.md:1744`, `assignment-2/Turnstile_Boondoggle_Report.md:1750-1755` |
| D52 | Skip /s2–/s4 on this pass; Phase 2 closed | user | /s1 Att 4 | `assignment-2/Turnstile_Boondoggle_Report.md:1758`, `assignment-2/Turnstile_Boondoggle_Report.md:1774` |
| D53 | Minion Brief declined | user ("the human audits between prompts are the point") | /claude | `assignment-2/Turnstile_Boondoggle_Report.md:1063` |
| D54 | Score intake: Level III; EXPERIMENTAL = disk + lifecycle; user-supplied skeptical moves | user answers to Gru's three questions | /claude Att 1 | `assignment-2/Turnstile_Boondoggle_Report.md:1782-1802`, `assignment-2/Turnstile_Boondoggle_Report.md:1810` |
| D55 | Three Score corrections (Steps 9/12, 15, 3–5) | user-logged | /claude Att 2 | `assignment-2/Turnstile_Boondoggle_Report.md:1058-1061`, `assignment-2/Turnstile_Boondoggle_Report.md:1696`, `assignment-2/Turnstile_Boondoggle_Report.md:2590` |
| D56 | Stack Java 21 / Spring Boot 3.x / Maven / Spring JDBC / Flyway / PostgreSQL 16 / Compose | labelled [PROVISIONAL — /p3]; user asked for "the provisional stack"; who chose each element is not shown | /claude Att 2 | `assignment-2/Turnstile_Boondoggle_Report.md:1769`, `assignment-2/Turnstile_Boondoggle_Report.md:2590`, `assignment-2/Turnstile_Boondoggle_Report.md:2594` |
| D57 | `<PREMATURE_REASON>` = `premature: awaiting predecessor`; Step 34 recorded | user answer (recorded) | after /claude Att 2 | `assignment-2/Turnstile_Boondoggle_Report.md:3704` |
| D58 | Claim includes blocked/releasing purchases and moves their rows to waiting | Gru [PROPOSED], then "Step 34 recorded" | /claude Att 2 | `assignment-2/Turnstile_Boondoggle_Report.md:3695`, `assignment-2/Turnstile_Boondoggle_Report.md:3704` |

**Material changes between attempts** (who drove each, where shown):
- /v4 Att 1 → Att 2: [PROPOSED] thresholds replaced by the user's values (`assignment-2/Turnstile_Boondoggle_Report.md:988`). Att 2 → Att 3: N5 bound split; the user raised it (`assignment-2/Turnstile_Boondoggle_Report.md:1715`).
- /s1 Att 1 → 2: #28, C9 redesign, C11 margin, #29, markers accepted (`assignment-2/Turnstile_Boondoggle_Report.md:1625`).
- /s1 Att 2 → 3: head-of-line claim rule. Gru flagged #30 (`assignment-2/Turnstile_Boondoggle_Report.md:1722-1728`) and the user decided (`assignment-2/Turnstile_Boondoggle_Report.md:1735-1736`).
- /s1 Att 3 → 4: ascending replay order and `seq`. Gru flagged both (`assignment-2/Turnstile_Boondoggle_Report.md:1740-1741`, `assignment-2/Turnstile_Boondoggle_Report.md:1751`).
- Score Att 1 → 2: three user corrections; Steps 26–46 added; Steps 7, 10, 22 changed; Step 25 re-scoped (`assignment-2/Turnstile_Boondoggle_Report.md:2590`).

---

## 16. Open items

The text column holds the source line at first appearance, verbatim. The only alteration is `|` escaped as `\|` in table rows.

| # | Text (verbatim from first appearance) | First appeared | Last updated | Latest status |
|---|---|---|---|---|
| 1 | 1. **Acceptance boundary.** Is the 200 to Stripe sent before or after the Kafka producer ack? "Once Turnstile accepts an event, it owns it" is only true for one of those two orderings. | /v0 Att 3 carried-forward list, `assignment-2/Turnstile_Boondoggle_Report.md:154` | /v1 open-items table, `assignment-2/Turnstile_Boondoggle_Report.md:411` | "User position" (`assignment-2/Turnstile_Boondoggle_Report.md:411`); embodied in P1 and C1 (`assignment-2/Turnstile_Boondoggle_Report.md:570`, `assignment-2/Turnstile_Boondoggle_Report.md:1114`) |
| 2 | 2. **Dedup write ordering.** If the event ID is recorded as seen and the Kafka write then fails, what happens when Stripe retries? | /v0 Att 3, `assignment-2/Turnstile_Boondoggle_Report.md:155` | /v3 Att 2, `assignment-2/Turnstile_Boondoggle_Report.md:789`, `assignment-2/Turnstile_Boondoggle_Report.md:804` | Resolved: `ON CONFLICT (event_id)` is the dedup store (`assignment-2/Turnstile_Boondoggle_Report.md:804`) |
| 3 | 3. **Same transition, two event types.** After mapping, two distinct event IDs from different object types may describe one lifecycle transition. What does the state machine do with the second one? | /v0 Att 3, `assignment-2/Turnstile_Boondoggle_Report.md:156` | /v1 open-items table, `assignment-2/Turnstile_Boondoggle_Report.md:413` | "Open", /d1 (`assignment-2/Turnstile_Boondoggle_Report.md:413`). No later explicit update to #3 found; the related no-op decision is #23 (`assignment-2/Turnstile_Boondoggle_Report.md:792`) |
| 4 | 4. **Head-of-line blocking.** While one purchase's event is retrying, what happens to *other* purchases that share its partition during a flash sale? | /v0 Att 3, `assignment-2/Turnstile_Boondoggle_Report.md:157` | /v1 open-items table, `assignment-2/Turnstile_Boondoggle_Report.md:414` | "Resolved by lease design (#13)" (`assignment-2/Turnstile_Boondoggle_Report.md:414`); head-of-line later revisited as #30 |
| 5 | 5. **`livemode: true`.** How does the engineer test Turnstile against Stripe test mode? | /v0 Att 3, `assignment-2/Turnstile_Boondoggle_Report.md:158` | /v3 Att 2, `assignment-2/Turnstile_Boondoggle_Report.md:802` | Resolved: configured mode, "wrong mode" reason (`assignment-2/Turnstile_Boondoggle_Report.md:789`, `assignment-2/Turnstile_Boondoggle_Report.md:802`) |
| 6 | 6. **Operational weight.** Kafka is a technology choice in a component list for a single on-call engineer. I'm recording it as an assumption for /v2 and /p3 to test. It is not yet a decision. | /v0 Att 3, `assignment-2/Turnstile_Boondoggle_Report.md:159` | /v2 preamble, `assignment-2/Turnstile_Boondoggle_Report.md:539` | "Resolved: replaced by a Postgres queue" (`assignment-2/Turnstile_Boondoggle_Report.md:416`); Kafka fsync "Confirmed. Closed." (`assignment-2/Turnstile_Boondoggle_Report.md:539`) |
| 7 | 7. **Subscription PaymentIntents leaking past the resolver.** This is the flag above. It must be resolved before /s1. | /v0 Att 4, `assignment-2/Turnstile_Boondoggle_Report.md:223` | /s1 open items, `assignment-2/Turnstile_Boondoggle_Report.md:1602` | "Decided"; carry-through pending Step 19 (`assignment-2/Turnstile_Boondoggle_Report.md:1602`) |
| 8 | 8. **One rejection reason for two different cases.** "No purchase key" currently covers both an out-of-scope event type and an in-scope event whose PaymentIntent may not exist yet. One example of the second might be a one-time checkout session that expires before payment. The rejected record will be hard to read if those two cases share a reason. This is for /s1. | /v0 Att 4, `assignment-2/Turnstile_Boondoggle_Report.md:224` | /v1 open-items table, `assignment-2/Turnstile_Boondoggle_Report.md:418` | "Resolved" (`assignment-2/Turnstile_Boondoggle_Report.md:273`, `assignment-2/Turnstile_Boondoggle_Report.md:418`) |
| 9 | * #9 (new, from your own Q4 fact). The "admitted?" lookup assumes the tagged `payment_intent.*` event arrives first. You told me Stripe doesn't guarantee delivery order. So when a `charge.*` event arrives before its PaymentIntent has been admitted, does the resolver reject it as out of scope, or hold it? Right now your design would reject an in-scope event. This goes to /s1, together with #7. | /v1, `assignment-2/Turnstile_Boondoggle_Report.md:274` | /s1 Att 1, `assignment-2/Turnstile_Boondoggle_Report.md:1084` | Carried decision applied: hold before admission (`assignment-2/Turnstile_Boondoggle_Report.md:1084`) |
| 10 | * Carried forward #10 (for /s1 and /s4): alert storms. When the order service goes down mid-sale, every in-flight event can exhaust its retries. "Notify only when a human is needed" could then send hundreds of notifications for one outage. What does the engineer receive in that case? | /v1, `assignment-2/Turnstile_Boondoggle_Report.md:307` | /v1 open-items table, `assignment-2/Turnstile_Boondoggle_Report.md:420` | "User leaning", /s4 (`assignment-2/Turnstile_Boondoggle_Report.md:420`); one-cause outage alert specified in C8 (`assignment-2/Turnstile_Boondoggle_Report.md:1395`) |
| 11 | Carried forward #11 (for /s3): two sources of truth. Turnstile's purchase state table tracks lifecycle state, and the order service almost certainly tracks its own order state. The question is when Turnstile advances its state. If it advances on the order service's 2xx, then a 2xx that means "received but declined by business logic" leaves the two states out of step. The duplicate-processing limit you named in Attempt 3 is another path to the same divergence. When the two states disagree, which one is the truth? This isn't blocking /v1, but it's the kind of decision that surfaces six months in as "why did Turnstile hold that refund?" | /v1, `assignment-2/Turnstile_Boondoggle_Report.md:317` | /v1 open-items table, `assignment-2/Turnstile_Boondoggle_Report.md:421` | "User leaning: Turnstile state = acknowledged", /s3 (`assignment-2/Turnstile_Boondoggle_Report.md:421`). /s3 never produced (`assignment-2/Turnstile_Boondoggle_Report.md:11`) |
| 12 | Carried forward #12 (for /p4): if the machine is lost, is there any source other than Turnstile from which already-acknowledged events can be recovered? If there is, the accepted risk may be reducible without replication. | /v1, `assignment-2/Turnstile_Boondoggle_Report.md:329` | /v2 preamble, `assignment-2/Turnstile_Boondoggle_Report.md:536` | Retention window "confirmed at 30 days"; new constraint on backup interval (`assignment-2/Turnstile_Boondoggle_Report.md:536`) |
| 12a | \| 12a (new) \| Replayed events are rendered in the API version they were created under \| Open, for /s1. The Resolver's mapping table and the #7 metadata allowlist must handle every API version an event could have been created under in the past 30 days, not only the pinned one. \| | /v2 preamble, `assignment-2/Turnstile_Boondoggle_Report.md:537` | C2 edge case 5, `assignment-2/Turnstile_Boondoggle_Report.md:1179` | Open; "must be verified at Step 19" (`assignment-2/Turnstile_Boondoggle_Report.md:1179`) |
| 13 | 2. Carried forward #13 (for /s1 and /s4): the per-purchase claim rule. You've correctly seen that Kafka's partitioning was quietly giving you serialization. Two things need settling before the "lock the purchase row" idea goes into /s1: | /v1, `assignment-2/Turnstile_Boondoggle_Report.md:351` | /s1 open items, `assignment-2/Turnstile_Boondoggle_Report.md:1603` | "Decided" (`assignment-2/Turnstile_Boondoggle_Report.md:1603`) |
| 14 | * #14 (for /s1): the bypass is permanent as written. Once a purchase is released, every later event for it, including a refund or dispute arriving weeks later, skips lifecycle checking. For that one purchase, Turnstile goes back to delivering in arrival order for the rest of its life. Is that the bypass you intend, or should release clear only the events that are stuck and then resume checking from a state the human confirms? Either answer is defensible, and the /s1 component doc needs one of them. | /v2 Att 2, `assignment-2/Turnstile_Boondoggle_Report.md:644` | /s1 open items, `assignment-2/Turnstile_Boondoggle_Report.md:1604` | "Applied in C9" (`assignment-2/Turnstile_Boondoggle_Report.md:1604`) |
| 15 | * #15 (for /security): an admin action is now an attack surface. Manual release turns off Turnstile's core guarantee for a purchase. Who can invoke it, how they authenticate, and whether invoking it reaches the operator through P3, are all /security questions. Note that the item in that table so far covers only the restricted key. | /v2 Att 2, `assignment-2/Turnstile_Boondoggle_Report.md:645` | Score Att 2 "missing", `assignment-2/Turnstile_Boondoggle_Report.md:3688` | Open for /security; CLI-over-SSH interface accepted (`assignment-2/Turnstile_Boondoggle_Report.md:1684`) |
| 16 | → *On failure:* it returns 400. Whether a record row is written is **[OPEN #16, new]**. | /v3 Att 1, `assignment-2/Turnstile_Boondoggle_Report.md:678` | /v3 Att 2, `assignment-2/Turnstile_Boondoggle_Report.md:801` | Resolved: 400, counter, no record row (`assignment-2/Turnstile_Boondoggle_Report.md:789`, `assignment-2/Turnstile_Boondoggle_Report.md:801`) |
| 17 | - A `payment_intent.*` event whose `metadata` lacks the one-time tag → record row, reason "purchase out of scope." The purchase row is marked `out_of_scope` so that later charge, refund, and dispute events for that key are rejected rather than held. **[OPEN #7, tag name]** and **[PROPOSED, the out-of-scope marking; see #17]**. | /v3 Att 1, `assignment-2/Turnstile_Boondoggle_Report.md:691` | /s1 Att 1, `assignment-2/Turnstile_Boondoggle_Report.md:1086` | Resolved (`assignment-2/Turnstile_Boondoggle_Report.md:789`); "purchase never admitted" silent and revivable (`assignment-2/Turnstile_Boondoggle_Report.md:1086`) |
| 18 |    **Flag (#18):** replayed events come from an API call, not a webhook, so they carry no `Stripe-Signature`, and step 2 can't run on them. Recovery needs its own entry path that skips HMAC (it is authenticated by the API call itself) but still applies steps 3 through 6. It must also handle older API versions (#12a). | /v3 Att 1, `assignment-2/Turnstile_Boondoggle_Report.md:757` | /v3 Att 2, `assignment-2/Turnstile_Boondoggle_Report.md:800` | Resolved: separate replay entry path (`assignment-2/Turnstile_Boondoggle_Report.md:789`, `assignment-2/Turnstile_Boondoggle_Report.md:800`) |
| 19 | 1. **#19: there's no way to redrive an outage.** "Order service unreachable" holds are *placeable*. They just weren't delivered. The only admin exit today is manual release, which *bypasses lifecycle checking*. A flash-sale outage could block hundreds of purchases, and the engineer's only tool would switch off Turnstile's core guarantee for each of them one at a time. You need a redrive action, separate from release, that puts blocked rows back to `pending` under normal checking. | /v3 Att 1, `assignment-2/Turnstile_Boondoggle_Report.md:773` | /v3 Att 2, `assignment-2/Turnstile_Boondoggle_Report.md:849` | Resolved: redrive action (`assignment-2/Turnstile_Boondoggle_Report.md:789`, `assignment-2/Turnstile_Boondoggle_Report.md:849`) |
| 20 | \| Backup job → object storage \| `pg_dump` upload on an interval \| Backup job \| **Flag (#20):** a failed backup is silent today. It widens the #12 gap and could push the checkpoint outside the 30-day window. P3 says this needs to reach a human. \| | /v3 Att 1, `assignment-2/Turnstile_Boondoggle_Report.md:746` | /v3 Att 2, `assignment-2/Turnstile_Boondoggle_Report.md:843-845` | Resolved: backup-failed row and alert, retried alerts, dead-man's switch (`assignment-2/Turnstile_Boondoggle_Report.md:789`) |
| 21 | On 2xx it runs `UPDATE purchases SET current_state = <next>, claimed_by = NULL, lease_expires_at = NULL WHERE purchase_key = ? AND claim_version = ?`. In the same transaction it sets the queue row to `delivered` and sets every `held` row for this purchase back to `pending` so they are re-evaluated against the new state. **[PROPOSED; this is #21. Nothing in the decided design re-checks held events today.]** | /v3 Att 1, `assignment-2/Turnstile_Boondoggle_Report.md:721` | /s1 Att 1, `assignment-2/Turnstile_Boondoggle_Report.md:1087` | Resolved (`assignment-2/Turnstile_Boondoggle_Report.md:808`); re-pend on advance applied (`assignment-2/Turnstile_Boondoggle_Report.md:1087`) |
| 22 | It takes one token from a token bucket refilled at R tokens/s. If the bucket is empty, the worker waits. Where the bucket lives when there are multiple workers is **[OPEN #22, new]**. | /v3 Att 1, `assignment-2/Turnstile_Boondoggle_Report.md:706` | /v3 Att 2, `assignment-2/Turnstile_Boondoggle_Report.md:806` | Resolved: in-process bucket; multi-process out of scope (`assignment-2/Turnstile_Boondoggle_Report.md:806`) |
| 23 | WHAT CHANGED: The [PROPOSED] markers were accepted or modified. #5, #2, #16, #17, #18, #19, #20, #21, and #22 are resolved, and #23 (no-op transitions) was added. | /v3 Att 2, `assignment-2/Turnstile_Boondoggle_Report.md:789` | Score Step 21, `assignment-2/Turnstile_Boondoggle_Report.md:2404` | Design decision recorded; exact no-op pairs deferred to /d1 test flows (`assignment-2/Turnstile_Boondoggle_Report.md:792`) |
| 24 | **#24: your redrive fix has a hole. Events stacked behind a blocked purchase will time out as "machine suspect."** | /v3 Att 2, `assignment-2/Turnstile_Boondoggle_Report.md:864` | /s1 Att 1, `assignment-2/Turnstile_Boondoggle_Report.md:1088` | Decided: "waiting: purchase blocked", no H clock (`assignment-2/Turnstile_Boondoggle_Report.md:881`, `assignment-2/Turnstile_Boondoggle_Report.md:1088`) |
| 25 | **#25: "purchase never admitted" can hide a misconfiguration.** | /v3 Att 2, `assignment-2/Turnstile_Boondoggle_Report.md:867` | /v4 Att 2, `assignment-2/Turnstile_Boondoggle_Report.md:1001`; /v4, `assignment-2/Turnstile_Boondoggle_Report.md:1042` | Two misconfiguration conditions set (`assignment-2/Turnstile_Boondoggle_Report.md:1001`); condition 1 is [PERSONA], configurable (`assignment-2/Turnstile_Boondoggle_Report.md:1042`) |
| 26 | 2. **#26: is a "machine suspect" row revivable?** "Never admitted" rows come back if the tagged PaymentIntent arrives later. What happens if an admitted purchase's predecessor arrives *after* H, for example after a transient store failure where Stripe's backoff has stretched past an hour? As written, the successor has already been reclassified as "unplaceable: machine suspect." Does it return to `pending` when its state becomes legal, or is it stuck waiting for a manual release the machine didn't need? This is for /s1. It also means a late predecessor sends a "machine suspect" alert that was wrong, which is the false-alert pattern again. | /v4 Att 2, `assignment-2/Turnstile_Boondoggle_Report.md:1014` | /s1 Att 1, `assignment-2/Turnstile_Boondoggle_Report.md:1087` | Decided: revivable (`assignment-2/Turnstile_Boondoggle_Report.md:1041`); applied (`assignment-2/Turnstile_Boondoggle_Report.md:1087`); testing left to /s4 (`assignment-2/Turnstile_Boondoggle_Report.md:3685`) |
| 27 | Carried forward (#27, for /s4): if the engineer manually releases a purchase and its late predecessor then arrives, that predecessor is evaluated against the resume state the engineer confirmed. It might be a no-op, or it might be unplaceable again. That's a race between #26 revival and #14 release. | /v4, `assignment-2/Turnstile_Boondoggle_Report.md:1046` | /s1 Att 2 open items, `assignment-2/Turnstile_Boondoggle_Report.md:1708` | "Closed" (`assignment-2/Turnstile_Boondoggle_Report.md:1708`) |
| 28 | **⚠ NEW #28 (for /security, high priority):** Moving signature verification out of the order service means the order service's delivery endpoint now accepts **unsigned payment events**. Anyone who can reach that endpoint can forge `payment_intent.succeeded`. The order service has to authenticate Turnstile. One option is for Turnstile to sign each delivery with its own HMAC secret \[PROPOSED\]. Network isolation is not enough on its own. | /s1 Att 1, `assignment-2/Turnstile_Boondoggle_Report.md:1381` | /s1 Att 2 open items, `assignment-2/Turnstile_Boondoggle_Report.md:1709` | "Decided"; details to /security (`assignment-2/Turnstile_Boondoggle_Report.md:1709`) |
| 29 | 3. *A legacy charge has `payment_intent: null`.* It is rejected as "no PaymentIntent yet," but it will never have one. The reason misleads in this one case. \[OPEN #29: is a separate reason worth it, or is this case out of scope for a PaymentIntent-only store?\] | /s1 Att 1, `assignment-2/Turnstile_Boondoggle_Report.md:1177` | /s1 Att 2 open items, `assignment-2/Turnstile_Boondoggle_Report.md:1710` | "Closed: out of scope" (`assignment-2/Turnstile_Boondoggle_Report.md:1710`) |
| 30 | \| 30 \| **New, for your decision below.** Retries let later rows overtake earlier ones. \| | /s1 Att 2 open items, `assignment-2/Turnstile_Boondoggle_Report.md:1711` | /s1 Att 3, `assignment-2/Turnstile_Boondoggle_Report.md:1736` | "#30: closed" (`assignment-2/Turnstile_Boondoggle_Report.md:1736`) |

Every number from #1 to #30 appears; none is missing. #12a is an extra sub-item.

Two unnumbered rows also appear in source tables:
- "Restricted read-only Events key for recovery": "User plan, scope check pending" (`assignment-2/Turnstile_Boondoggle_Report.md:424`), later "Still open" (`assignment-2/Turnstile_Boondoggle_Report.md:538`)
- "Kafka fsync": "Confirmed. Closed." (`assignment-2/Turnstile_Boondoggle_Report.md:539`)

### /v1 questions Q2–Q9

Numbering note: in /v0, Gru uses Q2 = "the person who uses this", Q4 = "one domain fact", and Q5 = "your rough component list" (`assignment-2/Turnstile_Boondoggle_Report.md:48`). The /v1 numbering below is different. /v1's pre-filled answers are numbered 1–3 (`assignment-2/Turnstile_Boondoggle_Report.md:279-281`), followed by a question labelled "2." (`assignment-2/Turnstile_Boondoggle_Report.md:284`).

| Q | Text (verbatim from first appearance in /v1) | First appeared | Last updated | Latest status |
|---|---|---|---|---|
| Q2 | 2. In one sentence, what problem does Turnstile solve? Leave out the technology and the features, and describe only the problem. The locked sentence says what Turnstile is, and this answer has to say what goes wrong in the world without it. | /v1, `assignment-2/Turnstile_Boondoggle_Report.md:284` | `assignment-2/Turnstile_Boondoggle_Report.md:302-303` | Recorded (revised; "late" cut) (`assignment-2/Turnstile_Boondoggle_Report.md:302`) |
| Q3 | This is a good problem sentence. Each failure in it is something you could find in a log: an order shipped twice, a refunded order marked paid, a service down in the middle of a sale. Your sentence also answers the open half of Q3 ("what breaks today"), so I'm recording it there and won't ask again. | /v1, `assignment-2/Turnstile_Boondoggle_Report.md:290` | `assignment-2/Turnstile_Boondoggle_Report.md:290` | Recorded via the Q2 answer: "I'm recording it there and won't ask again" (`assignment-2/Turnstile_Boondoggle_Report.md:290`) |
| Q4 | 4. What does Turnstile give the engineer that their current solution doesn't? | /v1, `assignment-2/Turnstile_Boondoggle_Report.md:309` | `assignment-2/Turnstile_Boondoggle_Report.md:315` | "Q4 recorded" (`assignment-2/Turnstile_Boondoggle_Report.md:315`) |
| Q5 | number not found (no /v1 Q5; /v0 Q5 = component list, `assignment-2/Turnstile_Boondoggle_Report.md:48`) | — | — | — |
| Q6 | 6. What is the deployment target, and why? | /v1, `assignment-2/Turnstile_Boondoggle_Report.md:318` | `assignment-2/Turnstile_Boondoggle_Report.md:341` | "Q6, revised": superseded by Turnstile + Postgres on one VM (`assignment-2/Turnstile_Boondoggle_Report.md:341`) |
| Q7 | 7. What is the build scale? | /v1, `assignment-2/Turnstile_Boondoggle_Report.md:330` | `assignment-2/Turnstile_Boondoggle_Report.md:339` | Recorded (`assignment-2/Turnstile_Boondoggle_Report.md:339`) |
| Q8 | 8. Name three systems this user already relies on, and for each one, the specific capability Turnstile must integrate with or replace. | /v1, `assignment-2/Turnstile_Boondoggle_Report.md:358` | `assignment-2/Turnstile_Boondoggle_Report.md:368`; C7 note `assignment-2/Turnstile_Boondoggle_Report.md:1669` | Recorded (`assignment-2/Turnstile_Boondoggle_Report.md:368`); wording refined after #28 ("not drift") (`assignment-2/Turnstile_Boondoggle_Report.md:1669`) |
| Q9 | 9. Name one existing system you are explicitly not trying to replicate. What specifically are you rejecting from it? | /v1, `assignment-2/Turnstile_Boondoggle_Report.md:374` | `assignment-2/Turnstile_Boondoggle_Report.md:384` | Recorded (`assignment-2/Turnstile_Boondoggle_Report.md:384`) |

---

## 17. Conflicts and history

File dates: the report is `2026-10-03 20:53` and the Assembled SDD is `2026-10-03 20:32`. **The report is newer in every report-vs-Assembled conflict below.**

**K1. "signature-verified" definition.**

Report, `assignment-2/Turnstile_Boondoggle_Report.md:483` (excerpt from the verbatim locked block in §2): "signature-verified = valid HMAC, timestamp within 5-minute tolerance, livemode true".

Assembled SDD, `"assignment-2/Turnstile — Assembled SDD (all attempts, all flags).md":81`. Verbatim:

```text
LOCKED FORMULATION: "Turnstile is an inbound webhook gateway that acts the moment Stripe POSTs an event to it, and produces, for each purchase, a stream of signature-verified events delivered at least once with Stripe's duplicates removed, only in legal lifecycle order, and at a capped rate the order service can absorb during a flash-sale burst, plus a reasoned record of every event it held back or rejected, for the backend engineer at a small online store." Source: User-written Thing: inbound webhook gateway | Insertion point: Stripe POSTs an event | Output: a per-purchase stream of verified, deduplicated, lifecycle-ordered, rate-capped events, plus a reasoned hold/reject record | User: the one backend engineer at a small online store, who owns and is on call for the order service Definitions: purchase = one PaymentIntent, purchase key = pi\_... ID used for the partition, state machine, and mapping | signature-verified = valid HMAC, timestamp within 5-minute tolerance, livemode matches configured mode | duplicate = same Stripe event ID | legal lifecycle order = legal transition from the purchase's current state | capped rate = consumer token bucket, order-service backpressure out of scope for v1 Domain fact (Q4): Stripe doesn't guarantee delivery order. The created field has one-second resolution, so distinct events can share a timestamp, which makes time-sorting and timestamp-dedup wrong. Events for one purchase span several object types and have to be mapped to one key before ordering. Initial component list (Q5): (1) Receiver; (2) Purchase Key Resolver; (3) Event ID store; (4) Kafka topic partitioned by purchase key → later replaced by Postgres event queue; (5) Rate-limited consumer; (6) Lifecycle state machine plus purchase state table; (7) Holding table with timeout → merged into queue as held status; (8) Held/rejected record with reasons; (9) Forwarder passing the event ID Scope decisions recorded: subscriptions are out of scope for v1 (user decision) Overrides: none
```

The Assembled SDD reads "livemode matches configured mode". The report's /v3 Attempt 2 resolution of #5 (configured mode, `assignment-2/Turnstile_Boondoggle_Report.md:802`) postdates the lock, and the report's locked block still reads "livemode true". The report is newer.

**K2. Q2 problem sentence.** The report records Q2 without "late" (`assignment-2/Turnstile_Boondoggle_Report.md:302`). The Assembled SDD quotes Q2 with "arrive late, out of order…" while also saying "Late" was cut (`"assignment-2/Turnstile — Assembled SDD (all attempts, all flags).md":91`). The report is newer.

**K3. Reason vocabulary placement and count.** The report's /v3 Attempt 2 vocabulary has 9 reasons (`assignment-2/Turnstile_Boondoggle_Report.md:814-826`). The Assembled SDD lists 13 reasons under /v3 Attempt 2 (`"assignment-2/Turnstile — Assembled SDD (all attempts, all flags).md":193`). In the report, 12 reasons first appear in /s1 Attempt 2 (`assignment-2/Turnstile_Boondoggle_Report.md:1645`) and 13 after Step 27 (`assignment-2/Turnstile_Boondoggle_Report.md:3704`). The report is newer. Totals agree at 13; attempt placement disagrees.

**K4. #19 label.** The Assembled SDD lists "#19 (alert: one per cause)" among resolved items (`"assignment-2/Turnstile — Assembled SDD (all attempts, all flags).md":185`). In the report, #19 is the redrive gap (`assignment-2/Turnstile_Boondoggle_Report.md:773`, resolved `assignment-2/Turnstile_Boondoggle_Report.md:849`), and "one alert per cause" is #10 (`assignment-2/Turnstile_Boondoggle_Report.md:420`). The report is newer.

**K5. Claim-rule tiebreak attributed to /s1 Attempt 3.** The Assembled SDD's Attempt 3 rule orders by `(received_at, seq)` (`"assignment-2/Turnstile — Assembled SDD (all attempts, all flags).md":257`). The report's Attempt 3 orders by `received_at` only (`assignment-2/Turnstile_Boondoggle_Report.md:1736`); `seq` is proposed in the Attempt 3 refinements (`assignment-2/Turnstile_Boondoggle_Report.md:1741`) and adopted in Attempt 4 (`assignment-2/Turnstile_Boondoggle_Report.md:1750-1755`). The report is newer.

**K6. Section placement of three /v4-era items.** The Assembled SDD places the Stripe retry-duration closure, the 4xx worse-case redesign, and the C1–C12 numbering confirmation under /v3 Attempt 2 (`"assignment-2/Turnstile — Assembled SDD (all attempts, all flags).md":195-199`). The report records them in /v4: preamble `assignment-2/Turnstile_Boondoggle_Report.md:884`, `assignment-2/Turnstile_Boondoggle_Report.md:887`; Attempt 2 `assignment-2/Turnstile_Boondoggle_Report.md:991`; numbering [PROPOSED] at `assignment-2/Turnstile_Boondoggle_Report.md:895-896`, confirmed at `assignment-2/Turnstile_Boondoggle_Report.md:1007`. The report is newer.

**K7. What #23 names.** The Assembled SDD: "#23 (same transition, two event types)" (`"assignment-2/Turnstile — Assembled SDD (all attempts, all flags).md":171`), which is the wording of the report's #3 (`assignment-2/Turnstile_Boondoggle_Report.md:156`). The report: "#23 (no-op transitions)" (`assignment-2/Turnstile_Boondoggle_Report.md:789`), applied to "Both event types arrive for one payment (#23)" (`assignment-2/Turnstile_Boondoggle_Report.md:1311`). The report is newer.

**K8. Locked Q5 component list wording.** The report: "(1) Receiver with signature, tolerance, and livemode checks; …" (`assignment-2/Turnstile_Boondoggle_Report.md:485`). The Assembled SDD: "(1) Receiver; …" and adds annotations "→ later replaced by Postgres event queue" and "→ merged into queue as held status" (`"assignment-2/Turnstile — Assembled SDD (all attempts, all flags).md":81`). The report is newer.

**K9. Personal Addition wording.** Gru records an updated sentence in the PERSONAL ACCOUNT slot (`assignment-2/Turnstile_Boondoggle_Report.md:527-528`). That sentence does not appear in the Personal Addition (`assignment-2/Turnstile_Boondoggle_Report.md:514`) or in the Assembled SDD's PERSONAL ACCOUNT (`"assignment-2/Turnstile — Assembled SDD (all attempts, all flags).md":133`); both carry the earlier wording that Gru flagged (`assignment-2/Turnstile_Boondoggle_Report.md:521`). Same file dates as above. Authorship: the Personal Addition is Atharva's text (`assignment-2/Turnstile_Boondoggle_Report.md:9`, `assignment-2/Turnstile_Boondoggle_Report.md:512`).

**K10 (report-internal). Head-of-line #4 marked resolved, later reopened.** The /v1 table marks #4 "Resolved by lease design (#13)" (`assignment-2/Turnstile_Boondoggle_Report.md:414`). /s1 Attempt 2 then flags #30, "retries let later rows overtake earlier ones" (`assignment-2/Turnstile_Boondoggle_Report.md:1722-1728`), closed by the head-of-line rule (`assignment-2/Turnstile_Boondoggle_Report.md:1736`). Both are in the same file; the later section is `assignment-2/Turnstile_Boondoggle_Report.md:1736`.

**K11 (report-internal). SKIP LOCKED on queue rows.** /v1 and /v3 specify claiming queue rows with `FOR UPDATE SKIP LOCKED` (`assignment-2/Turnstile_Boondoggle_Report.md:342`, `assignment-2/Turnstile_Boondoggle_Report.md:709`). The Step 34 prompt forbids it: "Do NOT lock queue rows with SKIP LOCKED to find the head. Lock the purchase row." (`assignment-2/Turnstile_Boondoggle_Report.md:3265-3266`). The later text is `assignment-2/Turnstile_Boondoggle_Report.md:3265`.

**K12 (report-internal). Locked definition vs #5 resolution.** The locked definition says "livemode true" (`assignment-2/Turnstile_Boondoggle_Report.md:483`). #5 resolved to a configured mode, where `test` mode accepts `livemode=false` (`assignment-2/Turnstile_Boondoggle_Report.md:802`). The locked text was not revised.

**Superseded designs (history):**
- **/v0 Q5 component list with Kafka.** 9 components, including "(4) Kafka topic partitioned by purchase key" (`assignment-2/Turnstile_Boondoggle_Report.md:485`). The earlier 8-component Q5 list: `assignment-2/Turnstile_Boondoggle_Report.md:183`. Superseded by the C1–C12 list (`assignment-2/Turnstile_Boondoggle_Report.md:896`) after the Kafka removal (`assignment-2/Turnstile_Boondoggle_Report.md:340`) and the merges (`assignment-2/Turnstile_Boondoggle_Report.md:883`). Gru: "Known changes that are *not* sentence drift" (`assignment-2/Turnstile_Boondoggle_Report.md:1836`).
- **Kafka → Postgres queue.** User decision, for three reasons: the fsync gap, free-tier memory, and operational weight (`assignment-2/Turnstile_Boondoggle_Report.md:340`). Component 4 changed (`assignment-2/Turnstile_Boondoggle_Report.md:342`). The Kafka fsync claim was confirmed later (`assignment-2/Turnstile_Boondoggle_Report.md:539`).
- **"at most once" → "at least once".** Attempt 2 said "delivered at most once" (`assignment-2/Turnstile_Boondoggle_Report.md:106`). Gru flagged that this permits loss (`assignment-2/Turnstile_Boondoggle_Report.md:88`). The user corrected it (`assignment-2/Turnstile_Boondoggle_Report.md:173`). Locked text: "delivered at least once with Stripe's duplicates removed" (`assignment-2/Turnstile_Boondoggle_Report.md:480`).
- **Row lock across delivery → per-attempt lease with fencing** (`assignment-2/Turnstile_Boondoggle_Report.md:502`).
- **C9 release-long lease → `releasing` flag** (`assignment-2/Turnstile_Boondoggle_Report.md:1442`, `assignment-2/Turnstile_Boondoggle_Report.md:1677-1683`).
- **C11 5-minute margin → 3 days** (`assignment-2/Turnstile_Boondoggle_Report.md:1509`, `assignment-2/Turnstile_Boondoggle_Report.md:1692`).
- **Reason-count check:** see K3 and §7.

**Conflicts between post-design planning (§19) and the design (§§3–14).** Planning files are dated 2026-11-24 and are newer. The details are in §19.
- **P-K1 hosting.** Planning: own macOS laptop, local only (`final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:69-70`; `final-project-pitch-film/turnstile-film/FRICTIONAL.md:220`). Design: one free-tier cloud VM (`assignment-2/Turnstile_Boondoggle_Report.md:339`, `assignment-2/Turnstile_Boondoggle_Report.md:341`).
- **P-K2 alerting removed.** Planning cuts C8 Operator Alert, replacing it with a record view and a log warning (`final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:80`, `final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:123`; `final-project-pitch-film/turnstile-film/FRICTIONAL.md:12`). Design: P3 "anything that needs a human reaches one" (`assignment-2/Turnstile_Boondoggle_Report.md:585`) and N5 (`assignment-2/Turnstile_Boondoggle_Report.md:930-934`).
- **P-K3 manual release cut.** Planning cuts C9 (`final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:123`). The design rule for cutting C9: N7 goes with it, and "a deploy is the only way out" enters /p4 (`assignment-2/Turnstile_Boondoggle_Report.md:949`, `assignment-2/Turnstile_Boondoggle_Report.md:1463`). The planning files do not show that /p4 entry.
- **P-K4 duplicate test.** E1 delivers each event 3× (`final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:88`). N2 sends 5× (`assignment-2/Turnstile_Boondoggle_Report.md:911`, `assignment-2/Turnstile_Boondoggle_Report.md:998`).
- **P-K5 permutation test.** E2: all orderings if ≤ 7 events, otherwise 5,000; pass = final state matches the in-order run (`final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:89`). N3: all if ≤ 5, otherwise a 200-sample; pass = every delivery log is a path through the table (`assignment-2/Turnstile_Boondoggle_Report.md:918`, `assignment-2/Turnstile_Boondoggle_Report.md:999`).
- **P-K6 burst test.** E6: 5× R for 60 s (`final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:93`). N4: B = 2,000 in 10 s (`assignment-2/Turnstile_Boondoggle_Report.md:925`, `assignment-2/Turnstile_Boondoggle_Report.md:1000`).
- **P-K7 renewals.** Planning adds one-time vs renewal classification under `2025-03-31.basil`, "New, not in the Boondoggle plan" (`final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:47`, `final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:124`). Design: subscriptions out of scope, enforced by the metadata tag (`assignment-2/Turnstile_Boondoggle_Report.md:486`, `assignment-2/Turnstile_Boondoggle_Report.md:1079`).
- **P-K8 captured flows.** Planning: one-time payment, refund, failed payment, dispute, subscription create and renewal (`final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:54`). Design Step 14: card success, decline then retry, 3D Secure, full refund, partial refund, dispute (`assignment-2/Turnstile_Boondoggle_Report.md:2202`).
- **P-K9 plan-step mapping.** Planning maps "[37–38] Forwarder with rate cap and metrics" and "[39–40] Read-only record view" (`final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:122-123`). In the Score, Steps 37–38 are operator alerting, 39–40 are release/redrive (`assignment-2/Turnstile_Boondoggle_Report.md:3311-3464`), the forwarder is Step 34 (`assignment-2/Turnstile_Boondoggle_Report.md:3178`), and the record view is in the Step 28 DDL (`assignment-2/Turnstile_Boondoggle_Report.md:2925`).

---

## 18. Gaps

**Gru sections never produced** (report header, `assignment-2/Turnstile_Boondoggle_Report.md:11`): /s2, /s3, /s4, /d1, /d2, /d3, /p1, /p2, /p3, /p4, /p5, /security, /g1, /g2, /g3, /g4, /tasks. The Phase 2 gate lists the known gaps (`assignment-2/Turnstile_Boondoggle_Report.md:1762-1767`), with gaps 7 and 8 added at `assignment-2/Turnstile_Boondoggle_Report.md:1774`.

**Schema**
- What is the final, non-provisional schema? The DDL is [PROVISIONAL — /s3, /p3] (`assignment-2/Turnstile_Boondoggle_Report.md:2836`).
- What retention and purge rules apply to `event_queue` and `ops_log`? (`assignment-2/Turnstile_Boondoggle_Report.md:1216`, `assignment-2/Turnstile_Boondoggle_Report.md:1346`)
- What is `<INITIAL_STATE>`? (`assignment-2/Turnstile_Boondoggle_Report.md:2860`)
- Should `sig_valid` be an `event_queue` column, as Step 31's wording implies? (`assignment-2/Turnstile_Boondoggle_Report.md:3094`)

**State machine**
- What are the states and the transition rows, including no-op pairs? (`assignment-2/Turnstile_Boondoggle_Report.md:1763`, `assignment-2/Turnstile_Boondoggle_Report.md:792`)
- Is H = 1 h right? It is an estimate (`assignment-2/Turnstile_Boondoggle_Report.md:1005`).
- When the Turnstile state and the order-service state disagree, which is the truth (#11)? (`assignment-2/Turnstile_Boondoggle_Report.md:421`)
- What is the deploy procedure for fixing the machine? (`assignment-2/Turnstile_Boondoggle_Report.md:630`)

**Resolver**
- Do charge, refund and dispute payloads carry the tag? (Step 19; `assignment-2/Turnstile_Boondoggle_Report.md:1602`)
- Which Stripe API version is pinned, and which past versions must the mapping handle (#12a)? (`assignment-2/Turnstile_Boondoggle_Report.md:537`)
- Who surfaces newly added lifecycle-relevant event types? (`assignment-2/Turnstile_Boondoggle_Report.md:1594`)

**Worker**
- Values for T, L, the commit budget, and thread count? (`assignment-2/Turnstile_Boondoggle_Report.md:1080`, `assignment-2/Turnstile_Boondoggle_Report.md:2936-2937`)
- What is the provisional receiver pool size `<C>`? (`assignment-2/Turnstile_Boondoggle_Report.md:1858`)
- What is the actual numeric R? (`assignment-2/Turnstile_Boondoggle_Report.md:2191`)

**Delivery**
- How does the order service deduplicate beyond receiving the event ID? (`assignment-2/Turnstile_Boondoggle_Report.md:1254`)
- What is the order-service delivery-HMAC timestamp tolerance? (`assignment-2/Turnstile_Boondoggle_Report.md:1765`)
- What is the secret-rotation procedure? (`assignment-2/Turnstile_Boondoggle_Report.md:1765`)

**Security**
- How are the four credentials stored and rotated? (`assignment-2/Turnstile_Boondoggle_Report.md:1774`)
- What is the threat model for the CLI-over-SSH admin surface (#15)? (`assignment-2/Turnstile_Boondoggle_Report.md:3688`)
- What is the restricted key's confirmed scope? (`assignment-2/Turnstile_Boondoggle_Report.md:538`)
- Which reverse proxy, TLS setup, and body limit? (`assignment-2/Turnstile_Boondoggle_Report.md:1774`, `assignment-2/Turnstile_Boondoggle_Report.md:3687`)

**Integrations (/s2)**
- Which dead-man's-switch service, alert channel and message format, and which object-storage provider? (`assignment-2/Turnstile_Boondoggle_Report.md:1766`, `assignment-2/Turnstile_Boondoggle_Report.md:3683`)

**Testing**
- When do the /s4 fault tests (#26, 4xx/413 replay, rejected lifecycle types, same-second ambiguity) get written? (`assignment-2/Turnstile_Boondoggle_Report.md:3685`)
- What does the disk measurement show on the real VM? (`assignment-2/Turnstile_Boondoggle_Report.md:1012`, `assignment-2/Turnstile_Boondoggle_Report.md:1040`)
- Is Stripe's 4xx retry behavior as assumed? It is recorded as unknown (`assignment-2/Turnstile_Boondoggle_Report.md:991`).

**Scope (/p1)**
- Which components are MUST-BUILD? /p1 never ran (`assignment-2/Turnstile_Boondoggle_Report.md:1759`). See §19 for the post-design cut, which is planning, not design.

---

## 19. Post-design planning (Oct 23 – Nov 24)

**Every item in this section is PLANNING, not design.** Sources are limited to `final-project-pitch-film/turnstile-film/` (S4). Authorship notes:
- `final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md` states no author. It says it was "Revised with Atharva's Phase 1–6 decisions" (`final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:3`), and `final-project-pitch-film/turnstile-film/FRICTIONAL.md` shows Claude Code editing brief text (`final-project-pitch-film/turnstile-film/FRICTIONAL.md:131-134`, `final-project-pitch-film/turnstile-film/FRICTIONAL.md:211-214`).
- `final-project-pitch-film/turnstile-film/FRICTIONAL.md` entries carry a "Producer" field. `final-project-pitch-film/turnstile-film/BUILT-VS-PLANNED.md` states it was "Audited 2026-11-24 (Phase 0)" (`final-project-pitch-film/turnstile-film/BUILT-VS-PLANNED.md:3`), with no named author.

### 19.1 Stack confirmation — PLANNING
- **What:** "Confirmed stack as Java/Spring Boot." Reason: matches the stack marked provisional in the Boondoggle Score (`final-project-pitch-film/turnstile-film/FRICTIONAL.md:5-8`). The brief's resources row names Java 21, Maven, and PostgreSQL 16 on the user's macOS laptop (`final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:69`); its narration names Java, Spring Boot and PostgreSQL (`final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:40`).
- **Authorship:** `final-project-pitch-film/turnstile-film/FRICTIONAL.md:6` "Producer: Human".
- **Confirmation:** **shown** for Java/Spring Boot (`final-project-pitch-film/turnstile-film/FRICTIONAL.md:5-8`, 2026-10-23). For the versions "Java 21" and "PostgreSQL 16": confirmation not shown. F31's "verified (own project documents)" is Claude Code's reading, not Atharva's (`final-project-pitch-film/turnstile-film/FACTCHECK.md:5`, `final-project-pitch-film/turnstile-film/FACTCHECK.md:39`).
- **Contradiction with design:** none on the stack itself (design: [PROVISIONAL — /p3] Java 21, Spring Boot 3.x, PostgreSQL 16, `assignment-2/Turnstile_Boondoggle_Report.md:2594`). Hosting contradicts: see P-K1.

### 19.2 Scope cut, 12 → 7 components — PLANNING
- **What:** "Cut scope down to the core seven components: receiver, purchase-key resolver, event queue with dedup, worker, lifecycle state machine, forwarder, and read-only record view." Reason: what a solo build can finish by Finals Week (`final-project-pitch-film/turnstile-film/FRICTIONAL.md:10-13`).
- **Kept (7):** C1 Receiver, C2 Purchase Key Resolver, C3 Event Queue, C4 Worker, C5 Lifecycle State Machine, C7 Forwarder, C6 Record (as a read-only view) (`final-project-pitch-film/turnstile-film/FRICTIONAL.md:12`; `final-project-pitch-film/turnstile-film/BUILT-VS-PLANNED.md:29`).
- **Cut (5):** C8 Operator Alert, C9 Manual Release, C10 Redrive, C11 Recovery Job, C12 Backup Job. "Out of scope from plan steps 39–42: manual release, redrive, recovery job, backup job, alerting" (`final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:123`); "record view instead of alerting" (`final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:80`).
- **Authorship:** `final-project-pitch-film/turnstile-film/FRICTIONAL.md:11` "Producer: Human".
- **Confirmation:** **shown** (`final-project-pitch-film/turnstile-film/FRICTIONAL.md:10-13`, 2026-10-23).
- **Contradiction with design:** yes. P-K2 (alerting removed vs P3/N5), P-K3 (C9 cut without the /p4 entry the design requires). Also, the design ties N6 to C10 (`assignment-2/Turnstile_Boondoggle_Report.md:941`) and N8 to C11/C12 (`assignment-2/Turnstile_Boondoggle_Report.md:956`); the planning files do not say what happens to N6 and N8.

### 19.3 Evaluation table E1–E6 — PLANNING

Source: `final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:86-93` (duplicated at `final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:136-143`).

| # | Property | Pass threshold | Source | Authorship / confirmation | Contradicts design? |
|---|---|---|---|---|---|
| E1 | Duplicate delivery | 0 extra side effects; each event 3× | `final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:88` | Brief labels thresholds "my target"; confirmation not shown for the thresholds. Method (re-signed replay) is a Human decision (`final-project-pitch-film/turnstile-film/FRICTIONAL.md:157`) | Yes, P-K4 |
| E2 | Out-of-order, final state matches | 100%; all orderings ≤ 7 events, else 5,000 | `final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:89` | Method: Human (`final-project-pitch-film/turnstile-film/FRICTIONAL.md:157`). Thresholds: confirmation not shown | Yes, P-K5 |
| E3 | Signature and timestamp | invalid → 400 and 0 rows; 300 s boundary | `final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:90` | 5-min tolerance (F34) confirmed by Atharva (`final-project-pitch-film/turnstile-film/FRICTIONAL.md:207`, `final-project-pitch-film/turnstile-film/FACTCHECK.md:42`); other cases: confirmation not shown | No (matches `assignment-2/Turnstile_Boondoggle_Report.md:677`, `assignment-2/Turnstile_Boondoggle_Report.md:1116`) |
| E4 | Ack latency | p99 < 1 s; non-2xx when not committed | `final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:91` | Claude Code chose the target, "Pending Atharva's review" (`final-project-pitch-film/turnstile-film/FRICTIONAL.md:146-147`); confirmation not shown | No (matches N4 p99 < 1 s, `assignment-2/Turnstile_Boondoggle_Report.md:1000`) |
| E5 | One-time vs renewal | 100% correct labels; 0 renewals become orders | `final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:92` | Human decisions: scope (`final-project-pitch-film/turnstile-film/FRICTIONAL.md:152`), test clocks (`final-project-pitch-film/turnstile-film/FRICTIONAL.md:205`); "scope accepted by Atharva 2026-11-24" (`final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:124`) | Yes, P-K7 |
| E6 | Rate cap under burst | ≤ R every 1 s window; 0 dropped; burst 5× R for 60 s | `final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:93` | Added by Human decision (`final-project-pitch-film/turnstile-film/FRICTIONAL.md:155`); the 5× / 60 s values: confirmation not shown | Yes, P-K6 |

### 19.4 The build plan — PLANNING

**Correction to the Phase 1 inventory.** The inventory described a "10-step build plan". The repository contains no 10-step plan; the number 10 came from appendix item "10. [26–29] …" (`final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:114`). What exists:
- a **9-step summary**, "Build steps (summary; full list in the Appendix)", restricted to the seven in-scope components (`final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:42-51`)
- a **20-item appendix A1**, "Full build steps (planned)", mapped to Boondoggle step numbers (`final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:97-130`)

**9-step summary** (`final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:43-51`):
1. repo, stack, stub
2. capture sandbox flows
3. derive and audit the transition table
4. receiver
5. resolver, including one-time vs renewal classification
6. worker plus lifecycle
7. forwarder plus record view
8. acceptance and fault tests
9. README plus AI error log

**Appendix A1:**
- Phase F: items 1–9 (`final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:101-110`)
- Phase C: items 10–13 (`final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:112-117`)
- Phases I/B: items 14–17 (`final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:119-124`)
- Phases H/R: items 18–20 (`final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:126-130`)

**Authorship:** not stated in the file. **Confirmation of the plan as a whole:** not shown. Item 17 (renewal classification) shows "scope accepted by Atharva 2026-11-24" (`final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:124`).

**Contradictions with the design:** P-K7, P-K8, P-K9. Also, A1 item 16 adds "a log warning when a hold becomes unplaceable" (`final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:123`), which the design does not specify.

### 19.5 Other planning facts relevant to the design
- **No Turnstile code exists.** "Turnstile code: none found" (`final-project-pitch-film/turnstile-film/BUILT-VS-PLANNED.md:5`), confirmed by a Human decision (`final-project-pitch-film/turnstile-film/FRICTIONAL.md:106`). Planned items include the `V1__core.sql` migration and the transition table (`final-project-pitch-film/turnstile-film/BUILT-VS-PLANNED.md:34`, `final-project-pitch-film/turnstile-film/BUILT-VS-PLANNED.md:36`).
- **Gemini errors on the design state** (`final-project-pitch-film/turnstile-film/FRICTIONAL.md:20-45`, Producer: Gemini):
  - claimed `V1__core.sql` existed as a "locked DDL migration" (`final-project-pitch-film/turnstile-film/FRICTIONAL.md:37-38`)
  - called the design document "Complete" (`final-project-pitch-film/turnstile-film/FRICTIONAL.md:34-35`)
  - claimed the AI error log showed Claude proposing a SKIP LOCKED query; in fact this "was Gru's prediction of a likely error" (`final-project-pitch-film/turnstile-film/FRICTIONAL.md:29-31`)
  
  The resolution is recorded at `final-project-pitch-film/turnstile-film/FRICTIONAL.md:43-45`.

**Section-19 confirmation summary:**
- **Shown:** Java/Spring Boot stack (`final-project-pitch-film/turnstile-film/FRICTIONAL.md:5-8`); 12 → 7 scope cut (`final-project-pitch-film/turnstile-film/FRICTIONAL.md:10-13`); E1/E2 method (`final-project-pitch-film/turnstile-film/FRICTIONAL.md:157`); E3 5-min tolerance (`final-project-pitch-film/turnstile-film/FRICTIONAL.md:207`); E5 scope and test clocks (`final-project-pitch-film/turnstile-film/FRICTIONAL.md:152`, `final-project-pitch-film/turnstile-film/FRICTIONAL.md:205`, `final-project-pitch-film/turnstile-film/PROJECT-BRIEF.md:124`); E6 added (`final-project-pitch-film/turnstile-film/FRICTIONAL.md:155`); laptop hosting (`final-project-pitch-film/turnstile-film/FRICTIONAL.md:220`); no repo exists (`final-project-pitch-film/turnstile-film/FRICTIONAL.md:106`).
- **Not shown:** Java 21 / PostgreSQL 16 versions; E1, E2 and E6 numeric thresholds; E4 (pending review, `final-project-pitch-film/turnstile-film/FRICTIONAL.md:147`); the build plan as a whole.
