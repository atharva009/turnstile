#!/usr/bin/env python3
"""Summarize one raw capture run (Phase 1, step 4 report).

Usage: python3.12 scripts/capture/capture_summary.py data/private/captures/<run_id>

Prints counts only: events per flow (via manifest.json and the purchase-key
mapping), sig_valid counts, livemode values, flow outcomes, and events whose
purchase key matches no manifest PaymentIntent. Prints no secrets, headers or
payload bodies. Exits 3 if any event has livemode=true.
"""

import collections
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from events import is_preflight, load_manifest, load_raw_captures, pi_to_flow, purchase_key  # noqa: E402


def main(argv):
    if len(argv) != 2:
        print(__doc__)
        return 2
    capture_dir = argv[1]
    records = load_raw_captures(capture_dir)
    manifest = load_manifest(capture_dir)
    flows = pi_to_flow(manifest)

    print("run_id:", manifest["run_id"])
    print("deliveries captured:", len(records))

    sig = collections.Counter(r["sig_valid"] for r in records)
    print("sig_valid: true=%d false=%d" % (sig[True], sig[False]))

    live = collections.Counter(repr(r["event"].get("livemode")) for r in records)
    print("livemode values:", dict(live))

    per_flow = collections.defaultdict(collections.Counter)
    unmatched = []
    preflight = []
    for r in records:
        ev = r["event"]
        if is_preflight(ev, manifest):
            preflight.append(r)
            continue
        field, key = purchase_key(ev)
        flow = flows.get(key) if key else None
        if flow is None:
            unmatched.append((r["seq"], ev.get("id"), ev.get("type"), field, key))
            continue
        per_flow[flow][ev.get("type")] += 1

    print()
    print("Preflight: %d event(s) %s" % (len(preflight), ", ".join(
        "#%04d %s sig_valid=%s" % (r["seq"], r["event"].get("type"), r["sig_valid"])
        for r in preflight)))
    print("  (excluded from per-flow counts and the no-matching-PaymentIntent check)")

    print()
    print("flow outcomes (from manifest):")
    for name in sorted(manifest["flows"]):
        f = manifest["flows"][name]
        print("  %s: %s, tagged=%s, pi=%s, %s" % (
            name, f["outcome"], f["tagged"], f["payment_intent"], f["note"]))

    print()
    print("events per flow:")
    for name in sorted(manifest["flows"]):
        c = per_flow.get(name, collections.Counter())
        print("  %s: %d" % (name, sum(c.values())))
        for t, n in sorted(c.items()):
            print("      %-36s %d" % (t, n))

    print()
    print("events whose purchase key matches no manifest PaymentIntent: %d" % len(unmatched))
    for seq, eid, etype, field, key in unmatched:
        print("  #%04d %s %s key_field=%s key=%s" % (seq, eid, etype, field, key))

    if live.get("True"):
        print("\nLIVEMODE=TRUE EVENT PRESENT: stop.")
        return 3
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
