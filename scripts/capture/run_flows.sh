#!/usr/bin/env bash
# Drives the Stripe test-mode flows listed in docs/FLOWS.md through Stripe CLI
# API calls and writes data/private/captures/<run_id>/manifest.json.
#
# Usage: scripts/capture/run_flows.sh <run_id>
#
# Test mode only: no --live flag is ever passed (stripe post defaults to the
# sandbox key; see `stripe post --help`). Responses are parsed for ids and
# statuses only and are never printed whole (they contain client_secret).
#
# Test PaymentMethods (https://docs.stripe.com/testing):
#   pm_card_visa                 success
#   pm_card_visa_chargeDeclined  generic decline (card_declined / generic_decline)
#   pm_card_createDispute        charge succeeds, then disputed as fraudulent
# F7 (3D Secure) is skipped: pm_card_threeDSecure2Required needs the
# authentication step completed by a client front end, which this driver lacks.

set -euo pipefail

RUN_ID="${1:?usage: run_flows.sh <run_id>}"
PY="${PYTHON:-python3.12}"
# CAPTURE_DIR may be set by the caller (the honest run writes its manifest under
# data/private/honest-runs/<run_id>/); the capture run uses the default.
CAPTURE_DIR="${CAPTURE_DIR:-data/private/captures/${RUN_ID}}"
FLOW_LINES="${CAPTURE_DIR}/.manifest-lines.jsonl"
export STRIPE_NO_AUTO_UPDATE=1

# Waits. Stripe CLI forwards events as they are generated; FLOW_WAIT gives the
# events of one flow time to arrive before the next flow starts. A dispute
# from pm_card_createDispute is created after the payment, not during it, so
# F5 polls the disputes list (DISPUTE_POLL_MAX seconds at most) and then waits
# FLOW_WAIT again for the dispute events. FINAL_WAIT catches stragglers.
FLOW_WAIT="${FLOW_WAIT:-15}"
DISPUTE_POLL_MAX="${DISPUTE_POLL_MAX:-300}"
FINAL_WAIT="${FINAL_WAIT:-45}"
AMOUNT=2000
PARTIAL_REFUND=500

mkdir -p "$CAPTURE_DIR"
: > "$FLOW_LINES"

field() { # field <dotted.path>  reads JSON on stdin, prints the value or ""
  "$PY" -c '
import json, sys
try:
    d = json.load(sys.stdin)
except ValueError:
    print(""); sys.exit(0)
for k in sys.argv[1].split("."):
    d = d.get(k) if isinstance(d, dict) else None
print("" if d is None else d)' "$1"
}

record() { # record <flow> <pi> <tagged> <outcome> <note>
  "$PY" -c '
import json, sys
f, pi, tagged, outcome, note = sys.argv[1:6]
print(json.dumps({"flow": f, "payment_intent": pi or None, "tagged": tagged == "yes",
                  "outcome": outcome, "note": note}))' "$@" >> "$FLOW_LINES"
}

create_pi() { # create_pi <tagged yes|no>  prints the PaymentIntent id
  local args=(-d "amount=${AMOUNT}" -d currency=usd
              -d "automatic_payment_methods[enabled]=true"
              -d "automatic_payment_methods[allow_redirects]=never")
  if [ "$1" = yes ]; then
    args+=(-d "metadata[turnstile_scope]=one_time")
  fi
  { stripe post /v1/payment_intents "${args[@]}" 2>/dev/null || true; } | field id
}

confirm_pi() { # confirm_pi <pi> <payment_method>  prints the resulting status
  stripe post "/v1/payment_intents/$1/confirm" -d "payment_method=$2" >/dev/null 2>&1 || true
  { stripe get "$1" 2>/dev/null || true; } | field status
}

refund() { # refund <pi> [amount]  prints the refund status
  local args=(-d "payment_intent=$1")
  if [ $# -ge 2 ]; then args+=(-d "amount=$2"); fi
  { stripe post /v1/refunds "${args[@]}" 2>/dev/null || true; } | field status
}

simple_success() { # simple_success <flow> <tagged>
  local flow="$1" tagged="$2" pi status
  pi="$(create_pi "$tagged")"
  if [ -z "$pi" ]; then echo "$flow: create returned no id" >&2; return 1; fi
  status="$(confirm_pi "$pi" pm_card_visa)"
  echo "$flow: $pi status=$status" >&2
  echo "$pi"
  [ "$status" = succeeded ]
}

echo "run $RUN_ID: F1"
if pi="$(simple_success F1 yes)"; then record F1 "$pi" yes ok "confirmed with pm_card_visa"; else record F1 "${pi:-}" yes failed "PaymentIntent did not reach succeeded"; fi
sleep "$FLOW_WAIT"

echo "run $RUN_ID: F2"
pi="$(create_pi yes)"
if [ -n "$pi" ]; then
  s1="$(confirm_pi "$pi" pm_card_visa_chargeDeclined)"
  echo "F2: $pi after decline status=$s1"
  s2="$(confirm_pi "$pi" pm_card_visa)"
  echo "F2: $pi after retry status=$s2"
  if [ "$s1" = requires_payment_method ] && [ "$s2" = succeeded ]; then
    record F2 "$pi" yes ok "declined (status $s1), retried on the same PaymentIntent (status $s2)"
  else
    record F2 "$pi" yes failed "after decline status $s1, after retry status $s2"
  fi
else
  record F2 "" yes failed "create returned no id"
fi
sleep "$FLOW_WAIT"

echo "run $RUN_ID: F3"
if pi="$(simple_success F3 yes)"; then
  sleep 3
  r="$(refund "$pi")"
  echo "F3: full refund status=$r"
  record F3 "$pi" yes "$([ -n "$r" ] && echo ok || echo failed)" "full refund, refund status $r"
else
  record F3 "${pi:-}" yes failed "payment did not succeed; no refund made"
fi
sleep "$FLOW_WAIT"

echo "run $RUN_ID: F4"
if pi="$(simple_success F4 yes)"; then
  sleep 3
  r="$(refund "$pi" "$PARTIAL_REFUND")"
  echo "F4: partial refund ($PARTIAL_REFUND of $AMOUNT) status=$r"
  record F4 "$pi" yes "$([ -n "$r" ] && echo ok || echo failed)" "partial refund of $PARTIAL_REFUND of $AMOUNT, refund status $r"
else
  record F4 "${pi:-}" yes failed "payment did not succeed; no refund made"
fi
sleep "$FLOW_WAIT"

echo "run $RUN_ID: F5"
pi="$(create_pi yes)"
if [ -n "$pi" ]; then
  s="$(confirm_pi "$pi" pm_card_createDispute)"
  echo "F5: $pi status=$s; polling for a dispute (max ${DISPUTE_POLL_MAX}s)"
  waited=0; dispute=""
  while [ "$waited" -lt "$DISPUTE_POLL_MAX" ]; do
    dispute="$({ stripe get /v1/disputes -d "payment_intent=$pi" 2>/dev/null || true; } | "$PY" -c '
import json, sys
try: d = json.load(sys.stdin)
except ValueError: d = {}
items = d.get("data") or []
print(items[0]["id"] if items else "")')"
    [ -n "$dispute" ] && break
    sleep 10; waited=$((waited + 10))
  done
  echo "F5: dispute found after ~${waited}s: $([ -n "$dispute" ] && echo yes || echo no)"
  if [ "$s" = succeeded ] && [ -n "$dispute" ]; then
    record F5 "$pi" yes ok "pm_card_createDispute; dispute seen by polling after about ${waited}s"
  else
    record F5 "$pi" yes failed "status $s; dispute seen: $([ -n "$dispute" ] && echo yes || echo no) after ${waited}s"
  fi
else
  record F5 "" yes failed "create returned no id"
fi
sleep "$FLOW_WAIT"

echo "run $RUN_ID: F6 (untagged)"
if pi="$(simple_success F6 no)"; then record F6 "$pi" no ok "no turnstile_scope metadata; confirmed with pm_card_visa"; else record F6 "${pi:-}" no failed "PaymentIntent did not reach succeeded"; fi

record F7 "" yes skipped "optional 3D Secure flow; completing authentication needs a client front end or browser step"
echo "run $RUN_ID: F7 skipped (needs a browser or client authentication step)"

echo "final wait ${FINAL_WAIT}s for late events"
sleep "$FINAL_WAIT"

"$PY" -c '
import json, sys
run_id, lines_path, out_path, cus, cus_file = sys.argv[1:6]
flows = [json.loads(l) for l in open(lines_path, encoding="utf-8") if l.strip()]
manifest = {"run_id": run_id,
            "preflight": ({"event_type": "customer.created", "object_id": cus,
                           "capture_file": cus_file} if cus else None),
            "flows": {f["flow"]: f for f in flows}}
with open(out_path, "w", encoding="utf-8") as fh:
    json.dump(manifest, fh, indent=2); fh.write("\n")
' "$RUN_ID" "$FLOW_LINES" "${CAPTURE_DIR}/manifest.json" "${PREFLIGHT_CUSTOMER:-}" "${PREFLIGHT_FILE:-}"
rm -f "$FLOW_LINES"
echo "manifest written: ${CAPTURE_DIR}/manifest.json"
