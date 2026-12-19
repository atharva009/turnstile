#!/usr/bin/env python3
"""Verification checks behind the Step 21 audit decisions C, D, E, F and L.

Usage (from the repository root):
    python3.12 scripts/lifecycle/audit_checks.py [--out docs/evidence/AUDIT-CHECKS.md]

Offline. Reads data/transitions/transitions.candidate.csv,
data/transitions/states.json, data/fixtures/stripe/sequences.json and the
fixture files, and writes docs/evidence/AUDIT-CHECKS.md:
  C  charge.updated across every ordering of F2-F5: held at least once, held
     while the state was created or payment_failed, still held at the end
  D  refund.created, refund.updated, charge.refund.updated arriving before
     charge.refunded in every ordering of F3 and F4: how many, how many were
     held and then delivered as a noop in refunded, how many still held at the end
  E  the same for charge.dispute.funds_withdrawn before charge.dispute.created (F5)
  F  every ordering of F2, split by which decline event comes first: final
     state and held count at the end
  L  secret-shaped values in every JSON file under data/fixtures/
Standard library only; Python 3.10+.
"""

import argparse
import collections
import itertools
import math
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from simulate import CANDIDATE_PATH, load_flow_events, load_initial_state, load_table, simulate  # noqa: E402

# The Step 21 audit examined the candidate, so these checks read it explicitly.
TABLE_PATH = CANDIDATE_PATH

OUT_PATH = os.path.join("docs", "evidence", "AUDIT-CHECKS.md")
FIXTURES_DIR = os.path.join("data", "fixtures")
COMMAND = "python3.12 scripts/lifecycle/audit_checks.py"

SECRET_SHAPES = (
    ("Stripe key `sk_`/`rk_`/`pk_` + `live_`/`test_`", re.compile(r"(sk|rk|pk)_(live|test)_[A-Za-z0-9]+")),
    ("webhook secret `whsec_...`", re.compile(r"whsec_[A-Za-z0-9]+")),
    ("client secret pattern `_secret_...`", re.compile(r"_secret_[A-Za-z0-9]+")),
    ("email address", re.compile(r"[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}")),
    ("`acct_` id", re.compile(r"acct_[A-Za-z0-9]+")),
)


def check_c(table, initial, events_by_flow):
    out = {}
    for flow in ("F2", "F3", "F4", "F5"):
        total = held_once = held_in_cpf = left_held = left_in_cpf = 0
        for order in itertools.permutations(events_by_flow[flow]):
            total += 1
            res = simulate(table, initial, order)
            for k, e in enumerate(order):
                if e.type != "charge.updated":
                    continue
                state = simulate(table, initial, order[:k]).final_state
                if (state, e.type) not in table:
                    held_once += 1
                    if state in ("created", "payment_failed"):
                        held_in_cpf += 1
            if any(h.type == "charge.updated" for h in res.held):
                left_held += 1
                if res.final_state in ("created", "payment_failed"):
                    left_in_cpf += 1
        out[flow] = {"orderings": total, "held_at_least_once": held_once,
                     "held_in_created_or_payment_failed": held_in_cpf,
                     "still_held_at_end": left_held, "still_held_at_end_in_created_or_payment_failed": left_in_cpf}
    return out


def _early_arrival(table, initial, events, early_type, predecessor, landing_state):
    before = released_noop = still_held = 0
    for order in itertools.permutations(events):
        types = [e.type for e in order]
        if types.index(early_type) > types.index(predecessor):
            continue
        before += 1
        res = simulate(table, initial, order)
        d = [x for x in res.deliveries if x.type == early_type]
        if d and d[0].released and d[0].kind == "noop" and d[0].state_before == landing_state:
            released_noop += 1
        if any(h.type == early_type for h in res.held):
            still_held += 1
    total = math.factorial(len(events))
    return {"orderings": total, "arrives_before": before, "released_then_noop": released_noop,
            "still_held_at_end": still_held}


def check_d(table, initial, events_by_flow):
    return {(t, f): _early_arrival(table, initial, events_by_flow[f], t, "charge.refunded", "refunded")
            for t in ("refund.created", "refund.updated", "charge.refund.updated") for f in ("F3", "F4")}


def check_e(table, initial, events_by_flow):
    return _early_arrival(table, initial, events_by_flow["F5"], "charge.dispute.funds_withdrawn",
                          "charge.dispute.created", "disputed")


def check_f(table, initial, events_by_flow):
    out = collections.OrderedDict()
    for first in ("payment_intent.payment_failed", "charge.failed"):
        out[first] = collections.Counter()
    for order in itertools.permutations(events_by_flow["F2"]):
        types = [e.type for e in order]
        first = ("payment_intent.payment_failed"
                 if types.index("payment_intent.payment_failed") < types.index("charge.failed") else "charge.failed")
        res = simulate(table, initial, order)
        c = out[first]
        c["orderings"] += 1
        c["final=" + res.final_state] += 1
        c["held_at_end=%d" % len(res.held)] += 1
    return out


def check_l(fixtures_dir=FIXTURES_DIR):
    counts = collections.Counter()
    files = 0
    client_secret_values = collections.Counter()
    for dirpath, _, names in os.walk(fixtures_dir):
        for name in names:
            if not name.endswith(".json"):
                continue
            files += 1
            with open(os.path.join(dirpath, name), encoding="utf-8") as fh:
                text = fh.read()
            for label, rx in SECRET_SHAPES:
                counts[label] += len(rx.findall(text))
            for m in re.finditer(r'"client_secret": ("[^"]*"|null)', text):
                client_secret_values[m.group(1)] += 1
    return {"files": files, "counts": [(label, counts[label]) for label, _ in SECRET_SHAPES],
            "client_secret_values": dict(client_secret_values)}


def render(c, d, e, f, l, table_rows):
    reproduce = "Reproduce: `%s`" % COMMAND
    lines = [
        "# Audit checks (design Step 21)",
        "",
        "Generated by `scripts/lifecycle/audit_checks.py`. Command, from the repository root:",
        "",
        "```sh",
        COMMAND,
        "```",
        "",
        "- Table: `%s` (%d rows), every ordering (exhaustive) of the named flows." % (TABLE_PATH, table_rows),
        "- Decisions these checks support: C = D11, D = D12, E = D13, F = D14, L = D20 (docs/DECISIONS.md).",
        "",
        "## C: charge.updated (F2-F5)",
        "",
        reproduce,
        "",
        "| Flow | Orderings | Held at least once | Held while state was created or payment_failed | "
        "Orderings ending with it still held | ...in created or payment_failed |",
        "|---|---|---|---|---|---|",
    ]
    for flow, s in c.items():
        lines.append("| %s | %d | %d | %d | %d | %d |" % (
            flow, s["orderings"], s["held_at_least_once"], s["held_in_created_or_payment_failed"],
            s["still_held_at_end"], s["still_held_at_end_in_created_or_payment_failed"]))
    lines += ["", "## D: refund events before charge.refunded (F3, F4)", "", reproduce, "",
              "| Type | Flow | Orderings | Arrives before charge.refunded | Held, then delivered as noop in "
              "refunded | Still held at end |", "|---|---|---|---|---|---|"]
    for (t, flow), s in d.items():
        lines.append("| `%s` | %s | %d | %d | %d | %d |" % (t, flow, s["orderings"], s["arrives_before"],
                                                          s["released_then_noop"], s["still_held_at_end"]))
    lines += ["", "## E: charge.dispute.funds_withdrawn before charge.dispute.created (F5)", "", reproduce, "",
              "| Orderings | Arrives before charge.dispute.created | Held, then delivered as noop in disputed | "
              "Still held at end |", "|---|---|---|---|",
              "| %d | %d | %d | %d |" % (e["orderings"], e["arrives_before"], e["released_then_noop"],
                                       e["still_held_at_end"])]
    lines += ["", "## F: which decline event comes first (F2)", "", reproduce, "",
              "| First decline event | Orderings | Final states | Held at end |", "|---|---|---|---|"]
    for first, cnt in f.items():
        finals = ", ".join("`%s`: %d" % (k.split("=", 1)[1], v) for k, v in sorted(cnt.items())
                           if k.startswith("final="))
        held = ", ".join("%s: %d" % (k.split("=", 1)[1], v) for k, v in sorted(cnt.items())
                         if k.startswith("held_at_end="))
        lines.append("| `%s` | %d | %s | %s |" % (first, cnt["orderings"], finals, held))
    lines += ["", "## L: secret-shaped values in data/fixtures/", "", reproduce, "",
              "JSON files scanned: %d" % l["files"], "", "| Pattern | Matches |", "|---|---|"]
    for label, n in l["counts"]:
        lines.append("| %s | %d |" % (label, n))
    lines += ["", "`client_secret` values: %s" % (", ".join(
        "%s: %d" % (k, v) for k, v in sorted(l["client_secret_values"].items())) or "none"), ""]
    return "\n".join(lines)


def main(argv=None):
    parser = argparse.ArgumentParser(description="Step 21 audit checks C, D, E, F, L.")
    parser.add_argument("--out", default=OUT_PATH)
    args = parser.parse_args(argv)
    table = load_table(TABLE_PATH)
    initial = load_initial_state()
    events = {f: load_flow_events(f) for f in ("F2", "F3", "F4", "F5")}
    c = check_c(table, initial, events)
    d = check_d(table, initial, events)
    e = check_e(table, initial, events)
    f = check_f(table, initial, events)
    l = check_l()
    os.makedirs(os.path.dirname(args.out) or ".", exist_ok=True)
    with open(args.out, "w", encoding="utf-8") as fh:
        fh.write(render(c, d, e, f, l, len(table)))
    print("wrote %s" % args.out)
    return 0


if __name__ == "__main__":
    sys.exit(main())
