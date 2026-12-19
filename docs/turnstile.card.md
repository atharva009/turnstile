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

Other commands: not written yet.

## What it produces

Not written yet.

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
