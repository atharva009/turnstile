# Honest run honest-4: terminal transcript (redacted)

Written by `scripts/honest_run/honest_run.sh honest-4 --publish`; secret-shaped values are masked.

```text
honest run honest-4: run dir data/private/honest-runs/honest-4

== phase preflight: 2026-12-20T01:34:29Z
  [01:34:29] privacy gate: scripts/check-privacy.sh (limit 60 s)
  [01:34:30] Stripe mode: stripe get /v1/balance (limit 30 s)
  [01:34:30] Docker: docker info (limit 30 s)
  [01:34:31] JDK: java -version (limit 30 s)
  [01:34:31] ports 18080, 18090, 55432 (limit 10 s each)
  [01:34:32] leftover docker volume for turnstile-honest-honest-4 (limit 30 s)
gate preflight: PASS (privacy gate passed; Stripe balance livemode=false; Docker running; JDK 21; ports 18080, 18090, 55432 free; run id fresh)

== phase start: 2026-12-20T01:34:32Z
  [01:34:32] building the app jar: ./mvnw package, tests skipped (limit 600 s)
  [01:34:34] starting PostgreSQL: docker compose -p turnstile-honest-honest-4 up -d postgres (limit 180 s)
  [01:34:34] waiting for PostgreSQL to accept queries (limit 60 s; each query limited to 20 s)
postgres up (compose project turnstile-honest-honest-4, port 55432, fresh volume)
  [01:34:36] webhook signing secret: stripe listen --print-secret (limit 30 s)
  [01:34:36] starting the stub order service on 127.0.0.1:18090 (ready limit 60 s)
stub order service up on 127.0.0.1:18090
  [01:34:37] starting the app on 127.0.0.1:18080 (health limit 120 s)
turnstile app up on 127.0.0.1:18080 (health UP)
  [01:34:39] starting stripe listen, forwarding to the app (Ready limit 60 s)
gate start: PASS (app health UP, stub answers, listener Ready)

== phase flows: 2026-12-20T01:34:40Z
  [01:34:40] running scripts/capture/run_flows.sh: F1-F6 (limit 1200 s)
run honest-4: F1
F1: pi_3UoZ1J2KJXGjAeFt1bAfqolS status=succeeded
run honest-4: F2
F2: pi_3UoZ1a2KJXGjAeFt0i9uShmx after decline status=requires_payment_method
F2: pi_3UoZ1a2KJXGjAeFt0i9uShmx after retry status=succeeded
run honest-4: F3
F3: pi_3UoZ1t2KJXGjAeFt0wkI3XRy status=succeeded
F3: full refund status=succeeded
run honest-4: F4
F4: pi_3UoZ2F2KJXGjAeFt0e3BsZQJ status=succeeded
F4: partial refund (500 of 2000) status=succeeded
run honest-4: F5
F5: pi_3UoZ2a2KJXGjAeFt0tUnJNFF status=succeeded; polling for a dispute (max 300s)
F5: dispute found after ~0s: yes
run honest-4: F6 (untagged)
F6: pi_3UoZ2u2KJXGjAeFt0owhzKVM status=succeeded
run honest-4: F7 skipped (needs a browser or client authentication step)
final wait 45s for late events
manifest written: data/private/honest-runs/honest-4/manifest.json
gate flows: PASS (F1-F6 created with outcome ok (F7 skipped))

== phase breaks: 2026-12-20T01:37:07Z
  [01:37:07] break a: tampered signature
  HTTP 400; rows 36 -> 36
  [01:37:08] break b: duplicate of a delivered event
  evt_3UoZ1J2KJXGjAeFt13hQyGv6: HTTP 200 (duplicate); rows 36 -> 36
  [01:37:19] break c: order-service outage (flow B1)
[1]   Terminated: 15          TURNSTILE_DELIVERY_SECRET="$DELIVERY_SECRET" "$JAVA" "$STUB_SRC" --port "$STUB_PORT" --record-file "${RUN_DIR}/stub-deliveries.jsonl" 2>&1 | "$PY" -u "$TOOLS" redact >> "${RUN_DIR}/stub.log"
stub order service (outage): stopped (exit status 143; expected shutdown)
  [01:37:20] creating B1: stripe post /v1/payment_intents (limit 30 s)
  [01:37:21] confirming B1 with pm_card_visa (limit 30 s), then reading its status (limit 30 s)
  [01:37:22] B1 pi_3UoZ3s2KJXGjAeFt0xfe1cIv status=succeeded; waiting (limit 120 s) for its first event to fail once
  [01:37:23] restarting the stub (ready limit 60 s)
  first event attempt 1 after 0s; stub restarted
  [01:37:24] break d: wrong mode
  evt_honest_wrongmode_honest_4: HTTP 200 (rejected: wrong mode)
  [01:37:24] break e: untagged purchase (F6, created in phase 3); judged in the audit
gate breaks: PASS (break attempts a-d carried out; e is judged from F6's rows)

== phase settle: 2026-12-20T01:37:24Z
  [01:37:24] waiting until nothing is pending and no lease is held (limit 300 s)
gate settle: PASS (no pending rows and no leases after 5s)

phases 1-5 done; phases 6-9 (audit, metrics, report, log, stop) run on exit

== stopping (completed; last phase reached: settle): 2026-12-20T01:37:30Z
stripe listen: stopped (exit status 143; expected shutdown)
turnstile app: stopped (exit status 143; expected shutdown)
stub order service: stopped (exit status 143; expected shutdown)
  [01:37:32] exporting the database (limit 30 s)
database exported: data/private/honest-runs/honest-4/db.json

== report: 2026-12-20T01:37:32Z
  [01:37:32] writing the report (limit 120 s)
report: reports/honest-run-honest-4.md (overall PASS)
  [01:37:32] appending the RUN_LOG entry (limit 60 s)
RUN_LOG entry appended (RUN_LOG.md)
  [01:37:33] docker compose -p turnstile-honest-honest-4 down -v (limit 90 s)
postgres project turnstile-honest-honest-4 removed with its volume
nothing left listening on 18080, 18090, 55432
overall: PASS
```
