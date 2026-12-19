# CLAUDE.md

## Executive summary

Not written yet.

## Required reads

Not written yet.

## Phase gates

Not written yet.

## Primary stored tools

- `scripts/check-privacy.sh`: privacy gate over tracked and staged files. Command, from the repository root:

  ```sh
  sh scripts/check-privacy.sh
  ```

- `frictional-run.json`: run spec the Frictional auditor follows in a fresh Linux container (setup with network, then tests offline as a non-root user). Command, from the repository root, with Frictional cloned to /tmp/frictional and a new output folder each time:

  ```sh
  python3.12 /tmp/frictional/frictional_cli.py audit . --run --out /tmp/frictional-report-<label>
  ```

## Workflow

Not written yet.

## Output contract

Not written yet.

## Verification checks

Not written yet.

## Logging rules

Not written yet.

## Stop conditions

- Stop if scripts/check-privacy.sh fails.
- Stop if the build is not running on JDK 21.
