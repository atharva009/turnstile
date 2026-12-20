#!/usr/bin/env bash
# Honest run (Phase M5a): the whole system live against Stripe TEST mode, with
# deliberate break attempts, a script-generated report and a RUN_LOG.md entry.
#
# Usage (from the repository root, in a normal user terminal):
#   scripts/honest_run/honest_run.sh <run_id> [--publish]
#   scripts/honest_run/honest_run.sh --republish <run_id>   (report from saved data; no Stripe)
#
# Needs: network, Docker running, a Stripe CLI login to a test-mode sandbox,
# JDK 21 (JAVA_HOME, or /usr/libexec/java_home on macOS), python3.12, curl, lsof.
# Must run from a normal terminal: from an automated agent's environment,
# `stripe listen` could not reach local ports (Phase 1).
#
# Phases, each with a gate. On a gate failure the script stops, cleans up,
# writes the report with the failure and exits non-zero:
#   1 preflight   privacy gate passes; Stripe CLI in TEST mode (balance livemode=false);
#                 Docker running; JDK 21; ports free; no leftover volume; a fresh run id
#   2 start       app jar built; PostgreSQL (docker compose, a project and volume of its own,
#                 so a fresh database); stub order service (generated delivery secret, record
#                 file); the app (TURNSTILE_MODE=test, webhook secret from
#                 `stripe listen --print-secret`, worker on, R=20); `stripe listen` forwarding
#                 to the app. Gate: health UP, stub answers, listener Ready.
#   3 flows       scripts/capture/run_flows.sh creates NEW PaymentIntents for F1-F6 (F7 skipped).
#                 Gate: the driver exits 0 and F1-F6 report outcome ok.
#   4 breaks      a tampered signature, a duplicate, an order-service outage (flow B1), a wrong
#                 mode event; F6 (untagged) is judged in the audit. Each attempt records what was
#                 done and what happened in breaks.jsonl. Gate: every attempt could be carried
#                 out; whether it gave the expected result is judged in the report.
#   5 settle      bounded wait until no row is pending and no lease is held. Gate: settled.
#   6-8           report.py: plausibility audit, metrics, "what the machine could not know".
#   9             reports/honest-run-<run_id>.md and a redacted transcript
#                 reports/honest-run-<run_id>-terminal.txt (both gitignored); a RUN_LOG.md entry;
#                 everything stopped (bounded). --publish copies both to docs/evidence/.
#
# Exit paths. On every exit (completion, gate failure, a failed command, Ctrl-C/SIGINT,
# SIGTERM, SIGHUP) the EXIT trap stops every process the run started, exports the
# database if it was up, writes the report (termination completed / failed /
# interrupted, and the last phase reached), appends the RUN_LOG.md entry and runs
# `docker compose -p <project> down -v`. Every step of the trap has a time limit.
# The wrapper forwards SIGINT/SIGTERM/SIGHUP to the run as SIGTERM; if the run has not
# finished its cleanup 420 s later, the wrapper kills it and does the cleanup itself.
#
# Every external command that can block runs under a time limit (with_timeout below;
# macOS has no `timeout`), with a progress line printed first. The run's stdin is
# /dev/null: a command that tried to read the terminal (docker compose exec does)
# would otherwise be stopped by SIGTTIN under job control and hang silently, which is
# what stopped run honest-2 (see docs/AI-ERROR-LOG.md).
#
# Secrets: the webhook secret comes from `stripe listen --print-secret` into a shell
# variable; the delivery secret and the database password are generated for this run.
# None of them is printed, logged or written to a file; they reach the app, the stub
# and PostgreSQL through environment variables only. Every log and the transcript
# pass through a redactor (whsec_/sk_/rk_/pk_ values) before they are written.
#
# Test overrides (offline tests only): HONEST_RUNS_DIR, HONEST_REPORTS_DIR, HONEST_RUN_LOG,
# HONEST_APP_PORT, HONEST_STUB_PORT, HONEST_DB_PORT, HONEST_SETTLE_TIMEOUT,
# HONEST_PRINT_SECRET_TIMEOUT, HONEST_SKIP_BUILD (reuse an existing jar).

set -euo pipefail

# --republish <run_id>: regenerate the report from a finished run's saved data (no Stripe call,
# nothing started) and copy it to docs/evidence/HONEST-RUN.md. The transcript and RUN_LOG.md
# are left as they are: no new run took place.
if [ "${1:-}" = "--republish" ]; then
  RID="${2:-}"
  if ! [[ "$RID" =~ ^[A-Za-z0-9][A-Za-z0-9._-]*$ ]]; then
    echo "usage: scripts/honest_run/honest_run.sh --republish <run_id>" >&2; exit 2
  fi
  cd "$(git rev-parse --show-toplevel)"
  RDIR="${HONEST_RUNS_DIR:-data/private/honest-runs}/${RID}"
  OUT="${HONEST_REPORTS_DIR:-reports}/honest-run-${RID}.md"
  [ -f "${RDIR}/meta.json" ] || { echo "no saved run data in ${RDIR}" >&2; exit 2; }
  "${PYTHON:-python3.12}" scripts/honest_run/report.py --run-dir "$RDIR" --out "$OUT"
  cp "$OUT" docs/evidence/HONEST-RUN.md
  echo "republished: ${OUT} -> docs/evidence/HONEST-RUN.md (from ${RDIR}; transcript and RUN_LOG.md unchanged)"
  exit 0
fi

RUN_ID="${1:-}"
PUBLISH=no
if [ "${2:-}" = "--publish" ]; then PUBLISH=yes; elif [ -n "${2:-}" ]; then
  echo "usage: scripts/honest_run/honest_run.sh <run_id> [--publish]" >&2; exit 2
fi
if ! [[ "$RUN_ID" =~ ^[A-Za-z0-9][A-Za-z0-9._-]*$ ]]; then
  echo "usage: scripts/honest_run/honest_run.sh <run_id> [--publish]  (run id: letters, digits, . _ -)" >&2
  exit 2
fi
SCRIPT="$(cd "$(dirname "$0")" && pwd)/$(basename "$0")"
cd "$(git rev-parse --show-toplevel)"

PY="${PYTHON:-python3.12}"
TOOLS="scripts/honest_run/tools.py"
RUNS_DIR="${HONEST_RUNS_DIR:-data/private/honest-runs}"
REPORTS_DIR="${HONEST_REPORTS_DIR:-reports}"
RUN_LOG="${HONEST_RUN_LOG:-RUN_LOG.md}"
RUN_DIR="${RUNS_DIR}/${RUN_ID}"
REPORT="${REPORTS_DIR}/honest-run-${RUN_ID}.md"
TRANSCRIPT="${REPORTS_DIR}/honest-run-${RUN_ID}-terminal.txt"
PROJ="turnstile-honest-$(printf '%s' "$RUN_ID" | tr 'A-Z' 'a-z' | tr -c 'a-z0-9_-' '-')"
CLEANUP_GRACE=420

# ---------------------------------------------------------------- wrapper
# Runs the real script in the background with stdin from /dev/null and its output
# through the redactor into the transcript (and the terminal). Signals reach the
# wrapper (the terminal's foreground group) and are forwarded to the run as SIGTERM;
# the wrapper waits for the run's cleanup for at most CLEANUP_GRACE seconds.
if [ -z "${HONEST_RUN_INNER:-}" ]; then
  if [ -e "$RUN_DIR" ] || [ -e "$REPORT" ] || [ -e "$TRANSCRIPT" ]; then
    echo "run id ${RUN_ID} was used before (${RUN_DIR} or ${REPORT} exists): choose a new one" >&2
    exit 2
  fi
  mkdir -p "$RUN_DIR" "$REPORTS_DIR"
  FIFO="${RUN_DIR}/.transcript.fifo"
  mkfifo "$FIFO"
  "$PY" -u "$TOOLS" redact --out "$TRANSCRIPT" < "$FIFO" &
  REDACT_PID=$!
  HONEST_RUN_INNER=1 HONEST_RUNS_DIR="$RUNS_DIR" HONEST_REPORTS_DIR="$REPORTS_DIR" HONEST_RUN_LOG="$RUN_LOG" \
    "$SCRIPT" "$@" < /dev/null > "$FIFO" 2>&1 &
  INNER_PID=$!
  FORWARDED_AT=""
  forward() {
    if [ -z "$FORWARDED_AT" ]; then
      echo "$1" > "${RUN_DIR}/interrupted"
      FORWARDED_AT=$SECONDS
      kill -TERM "$INNER_PID" 2>/dev/null || true
    fi
  }
  trap 'forward SIGINT' INT
  trap 'forward SIGTERM' TERM
  trap 'forward SIGHUP' HUP
  while kill -0 "$INNER_PID" 2>/dev/null; do
    sleep 1 || true   # Ctrl-C also kills this sleep; under set -e that must not end the wrapper
    if [ -n "$FORWARDED_AT" ] && [ $((SECONDS - FORWARDED_AT)) -gt "$CLEANUP_GRACE" ]; then
      echo "the run did not finish its cleanup within ${CLEANUP_GRACE}s of the signal: killing it" >&2
      kill -KILL "$INNER_PID" 2>/dev/null || true
      break
    fi
  done
  status=0; wait "$INNER_PID" 2>/dev/null || status=$?
  if [ "$status" -eq 137 ] || [ ! -f "${RUN_DIR}/summary.json" ]; then
    # The run died before its own cleanup finished: minimal cleanup here, each step bounded.
    echo "wrapper cleanup for ${RUN_ID} (the run exited with status ${status} without a report)" >&2
    pkill -TERM -f "${RUN_DIR}/" 2>/dev/null || true
    pkill -TERM -f "forward-to 127.0.0.1:${HONEST_APP_PORT:-18080}/webhooks/stripe" 2>/dev/null || true
    ( TURNSTILE_DB_HOST=x TURNSTILE_DB_PORT=1 TURNSTILE_DB_NAME=x TURNSTILE_DB_USER=x TURNSTILE_DB_PASSWORD=x \
        docker compose -p "$PROJ" -f docker-compose.yml down -v -t 10 > /dev/null 2>&1 & p=$!
      for _ in $(seq 1 90); do kill -0 "$p" 2>/dev/null || break; sleep 1; done
      kill -KILL "$p" 2>/dev/null || true ) || true
    "$PY" - "${RUN_DIR}/meta.json" "$status" <<'PYEOF' || true
import json, os, sys
path, status = sys.argv[1], sys.argv[2]
meta = json.load(open(path)) if os.path.exists(path) else {}
meta["termination"] = "killed by the wrapper (exit status %s) before the run's own cleanup finished" % status
json.dump(meta, open(path, "w"), indent=2)
PYEOF
    "$PY" scripts/honest_run/report.py --run-dir "$RUN_DIR" --out "$REPORT" || true
    "$PY" scripts/honest_run/append_honest_log.py --run-id "$RUN_ID" --runs-dir "$RUNS_DIR" --run-log "$RUN_LOG" \
      > /dev/null || true
    [ "$status" -eq 0 ] && status=1
  fi
  for _ in $(seq 1 10); do kill -0 "$REDACT_PID" 2>/dev/null || break; sleep 1 || true; done
  kill -TERM "$REDACT_PID" 2>/dev/null || true
  rm -f "$FIFO"
  if [ "$PUBLISH" = yes ]; then
    if [ -f "$REPORT" ]; then
      cp "$REPORT" docs/evidence/HONEST-RUN.md
      { echo "# Honest run ${RUN_ID}: terminal transcript (redacted)"; echo
        echo "Written by \`scripts/honest_run/honest_run.sh ${RUN_ID} --publish\`; secret-shaped values are masked."
        echo; echo '```text'; cat "$TRANSCRIPT"; echo '```'; } > docs/evidence/HONEST-RUN-TERMINAL.md
      echo "published: docs/evidence/HONEST-RUN.md, docs/evidence/HONEST-RUN-TERMINAL.md"
    else
      echo "not published: ${REPORT} was not written" >&2
    fi
  fi
  echo "exit status ${status}; report ${REPORT}; transcript ${TRANSCRIPT}"
  exit "$status"
fi

# ---------------------------------------------------------------- the run
exec < /dev/null   # nothing in the run may read the terminal (see the header)
trap '' PIPE       # if the transcript reader goes away, keep cleaning up
set -m             # job control: each background job gets its own process group

APP_PORT="${HONEST_APP_PORT:-18080}"
STUB_PORT="${HONEST_STUB_PORT:-18090}"
DB_PORT="${HONEST_DB_PORT:-55432}"
RATE_R=20
RATE_MARGIN=0.9
SETTLE_TIMEOUT="${HONEST_SETTLE_TIMEOUT:-300}"
OUTAGE_WAIT_MAX=120
PRINT_SECRET_TIMEOUT="${HONEST_PRINT_SECRET_TIMEOUT:-30}"
ABS_RUN_DIR="$(cd "$RUN_DIR" && pwd)"
STUB_SRC="src/test/java/io/github/atharva009/turnstile/stub/StubOrderService.java"
JAR="target/turnstile-0.1.0-SNAPSHOT.jar"
FIXTURE="data/fixtures/stripe/F1/0002.json"
export STRIPE_NO_AUTO_UPDATE=1

if [ -n "${JAVA_HOME:-}" ]; then :
elif [ -x /usr/libexec/java_home ]; then JAVA_HOME="$(/usr/libexec/java_home -v 21 2>/dev/null || true)"; fi
export JAVA_HOME
JAVA="${JAVA_HOME:+${JAVA_HOME}/bin/}java"

# Database settings for docker compose and the app (the password is generated, never printed).
export TURNSTILE_DB_HOST=127.0.0.1 TURNSTILE_DB_PORT="$DB_PORT" TURNSTILE_DB_NAME=turnstile TURNSTILE_DB_USER=turnstile
TURNSTILE_DB_PASSWORD="$("$PY" -c 'import secrets; print(secrets.token_hex(16))')"
export TURNSTILE_DB_PASSWORD

STATE_DB=no; WHSEC=""; DELIVERY_SECRET=""
APP_PID=""; APP_PGID=""; STUB_PID=""; STUB_PGID=""; LISTEN_PID=""; LISTEN_PGID=""
CURRENT_PHASE=""; LAST_PHASE="none"; INTERRUPTED=""; TIMEOUT_CHILD=""

note() { "$PY" "$TOOLS" note "$@"; }
now_iso() { date -u +%Y-%m-%dT%H:%M:%SZ; }
step() { echo "  [$(date -u +%H:%M:%S)] $*"; }
begin() { CURRENT_PHASE="$1"; LAST_PHASE="$1"; echo; echo "== phase ${1}: $(now_iso)"; }
pass() { note "${RUN_DIR}/phases.jsonl" phase "phase=${CURRENT_PHASE}" status=pass "detail=$1"
         echo "gate ${CURRENT_PHASE}: PASS ($1)"; CURRENT_PHASE=""; }
fail() { note "${RUN_DIR}/phases.jsonl" phase "phase=${CURRENT_PHASE}" status=fail "detail=$1"
         echo "gate ${CURRENT_PHASE}: FAIL ($1)" >&2; CURRENT_PHASE=""; exit 1; }

kill_tree() { # kill_tree <signal> <pid>: the process and all its descendants
  local sig="$1" pid="$2" c
  for c in $(pgrep -P "$pid" 2>/dev/null); do kill_tree "$sig" "$c"; done
  kill "-$sig" "$pid" 2>/dev/null || true
}

# with_timeout <seconds> <command...>: runs the command; if it is still running after
# <seconds>, kills it with its descendants and returns 124. Portable (no `timeout` on
# macOS). Polls every 0.2 s, so a trapped signal is handled within 0.2 s in the main
# shell (inside $(...), within the command's own limit).
with_timeout() {
  local secs="$1" pid ticks=0; shift
  "$@" &
  pid=$!
  TIMEOUT_CHILD="$pid"
  while kill -0 "$pid" 2>/dev/null; do
    if [ "$ticks" -ge $((secs * 5)) ]; then
      kill_tree TERM "$pid"; sleep 1; kill_tree KILL "$pid"
      wait "$pid" 2>/dev/null || true
      TIMEOUT_CHILD=""
      return 124
    fi
    sleep 0.2 || true; ticks=$((ticks + 1))
  done
  TIMEOUT_CHILD=""
  wait "$pid"
}

compose() { docker compose -p "$PROJ" -f docker-compose.yml "$@"; }
dbq() { with_timeout 20 compose exec -T postgres psql -U "$TURNSTILE_DB_USER" -d "$TURNSTILE_DB_NAME" -At \
          -v ON_ERROR_STOP=1 -c "$1"; }
port_busy() { with_timeout 10 lsof -nP -iTCP:"$1" -sTCP:LISTEN >/dev/null 2>&1; }
curl_q() { curl -fsS --max-time 5 "$@"; }

stop_group() { # stop_group <pgid> <pid> <label>: SIGTERM, up to 10 s, then SIGKILL (as capture.sh)
  local g="$1" pid="$2" label="$3" st
  if [ -z "$g" ]; then return 0; fi
  if kill -TERM -- "-$g" 2>/dev/null; then
    for _ in $(seq 1 10); do kill -0 -- "-$g" 2>/dev/null || break; sleep 1; done
    if kill -0 -- "-$g" 2>/dev/null; then kill -KILL -- "-$g" 2>/dev/null || true; sleep 1; fi
  fi
  if kill -0 -- "-$g" 2>/dev/null; then echo "${label}: still running after SIGKILL (pgid $g)" >&2; return 0; fi
  st=0; wait "$pid" 2>/dev/null || st=$?
  echo "${label}: stopped (exit status ${st}; expected shutdown)"
}

pgid_of() { ps -o pgid= -p "$1" | tr -d ' '; }

start_stub() {
  TURNSTILE_DELIVERY_SECRET="$DELIVERY_SECRET" "$JAVA" "$STUB_SRC" --port "$STUB_PORT" \
    --record-file "${RUN_DIR}/stub-deliveries.jsonl" 2>&1 | "$PY" -u "$TOOLS" redact >> "${RUN_DIR}/stub.log" &
  STUB_PID=$!; STUB_PGID="$(pgid_of "$STUB_PID")"
}

wait_for() { # wait_for <seconds> <command...>: polls once a second; each poll is itself time-limited
  local n="$1"; shift
  for _ in $(seq 1 "$n"); do if "$@" >/dev/null 2>&1; then return 0; fi; sleep 1 || true; done
  return 1
}
stub_up() { curl_q "http://127.0.0.1:${STUB_PORT}/stats"; }
app_up() { curl_q "http://127.0.0.1:${APP_PORT}/actuator/health" | grep -q '"status":"UP"'; }
listener_ready() { grep -q "Ready" "${RUN_DIR}/listen.log"; }

write_meta() { # write_meta <field> [value]: sets <field> to [value] or the current time
  "$PY" - "$RUN_DIR/meta.json" "$RUN_ID" "$RATE_R" "$RATE_MARGIN" "$APP_PORT" "$STUB_PORT" "$DB_PORT" "$PUBLISH" \
    "$1" "${2:-}" <<'PYEOF'
import json, os, sys, time
path, run_id, r, margin, app, stub, db, publish, field, value = sys.argv[1:11]
meta = json.load(open(path)) if os.path.exists(path) else {}
meta.update({"run_id": run_id, "rate_R": int(r), "rate_margin": float(margin), "app_port": int(app),
             "stub_port": int(stub), "db_port": int(db), "publish": publish == "yes"})
meta[field] = value or time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
json.dump(meta, open(path, "w"), indent=2)
PYEOF
}

export_db() {
  dbq "SELECT json_build_object(
         'events', coalesce((SELECT json_agg(row_to_json(e) ORDER BY e.seq) FROM (
             SELECT seq, event_id, purchase_key, type, status, reason, attempt, livemode,
                    received_at, delivered_at, held_since FROM event_queue) e), '[]'::json),
         'purchases', coalesce((SELECT json_agg(row_to_json(p)) FROM (
             SELECT purchase_key, admitted, out_of_scope, current_state, claimed_by, claim_version
             FROM purchases) p), '[]'::json))" > "${RUN_DIR}/.db.json.tmp" \
    && [ -s "${RUN_DIR}/.db.json.tmp" ] && mv "${RUN_DIR}/.db.json.tmp" "${RUN_DIR}/db.json"
  local rc=$?
  rm -f "${RUN_DIR}/.db.json.tmp"
  return $rc
}

finish() {
  local code=$? overall termination
  set +e; set +m
  trap - EXIT; trap '' INT TERM HUP   # the cleanup itself is not interrupted again
  if [ -f "${RUN_DIR}/interrupted" ]; then INTERRUPTED="$(cat "${RUN_DIR}/interrupted")"; fi
  if [ -n "$TIMEOUT_CHILD" ]; then kill_tree TERM "$TIMEOUT_CHILD"; sleep 1; kill_tree KILL "$TIMEOUT_CHILD"; fi
  rm -f "${RUN_DIR}/.secret.fifo"
  if [ -n "$CURRENT_PHASE" ]; then
    local why="a command failed (exit ${code})"
    [ -n "$INTERRUPTED" ] && why="interrupted by ${INTERRUPTED}"
    note "${RUN_DIR}/phases.jsonl" phase "phase=${CURRENT_PHASE}" status=fail "detail=${why}"
    echo "gate ${CURRENT_PHASE}: FAIL (${why})" >&2
  fi
  if [ -n "$INTERRUPTED" ]; then termination="interrupted (${INTERRUPTED})"
  elif [ "$code" -eq 0 ]; then termination="completed"
  else termination="failed"; fi
  echo; echo "== stopping (${termination}; last phase reached: ${LAST_PHASE}): $(now_iso)"
  stop_group "$LISTEN_PGID" "$LISTEN_PID" "stripe listen"
  stop_group "$APP_PGID" "$APP_PID" "turnstile app"
  stop_group "$STUB_PGID" "$STUB_PID" "stub order service"
  if [ "$STATE_DB" = yes ]; then
    step "exporting the database (limit 30 s)"
    export_db && echo "database exported: ${RUN_DIR}/db.json" || echo "database export failed or timed out" >&2
  fi
  write_meta finished_at
  write_meta termination "$termination"
  write_meta last_phase "$LAST_PHASE"
  echo; echo "== report: $(now_iso)"
  step "writing the report (limit 120 s)"
  with_timeout 120 "$PY" scripts/honest_run/report.py --run-dir "$RUN_DIR" --out "$REPORT" \
    || echo "report not written (failed or timed out)" >&2
  step "appending the RUN_LOG entry (limit 60 s)"
  with_timeout 60 "$PY" scripts/honest_run/append_honest_log.py --run-id "$RUN_ID" --runs-dir "$RUNS_DIR" \
    --run-log "$RUN_LOG" > /dev/null && echo "RUN_LOG entry appended (${RUN_LOG})" || echo "RUN_LOG entry not written" >&2
  step "docker compose -p ${PROJ} down -v (limit 90 s)"
  with_timeout 90 compose down -v -t 10 > /dev/null 2>&1 && echo "postgres project ${PROJ} removed with its volume" \
    || echo "docker compose down failed or timed out for project ${PROJ}" >&2
  local left=""
  for p in "$APP_PORT" "$STUB_PORT" "$DB_PORT"; do
    if port_busy "$p"; then left="${left} ${p}"; fi
  done
  if [ -n "$left" ]; then echo "still listening on port(s):${left}" >&2; else echo "nothing left listening on ${APP_PORT}, ${STUB_PORT}, ${DB_PORT}"; fi
  overall="$("$PY" -c 'import json,sys; print(json.load(open(sys.argv[1])).get("overall","FAIL"))' \
    "${RUN_DIR}/summary.json" 2>/dev/null || echo FAIL)"
  echo "overall: ${overall}"
  if [ "$overall" = PASS ] && [ "$code" -eq 0 ]; then exit 0; fi
  exit 1
}
trap finish EXIT
trap 'INTERRUPTED="${INTERRUPTED:-SIGINT}"; exit 130' INT
trap 'INTERRUPTED="${INTERRUPTED:-SIGTERM}"; exit 143' TERM
trap 'INTERRUPTED="${INTERRUPTED:-SIGHUP}"; exit 129' HUP

write_meta started_at
echo "honest run ${RUN_ID}: run dir ${RUN_DIR}"

# ---------------------------------------------------------------- 1 preflight
begin preflight
step "privacy gate: scripts/check-privacy.sh (limit 60 s)"
with_timeout 60 sh scripts/check-privacy.sh > "${RUN_DIR}/privacy.txt" 2>&1 \
  || fail "scripts/check-privacy.sh failed or timed out (see ${RUN_DIR}/privacy.txt)"
step "Stripe mode: stripe get /v1/balance (limit 30 s)"
LIVEMODE="$({ with_timeout 30 stripe get /v1/balance 2>/dev/null || true; } | "$PY" -c '
import json, sys
try: print(json.load(sys.stdin).get("livemode"))
except ValueError: print("unknown")')"
[ "$LIVEMODE" = "False" ] || fail "Stripe CLI is not authenticated in test mode, or did not answer within 30 s (balance livemode=${LIVEMODE})"
step "Docker: docker info (limit 30 s)"
with_timeout 30 docker info > /dev/null 2>&1 || fail "Docker is not running (or docker info timed out)"
step "JDK: java -version (limit 30 s)"
with_timeout 30 "$JAVA" -version 2>&1 | grep -q 'version "21' || fail "JDK 21 not found (set JAVA_HOME)"
step "ports ${APP_PORT}, ${STUB_PORT}, ${DB_PORT} (limit 10 s each)"
for p in "$APP_PORT" "$STUB_PORT" "$DB_PORT"; do
  if port_busy "$p"; then fail "port ${p} is in use"; fi
done
step "leftover docker volume for ${PROJ} (limit 30 s)"
VOLS="$(with_timeout 30 docker volume ls -q --filter "name=^${PROJ}_" 2>/dev/null || true)"
[ -z "$VOLS" ] || fail "a docker volume for compose project ${PROJ} already exists: the database would not be fresh"
pass "privacy gate passed; Stripe balance livemode=false; Docker running; JDK 21; ports ${APP_PORT}, ${STUB_PORT}, ${DB_PORT} free; run id fresh"

# ---------------------------------------------------------------- 2 start
begin start
if [ -n "${HONEST_SKIP_BUILD:-}" ] && [ -f "$JAR" ]; then
  step "build skipped (HONEST_SKIP_BUILD set; using the existing ${JAR})"
else
  step "building the app jar: ./mvnw package, tests skipped (limit 600 s)"
  with_timeout 600 ./mvnw -B -q -DskipTests package > "${RUN_DIR}/build.log" 2>&1 \
    || fail "./mvnw package failed or timed out (see ${RUN_DIR}/build.log)"
fi
[ -f "$JAR" ] || fail "${JAR} not found after the build"

step "starting PostgreSQL: docker compose -p ${PROJ} up -d postgres (limit 180 s)"
STATE_DB=yes   # from here on, the trap runs docker compose down -v
with_timeout 180 compose up -d postgres > "${RUN_DIR}/compose.log" 2>&1 \
  || fail "docker compose up failed or timed out (see ${RUN_DIR}/compose.log)"
step "waiting for PostgreSQL to accept queries (limit 60 s; each query limited to 20 s)"
wait_for 60 dbq "SELECT 1" || fail "PostgreSQL did not accept queries within 60 s"
echo "postgres up (compose project ${PROJ}, port ${DB_PORT}, fresh volume)"

DELIVERY_SECRET="$("$PY" -c 'import secrets; print(secrets.token_hex(32))')"
step "webhook signing secret: stripe listen --print-secret (limit ${PRINT_SECRET_TIMEOUT} s)"
# Through a named pipe (it holds no data on disk) and `read -t`, so that the time limit
# applies and a signal is handled at once (a $(...) would delay the trap until it returns).
SECRET_FIFO="${RUN_DIR}/.secret.fifo"
rm -f "$SECRET_FIFO"; mkfifo -m 600 "$SECRET_FIFO"
stripe listen --print-secret > "$SECRET_FIFO" 2>/dev/null &
PS_PID=$!; TIMEOUT_CHILD="$PS_PID"
WHSEC=""
read -r -t "$PRINT_SECRET_TIMEOUT" WHSEC < "$SECRET_FIFO" || true
ps_timed_out=no
if [ -z "$WHSEC" ] && kill -0 "$PS_PID" 2>/dev/null; then
  ps_timed_out=yes; kill_tree TERM "$PS_PID"; sleep 1; kill_tree KILL "$PS_PID"
fi
wait "$PS_PID" 2>/dev/null || true
TIMEOUT_CHILD=""; rm -f "$SECRET_FIFO"
[ "$ps_timed_out" = no ] || fail "stripe listen --print-secret did not return within ${PRINT_SECRET_TIMEOUT} s"
[ -n "$WHSEC" ] || fail "could not obtain the webhook signing secret from stripe listen --print-secret"

step "starting the stub order service on 127.0.0.1:${STUB_PORT} (ready limit 60 s)"
start_stub
wait_for 60 stub_up || fail "the stub order service did not answer within 60 s (see ${RUN_DIR}/stub.log)"
echo "stub order service up on 127.0.0.1:${STUB_PORT}"

step "starting the app on 127.0.0.1:${APP_PORT} (health limit 120 s)"
mkdir -p "${RUN_DIR}/access"
STRIPE_WEBHOOK_SECRET="$WHSEC" TURNSTILE_DELIVERY_SECRET="$DELIVERY_SECRET" TURNSTILE_MODE=test \
TURNSTILE_WORKER_ENABLED=true TURNSTILE_ORDER_SERVICE_URL="http://127.0.0.1:${STUB_PORT}/orders/stripe-events" \
  "$JAVA" -jar "$JAR" --server.port="$APP_PORT" \
    --turnstile.worker.rate-per-second="$RATE_R" --turnstile.worker.rate-margin="$RATE_MARGIN" \
    --logging.level.io.github.atharva009.turnstile.worker.sends=DEBUG \
    --server.tomcat.accesslog.enabled=true --server.tomcat.accesslog.directory="${ABS_RUN_DIR}/access" \
    --server.tomcat.accesslog.prefix=access --server.tomcat.accesslog.suffix=.log \
    --server.tomcat.accesslog.rotate=false --server.tomcat.accesslog.buffered=false \
    "--server.tomcat.accesslog.pattern=%m %U %s %{us}T" \
    2>&1 | "$PY" -u "$TOOLS" redact > "${RUN_DIR}/app.log" &
APP_PID=$!; APP_PGID="$(pgid_of "$APP_PID")"
wait_for 120 app_up || fail "the app's health was not UP within 120 s (see ${RUN_DIR}/app.log)"
echo "turnstile app up on 127.0.0.1:${APP_PORT} (health UP)"

step "starting stripe listen, forwarding to the app (Ready limit 60 s)"
stripe listen --forward-to "127.0.0.1:${APP_PORT}/webhooks/stripe" --all-snapshot 2>&1 \
  | "$PY" -u "$TOOLS" redact > "${RUN_DIR}/listen.log" &
LISTEN_PID=$!; LISTEN_PGID="$(pgid_of "$LISTEN_PID")"
wait_for 60 listener_ready || fail "stripe listen did not print Ready within 60 s (see ${RUN_DIR}/listen.log)"
pass "app health UP, stub answers, listener Ready"

# ---------------------------------------------------------------- 3 flows
begin flows
step "running scripts/capture/run_flows.sh: F1-F6 (limit 1200 s)"
CAPTURE_DIR="$RUN_DIR" with_timeout 1200 scripts/capture/run_flows.sh "$RUN_ID" \
  || fail "scripts/capture/run_flows.sh failed or timed out"
[ -f "${RUN_DIR}/manifest.json" ] || fail "manifest.json not written"
BAD_FLOWS="$("$PY" -c '
import json, sys
m = json.load(open(sys.argv[1]))["flows"]
print(" ".join(f for f in ["F1","F2","F3","F4","F5","F6"] if m.get(f, {}).get("outcome") != "ok"))' "${RUN_DIR}/manifest.json")"
[ -z "$BAD_FLOWS" ] || fail "flows without outcome ok: ${BAD_FLOWS}"
flow_pi() { "$PY" -c 'import json,sys; print(json.load(open(sys.argv[1]))["flows"][sys.argv[2]]["payment_intent"])' "${RUN_DIR}/manifest.json" "$1"; }
F1_PI="$(flow_pi F1)"
pass "F1-F6 created with outcome ok (F7 skipped)"

# ---------------------------------------------------------------- 4 breaks
begin breaks
ROWS() { dbq "SELECT count(*) FROM event_queue"; }
post() { # post <body file> <signature header> <response file>  -> prints the HTTP status
  curl -s --max-time 30 -o "$3" -w '%{http_code}' -H 'Content-Type: application/json' -H "Stripe-Signature: $2" \
    --data-binary @"$1" "http://127.0.0.1:${APP_PORT}/webhooks/stripe" || true
}
json_field() { "$PY" -c 'import json,sys
try: print(json.load(sys.stdin).get(sys.argv[1],""))
except ValueError: print("")' "$1"; }

step "break a: tampered signature"
before="$(ROWS)"
zeros="$(printf '0%.0s' $(seq 1 64))"
code="$(post "$FIXTURE" "t=$(date +%s),v1=${zeros}" "${RUN_DIR}/break-a.out")"
after="$(ROWS)"
note "${RUN_DIR}/breaks.jsonl" tampered_signature "fixture=${FIXTURE}" "http=${code}" "rows_before=${before}" "rows_after=${after}"
echo "  HTTP ${code}; rows ${before} -> ${after}"

step "break b: duplicate of a delivered event"
DUP_ID="$(dbq "SELECT event_id FROM event_queue WHERE status = 'delivered' AND purchase_key = '${F1_PI}' ORDER BY seq LIMIT 1")"
[ -n "$DUP_ID" ] || fail "no delivered F1 event to re-post"
dbq "SELECT encode(raw_body, 'base64') FROM event_queue WHERE event_id = '${DUP_ID}'" | tr -d '\n' \
  | "$PY" "$TOOLS" b64decode "${RUN_DIR}/break-b-body.json"
before="$(ROWS)"
code="$(post "${RUN_DIR}/break-b-body.json" "$(STRIPE_WEBHOOK_SECRET="$WHSEC" "$PY" "$TOOLS" sign "${RUN_DIR}/break-b-body.json")" "${RUN_DIR}/break-b.out")"
sleep 10
after="$(ROWS)"
note "${RUN_DIR}/breaks.jsonl" duplicate "event_id=${DUP_ID}" "http=${code}" "body=$(head -c 80 "${RUN_DIR}/break-b.out")" \
  "rows_before=${before}" "rows_after=${after}"
echo "  ${DUP_ID}: HTTP ${code} ($(head -c 80 "${RUN_DIR}/break-b.out")); rows ${before} -> ${after}"

step "break c: stop the stub briefly (flow B1)"
stop_group "$STUB_PGID" "$STUB_PID" "stub order service (stopped for break c)"
STUB_PGID=""; STUB_PID=""
STOPPED_MS="$("$PY" "$TOOLS" now-ms)"
step "creating B1: stripe post /v1/payment_intents (limit 30 s)"
B1_PI="$({ with_timeout 30 stripe post /v1/payment_intents -d amount=2000 -d currency=usd \
  -d "automatic_payment_methods[enabled]=true" -d "automatic_payment_methods[allow_redirects]=never" \
  -d "metadata[turnstile_scope]=one_time" 2>/dev/null || true; } | json_field id)"
[ -n "$B1_PI" ] || fail "B1: could not create the PaymentIntent (or the call timed out)"
step "confirming B1 with pm_card_visa (limit 30 s), then reading its status (limit 30 s)"
with_timeout 30 stripe post "/v1/payment_intents/${B1_PI}/confirm" -d payment_method=pm_card_visa > /dev/null 2>&1 || true
B1_STATUS="$({ with_timeout 30 stripe get "$B1_PI" 2>/dev/null || true; } | json_field status)"
"$PY" -c 'import json,sys; json.dump({"flow":"B1","payment_intent":sys.argv[1],"tagged":True,"outcome":"ok" if sys.argv[2]=="succeeded" else "failed","status":sys.argv[2]}, open(sys.argv[3],"w"), indent=2)' \
  "$B1_PI" "$B1_STATUS" "${RUN_DIR}/b1.json"
step "B1 ${B1_PI} status=${B1_STATUS}; waiting (limit ${OUTAGE_WAIT_MAX} s) for its first event to fail once"
attempt=0; waited=0
while [ "$waited" -lt "$OUTAGE_WAIT_MAX" ]; do
  attempt="$(dbq "SELECT coalesce(max(attempt), 0) FROM event_queue WHERE purchase_key = '${B1_PI}' AND type = 'payment_intent.created'" || echo 0)"
  if [ "${attempt:-0}" -ge 1 ]; then break; fi
  sleep 2; waited=$((waited + 2))
done
RESTART_MS="$("$PY" "$TOOLS" now-ms)"
step "restarting the stub (ready limit 60 s)"
start_stub
wait_for 60 stub_up || fail "the stub did not answer within 60 s after the restart"
note "${RUN_DIR}/breaks.jsonl" outage "payment_intent=${B1_PI}" "stopped_epoch_ms=${STOPPED_MS}" \
  "first_event_attempt=${attempt}" "waited_s=${waited}" "restarted_epoch_ms=${RESTART_MS}"
echo "  first event attempt ${attempt} after ${waited}s; stub restarted"
[ "${attempt:-0}" -ge 1 ] || fail "B1's first event did not reach attempt >= 1 within ${OUTAGE_WAIT_MAX}s"

step "break d: wrong mode"
WM_ID="evt_honest_wrongmode_$(printf '%s' "$RUN_ID" | tr -c 'A-Za-z0-9' '_')"
"$PY" "$TOOLS" wrong-mode "$FIXTURE" "${RUN_DIR}/break-d-body.json" "$WM_ID"
code="$(post "${RUN_DIR}/break-d-body.json" "$(STRIPE_WEBHOOK_SECRET="$WHSEC" "$PY" "$TOOLS" sign "${RUN_DIR}/break-d-body.json")" "${RUN_DIR}/break-d.out")"
note "${RUN_DIR}/breaks.jsonl" wrong_mode "event_id=${WM_ID}" "http=${code}" "body=$(head -c 80 "${RUN_DIR}/break-d.out")"
echo "  ${WM_ID}: HTTP ${code} ($(head -c 80 "${RUN_DIR}/break-d.out"))"

step "break e: untagged purchase (F6, created in phase 3); judged in the audit"
pass "break attempts a-d carried out; e is judged from F6's rows"

# ---------------------------------------------------------------- 5 settle
begin settle
step "waiting until nothing is pending and no lease is held (limit ${SETTLE_TIMEOUT} s)"
waited=0; pending=-1; leased=-1
while [ "$waited" -le "$SETTLE_TIMEOUT" ]; do
  pending="$(dbq "SELECT count(*) FROM event_queue WHERE status = 'pending'" || echo -1)"
  leased="$(dbq "SELECT count(*) FROM purchases WHERE claimed_by IS NOT NULL" || echo -1)"
  if [ "$pending" = 0 ] && [ "$leased" = 0 ]; then break; fi
  sleep 5; waited=$((waited + 5))
done
settled=false
if [ "$pending" = 0 ] && [ "$leased" = 0 ]; then settled=true; fi
"$PY" -c 'import json,sys; json.dump({"settled": sys.argv[1]=="true", "pending_left": int(sys.argv[2]), "leased_left": int(sys.argv[3]), "waited_s": int(sys.argv[4]), "timeout_s": int(sys.argv[5])}, open(sys.argv[6],"w"), indent=2)' \
  "$settled" "$pending" "$leased" "$waited" "$SETTLE_TIMEOUT" "${RUN_DIR}/settle.json"
[ "$settled" = true ] || fail "${pending} pending rows and ${leased} leases left after ${SETTLE_TIMEOUT}s"
pass "no pending rows and no leases after ${waited}s"

echo; echo "phases 1-5 done; phases 6-9 (audit, metrics, report, log, stop) run on exit"
