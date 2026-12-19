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