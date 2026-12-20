#!/usr/bin/env bash
# Honest run (Phase M5a): the whole system live against Stripe TEST mode, with
# deliberate break attempts, a script-generated report and a RUN_LOG.md entry.
#
# Usage (from the repository root, in a normal user terminal):
#   scripts/honest_run/honest_run.sh <run_id> [--publish]
#
# Needs: network, Docker running, a Stripe CLI login to a test-mode sandbox,
# JDK 21 (JAVA_HOME, or /usr/libexec/java_home on macOS), python3.12, curl, lsof.
# Must run from a normal terminal: from an automated agent's environment,
# `stripe listen` could not reach local ports (Phase 1).
#
# Phases, each with a gate. On a gate failure the script stops, cleans up,
# writes the report with the failure and exits non-zero:
#   1 preflight   privacy gate passes; Stripe CLI in TEST mode (balance livemode=false);
#                 Docker running; JDK 21; ports free; a fresh run id (checked by the wrapper)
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
# Secrets: the webhook secret comes from `stripe listen --print-secret` into a shell
# variable; the delivery secret and the database password are generated for this run.
# None of them is printed, logged or written to a file; they reach the app, the stub
# and PostgreSQL through environment variables only. Every log and the transcript
# pass through a redactor (whsec_/sk_/rk_/pk_ values) before they are written.
#
# Every wait in this script is bounded; there is no unbounded `wait`.

set -euo pipefail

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
RUN_DIR="data/private/honest-runs/${RUN_ID}"
REPORT="reports/honest-run-${RUN_ID}.md"
TRANSCRIPT="reports/honest-run-${RUN_ID}-terminal.txt"

# ---------------------------------------------------------------- wrapper
# The wrapper runs the real script with its output going through the redactor
# into the transcript (and the terminal). The redactor ignores SIGINT, so a
# Ctrl-C still leaves a complete, redacted transcript.
if [ -z "${HONEST_RUN_INNER:-}" ]; then
  if [ -e "$RUN_DIR" ] || [ -e "$REPORT" ] || [ -e "$TRANSCRIPT" ]; then
    echo "run id ${RUN_ID} was used before (${RUN_DIR} or ${REPORT} exists): choose a new one" >&2
    exit 2
  fi
  mkdir -p "$RUN_DIR" reports
  set +e
  HONEST_RUN_INNER=1 "$SCRIPT" "$@" 2>&1 | "$PY" -u "$TOOLS" redact --out "$TRANSCRIPT"
  status=${PIPESTATUS[0]}
  set -e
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
set -m  # job control: each background job gets its own process group

APP_PORT="${HONEST_APP_PORT:-18080}"
STUB_PORT="${HONEST_STUB_PORT:-18090}"
DB_PORT="${HONEST_DB_PORT:-55432}"
RATE_R=20
RATE_MARGIN=0.9
SETTLE_TIMEOUT="${HONEST_SETTLE_TIMEOUT:-300}"
OUTAGE_WAIT_MAX="${HONEST_OUTAGE_WAIT_MAX:-120}"
ABS_RUN_DIR="$(pwd)/${RUN_DIR}"
PROJ="turnstile-honest-$(printf '%s' "$RUN_ID" | tr 'A-Z' 'a-z' | tr -c 'a-z0-9_-' '-')"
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
CURRENT_PHASE=""

note() { "$PY" "$TOOLS" note "$@"; }
now_iso() { date -u +%Y-%m-%dT%H:%M:%SZ; }
begin() { CURRENT_PHASE="$1"; echo; echo "== phase ${1}: $(now_iso)"; }
pass() { note "${RUN_DIR}/phases.jsonl" phase "phase=${CURRENT_PHASE}" status=pass "detail=$1"
         echo "gate ${CURRENT_PHASE}: PASS ($1)"; CURRENT_PHASE=""; }
fail() { note "${RUN_DIR}/phases.jsonl" phase "phase=${CURRENT_PHASE}" status=fail "detail=$1"
         echo "gate ${CURRENT_PHASE}: FAIL ($1)" >&2; CURRENT_PHASE=""; exit 1; }

compose() { docker compose -p "$PROJ" -f docker-compose.yml "$@"; }
dbq() { compose exec -T postgres psql -U "$TURNSTILE_DB_USER" -d "$TURNSTILE_DB_NAME" -At -v ON_ERROR_STOP=1 -c "$1"; }
port_busy() { lsof -nP -iTCP:"$1" -sTCP:LISTEN >/dev/null 2>&1; }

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

wait_for() { # wait_for <seconds> <command...>: polls once a second, bounded
  local n="$1"; shift
  for _ in $(seq 1 "$n"); do if "$@" >/dev/null 2>&1; then return 0; fi; sleep 1; done
  return 1
}
stub_up() { curl -fsS "http://127.0.0.1:${STUB_PORT}/stats"; }
app_up() { curl -fsS "http://127.0.0.1:${APP_PORT}/actuator/health" | grep -q '"status":"UP"'; }
listener_ready() { grep -q "Ready" "${RUN_DIR}/listen.log"; }

write_meta() {
  "$PY" - "$RUN_DIR/meta.json" "$RUN_ID" "$RATE_R" "$RATE_MARGIN" "$APP_PORT" "$STUB_PORT" "$DB_PORT" "$PUBLISH" "$1" <<'PYEOF'
import json, os, sys, time
path, run_id, r, margin, app, stub, db, publish, field = sys.argv[1:10]
meta = json.load(open(path)) if os.path.exists(path) else {}
meta.update({"run_id": run_id, "rate_R": int(r), "rate_margin": float(margin), "app_port": int(app),
             "stub_port": int(stub), "db_port": int(db), "publish": publish == "yes"})
meta[field] = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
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
             FROM purchases) p), '[]'::json))" > "${RUN_DIR}/db.json"
}

finish() {
  local code=$? overall
  set +e; set +m
  trap - EXIT INT TERM
  if [ -n "$CURRENT_PHASE" ]; then
    note "${RUN_DIR}/phases.jsonl" phase "phase=${CURRENT_PHASE}" status=fail \
      "detail=interrupted or a command failed (exit ${code})"
    echo "gate ${CURRENT_PHASE}: FAIL (interrupted or a command failed, exit ${code})" >&2
  fi
  echo; echo "== stopping: $(now_iso)"
  stop_group "$LISTEN_PGID" "$LISTEN_PID" "stripe listen"
  stop_group "$APP_PGID" "$APP_PID" "turnstile app"
  stop_group "$STUB_PGID" "$STUB_PID" "stub order service"
  if [ "$STATE_DB" = yes ]; then
    export_db && echo "database exported: ${RUN_DIR}/db.json" || echo "database export failed" >&2
  fi
  write_meta finished_at
  echo; echo "== report: $(now_iso)"
  "$PY" scripts/honest_run/report.py --run-dir "$RUN_DIR" --out "$REPORT"
  "$PY" scripts/honest_run/append_honest_log.py --run-id "$RUN_ID" > /dev/null \
    && echo "RUN_LOG.md entry appended" || echo "RUN_LOG.md entry not written" >&2
  if [ "$STATE_DB" = yes ]; then
    compose down -v -t 10 > /dev/null 2>&1 && echo "postgres (${PROJ}) removed with its volume" \
      || echo "docker compose down failed for project ${PROJ}" >&2
  fi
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
trap 'exit 130' INT TERM

write_meta started_at
echo "honest run ${RUN_ID}: run dir ${RUN_DIR}"

# ---------------------------------------------------------------- 1 preflight
begin preflight
sh scripts/check-privacy.sh > "${RUN_DIR}/privacy.txt" 2>&1 || fail "scripts/check-privacy.sh failed (see ${RUN_DIR}/privacy.txt)"
LIVEMODE="$({ stripe get /v1/balance 2>/dev/null || true; } | "$PY" -c '
import json, sys
try: print(json.load(sys.stdin).get("livemode"))
except ValueError: print("unknown")')"
[ "$LIVEMODE" = "False" ] || fail "Stripe CLI is not authenticated in test mode (balance livemode=${LIVEMODE})"
docker info > /dev/null 2>&1 || fail "Docker is not running"
"$JAVA" -version 2>&1 | grep -q 'version "21' || fail "JDK 21 not found (set JAVA_HOME)"
for p in "$APP_PORT" "$STUB_PORT" "$DB_PORT"; do
  if port_busy "$p"; then fail "port ${p} is in use"; fi
done
if [ -n "$(docker volume ls -q --filter "name=^${PROJ}_" 2>/dev/null)" ]; then
  fail "a docker volume for compose project ${PROJ} already exists: the database would not be fresh"
fi
pass "privacy gate passed; Stripe balance livemode=false; Docker running; JDK 21; ports ${APP_PORT}, ${STUB_PORT}, ${DB_PORT} free; run id fresh"

# ---------------------------------------------------------------- 2 start
begin start
echo "building the app jar (tests skipped; they run in ./mvnw verify)"
./mvnw -B -q -DskipTests package > "${RUN_DIR}/build.log" 2>&1 || fail "./mvnw package failed (see ${RUN_DIR}/build.log)"
[ -f "$JAR" ] || fail "${JAR} not found after the build"

compose up -d postgres > "${RUN_DIR}/compose.log" 2>&1 || fail "docker compose up failed (see ${RUN_DIR}/compose.log)"
STATE_DB=yes
wait_for 60 dbq "SELECT 1" || fail "PostgreSQL did not accept queries within 60 s"
echo "postgres up (compose project ${PROJ}, port ${DB_PORT}, fresh volume)"

DELIVERY_SECRET="$("$PY" -c 'import secrets; print(secrets.token_hex(32))')"
WHSEC="$(stripe listen --print-secret 2>/dev/null || true)"
[ -n "$WHSEC" ] || fail "could not obtain the webhook signing secret from stripe listen --print-secret"

start_stub
wait_for 60 stub_up || fail "the stub order service did not answer within 60 s (see ${RUN_DIR}/stub.log)"
echo "stub order service up on 127.0.0.1:${STUB_PORT}"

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

stripe listen --forward-to "127.0.0.1:${APP_PORT}/webhooks/stripe" --all-snapshot 2>&1 \
  | "$PY" -u "$TOOLS" redact > "${RUN_DIR}/listen.log" &
LISTEN_PID=$!; LISTEN_PGID="$(pgid_of "$LISTEN_PID")"
wait_for 60 listener_ready || fail "stripe listen did not print Ready within 60 s (see ${RUN_DIR}/listen.log)"
pass "app health UP, stub answers, listener Ready"

# ---------------------------------------------------------------- 3 flows
begin flows
CAPTURE_DIR="$RUN_DIR" scripts/capture/run_flows.sh "$RUN_ID" || fail "scripts/capture/run_flows.sh exited non-zero"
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
  curl -s -o "$3" -w '%{http_code}' -H 'Content-Type: application/json' -H "Stripe-Signature: $2" \
    --data-binary @"$1" "http://127.0.0.1:${APP_PORT}/webhooks/stripe"
}

echo "break a: tampered signature"
before="$(ROWS)"
zeros="$(printf '0%.0s' $(seq 1 64))"
code="$(post "$FIXTURE" "t=$(date +%s),v1=${zeros}" "${RUN_DIR}/break-a.out")"
after="$(ROWS)"
note "${RUN_DIR}/breaks.jsonl" tampered_signature "fixture=${FIXTURE}" "http=${code}" "rows_before=${before}" "rows_after=${after}"
echo "  HTTP ${code}; rows ${before} -> ${after}"

echo "break b: duplicate of a delivered event"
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

echo "break c: order-service outage (flow B1)"
stop_group "$STUB_PGID" "$STUB_PID" "stub order service (outage)"
STUB_PGID=""; STUB_PID=""
STOPPED_MS="$("$PY" "$TOOLS" now-ms)"
B1_PI="$({ stripe post /v1/payment_intents -d amount=2000 -d currency=usd \
  -d "automatic_payment_methods[enabled]=true" -d "automatic_payment_methods[allow_redirects]=never" \
  -d "metadata[turnstile_scope]=one_time" 2>/dev/null || true; } \
  | "$PY" -c 'import json,sys
try: print(json.load(sys.stdin).get("id",""))
except ValueError: print("")')"
[ -n "$B1_PI" ] || fail "B1: could not create the PaymentIntent"
stripe post "/v1/payment_intents/${B1_PI}/confirm" -d payment_method=pm_card_visa > /dev/null 2>&1 || true
B1_STATUS="$({ stripe get "$B1_PI" 2>/dev/null || true; } | "$PY" -c 'import json,sys
try: print(json.load(sys.stdin).get("status",""))
except ValueError: print("")')"
"$PY" -c 'import json,sys; json.dump({"flow":"B1","payment_intent":sys.argv[1],"tagged":True,"outcome":"ok" if sys.argv[2]=="succeeded" else "failed","status":sys.argv[2]}, open(sys.argv[3],"w"), indent=2)' \
  "$B1_PI" "$B1_STATUS" "${RUN_DIR}/b1.json"
echo "  B1 ${B1_PI} status=${B1_STATUS}; waiting (max ${OUTAGE_WAIT_MAX}s) for its first event to fail once"
attempt=0; waited=0
while [ "$waited" -lt "$OUTAGE_WAIT_MAX" ]; do
  attempt="$(dbq "SELECT coalesce(max(attempt), 0) FROM event_queue WHERE purchase_key = '${B1_PI}' AND type = 'payment_intent.created'")"
  [ "${attempt:-0}" -ge 1 ] && break
  sleep 2; waited=$((waited + 2))
done
RESTART_MS="$("$PY" "$TOOLS" now-ms)"
start_stub
wait_for 60 stub_up || fail "the stub did not answer within 60 s after the restart"
note "${RUN_DIR}/breaks.jsonl" outage "payment_intent=${B1_PI}" "stopped_epoch_ms=${STOPPED_MS}" \
  "first_event_attempt=${attempt}" "waited_s=${waited}" "restarted_epoch_ms=${RESTART_MS}"
echo "  first event attempt ${attempt} after ${waited}s; stub restarted"
[ "${attempt:-0}" -ge 1 ] || fail "B1's first event did not reach attempt >= 1 within ${OUTAGE_WAIT_MAX}s"

echo "break d: wrong mode"
WM_ID="evt_honest_wrongmode_$(printf '%s' "$RUN_ID" | tr -c 'A-Za-z0-9' '_')"
"$PY" "$TOOLS" wrong-mode "$FIXTURE" "${RUN_DIR}/break-d-body.json" "$WM_ID"
code="$(post "${RUN_DIR}/break-d-body.json" "$(STRIPE_WEBHOOK_SECRET="$WHSEC" "$PY" "$TOOLS" sign "${RUN_DIR}/break-d-body.json")" "${RUN_DIR}/break-d.out")"
note "${RUN_DIR}/breaks.jsonl" wrong_mode "event_id=${WM_ID}" "http=${code}" "body=$(head -c 80 "${RUN_DIR}/break-d.out")"
echo "  ${WM_ID}: HTTP ${code} ($(head -c 80 "${RUN_DIR}/break-d.out"))"

echo "break e: untagged purchase (F6, created in phase 3); judged in the audit"
pass "break attempts a-d carried out; e is judged from F6's rows"

# ---------------------------------------------------------------- 5 settle
begin settle
waited=0; pending=-1; leased=-1
while [ "$waited" -le "$SETTLE_TIMEOUT" ]; do
  pending="$(dbq "SELECT count(*) FROM event_queue WHERE status = 'pending'")"
  leased="$(dbq "SELECT count(*) FROM purchases WHERE claimed_by IS NOT NULL")"
  [ "$pending" = 0 ] && [ "$leased" = 0 ] && break
  sleep 5; waited=$((waited + 5))
done
settled=false; [ "$pending" = 0 ] && [ "$leased" = 0 ] && settled=true
"$PY" -c 'import json,sys; json.dump({"settled": sys.argv[1]=="true", "pending_left": int(sys.argv[2]), "leased_left": int(sys.argv[3]), "waited_s": int(sys.argv[4]), "timeout_s": int(sys.argv[5])}, open(sys.argv[6],"w"), indent=2)' \
  "$settled" "$pending" "$leased" "$waited" "$SETTLE_TIMEOUT" "${RUN_DIR}/settle.json"
[ "$settled" = true ] || fail "${pending} pending rows and ${leased} leases left after ${SETTLE_TIMEOUT}s"
pass "no pending rows and no leases after ${waited}s"

echo; echo "phases 1-5 done; phases 6-9 (audit, metrics, report, log, stop) run on exit"
