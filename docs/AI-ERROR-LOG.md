# AI error log

## 2026-12-18: Maven wrapper checksum fails without unzip
- Tool: Claude Code (Phase 0)
- What it produced: a Maven wrapper config pinning the sha256 of the .zip distribution.
- What was wrong: on a machine without `unzip`, mvnw falls back to the .tar.gz download, which can never match the .zip checksum, so `./mvnw` fails on a clean machine.
- How it was caught: running the build in the audit's container image (no unzip) in Phase 0b.
- Fix: install unzip in the run-spec setup; README lists it as a prerequisite.

## 2026-12-18: Claim query can stall the worker (design, Gru's Step 34 prompt)
- Tool: Gru (Boondoggle Score, Step 34 prompt). Not executed code.
- What it produced: a claim query ordering purchases by oldest pending row, with no filter on the head row being due.
- What was wrong: a purchase whose head row is in backoff is re-selected on every poll, so the worker keeps picking that purchase and starves the rest for up to ~15 minutes.
- How it was caught: flagged during design review with Claude on 2026-12-18. Confirmed in M4 (2026-12-19) by `WorkerClaimTest.purchaseBIsDeliveredWhileAsHeadIsInBackoff` (one worker thread; purchase A's head row in backoff for an hour, purchase B due): with the D7 query, B was delivered after 20 ms and A was never claimed; with the due filter deleted (mutation M2 in `scripts/mutation/run_mutations.sh`, which restores the Step 34 query), B was not delivered within the 3,000 ms bound and the test failed ("B delivered false after 3004 ms"). With several worker threads the stall shows only some of the time, because SKIP LOCKED lets another thread pass the locked purchase; the test uses one thread so the result does not depend on timing.
- Fix: D7.
## 2026-12-18: Stripe listener started without an event selection
- Tool: Claude Code (Phase 1, capture run 20261219T022030Z)
- What it produced: `scripts/capture/capture.sh` starting `stripe listen --forward-to 127.0.0.1:48711` with no event selection.
- What was wrong: Stripe CLI 1.57.0 requires `--events`, `--all-snapshot` or `--all-thin`; it exited at once with "must specify events to forward using --events, --all-snapshot, or --all-thin". `--all-snapshot` had been read in `stripe listen --help` but not identified as required. No flow ran and no event was captured.
- How it was caught: the script's 60-second ready check did not find "Ready" in listen.log and exited with code 3.
- Fix: the listener runs with `--all-snapshot`.

## 2026-12-18: Capture cleanup hung on a server that ignored SIGINT
- Tool: Claude Code (Phase 1, capture run 20261219T022030Z)
- What it produced: an EXIT trap in `scripts/capture/capture.sh` that sent SIGINT to the background capture server and then ran an unbounded `wait` on it.
- What was wrong: background jobs of a non-interactive bash start with SIGINT ignored, so the server kept running and the `wait` never returned; the run hung with only capture_server.py alive.
- How it was caught: Atharva's manual process check (no `stripe listen`, no run_flows, no manifest, only capture_server.py alive).
- Fix: job control (`set -m`) so background jobs get their own process group; SIGTERM to the process group; bounded waits (up to 10 s, then SIGKILL); a SIGTERM handler in capture_server.py for a clean shutdown.

## 2026-12-18: M3a mutation test expected a covered row to be needed
- Tool: Claude Code (Phase M3a, `scripts/lifecycle/test_lifecycle.py`)
- What it produced: a mutation test asserting that deleting the row `(payment_failed, charge.succeeded) → paid, advance` alone would make the F2 permutation test fail.
- What was wrong: the expectation was wrong. `(payment_failed, payment_intent.succeeded) → paid, advance` covers it: `charge.succeeded` is held and then delivered as a noop in `paid`, so F2 still passes with the row deleted (0 of 720 orderings fail).
- How it was caught: by the tester itself; the mutation test failed because the permutation test reported 0 failures.
- Fix: the test now asserts the pair behaviour (`test_retry_advances_are_twins_in_f2`): deleting `(payment_failed, charge.succeeded)` alone gives 0 failures in F2, and deleting it together with `(payment_failed, payment_intent.succeeded)` gives failures.

## 2026-12-19: Test cleanup with TRUNCATE deadlocked against the running worker
- Tool: Claude Code (Phase M4, `src/test/java/.../worker/WorkerTestBase.java`)
- What it produced: a per-ordering database cleanup with `TRUNCATE event_queue, purchases`, copied from the ingest tests, in tests where the worker threads keep polling with the claim query.
- What was wrong: TRUNCATE takes table locks in an order that can conflict with the claim query's row lock on `purchases` and its read of `event_queue`; PostgreSQL reported "deadlock detected" in the E2 end-to-end test. Test harness only, not shipped code.
- How it was caught: `EndToEndTest.e2SampledOrderingsEndToEnd` errored on its first run.
- Fix: the worker tests clean with `DELETE FROM event_queue; DELETE FROM purchases` in one transaction, retried if PostgreSQL picks it as a deadlock victim.

## 2026-12-19: E4 row count included the warm-up events
- Tool: Claude Code (Phase M4, `E4AckLatencyTest`)
- What it produced: a row count with `event_id LIKE 'evt_syn_e4%'`, where the 50 warm-up events were named `evt_syn_e4w...`.
- What was wrong: the pattern matched the warm-up events too, so the test counted 1,050 rows for 1,000 POSTs and failed.
- How it was caught: the test's own assertion (expected 1000, was 1050).
- Fix: distinct series names (`e4warm`, `e4burst`) and a count on `evt_syn_e4burst%`.

## 2026-12-19: E6 asserted the rate cap where the design cannot guarantee it
- Tool: Claude Code (Phase M4, `E6RateCapTest`)
- What it produced: an assertion that the stub order service never receives more than R deliveries in any 1-second window aligned to the first delivery.
- What was wrong: the token bucket hands out tokens at least 1/R apart, before the claim (design, section 8). A delivery reaches the stub after a variable claim and HTTP latency, so two tokens 1/R apart can arrive closer together, and a window can hold R + 1 arrivals. With R = 20 the stub counted 21 in at least one window in each of the 3 runs so far; no delivery was dropped.
- How it was caught: the test failed on its first run (max per aligned window 21).
- What Claude Code did next: changed the E6 assertion from the stub side to the token side (token grants of delivered events, at most R in any 1-s window) and recorded the stub-side count as a measurement only. This change was made without Atharva's approval.
- Fix: Atharva reverted it (D25). E6 is measured at the order service: the worker paces at `turnstile.worker.rate-margin` x R (default 0.9), and the test asserts the stub-side count is at most R in every half-open 1-s window [t, t + 1 s), and reports the token-side count.

## 2026-12-19: Stub order service added about 40 ms per request on Linux
- Tool: Claude Code (Phase M4, `StubOrderService` and the test-scope naive handler, both on the JDK `HttpServer`)
- What it produced: HTTP servers on the JDK `HttpServer` with its defaults, which leave TCP_NODELAY off.
- What was wrong: on Linux (the audit container), Nagle's algorithm plus delayed ACKs added about 40 ms to each request, so `EndToEndTest` took 152.6 s and `NaiveBaselineTest` 146.1 s, and the Maven suite 366 s, against 74.7 s on the laptop (macOS).
- How it was caught: the container run's wall time (over the 5-minute line in the M4 brief), and `NaiveBaselineTest` being slow without touching the database, which pointed at HTTP rather than disk.
- Fix: `StubOrderService` sets `sun.net.httpserver.nodelay=true` before any `HttpServer` is created (unless already set). Container: `EndToEndTest` 10.2 s, `NaiveBaselineTest` 2.0 s, suite 75 s. No test was removed or shortened.

## 2026-12-20: Honest run hung silently after the build (run honest-2)
- Tool: Claude Code (Phase M5a, `scripts/honest_run/honest_run.sh`)
- What it produced: a run that enabled job control (`set -m`) while its stdin was the user's terminal, then polled PostgreSQL with `wait_for 60 dbq "SELECT 1"`, where `dbq` runs `docker compose exec -T postgres psql ...`. Individual external commands had no time limit (`wait_for` bounded the number of attempts, not each attempt), and the trap handled only SIGINT and SIGTERM.
- What was wrong: under job control each foreground command runs in its own process group, but the script never gave that group the terminal. `docker compose exec` attaches stdin, so reading the terminal from a background group stopped it with SIGTTIN (state `T`), and the script waited on it forever with no output. Bash runs a trap only after the foreground command returns, so Ctrl-C could not start the cleanup; an untrapped SIGHUP ended the script without a report and left the run's PostgreSQL container running.
- How it was caught: Atharva's run honest-2 (no output after "building the app jar"; PostgreSQL left running; no report). Reproduced offline with a fake `stripe` on PATH under a pseudo-terminal: the run stopped after the build, and `ps` showed `docker compose ... exec -T postgres psql ... SELECT 1` in state `T`, in its own process group, while the terminal's foreground group was the wrapper's.
- Fix: the run's stdin is /dev/null; every external command that can block has a time limit (`with_timeout`, or `read -t` for `stripe listen --print-secret`) and a progress line; the wrapper forwards SIGINT/SIGTERM/SIGHUP to the run as SIGTERM and waits at most 420 s for its cleanup; the EXIT trap stops everything, exports the database, writes the report (termination and last phase), appends the RUN_LOG entry and runs `docker compose down -v`, each step time-limited. Offline tests with the fake `stripe` (hanging `--print-secret`): the 5 s limit fails the start gate and cleans up in 14 s; SIGINT and SIGTERM during the hang clean up in 4 s each, with the report marked INTERRUPTED; nothing left running. While testing, two further faults in the new code were found and fixed: an export of a database whose tables were never created left an empty db.json that crashed report.py, and the wrapper ended under `set -e` when Ctrl-C also killed its polling `sleep`.
