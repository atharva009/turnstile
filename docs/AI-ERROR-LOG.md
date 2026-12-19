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
- How it was caught: flagged during design review with Claude on 2026-12-18. Not yet confirmed by a test; to be confirmed in M4.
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
