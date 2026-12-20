#!/usr/bin/env python3
"""Write the honest-run report from one run directory.

Usage (from the repository root; honest_run.sh calls it):
    python3.12 scripts/honest_run/report.py --run-dir data/private/honest-runs/<run_id> \
        --out reports/honest-run-<run_id>.md

Every number comes from a file in the run directory, written during the run by a
command, and the report names the file:
  meta.json              run id, R, ports, start time            (honest_run.sh)
  phases.jsonl           each phase gate: pass/fail and detail   (honest_run.sh)
  db.json                event_queue and purchases rows          (psql export at the end of the run)
  stub-deliveries.jsonl  one line per delivery the stub processed (stub --record-file)
  app.log                the app's log, redacted; "send event=<id> nanos=<n>" lines (worker.sends DEBUG)
  access/*.log           Tomcat access log: "<method> <uri> <status> <microseconds>" per request
  manifest.json          flows F1-F7: PaymentIntent and outcome  (scripts/capture/run_flows.sh)
  b1.json                the outage flow B1's PaymentIntent      (honest_run.sh)
  breaks.jsonl           each break attempt: what was done, what was observed (honest_run.sh)
  settle.json            whether pending rows reached 0 before the timeout (honest_run.sh)
Missing files are reported as missing; nothing is filled in.
Also writes <run-dir>/summary.json for scripts/honest_run/append_honest_log.py.
Standard library only; Python 3.10+.
"""

import argparse
import csv
import glob
import json
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
TABLE = os.path.join(ROOT, "data", "transitions", "transitions.csv")
STATES = os.path.join(ROOT, "data", "transitions", "states.json")

# Expected final purchase state per flow, from docs/FLOWS.md's "Expected Turnstile outcome"
# column, in the audited table's state names. F4 (partial refund) is the coarse
# `refunded` state (D10). B1 is the outage flow: a tagged card payment like F1.
# F6 is untagged: every row rejected 'purchase out of scope', 0 deliveries (E5).
EXPECTED_FINAL = {"F1": "paid", "F2": "paid", "F3": "refunded", "F4": "refunded", "F5": "disputed", "B1": "paid"}
UNTAGGED_FLOW = "F6"
OUT_OF_SCOPE = "purchase out of scope"
WINDOW_NANOS = 1_000_000_000

SEND_LINE = re.compile(r"send event=(\S+) nanos=(-?\d+)")
ACCESS_LINE = re.compile(r"^(\S+) (\S+) (\d{3}) (\d+)\s*$")


# ---------------------------------------------------------------- loading

UNREADABLE = []  # files that exist but do not parse; listed in the report, treated as missing


def _json(path, default=None):
    if not os.path.exists(path):
        return default
    try:
        with open(path, encoding="utf-8") as fh:
            return json.load(fh)
    except (ValueError, OSError):
        UNREADABLE.append(os.path.basename(path))
        return default


def _jsonl(path):
    if not os.path.exists(path):
        return None
    out = []
    with open(path, encoding="utf-8") as fh:
        for line in fh:
            if line.strip():
                try:
                    out.append(json.loads(line))
                except ValueError:
                    UNREADABLE.append("%s (a line)" % os.path.basename(path))
    return out


def load_run(run_dir):
    del UNREADABLE[:]
    d = {"run_dir": run_dir}
    d["meta"] = _json(os.path.join(run_dir, "meta.json"), {})
    d["phases"] = _jsonl(os.path.join(run_dir, "phases.jsonl")) or []
    d["db"] = _json(os.path.join(run_dir, "db.json"))
    d["stub"] = _jsonl(os.path.join(run_dir, "stub-deliveries.jsonl"))
    d["manifest"] = _json(os.path.join(run_dir, "manifest.json"))
    d["b1"] = _json(os.path.join(run_dir, "b1.json"))
    d["breaks"] = _jsonl(os.path.join(run_dir, "breaks.jsonl")) or []
    d["settle"] = _json(os.path.join(run_dir, "settle.json"))
    d["unreadable"] = list(UNREADABLE)
    app_log = os.path.join(run_dir, "app.log")
    d["sends"] = None
    if os.path.exists(app_log):
        with open(app_log, encoding="utf-8", errors="replace") as fh:
            d["sends"] = [(m.group(1), int(m.group(2))) for m in map(SEND_LINE.search, fh) if m]
    access_files = sorted(glob.glob(os.path.join(run_dir, "access", "*.log")))
    d["access"] = None
    if access_files:
        d["access"] = []
        for path in access_files:
            with open(path, encoding="utf-8", errors="replace") as fh:
                for line in fh:
                    m = ACCESS_LINE.match(line)
                    if m:
                        d["access"].append({"method": m.group(1), "uri": m.group(2), "status": int(m.group(3)),
                                            "micros": int(m.group(4))})
    return d


def load_table(table_path=TABLE, states_path=STATES):
    rows = {}
    with open(table_path, encoding="utf-8", newline="") as fh:
        for r in csv.DictReader(fh):
            rows[(r["state_before"], r["event_type"])] = r["state_after"]
    initial = _json(states_path)["initial_state"]
    return rows, initial


# ---------------------------------------------------------------- helpers

def max_per_half_open_second(instants_nanos):
    """Max number of instants in any half-open window [t, t + 1 s); attained at a window starting at an instant."""
    xs = sorted(instants_nanos)
    best, j = 0, 0
    for i in range(len(xs)):
        while j < len(xs) and xs[j] - xs[i] < WINDOW_NANOS:
            j += 1
        best = max(best, j - i)
    return best


def percentile(values, p):
    xs = sorted(values)
    if not xs:
        return None
    rank = max(1, -(-len(xs) * p // 100))  # nearest rank
    return xs[min(len(xs), int(rank)) - 1]


def flow_keys(d):
    keys = {}
    for flow, rec in ((d.get("manifest") or {}).get("flows") or {}).items():
        if rec.get("payment_intent"):
            keys[flow] = rec["payment_intent"]
    if d.get("b1") and d["b1"].get("payment_intent"):
        keys["B1"] = d["b1"]["payment_intent"]
    return keys


def deduped_sequences(stub):
    """Per purchase, the event types in arrival order, first delivery of each event id only."""
    seen, seqs = set(), {}
    for rec in stub or []:
        if rec["event_id"] in seen:
            continue
        seen.add(rec["event_id"])
        seqs.setdefault(rec.get("purchase_key"), []).append((rec["event_id"], rec.get("type")))
    return seqs


def replay(table, initial, types):
    state, illegal = initial, []
    for t in types:
        nxt = table.get((state, t))
        if nxt is None:
            illegal.append("%s in %s" % (t, state))
        else:
            state = nxt
    return state, illegal


def check(name, ok, detail, source):
    return {"name": name, "result": "PASS" if ok else "FAIL", "detail": detail, "source": source}


# ---------------------------------------------------------------- checks

def sends_check(d, R):
    name = "sends per half-open 1-s window <= R"
    sends = d.get("sends")
    if sends is None:
        return check(name, False, ["app.log missing"], "app.log")
    if not sends:
        return check(name, False, ["no 'send event=' lines in app.log: not measured"], "app.log")
    m = max_per_half_open_second([n for _, n in sends])
    return check(name, R is not None and m <= R,
                 ["sends %d (every delivery attempt, failed ones included), max per half-open 1-s window %d, R %s"
                  % (len(sends), m, R)], "app.log")


def plausibility_checks(d, table, initial):
    checks = []
    db, stub = d.get("db"), d.get("stub")
    R = d["meta"].get("rate_R")
    keys = flow_keys(d)
    if db is None:
        return [check("database export", False, ["db.json missing: the database was not exported"], "db.json"),
                sends_check(d, R)]
    events = db.get("events", [])
    purchases = {p["purchase_key"]: p for p in db.get("purchases", [])}
    stub = stub if stub is not None else []

    # 1. final state per flow
    lines, ok = [], True
    for flow, expected in EXPECTED_FINAL.items():
        key = keys.get(flow)
        if key is None:
            ok = False
            lines.append("%s: no PaymentIntent recorded" % flow)
            continue
        actual = purchases.get(key, {}).get("current_state")
        good = actual == expected
        ok &= good
        lines.append("%s (%s): final state %s, expected %s%s" % (flow, key, actual, expected, "" if good else " MISMATCH"))
    key6 = keys.get(UNTAGGED_FLOW)
    if key6 is None:
        ok = False
        lines.append("F6: no PaymentIntent recorded")
    else:
        rows6 = [e for e in events if e.get("purchase_key") == key6]
        rejected6 = [e for e in rows6 if e["status"] == "rejected" and e.get("reason") == OUT_OF_SCOPE]
        delivered6 = [s for s in stub if s.get("purchase_key") == key6]
        good = len(rows6) > 0 and len(rejected6) == len(rows6) and not delivered6
        ok &= good
        lines.append("F6 (%s, untagged): rows %d, rejected '%s' %d, stub deliveries %d%s" % (
            key6, len(rows6), OUT_OF_SCOPE, len(rejected6), len(delivered6), "" if good else " MISMATCH"))
    checks.append(check("final purchase state per flow (docs/FLOWS.md)", ok, lines, "db.json, manifest.json, b1.json"))

    # 2. legal delivery sequences
    lines, ok = [], True
    for key, seq in sorted(deduped_sequences(stub).items(), key=lambda kv: str(kv[0])):
        final, illegal = replay(table, initial, [t for _, t in seq])
        ok &= not illegal
        lines.append("%s: %d deliveries, replayed final %s, illegal steps %d%s" % (
            key, len(seq), final, len(illegal), (": " + "; ".join(illegal[:3])) if illegal else ""))
    if not lines:
        lines.append("no deliveries recorded")
    checks.append(check("every stub delivery sequence is legal (transitions.csv; first delivery of each event id)",
                        ok, lines, "stub-deliveries.jsonl, data/transitions/transitions.csv"))

    # 3. duplicates
    unique = len({s["event_id"] for s in stub})
    checks.append(check("deliveries == unique event ids (duplicate deliveries 0)", len(stub) == unique,
                        ["deliveries %d, unique event ids %d, duplicate deliveries %d" % (len(stub), unique,
                                                                                         len(stub) - unique)],
                        "stub-deliveries.jsonl"))

    # 4. every non-delivered row has a reason
    missing = [e["event_id"] for e in events if e["status"] != "delivered" and not e.get("reason")]
    checks.append(check("every non-delivered row has a reason", not missing,
                        ["non-delivered rows %d, without a reason %d%s" % (
                            sum(1 for e in events if e["status"] != "delivered"), len(missing),
                            (": " + ", ".join(missing[:5])) if missing else "")], "db.json"))

    # 5. delivered rows match the stub
    delivered_db = {e["event_id"] for e in events if e["status"] == "delivered"}
    stub_ids = {s["event_id"] for s in stub}
    checks.append(check("delivered rows in the database == event ids the stub received",
                        delivered_db == stub_ids,
                        ["delivered rows %d, stub event ids %d, delivered but not at the stub %d, at the stub but "
                         "not delivered %d" % (len(delivered_db), len(stub_ids), len(delivered_db - stub_ids),
                                               len(stub_ids - delivered_db))], "db.json, stub-deliveries.jsonl"))

    # 6. sends per window
    checks.append(sends_check(d, R))

    # 7. held rows
    held = [e for e in events if e["status"] == "held"]
    suspect = [e for e in events if e.get("reason") == "unplaceable: machine suspect"]
    lines = ["rows held at the end %d, rows with 'unplaceable: machine suspect' %d" % (len(held), len(suspect))]
    lines += ["held: %s %s (%s) on %s" % (e["event_id"], e["type"], e.get("reason"), e.get("purchase_key"))
              for e in held]
    checks.append(check("no rows left held (held and machine-suspect rows listed)", not held, lines, "db.json"))

    # 8. settled
    pending = [e for e in events if e["status"] == "pending"]
    settle = d.get("settle") or {}
    checks.append(check("settled: no pending rows at the end", not pending,
                        ["pending rows %d; settle wait: %s" % (len(pending), json.dumps(settle) if settle else
                                                               "settle.json missing")],
                        "db.json, settle.json"))
    return checks


def break_checks(d, table, initial):
    by_name = {b["name"]: b for b in d.get("breaks", [])}
    db = d.get("db") or {}
    events = db.get("events", [])
    stub = d.get("stub") or []
    keys = flow_keys(d)
    out = []

    def missing(name, title):
        return check(title, False, ["not run (no record in breaks.jsonl)"], "breaks.jsonl")

    b = by_name.get("tampered_signature")
    title = "a. tampered signature: 400 and 0 new rows"
    out.append(missing("tampered_signature", title) if b is None else check(
        title, b.get("http") == 400 and b.get("rows_after") == b.get("rows_before"),
        ["POSTed %s with a wrong v1 signature: HTTP %s; rows before %s, after %s" % (
            b.get("fixture"), b.get("http"), b.get("rows_before"), b.get("rows_after"))], "breaks.jsonl"))

    b = by_name.get("duplicate")
    title = "b. duplicate: 200 and no second delivery"
    if b is None:
        out.append(missing("duplicate", title))
    else:
        ev = b.get("event_id")
        at_stub = sum(1 for s in stub if s["event_id"] == ev)
        out.append(check(title, b.get("http") == 200 and at_stub == 1 and b.get("rows_after") == b.get("rows_before"),
                         ["re-POSTed delivered event %s, re-signed: HTTP %s (body '%s'); rows before %s, after %s; "
                          "stub deliveries of it at the end %d" % (ev, b.get("http"), b.get("body"),
                                                                    b.get("rows_before"), b.get("rows_after"),
                                                                    at_stub)],
                         "breaks.jsonl, stub-deliveries.jsonl"))

    b = by_name.get("outage")
    title = ("c. stub stopped briefly: failed delivery attempt(s), then delivery after the stub restarted, "
             "in legal order")
    if b is None:
        out.append(missing("outage", title))
    else:
        key = keys.get("B1")
        restart = b.get("restarted_epoch_ms")
        b1 = [s for s in stub if key and s.get("purchase_key") == key]
        after = [s for s in b1 if restart is not None and s["arrival_epoch_ms"] >= restart]
        before = [s for s in b1 if restart is not None and s["arrival_epoch_ms"] < restart]
        final, illegal = replay(table, initial, [t for _, t in deduped_sequences(b1).get(key, [])])
        rows = [e for e in events if key and e.get("purchase_key") == key]
        ok = (key is not None and (b.get("first_event_attempt") or 0) >= 1 and b1 and rows and not before
              and len(after) == len(b1) and not illegal and final == EXPECTED_FINAL["B1"]
              and all(e["status"] == "delivered" for e in rows))
        stopped = b.get("stopped_epoch_ms")
        down_s = ("%.1f s" % ((restart - stopped) / 1000.0)) if stopped is not None and restart is not None \
            else "not recorded"
        out.append(check(title, bool(ok), [
            "stub stopped for %s; B1 %s created while it was stopped; B1's first event had %s failed delivery "
            "attempt(s) before the restart (stopped_epoch_ms to restarted_epoch_ms); this is a short stop, not a "
            "sustained outage" % (down_s, key, b.get("first_event_attempt")),
            "B1 deliveries %d, before the restart %d, after %d; replayed final %s, illegal steps %d; B1 rows %d, "
            "delivered %d" % (len(b1), len(before), len(after), final, len(illegal), len(rows),
                              sum(1 for e in rows if e["status"] == "delivered"))],
            "breaks.jsonl, stub-deliveries.jsonl, db.json"))

    b = by_name.get("wrong_mode")
    title = "d. wrong mode: a 'wrong mode' row and no delivery"
    if b is None:
        out.append(missing("wrong_mode", title))
    else:
        ev = b.get("event_id")
        row = next((e for e in events if e["event_id"] == ev), None)
        at_stub = sum(1 for s in stub if s["event_id"] == ev)
        ok = b.get("http") == 200 and row is not None and row["status"] == "rejected" \
            and row.get("reason") == "wrong mode" and at_stub == 0
        out.append(check(title, ok, ["POSTed %s with livemode=true, re-signed: HTTP %s; row %s; stub deliveries %d" % (
            ev, b.get("http"), "missing" if row is None else "%s / %s" % (row["status"], row.get("reason")), at_stub)],
            "breaks.jsonl, db.json, stub-deliveries.jsonl"))

    key6 = keys.get(UNTAGGED_FLOW)
    title = "e. untagged purchase (F6): every row rejected 'purchase out of scope', 0 deliveries"
    if key6 is None:
        out.append(check(title, False, ["F6 has no PaymentIntent in manifest.json"], "manifest.json"))
    else:
        rows6 = [e for e in events if e.get("purchase_key") == key6]
        rej = sum(1 for e in rows6 if e["status"] == "rejected" and e.get("reason") == OUT_OF_SCOPE)
        dl = sum(1 for s in stub if s.get("purchase_key") == key6)
        out.append(check(title, bool(rows6) and rej == len(rows6) and dl == 0,
                         ["F6 %s: rows %d, rejected '%s' %d, stub deliveries %d" % (key6, len(rows6), OUT_OF_SCOPE,
                                                                                      rej, dl)],
                         "db.json, stub-deliveries.jsonl, manifest.json"))
    return out


def metrics(d):
    db = d.get("db") or {}
    events = db.get("events", [])
    stub = d.get("stub") or []
    m = {}
    m["events received (rows)"] = len(events) if d.get("db") is not None else "not measured (db.json missing)"
    m["delivered"] = sum(1 for e in events if e["status"] == "delivered")
    rejected = {}
    for e in events:
        if e["status"] == "rejected":
            rejected[e.get("reason")] = rejected.get(e.get("reason"), 0) + 1
    m["rejected, by reason"] = rejected or {}
    m["held"] = sum(1 for e in events if e["status"] == "held")
    m["pending"] = sum(1 for e in events if e["status"] == "pending")
    m["rows with reason 'order service unreachable'"] = sum(1 for e in events
                                                            if e.get("reason") == "order service unreachable")
    access = d.get("access")
    webhook = [a for a in (access or []) if a["method"] == "POST" and a["uri"].startswith("/webhooks/stripe")]
    if access is None:
        m["duplicates suppressed at ingest"] = "not measured (access log missing)"
        m["ack latency"] = "not measured (access log missing)"
    else:
        ok200 = sum(1 for a in webhook if a["status"] == 200)
        m["webhook POSTs"] = len(webhook)
        m["webhook POSTs by status"] = {str(s): sum(1 for a in webhook if a["status"] == s)
                                        for s in sorted({a["status"] for a in webhook})}
        m["duplicates suppressed at ingest (200 responses - rows)"] = (
            ok200 - len(events) if d.get("db") is not None else "not measured (db.json missing)")
        micros = [a["micros"] for a in webhook]
        if micros:
            m["ack latency p50 ms (app's own timing, Tomcat access log)"] = round(percentile(micros, 50) / 1000, 1)
            m["ack latency p99 ms (app's own timing, Tomcat access log)"] = round(percentile(micros, 99) / 1000, 1)
        else:
            m["ack latency"] = "not measured (no webhook POSTs in the access log)"
    m["stub deliveries"] = len(stub)
    m["stub duplicate deliveries"] = len(stub) - len({s["event_id"] for s in stub})
    sends = d.get("sends")
    m["max sends per half-open 1-s window"] = (max_per_half_open_second([n for _, n in sends]) if sends
                                               else "not measured (no send lines in app.log)")
    m["max stub arrivals per half-open 1-s window (receiver side, reported only)"] = (
        max_per_half_open_second([s["arrival_epoch_ms"] * 1_000_000 for s in stub]) if stub else 0)
    return m


COULD_NOT_KNOW = [
    ("Business correctness at the order service. The stub records deliveries and applies an idempotent "
     "side effect by event id; it does not model orders, fulfilment or refunds. Whether a real order service "
     "dedups by X-Stripe-Event-Id and treats noop deliveries as stale is not tested here.",
     "card: Contract violation (D15); Lease lost"),
    ("Flows this run did not create: 3D Secure (F7, skipped), a decline with no retry, Checkout Sessions, "
     "refund and dispute on the same charge, a second refund on a live purchase.",
     "card: Known limitation: decline with no retry (D11); Known limitation: refund and dispute together (D17)"),
    ("Stripe behaviour beyond this run's events: other event types, other API versions, delivery orderings "
     "and retry timings that did not occur here, and live-mode behaviour (this run is test mode only).",
     "card: Known limitation: verified body that is not a usable event (D24); Signature secret misconfigured"),
    ("The order service's capacity. R = 20 and T = 2 s are placeholders (D30); the stub accepts everything "
     "quickly, so this run does not show what a real order service can absorb.",
     "card: Known limitation: R and T are placeholders (D30); Known limitation: receiver-side rate"),
    ("Long outages and H. The stub is stopped for a few seconds, long enough for one failed delivery attempt; "
     "retries capped at 5 minutes, the 'order service unreachable' threshold (attempt 8) and the H sweeper (1 h) "
     "are not reached.",
     "card: Order service down (D3, D19)"),
    ("Durability on this laptop: one PostgreSQL container, no backups, no restore drill.",
     "card: Database unavailable"),
]


def render(d, plaus, breaks, mets, overall):
    meta = d["meta"]
    out = ["# Honest run %s" % meta.get("run_id", "?"), ""]
    out += ["Generated by `python3.12 scripts/honest_run/report.py` from `%s` (written during the run by "
            "`scripts/honest_run/honest_run.sh %s`). Every number below names the file it comes from; "
            "nothing is entered by hand." % (d["run_dir"], meta.get("run_id", "<run_id>")), ""]
    out += ["- Overall: **%s**" % overall,
            "- Termination: %s; last phase reached: %s (meta.json)" % (meta.get("termination", "not recorded"),
                                                                        meta.get("last_phase", "not recorded")),
            "- Stripe mode: %s" % ("test (checked in preflight: balance livemode=false)"
                                    if any(p.get("phase") == "preflight" and p.get("status") == "pass"
                                           for p in d["phases"]) else "not confirmed (preflight did not pass)"),
            "- R: %s sends per second; rate margin %s" % (meta.get("rate_R"), meta.get("rate_margin")),
            "- Started: %s; finished: %s" % (meta.get("started_at"), meta.get("finished_at", "not recorded")),
            "- Laptop run: timings depend on this machine and network."]
    if d.get("unreadable"):
        out.append("- Unreadable files (treated as missing): %s" % ", ".join(d["unreadable"]))
    out.append("")
    out += ["## Phase gates (phases.jsonl)", ""]
    if not d["phases"]:
        out.append("- no phase recorded")
    for p in d["phases"]:
        out.append("- %s: **%s** %s" % (p.get("phase"), p.get("status", "?").upper(), p.get("detail", "")))
    out.append("")
    out += ["## Flows (manifest.json, b1.json)", ""]
    keys = flow_keys(d)
    for flow, rec in sorted(((d.get("manifest") or {}).get("flows") or {}).items()):
        out.append("- %s: %s, outcome %s (%s)" % (flow, rec.get("payment_intent"), rec.get("outcome"),
                                                   rec.get("note")))
    if "B1" in keys:
        out.append("- B1 (created while the stub was stopped): %s, outcome %s" % (keys["B1"],
                                                                               (d.get("b1") or {}).get("outcome")))
    if not keys:
        out.append("- no flows recorded")
    out.append("")
    for title, cs in (("## Break attempts", breaks), ("## Plausibility audit", plaus)):
        out += [title, ""]
        for c in cs:
            out.append("- **%s** %s (source: %s)" % (c["result"], c["name"], c["source"]))
            for line in c["detail"]:
                out.append("  - %s" % line)
        out.append("")
    out += ["## Metric readout", "",
            "Sources: db.json, stub-deliveries.jsonl, app.log (send lines), access/*.log (Tomcat access log). "
            "Windows are half-open, [t, t + 1 s), for any t. Stub-side counts include latency after the send, "
            "which Turnstile cannot control (D31); they are reported, not checked.", ""]
    for k, v in mets.items():
        out.append("- %s: %s" % (k, json.dumps(v) if isinstance(v, dict) else v))
    out.append("")
    out += ["## What the machine could not know", "",
            "_Draft: for Atharva to review and edit._", "",
            "This run cannot establish the following. Each item names the card failure mode it relates to.", ""]
    for text, ref in COULD_NOT_KNOW:
        out.append("- %s (%s)" % (text, ref))
    out.append("")
    return "\n".join(out)


def build(run_dir):
    d = load_run(run_dir)
    table, initial = load_table()
    plaus = plausibility_checks(d, table, initial)
    breaks = break_checks(d, table, initial)
    mets = metrics(d)
    phases_ok = bool(d["phases"]) and all(p.get("status") == "pass" for p in d["phases"])
    checks_ok = all(c["result"] == "PASS" for c in plaus + breaks)
    termination = d["meta"].get("termination", "not recorded")
    if termination.startswith(("interrupted", "killed")):
        overall = "INTERRUPTED"
    elif phases_ok and checks_ok and termination == "completed":
        overall = "PASS"
    else:
        overall = "FAIL"
    summary = {"run_id": d["meta"].get("run_id"), "overall": overall, "termination": termination,
               "last_phase": d["meta"].get("last_phase", "not recorded"),
               "phases": [{"phase": p.get("phase"), "status": p.get("status")} for p in d["phases"]],
               "checks": [{"name": c["name"], "result": c["result"]} for c in breaks + plaus],
               "metrics": mets}
    return render(d, plaus, breaks, mets, overall), summary


def main(argv=None):
    parser = argparse.ArgumentParser(description="Write the honest-run report from a run directory.")
    parser.add_argument("--run-dir", required=True)
    parser.add_argument("--out", required=True)
    args = parser.parse_args(argv)
    text, summary = build(args.run_dir)
    with open(args.out, "w", encoding="utf-8") as fh:
        fh.write(text)
    with open(os.path.join(args.run_dir, "summary.json"), "w", encoding="utf-8") as fh:
        json.dump(summary, fh, indent=2)
        fh.write("\n")
    print("report: %s (overall %s)" % (args.out, summary["overall"]))
    return 0


if __name__ == "__main__":
    sys.exit(main())
