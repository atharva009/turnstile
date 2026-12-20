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

13. Check the worker path: claim, lifecycle check, delivery to the order service, and the naive-baseline comparison (offline; embedded PostgreSQL 16, no Docker, no Stripe account; can run anywhere):

   ```sh
   /usr/bin/time -p -o target/m4/verify-time.txt ./mvnw -B verify
   scripts/mutation/run_mutations.sh
   python3.12 scripts/m4/write_baseline.py
   python3.12 scripts/m4/append_m4_log.py
   ```

   `./mvnw -B verify` runs the worker tests against an in-process stub order service: the claim fix (a purchase whose head row is in backoff does not stall the others), strict per-purchase head-of-line, SKIP LOCKED on two connections, fencing after a lost lease, retries that never exhaust (D3), the H sweeper, the forwarder's signing and outcome classes, E1 and a seeded sample of E2 orderings end to end, E4 (acknowledgement latency under a burst of 1,000 POSTs; laptop measurement) and E6 for 10 s (Turnstile sends at most R = 20 per second; checked at the send). `run_mutations.sh` also removes the claim query's due filter (the claim test must fail) and deletes a transition row from a temporary copy (E2 end to end must fail). `write_baseline.py` writes `docs/evidence/BASELINE.md` (the naive inline handler vs Turnstile on the same inputs). (`/usr/bin/time -p -o` only records the run time for the log; `mkdir -p target/m4` first on a clean clone.)

   E6 for the full 60 s (5 x R events per second; about 5 minutes; not part of `./mvnw verify`):

   ```sh
   scripts/e6/run_e6.sh 20 60
   ```

14. Run the stub order service by hand for a demo (JDK 21 only; one file, no build needed). It verifies `X-Turnstile-Signature`, prints each delivery and serves counts at `GET /stats`. Use the same `TURNSTILE_DELIVERY_SECRET` as the app (see `.env.example`):

   ```sh
   TURNSTILE_DELIVERY_SECRET=<same value as the app> java src/test/java/io/github/atharva009/turnstile/stub/StubOrderService.java --port 8090 --mode none
   ```

   `--mode` is one of `none`, `down` (503), `error500`, `slow` (waits `--slow-ms`, default 5000, then answers), `drop_after_process` (processes, then drops the connection). `--record-file PATH` appends one JSON line per delivery. Point the app at it with `TURNSTILE_ORDER_SERVICE_URL=http://127.0.0.1:8090/orders/stripe-events`. The tests use this same class in-process.

15. Honest run: the whole system live against Stripe TEST mode, with deliberate break attempts (needs a normal user terminal, network, Docker running and a Stripe CLI test-mode login; JDK 21 and python3.12). Pick a new run id each time:

   ```sh
   scripts/honest_run/honest_run.sh <run_id>
   scripts/honest_run/honest_run.sh <run_id> --publish
   ```

   It checks the privacy gate, the Stripe test mode (balance `livemode=false`), Docker, JDK 21 and free ports (18080 app, 18090 stub, 55432 PostgreSQL); builds the jar; starts a fresh PostgreSQL (its own docker compose project and volume), the stub order service, the app (test mode, worker on, R = 20) and `stripe listen`; creates new PaymentIntents for flows F1-F6; makes four break attempts (tampered signature, duplicate, order-service outage with flow B1, wrong mode); waits until nothing is pending; then writes `reports/honest-run-<run_id>.md` and a redacted transcript `reports/honest-run-<run_id>-terminal.txt` (both gitignored), appends a `RUN_LOG.md` entry and stops everything. Run data stays in `data/private/honest-runs/<run_id>/` (gitignored). `--publish` also copies the report and transcript to `docs/evidence/HONEST-RUN.md` and `docs/evidence/HONEST-RUN-TERMINAL.md`. It exits 0 only if every gate and every check passes. From an automated agent's environment `stripe listen` could not reach local ports, so run it yourself.

   Its offline parts are tested with synthetic data: `python3 -m unittest discover -s scripts -p 'test_*.py'` (step 8).

## How I validated it

Not implemented yet.

## Why I made these decisions

Not implemented yet; see [FRICTIONAL.md](FRICTIONAL.md) and [docs/DECISIONS.md](docs/DECISIONS.md).

## Status

Status: ingest, lifecycle and delivery implemented; see How I validated it.

Steps that need network: none for tests. (The first `./mvnw verify` on a fresh clone, and the setup phase of the Frictional run, download Maven 3.9.16 and the project dependencies, including the embedded PostgreSQL 16 binaries, from Maven Central. After that the test suite needs no network, no Docker and no Stripe account.) The Stripe webhook capture (step 9) needs network and a Stripe test-mode login; the Python script tests do not.

## Privacy check

Run before every commit:

```sh
sh scripts/check-privacy.sh
```

License: MIT
