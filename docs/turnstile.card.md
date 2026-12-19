# Turnstile card

## Purpose

Not written yet.

## What it can verify

Not written yet.

## What it cannot verify

Not written yet.

## Dependencies

Not written yet.

## Commands (annotated)

```sh
# Clean-machine audit: Frictional copies the project into a fresh Linux
# container and follows frictional-run.json (setup with network on; tests
# offline as an unprivileged user). Needs Docker and Python 3.10+.
# Use a new --out folder each time; Frictional never overwrites a report.
python3.12 /tmp/frictional/frictional_cli.py audit . --run --out /tmp/frictional-report-<label>
```

```sh
# Offline tests for the capture scripts (signature check, sanitizer).
# Standard library only; no network, no Stripe account. Run anywhere.
python3.12 -m unittest discover -s scripts -p 'test_*.py'

# Stripe test-mode capture. Needs network and a Stripe CLI test-mode login.
# Run from a normal user terminal: from an automated agent's environment
# `stripe listen` could not connect to the local capture server.
scripts/capture/capture.sh <run_id>
# Counts for the raw run: deliveries, sig_valid, livemode, events per flow.
python3.12 scripts/capture/capture_summary.py data/private/captures/<run_id>

# Offline, always with the run id passed explicitly:
python3.12 scripts/capture/sanitize.py --run-id <run_id>           # raw -> fixtures
python3.12 scripts/capture/extract_sequences.py --run-id <run_id>  # per-purchase order
python3.12 scripts/capture/findings.py --run-id <run_id>           # counts and lists
python3.12 scripts/capture/append_run_log.py --run-id <run_id>     # RUN_LOG.md entry
```

Other commands: not written yet.

## What it produces

- `data/private/captures/<run_id>/` (gitignored): one JSON file per delivery (arrival number, UTC receive time, raw body in base64, the Stripe-Signature header with any whsec_ token redacted, sig_valid), `manifest.json`, `server.log`, `listen.log`, and `diag.txt` when a capture stops at the probe or preflight.
- `data/fixtures/stripe/<flow>/<NNNN>.json`: sanitized event JSON, numbered by arrival; `data/fixtures/stripe/preflight/`, `manifest.json` and `sequences.json`.
- `docs/evidence/SANITIZE-REPORT.md`, `docs/evidence/SEQUENCES.md`, `docs/evidence/FINDINGS.md`.
- One `RUN_LOG.md` entry per capture run.
- Gateway outputs: not written yet.

## Failure modes

### Drift: run-spec source locators

frictional-run.json cites README line numbers, so editing the README without updating the spec makes those citations point at the wrong lines.

### Drift

Not written yet.

### Contract violation

Not written yet.

### Missing or invalid configuration

Not written yet.

### Database unavailable

Not written yet.
