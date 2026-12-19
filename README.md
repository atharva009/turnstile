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
- No network: the tests themselves, once step 2 has run once (`./mvnw -o verify` works offline), and the test phase of the Frictional run, which runs with the network switched off.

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

   Commands run as `builder` through `setpriv`, with `MAVEN_USER_HOME=/work/.mvnhome` so the Maven distribution the wrapper downloads also stays in `/work`.

## How I validated it

Not implemented yet.

## Why I made these decisions

Not implemented yet; see [FRICTIONAL.md](FRICTIONAL.md) and [docs/DECISIONS.md](docs/DECISIONS.md).

## Status

Status: skeleton only, no gateway code yet.

Steps that need network: none for tests. (The first `./mvnw verify` on a fresh clone, and the setup phase of the Frictional run, download Maven 3.9.16 and the project dependencies, including the embedded PostgreSQL 16 binaries, from Maven Central. After that the test suite needs no network, no Docker and no Stripe account.)

## Privacy check

Run before every commit:

```sh
sh scripts/check-privacy.sh
```

License: MIT
