#!/usr/bin/env python3
"""Export the C5 decision oracle from the audited transition table.

Usage (from the repository root):
    python3.12 scripts/lifecycle/export_oracle.py

Writes data/transitions/decide-oracle.json: for every state in
data/transitions/states.json x every event type in the fixtures of flows
F1-F6 (data/fixtures/stripe/F*/), plus one made-up unknown type, the decision
of a plain table lookup on data/transitions/transitions.csv:
  advance (with next_state), noop, or hold (the pair is not in the table).
Deterministic: states in states.json order, event types sorted, fixed JSON
formatting, so re-running gives the same bytes. The Java differential test
(LifecycleOracleTest) asserts Lifecycle.decide() matches every pair.
Standard library only; Python 3.10+.
"""

import argparse
import glob
import hashlib
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from simulate import STATES_PATH, TABLE_PATH, load_table  # noqa: E402

ORACLE_PATH = os.path.join("data", "transitions", "decide-oracle.json")
FIXTURES_DIR = os.path.join("data", "fixtures", "stripe")
UNKNOWN_TYPE = "turnstile.made_up.unknown_type"  # not a Stripe event type


def fixture_event_types(fixtures_dir=FIXTURES_DIR):
    types = set()
    for path in glob.glob(os.path.join(fixtures_dir, "F[0-9]*", "[0-9][0-9][0-9][0-9].json")):
        with open(path, encoding="utf-8") as fh:
            types.add(json.load(fh)["type"])
    return sorted(types)


def build_oracle(table_path=TABLE_PATH, states_path=STATES_PATH, fixtures_dir=FIXTURES_DIR):
    """The oracle document as a string (exact bytes to write)."""
    table = load_table(table_path)
    with open(states_path, encoding="utf-8") as fh:
        states = list(json.load(fh)["states"])
    with open(table_path, "rb") as fh:
        table_sha = hashlib.sha256(fh.read()).hexdigest()
    types = fixture_event_types(fixtures_dir) + [UNKNOWN_TYPE]
    pairs = []
    for state in states:
        for etype in types:
            row = table.get((state, etype))
            if row is None:
                pairs.append({"state": state, "event_type": etype, "decision": "hold", "next_state": None})
            else:
                after, kind = row
                pairs.append({"state": state, "event_type": etype, "decision": kind,
                              "next_state": after if kind == "advance" else None})
    doc = {
        "generated_by": "python3.12 scripts/lifecycle/export_oracle.py",
        "table": table_path.replace(os.sep, "/"),
        "table_sha256": table_sha,
        "states": states,
        "event_types": types,
        "unknown_type": UNKNOWN_TYPE,
        "pair_count": len(pairs),
        "pairs": pairs,
    }
    return json.dumps(doc, indent=2, sort_keys=False) + "\n"


def main(argv=None):
    parser = argparse.ArgumentParser(description="Export the C5 decision oracle.")
    parser.add_argument("--out", default=ORACLE_PATH)
    args = parser.parse_args(argv)
    text = build_oracle()
    with open(args.out, "w", encoding="utf-8", newline="\n") as fh:
        fh.write(text)
    doc = json.loads(text)
    counts = {}
    for p in doc["pairs"]:
        counts[p["decision"]] = counts.get(p["decision"], 0) + 1
    print("wrote %s: %d pairs (%d states x %d event types); %s" % (
        args.out, doc["pair_count"], len(doc["states"]), len(doc["event_types"]),
        ", ".join("%s %d" % kv for kv in sorted(counts.items()))))
    return 0


if __name__ == "__main__":
    sys.exit(main())
