#!/usr/bin/env bash
# One Stripe test-mode capture run: starts the capture server, starts
# `stripe listen --all-snapshot` forwarding to it, proves the path works with
# one preflight event, runs the flow driver, then stops both processes.
#
# Usage: scripts/capture/capture.sh [run_id]     (from the repository root)
# Needs network and a Stripe CLI login to a test-mode sandbox.
#
# The signing secret comes from a separate `stripe listen --print-secret`
# call into STRIPE_CAPTURE_SECRET, is passed only to the capture server, and
# is never printed. The listener prints the secret in its ready line, so its
# output goes through a redactor before it reaches listen.log.
#
# Every wait in this script is bounded.

set -euo pipefail
set -m  # job control: each background job gets its own process group and
        # does not inherit an ignored SIGINT

RUN_ID="${1:-$(date -u +%Y%m%dT%H%M%SZ)}"
PORT="${CAPTURE_PORT:-48711}"
PY="${PYTHON:-python3.12}"
CAPTURE_DIR="data/private/captures/${RUN_ID}"
export STRIPE_NO_AUTO_UPDATE=1

if [ -e "$CAPTURE_DIR" ]; then
  echo "capture dir already exists: $CAPTURE_DIR" >&2
  exit 2
fi

# Test mode only: a read-only call must report livemode=false.
LIVEMODE="$(stripe get /v1/balance 2>/dev/null | "$PY" -c '
import json, sys
try: print(json.load(sys.stdin).get("livemode"))
except ValueError: print("unknown")')"
if [ "$LIVEMODE" != "False" ]; then
  echo "Stripe CLI is not authenticated in test mode (balance livemode=$LIVEMODE)" >&2
  exit 2
fi

mkdir -p "$CAPTURE_DIR"

SERVER_PID=""
LISTEN_PGID=""
LISTEN_PID=""

stop_group() { # stop_group <pgid> <pid> <label>
  # SIGTERM to the group, up to 10 s, then SIGKILL. Then collects the exit
  # status of <pid> (the group is gone, so the wait returns at once) and
  # records it as an expected shutdown; the shell's own job-status message
  # for this deliberate stop is discarded.
  local g="$1" pid="$2" label="$3" i st
  if kill -TERM -- "-$g" 2>/dev/null; then
    for i in $(seq 1 10); do
      kill -0 -- "-$g" 2>/dev/null || break
      sleep 1
    done
    if kill -0 -- "-$g" 2>/dev/null; then
      kill -KILL -- "-$g" 2>/dev/null || true
      sleep 1
    fi
  fi
  if kill -0 -- "-$g" 2>/dev/null; then
    echo "${label}: still running after SIGKILL (pgid $g)" >&2
    return 0
  fi
  st=0
  wait "$pid" 2>/dev/null || st=$?
  echo "${label}: stopped by this script (exit status ${st}; expected shutdown)"
}

write_diag() { # write_diag <reason>  saves process and port state before cleanup
  {
    echo "reason: $1"
    echo "time: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "port: 127.0.0.1:${PORT}"
    echo "--- lsof (listening and connected sockets on the port)"
    lsof -nP -iTCP:"${PORT}" 2>&1 || echo "(lsof found nothing or failed)"
    echo "--- capture server (pid/pgid ${SERVER_PID:-none}) and listener (pgid ${LISTEN_PGID:-none}) processes"
    ps -ax -o pid,pgid,stat,etime,command \
      | awk -v s="${SERVER_PID:-x}" -v g="${LISTEN_PGID:-x}" 'NR==1 || $2==s || $2==g'
    echo "--- server.log"
    cat "${CAPTURE_DIR}/server.log" 2>&1
    echo "--- listen.log (last 20 lines, already redacted)"
    tail -n 20 "${CAPTURE_DIR}/listen.log" 2>&1
  } > "${CAPTURE_DIR}/diag.txt"
  echo "diagnostics written: ${CAPTURE_DIR}/diag.txt" >&2
}

cleanup() {
  set +m  # no asynchronous job-status messages during a deliberate stop
  if [ -n "$LISTEN_PGID" ]; then stop_group "$LISTEN_PGID" "$LISTEN_PID" "listener"; fi
  if [ -n "$SERVER_PID" ]; then stop_group "$SERVER_PID" "$SERVER_PID" "capture server"; fi
  echo "listener and capture server stopped"
}
trap cleanup EXIT

STRIPE_CAPTURE_SECRET="$(stripe listen --print-secret 2>/dev/null)"
export STRIPE_CAPTURE_SECRET
if [ -z "$STRIPE_CAPTURE_SECRET" ]; then
  echo "could not obtain the listen signing secret" >&2
  exit 2
fi

"$PY" -u scripts/capture/capture_server.py --port "$PORT" --run-id "$RUN_ID" \
  > "${CAPTURE_DIR}/server.log" 2>&1 &
SERVER_PID=$!   # with job control, a single-process job's pgid is its pid
unset STRIPE_CAPTURE_SECRET   # nothing after this point needs it

REDACT='import re, sys
for line in sys.stdin:
    sys.stdout.write(re.sub(r"whsec_[A-Za-z0-9]+", "whsec_<redacted>", line)); sys.stdout.flush()'
stripe listen --forward-to "127.0.0.1:${PORT}" --all-snapshot 2>&1 \
  | "$PY" -u -c "$REDACT" > "${CAPTURE_DIR}/listen.log" &
LISTEN_PID=$!   # last process of the listener pipeline (the redactor)
LISTEN_PGID="$(ps -o pgid= -p "$LISTEN_PID" | tr -d ' ')"

# Ready check: up to 60 s for "Ready" in listen.log while the listener lives.
ready=no
for _ in $(seq 1 60); do
  if grep -q "Ready" "${CAPTURE_DIR}/listen.log" 2>/dev/null; then ready=yes; break; fi
  if ! kill -0 -- "-$LISTEN_PGID" 2>/dev/null; then break; fi
  sleep 1
done
if [ "$ready" != yes ]; then
  echo "stripe listen is not ready; listen.log:" >&2
  sed -E 's/whsec_[A-Za-z0-9]+/whsec_<redacted>/g' "${CAPTURE_DIR}/listen.log" >&2
  exit 3
fi
echo "listener ready; run_id=${RUN_ID}"

# Probe: a bare TCP connect (no HTTP request, so the server writes no capture
# file) proves the capture server accepts connections at this moment.
if command -v nc >/dev/null 2>&1; then
  if nc -z -w 5 127.0.0.1 "$PORT"; then
    echo "probe: capture server accepts TCP connections on 127.0.0.1:${PORT}"
  else
    echo "probe: TCP connect to 127.0.0.1:${PORT} failed" >&2
    write_diag "TCP probe to the capture server failed"
    exit 5
  fi
else
  echo "probe: nc not found; skipped"
fi

# Preflight: one bare Customer (no name, email or other details) emits
# customer.created; it must be captured with sig_valid=true within 30 s.
PREFLIGHT_CUSTOMER="$(stripe post /v1/customers -d "metadata[turnstile_preflight]=1" 2>/dev/null \
  | "$PY" -c 'import json, sys; print(json.load(sys.stdin).get("id", ""))')"
if [ -z "$PREFLIGHT_CUSTOMER" ]; then
  echo "preflight: could not create the customer" >&2
  exit 4
fi
PREFLIGHT_FILE=""
for _ in $(seq 1 30); do
  PREFLIGHT_FILE="$("$PY" - "$CAPTURE_DIR" "$PREFLIGHT_CUSTOMER" <<'PYEOF'
import base64, glob, json, os, sys
d, cus = sys.argv[1], sys.argv[2]
for p in sorted(glob.glob(os.path.join(d, "[0-9][0-9][0-9][0-9].json"))):
    r = json.load(open(p, encoding="utf-8"))
    ev = json.loads(base64.b64decode(r["raw_body_b64"]))
    if (ev.get("type") == "customer.created"
            and ev.get("data", {}).get("object", {}).get("id") == cus
            and r.get("sig_valid") is True):
        print(os.path.basename(p)); break
PYEOF
)"
  [ -n "$PREFLIGHT_FILE" ] && break
  sleep 1
done
if [ -z "$PREFLIGHT_FILE" ]; then
  echo "preflight: customer.created not captured with sig_valid=true within 30 s" >&2
  write_diag "preflight customer.created not captured with sig_valid=true within 30 s"
  exit 4
fi
echo "preflight ok: customer.created captured in ${PREFLIGHT_FILE} with sig_valid=true"

PREFLIGHT_CUSTOMER="$PREFLIGHT_CUSTOMER" PREFLIGHT_FILE="$PREFLIGHT_FILE" \
  scripts/capture/run_flows.sh "$RUN_ID"
echo "capture finished: ${CAPTURE_DIR}"
