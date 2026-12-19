# Turnstile

## What it is

Turnstile will be an inbound Stripe webhook gateway written in Java with Spring Boot and PostgreSQL. It will receive webhook events from Stripe, verify their signatures with the endpoint's signing secret, record each event durably in PostgreSQL, and hand verified events on to the rest of the system, running in either Stripe test mode or live mode.

## How to run it

Everything below runs from a fresh clone. All commands use JDK 21; the build fails on any other JDK.

### Install

On Debian or Ubuntu, from an empty folder:

```sh
sudo apt-get install -y openjdk-21-jdk unzip
git clone https://github.com/atharva009/turnstile turnstile
cd turnstile
./mvnw -B verify
```

Which steps need network:

- Needs network: the first build (step 2) on a fresh clone, which downloads Maven 3.9.16 and every dependency, including the embedded PostgreSQL 16 binaries, from Maven Central; installing packages (step 1); pulling the PostgreSQL image (step 4); the setup phase of the Frictional run (step 7).
- Needs network and a Stripe test-mode login: the webhook capture (step 9), which must run from a normal user terminal.
- No network: the tests themselves, once step 2 has run once (`./mvnw -o verify` works offline), the Python script tests (step 8), and the test phase of the Frictional run, which runs with the network switched off.

1. Install JDK 21 (any distribution) and `unzip`. The Maven wrapper checks the SHA-256 of the Maven zip it downloads and needs `unzip` to use it. For example, on Debian or Ubuntu:

   ```sh
   sudo apt-get install -y openjdk-21-jdk unzip
   ```

   On macOS with several JDKs installed, select 21 for the current shell:

   ```sh
   export JAVA_HOME="$(/usr/libexec/java_home -v 21)"
   ```

2. Build and run the tests (embedded PostgreSQL 16; no Docker needed):

   ```sh
   ./mvnw verify
   ```

3. Create your local environment file and fill in the placeholders:

   ```sh
   cp .env.example .env
   ```

4. Start the local PostgreSQL 16 (needs Docker):

   ```sh
   docker compose up -d
   ```

5. Run the app with the variables from `.env`:

   ```sh
   set -a; . ./.env; set +a
   ./mvnw spring-boot:run
   ```

6. Check it is up, from another shell:

   ```sh
   curl http://localhost:8080/actuator/health
   ```

Stop the database with `docker compose down`.

7. Run it the way the course auditor does: [Frictional](https://github.com/nikbearbrown/frictional) copies the project into a fresh Linux container and follows `frictional-run.json` (needs Docker and Python 3.10+):

   ```sh
   git clone https://github.com/nikbearbrown/frictional /tmp/frictional
   /tmp/frictional/frictional audit . --run --out /tmp/frictional-report
   ```

   What `frictional-run.json` does inside the container (`eclipse-temurin` 21 JDK, pinned by digest):

   - Setup, network on:
     - installs `unzip` and `python3`: `apt-get install -y --no-install-recommends unzip python3`
     - creates an unprivileged user `builder` and gives it `/work`, because PostgreSQL's `initdb` refuses to run as root: `useradd --create-home builder && chown -R builder:builder /work`
     - as `builder`, runs `./mvnw -B -Dmaven.repo.local=/work/.m2repo verify` once, to download Maven, every plugin and dependency, and the PostgreSQL binaries into `/work`
   - Test, network off: as `builder`, `./mvnw -B -o -Dmaven.repo.local=/work/.m2repo verify`
   - Test, network off: as `builder`, the Python script tests: `python3 -m unittest discover -s scripts -p 'test_*.py'`

   Commands run as `builder` through `setpriv`, with `MAVEN_USER_HOME=/work/.mvnhome` so the Maven distribution the wrapper downloads also stays in `/work`.

8. Run the Python script tests (standard library only, Python 3.10 or newer; no network, no Docker, no Stripe account). On a machine where `python3` is older than 3.10, use `python3.12` in its place:

   ```sh
   python3 -m unittest discover -s scripts -p 'test_*.py'
   ```

   These tests, like the Maven tests, are offline and can run anywhere: a normal terminal, a container, or an automated agent's environment.

9. Capture Stripe test-mode webhook evidence (needs network and a Stripe CLI login to a test-mode sandbox; the tests in steps 2 and 8 need neither). Run the capture, which uses `stripe listen`, from a normal user terminal: from an automated agent's execution environment, `stripe listen` could not connect to the local capture server. Pick a new run id each time and pass it explicitly to every later step:

   ```sh
   scripts/capture/capture.sh <run_id>
   python3.12 scripts/capture/capture_summary.py data/private/captures/<run_id>
   ```

   Raw captures stay in `data/private/captures/<run_id>/` (gitignored). These steps are offline and turn them into committed fixtures and reports:

   ```sh
   python3.12 scripts/capture/sanitize.py --run-id <run_id>
   python3.12 scripts/capture/extract_sequences.py --run-id <run_id>
   python3.12 scripts/capture/findings.py --run-id <run_id>
   python3.12 scripts/capture/append_run_log.py --run-id <run_id>
   sh scripts/check-privacy.sh
   ```

10. Derive the candidate lifecycle transition table from the committed fixtures and test it against every ordering of the captured flows (offline; no network, no Stripe account; can run anywhere):

   ```sh
   python3.12 scripts/lifecycle/derive_candidate.py --run-id <run_id>
   python3.12 scripts/lifecycle/permute.py
   python3.12 scripts/lifecycle/simulate.py --flow F3 --order arrival
   python3.12 scripts/lifecycle/append_run_log.py --run-id <run_id>
   ```

   The table (`data/transitions/transitions.candidate.csv`) is a candidate for review, not the final table. After an audit, the audited table is promoted by copying the candidate to `data/transitions/transitions.csv` in a separate commit; no script writes `transitions.csv`. `permute.py` and `simulate.py` read `transitions.csv` by default (`--table data/transitions/transitions.candidate.csv` reads the candidate).

11. Check the Java lifecycle decision (C5) against the audited table (offline; no network, no Stripe account; can run anywhere):

   ```sh
   python3.12 scripts/lifecycle/export_oracle.py
   ./mvnw -B verify
   python3.12 -m unittest discover -s scripts -p 'test_*.py'
   python3.12 scripts/lifecycle/append_c5_log.py
   ```

   `export_oracle.py` writes `data/transitions/decide-oracle.json` from `transitions.csv`. `./mvnw -B verify` runs the differential test against that oracle, every ordering of flows F1–F5 through the Java decision, a mutation check and the table-loading tests. The Python tests include the drift test (`transitions.csv` must equal the candidate) and a check that the oracle is up to date.

12. Check the ingest path: the schema (`V1__core.sql`) and `POST /webhooks/stripe` (offline; embedded PostgreSQL 16, no Docker, no Stripe account; can run anywhere):

   ```sh
   ./mvnw -B verify
   scripts/mutation/run_mutations.sh
   python3.12 scripts/ingest/append_m2_log.py
   ```

   `./mvnw -B verify` replays the captured fixtures, re-signed with a test secret, against the running app: E1 (each event three times, one row each), E3 (signature and timestamp checks), E5 (every ordering of the untagged flow F6 is rejected "purchase out of scope"), E7 (database down or commit failure gives 500), the 413 size limit, the wrong-mode row and sticky admission. `run_mutations.sh` removes `ON CONFLICT (event_id)` in a temporary copy and checks that E1 then fails.

## How I validated it

Not implemented yet.

## Why I made these decisions

Not implemented yet; see [FRICTIONAL.md](FRICTIONAL.md) and [docs/DECISIONS.md](docs/DECISIONS.md).

## Status

Status: skeleton only, no gateway code yet.

Steps that need network: none for tests. (The first `./mvnw verify` on a fresh clone, and the setup phase of the Frictional run, download Maven 3.9.16 and the project dependencies, including the embedded PostgreSQL 16 binaries, from Maven Central. After that the test suite needs no network, no Docker and no Stripe account.) The Stripe webhook capture (step 9) needs network and a Stripe test-mode login; the Python script tests do not.

## Privacy check

Run before every commit:

```sh
sh scripts/check-privacy.sh
```

License: MIT
