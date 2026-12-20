#!/usr/bin/env python3
"""Write the CANDIDATE lifecycle transition table and its explanation.

Usage (from the repository root):
    python3.12 scripts/lifecycle/derive_candidate.py --run-id <run_id>

The rows (state_before, event_type, state_after, kind) and the state names are
a proposal written in this file (PROPOSAL, STATES). Everything else is
computed from the committed fixtures of the named run:
  - evidence: the captured events that hit the row when flows F1-F5 are
    simulated in their captured ARRIVAL order and in `created` order (ties by
    arrival), written flow:event_id:order, with ":released" when the event was
    held first and released by a later advance
  - confidence: "observed" when at least one captured event hit the row
    directly (not via a hold and release) in arrival or created order;
    otherwise "inferred", with the reason given in TRANSITIONS-CANDIDATE.md

Writes data/transitions/transitions.candidate.csv, data/transitions/states.json
and docs/evidence/TRANSITIONS-CANDIDATE.md. F6 (untagged; rejected by the
resolver) and the preflight event are excluded. This is a candidate for
Atharva's audit (design Step 21), not the final table.
Standard library only; Python 3.10+.
"""

import argparse
import collections
import csv
import glob
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from permute import run_flow  # noqa: E402
from simulate import (CANDIDATE_PATH, COLUMNS, LIFECYCLE_FLOWS, STATES_PATH,  # noqa: E402
                      created_order, load_flow_events, simulate)

FIXTURES = os.path.join("data", "fixtures", "stripe")
DOC_PATH = os.path.join("docs", "evidence", "TRANSITIONS-CANDIDATE.md")

INITIAL_STATE = "new"
STATES = {
    "new": "No lifecycle event processed yet for this purchase (initial state).",
    "created": "The PaymentIntent exists; no payment attempt result has been processed.",
    "payment_failed": "The latest payment attempt was declined; the PaymentIntent can still be retried.",
    "paid": "A payment succeeded.",
    "refunded": "A refund was recorded against the charge. This candidate does not distinguish a full "
                "refund from a partial one (Question 2).",
    "disputed": "A dispute was opened against the charge.",
}

LATE = "late arrival: the event is delivered after the purchase has already moved past the state it belongs to"
# (state_before, event_type, state_after, kind, reason used if the row turns out inferred)
PROPOSAL = [
    ("new", "payment_intent.created", "created", "advance", "first event of every purchase"),
    ("created", "payment_intent.succeeded", "paid", "advance", "either success event may arrive first (Question 1)"),
    ("created", "charge.succeeded", "paid", "advance", "either success event may arrive first (Question 1)"),
    ("created", "payment_intent.payment_failed", "payment_failed", "advance",
     "either decline event may arrive first (Question 6)"),
    ("created", "charge.failed", "payment_failed", "advance", "either decline event may arrive first (Question 6)"),
    ("payment_failed", "payment_intent.payment_failed", "payment_failed", "noop",
     "second decline event of the same attempt (Question 6)"),
    ("payment_failed", "charge.failed", "payment_failed", "noop",
     "second decline event of the same attempt (Question 6)"),
    ("payment_failed", "charge.succeeded", "paid", "advance", "retry succeeds; either success event may arrive first"),
    ("payment_failed", "payment_intent.succeeded", "paid", "advance",
     "retry succeeds; either success event may arrive first"),
    ("paid", "payment_intent.succeeded", "paid", "noop", "second success event (Question 1)"),
    ("paid", "charge.succeeded", "paid", "noop", "second success event (Question 1)"),
    ("paid", "charge.updated", "paid", "noop", "charge detail update (Question 3)"),
    ("paid", "payment_intent.payment_failed", "paid", "noop",
     LATE + "; a decline of the failed attempt delivered after the retry succeeded (Question 6)"),
    ("paid", "charge.failed", "paid", "noop",
     LATE + "; a decline of the failed attempt delivered after the retry succeeded (Question 6)"),
    ("paid", "charge.refunded", "refunded", "advance", "refund recorded on the charge (Questions 2, 4)"),
    ("paid", "charge.dispute.created", "disputed", "advance", "dispute opened (Question 5)"),
    ("refunded", "refund.created", "refunded", "noop", "refund object event (Question 4)"),
    ("refunded", "refund.updated", "refunded", "noop", "refund object event (Question 4)"),
    ("refunded", "charge.refund.updated", "refunded", "noop", "refund object event (Question 4)"),
    ("refunded", "payment_intent.succeeded", "refunded", "noop", LATE),
    ("refunded", "charge.succeeded", "refunded", "noop", LATE),
    ("refunded", "charge.updated", "refunded", "noop", LATE + " (Question 3)"),
    ("disputed", "charge.dispute.funds_withdrawn", "disputed", "noop", "dispute funds movement (Question 5)"),
    ("disputed", "payment_intent.succeeded", "disputed", "noop", LATE),
    ("disputed", "charge.succeeded", "disputed", "noop", LATE),
    ("disputed", "charge.updated", "disputed", "noop", LATE + " (Question 3)"),
]


# Rows added by Atharva's Step 21 audit decisions (docs/DECISIONS.md). They are
# not in the capture: confidence is inferred and evidence names the decision.
# (state_before, event_type, state_after, kind, decision id, reason)
DECISION_ROWS = [
    ("refunded", "charge.refunded", "refunded", "noop", "D16",
     "a second refund on the same charge; not in the capture (Gap 1)"),
]
AUDIT_NOTE = ("Audited by Atharva on 2026-12-19 (design Step 21); decisions D9-D20 are in docs/DECISIONS.md. "
              "Rows added by a decision carry evidence `decision:D<n>`.")


def proposal_table():
    table = {(s, t): (a, k) for s, t, a, k, _ in PROPOSAL}
    for s, t, a, k, _, _ in DECISION_ROWS:
        table[(s, t)] = (a, k)
    return table


def compute_evidence(table, flows_events):
    """{(state, type): {"direct": [...], "released": [...]}} from arrival and created orders."""
    ev = collections.defaultdict(lambda: {"direct": [], "released": []})
    for flow, events in flows_events.items():
        for order_name, order in (("arrival", events), ("created", created_order(events))):
            for d in simulate(table, INITIAL_STATE, order).deliveries:
                tag = "%s:%s:%s" % (flow, d.event_id, order_name)
                bucket = "released" if d.released else "direct"
                if tag not in ev[(d.state_before, d.type)][bucket]:
                    ev[(d.state_before, d.type)][bucket].append(tag)
    return ev


def fixture_objects(flow):
    out = []
    for p in sorted(glob.glob(os.path.join(FIXTURES, flow, "[0-9][0-9][0-9][0-9].json"))):
        with open(p, encoding="utf-8") as fh:
            e = json.load(fh)
        out.append((int(os.path.basename(p)[:4]), e))
    return out


def rows_for(table, types):
    return ["`(%s, %s) -> %s, %s`" % (s, t, a, k) for (s, t), (a, k) in sorted(table.items()) if t in types]


def order_of(events, types, created=False):
    seq = created_order(events) if created else events
    return " -> ".join("#%d `%s`" % (e.arrival, e.type) for e in seq if e.type in types)


def main(argv=None):
    parser = argparse.ArgumentParser(description="Write the candidate transition table.")
    parser.add_argument("--run-id", required=True)
    args = parser.parse_args(argv)
    with open(os.path.join(FIXTURES, "sequences.json"), encoding="utf-8") as fh:
        seq_run = json.load(fh)["run_id"]
    if seq_run != args.run_id:
        print("fixtures hold run %r, not %r" % (seq_run, args.run_id), file=sys.stderr)
        return 2

    table = proposal_table()
    if len(table) != len(PROPOSAL) + len(DECISION_ROWS):
        print("duplicate (state, type) across PROPOSAL and DECISION_ROWS", file=sys.stderr)
        return 2
    flows_events = {f: load_flow_events(f) for f in LIFECYCLE_FLOWS}
    evidence = compute_evidence(table, flows_events)

    rows = []
    for s, t, a, k, reason in PROPOSAL:
        e = evidence.get((s, t), {"direct": [], "released": []})
        if e["direct"]:
            confidence, why = "observed", ""
        elif e["released"]:
            confidence, why = "inferred", "reached in captured orders only after a hold and release; " + reason
        else:
            confidence, why = "inferred", "not reached in any captured order; " + reason
        rows.append({"state_before": s, "event_type": t, "state_after": a, "kind": k,
                     "evidence": ";".join(e["direct"] + e["released"]), "confidence": confidence,
                     "_why": why})
    for s, t, a, k, decision, reason in DECISION_ROWS:
        e = evidence.get((s, t), {"direct": [], "released": []})
        rows.append({"state_before": s, "event_type": t, "state_after": a, "kind": k,
                     "evidence": ";".join(["decision:" + decision] + e["direct"] + e["released"]),
                     "confidence": "observed" if e["direct"] else "inferred",
                     "_why": "added by decision %s; %s" % (decision, reason)})

    os.makedirs(os.path.dirname(CANDIDATE_PATH), exist_ok=True)
    with open(CANDIDATE_PATH, "w", newline="", encoding="utf-8") as fh:
        w = csv.DictWriter(fh, fieldnames=COLUMNS, extrasaction="ignore", lineterminator="\n")
        w.writeheader()
        w.writerows(rows)
    with open(STATES_PATH, "w", encoding="utf-8") as fh:
        json.dump({"initial_state": INITIAL_STATE, "states": STATES,
                   "generated_by": "python3.12 scripts/lifecycle/derive_candidate.py --run-id %s" % args.run_id},
                  fh, indent=2)
        fh.write("\n")

    # Facts for the document, all computed here.
    seen_types = collections.Counter(e.type for evs in flows_events.values() for e in evs)
    placed = {t for _, t in table}
    unplaced = sorted(set(seen_types) - placed)
    n_obs = sum(r["confidence"] == "observed" for r in rows)
    n_inf = len(rows) - n_obs
    exhaustive = {f: run_flow(table, INITIAL_STATE, evs, "exhaustive") for f, evs in flows_events.items()}

    lifo_diff = collections.Counter()
    import itertools
    for f, evs in flows_events.items():
        for order in itertools.permutations(evs):
            a = simulate(table, INITIAL_STATE, order, "fifo")
            b = simulate(table, INITIAL_STATE, order, "lifo")
            if (a.final_state, len(a.held)) != (b.final_state, len(b.held)):
                lifo_diff[f] += 1

    def ex_line(flows):
        return "; ".join("%s %d of %d orderings pass (final `%s`)" % (
            f, exhaustive[f]["passes"], exhaustive[f]["orderings_run"], exhaustive[f]["reference_final"])
            for f in flows)

    def held_line(flow, t):
        s = exhaustive[flow]
        return "%d of %d" % (s["held_at_least_once"].get(t, 0), s["orderings_run"])

    command = "python3.12 scripts/lifecycle/derive_candidate.py --run-id %s" % args.run_id
    L = [
        "# Candidate lifecycle transition table",
        "",
        "Generated by `scripts/lifecycle/derive_candidate.py`. Command, from the repository root:",
        "",
        "```sh",
        command,
        "```",
        "",
        "**Status: CANDIDATE for Atharva's audit (design Step 21). Not the final table.** The rows and state "
        "names are a proposal written in the script; the evidence and confidence columns are computed from "
        "the captured fixtures of run `%s`." % args.run_id,
        "",
        AUDIT_NOTE,
        "",
        "- Table: `data/transitions/transitions.candidate.csv` (columns `%s`)." % ",".join(COLUMNS),
        "- Semantics (C5, docs/design/DESIGN-CONTEXT.md section 7): a row gives `advance(state_after)` or "
        "`noop`; a (state, type) pair not in the table means `hold(premature)`; held events are re-evaluated "
        "after every advance (#21). No bypass or release states (D2).",
        "- Flows: F1-F5. F6 is excluded: it is untagged, so the resolver rejects its events before the "
        "lifecycle. The preflight event is excluded.",
        "- `observed`: at least one captured event hit the row directly, without being held first, when F1-F5 "
        "are simulated in captured arrival order or in `created` order (ties by arrival). Evidence entries read "
        "`flow:event_id:order`; `:released` marks an event that was held and released by a later advance.",
        "- `inferred`: every other row. The reason for each is listed below.",
        "",
        "## States",
        "",
        "Initial state: `%s`." % INITIAL_STATE,
        "",
        "| State | Meaning | Event types that lead into it (advance rows) |",
        "|---|---|---|",
    ]
    for name, meaning in STATES.items():
        into = sorted({t for (s, t), (a, k) in table.items() if k == "advance" and a == name})
        L.append("| `%s` | %s | %s |" % (name, meaning, ", ".join("`%s`" % t for t in into) or
                                         "none (initial state)"))
    L += ["", "## Row counts", "",
          "- Rows: %d (advance %d, noop %d)" % (len(rows), sum(r["kind"] == "advance" for r in rows),
                                                sum(r["kind"] == "noop" for r in rows)),
          "- Observed: %d" % n_obs,
          "- Inferred: %d" % n_inf,
          "", "## Inferred rows and reasons", "",
          "| state_before | event_type | state_after | kind | Reason |", "|---|---|---|---|---|"]
    for r in rows:
        if r["confidence"] == "inferred":
            L.append("| `%s` | `%s` | `%s` | %s | %s |" % (r["state_before"], r["event_type"], r["state_after"],
                                                         r["kind"], r["_why"]))
    L += ["", "## Event types seen in F1-F5", "", "| Type | Events | Rows |", "|---|---|---|"]
    for t, n in sorted(seen_types.items()):
        L.append("| `%s` | %d | %d |" % (t, n, sum(1 for (_, tt) in table if tt == t)))
    L += ["", "## Unplaced types", "", ("None: every event type seen in F1-F5 appears in at least one row."
                                         if not unplaced else ", ".join("`%s`" % t for t in unplaced))]

    # ---- Questions ----
    pi_s, ch_s = "payment_intent.succeeded", "charge.succeeded"
    L += ["", "## Questions for Atharva", "",
          "Each question gives the evidence, the options, how the candidate table answers it now, and the "
          "simulator result with that answer (all orderings of each flow; `scripts/lifecycle/permute.py` "
          "reports the same exhaustive counts).", ""]

    # Q1
    L += ["### 1. `payment_intent.succeeded` and `charge.succeeded` in either order", "", "Evidence:"]
    for f, evs in flows_events.items():
        L.append("- %s arrival: %s; created order: %s" % (f, order_of(evs, {pi_s, ch_s}),
                                                          order_of(evs, {pi_s, ch_s}, created=True)))
    L += ["", "Options:",
          "- A. Either event advances `created` (or `payment_failed`) to `paid`; the other is a noop in `paid` "
          "and in every later state.",
          "- B. Only one of them advances (for example `payment_intent.succeeded`); the other is held until "
          "then and is a noop afterwards.",
          "- C. Two intermediate states (one per event seen), converging on `paid` when both have arrived.",
          "", "Candidate: option A. Rows: " + "; ".join(rows_for(table, {pi_s, ch_s})) + ".",
          "", "Simulator: " + ex_line(LIFECYCLE_FLOWS) + ".", ""]

    # Q2
    L += ["### 2. `charge.refunded` for a full and for a partial refund", "", "Evidence (from the fixtures):"]
    for f in ("F3", "F4"):
        for n, e in fixture_objects(f):
            o = e["data"]["object"]
            if e["type"] == "charge.refunded":
                L.append("- %s #%d `%s` `%s`: amount %s, amount_refunded %s, refunded %s" % (
                    f, n, e["type"], e["id"], o.get("amount"), o.get("amount_refunded"),
                    json.dumps(o.get("refunded"))))
            if e["type"] == "refund.created":
                L.append("- %s #%d `%s` `%s`: refund amount %s" % (f, n, e["type"], e["id"], o.get("amount")))
    L += ["", "Options:",
          "- A. One coarse `refunded` state for both; C5 reads only the event type.",
          "- B. Separate `partially_refunded` and `refunded` states, chosen from a payload field "
          "(`amount_refunded` compared with `amount`, or the `refunded` flag). This makes C5 read the payload "
          "as well as the type, so `decide()` takes more than (state, event type): its signature changes.",
          "", "Candidate: option A. Rows: " + "; ".join(rows_for(table, {"charge.refunded"})) + ".",
          "", "Simulator: " + ex_line(("F3", "F4")) + ".", ""]

    # Q3
    cu = "charge.updated"
    L += ["### 3. `charge.updated`", "", "Evidence:"]
    for f, evs in flows_events.items():
        L.append("- %s arrival: %s" % (f, order_of(evs, {cu, ch_s})))
    def first_pos(seq, t):
        return next((i for i, e in enumerate(seq) if e.type == t), None)

    early = [("%s %s" % (f, name)) for f, evs in flows_events.items()
             for name, seq in (("arrival", evs), ("created", created_order(evs)))
             if first_pos(seq, cu) is not None and first_pos(seq, ch_s) is not None
             and first_pos(seq, cu) < first_pos(seq, ch_s)]
    L += ["", "Captured orders (arrival and created, F1-F5) in which `charge.updated` comes before "
          "`charge.succeeded`: %d%s. In other orderings it does; with the candidate it is then held. "
          "Orderings in which " % (len(early), (" (" + ", ".join(early) + ")") if early else "")
          + ""
          "`charge.updated` was held at least once: " + "; ".join(
              "%s %s" % (f, held_line(f, cu)) for f in LIFECYCLE_FLOWS) + ".",
          "", "Options:",
          "- A. Noop in every state where a charge exists (`paid`, `refunded`, `disputed`); held before that.",
          "- B. Noop in every state, including `created` and `payment_failed`, so it is never held.",
          "- C. Out of the lifecycle: recorded but never placed (would need a resolver or C5 rule, not a row).",
          "", "Candidate: option A. Rows: " + "; ".join(rows_for(table, {cu})) + ".",
          "", "Simulator: " + ex_line(LIFECYCLE_FLOWS) + ".", ""]

    # Q4
    refund_types = {"refund.created", "refund.updated", "charge.refund.updated", "charge.refunded"}
    L += ["### 4. The four refund events", "", "Evidence:"]
    for f in ("F3", "F4"):
        L.append("- %s arrival: %s" % (f, order_of(flows_events[f], refund_types)))
        L.append("- %s created order: %s" % (f, order_of(flows_events[f], refund_types, created=True)))
    L += ["", "Options:",
          "- A. `charge.refunded` advances; `refund.created`, `refund.updated` and `charge.refund.updated` are "
          "noops in `refunded` and held before it.",
          "- B. `refund.created` advances; the other three are noops in `refunded`.",
          "- C. Any of the four advances `paid` to `refunded`; the rest are noops in `refunded`.",
          "", "Candidate: option A. Rows: " + "; ".join(rows_for(table, refund_types)) + ".",
          "", "Orderings in which `refund.created` was held at least once: " + "; ".join(
              "%s %s" % (f, held_line(f, "refund.created")) for f in ("F3", "F4")) + ".",
          "", "Simulator: " + ex_line(("F3", "F4")) + ".", ""]

    # Q5
    L += ["### 5. `charge.dispute.funds_withdrawn` after `charge.dispute.created`", "", "Evidence (F5):"]
    for n, e in fixture_objects("F5"):
        if e["type"].startswith("charge.dispute."):
            L.append("- #%d `%s` `%s`: created %s, dispute status `%s`" % (
                n, e["type"], e["id"], e["created"], e["data"]["object"].get("status")))
    L += ["", "Options:",
          "- A. Noop in `disputed`; held before it.",
          "- B. A separate state (for example `dispute_funds_withdrawn`), with noop rows for later arrivals.",
          "", "Candidate: option A. Rows: " + "; ".join(rows_for(table, {"charge.dispute.funds_withdrawn",
                                                                       "charge.dispute.created"})) + ".",
          "", "Orderings of F5 in which `charge.dispute.funds_withdrawn` was held at least once: %s." %
          held_line("F5", "charge.dispute.funds_withdrawn"),
          "", "Simulator: " + ex_line(("F5",)) + ".", ""]

    # Q6
    dec = {"payment_intent.payment_failed", "charge.failed"}
    L += ["### 6. Decline, then a successful retry on the same PaymentIntent (F2)", "", "Evidence:",
          "- F2 arrival: %s" % order_of(flows_events["F2"], dec | {pi_s, ch_s}),
          "- F2 created order: %s" % order_of(flows_events["F2"], dec | {pi_s, ch_s}, created=True),
          "", "Options:",
          "- A. A `payment_failed` state: either decline event advances `created` to it, the other is a noop "
          "there; either success event advances it to `paid`; decline events are noops in `paid` (a late "
          "decline after the retry succeeded).",
          "- B. No failure state: decline events are noops in `created` and in `paid`.",
          "- C. As A, but a decline arriving after `paid` is held instead of a noop (then it stays held, and "
          "the H timeout, not simulated here, would report it).",
          "", "Candidate: option A. Rows: " + "; ".join(rows_for(table, dec)) + ".",
          "", "Simulator: " + ex_line(("F2",)) + ".", ""]

    # Q7
    inferred_rows = [r for r in rows if r["confidence"] == "inferred"]
    observed_only = {(r["state_before"], r["event_type"]): (r["state_after"], r["kind"])
                     for r in rows if r["confidence"] == "observed"}
    obs_ex = {f: run_flow(observed_only, INITIAL_STATE, evs, "exhaustive") for f, evs in flows_events.items()}
    redundant_advances = []
    for key, (after, kind) in table.items():
        if kind != "advance":
            continue
        mutated = {k: v for k, v in table.items() if k != key}
        if all(run_flow(mutated, INITIAL_STATE, evs, "exhaustive")["failures"] == 0
               for evs in flows_events.values()):
            redundant_advances.append(key)
    L += ["### 7. Other points the simulator shows", "",
          "- %d of %d rows are inferred, not observed (listed above). With the observed rows only, all "
          "orderings give: %s." % (len(inferred_rows), len(rows), "; ".join(
              "%s %d of %d pass (arrival-order final `%s`, %d held)" % (
                  f, s["passes"], s["orderings_run"], s["reference_final"], s["reference_held"])
              for f, s in obs_ex.items())),
          "- Advance rows whose deletion alone leaves every ordering of F1-F5 passing (another row covers "
          "them): %s." % (", ".join("`(%s, %s)`" % k for k in redundant_advances) or "none"),
          "- Every event is held until `payment_intent.created` has been processed, because `new` has only "
          "that row. If that event were lost, every event of the purchase would stay held (H is not simulated).",
          "- Release order: the design says held rows return to pending after an advance but does not fix "
          "their order. The simulator re-evaluates oldest first. Orderings whose final state or held count "
          "differ when re-evaluating newest first instead: " + "; ".join(
              "%s %d" % (f, lifo_diff.get(f, 0)) for f in LIFECYCLE_FLOWS) + ".",
          "- Not exercised by the capture: %sa refund after a dispute or a dispute after a refund, dispute "
          "outcomes, `payment_intent.canceled`, `payment_intent.requires_action` (F7), and `checkout.session.*`. "
          "No row covers these%s." % (
              "a second refund on the same charge (`charge.refunded` in `refunded`), " ,
              ", except the second refund, which decision D16 covers with an inferred row"
              if ("refunded", "charge.refunded") in table else ""),
          ""]

    # Validation limits (decision D18), same text as SIMULATION.md
    from statement import observed_only_table, row_counts, validation_statement
    counts = row_counts(rows)
    obs_only = {f: (s_["passes"], s_["orderings_run"]) for f, s_ in obs_ex.items()}
    all_pass = all(exhaustive[f]["failures"] == 0 for f in LIFECYCLE_FLOWS)
    n_events = sum(len(evs) for evs in flows_events.values())
    L += ["## Validation limits", "", validation_statement(n_events, counts, obs_only, all_pass), ""]

    with open(DOC_PATH, "w", encoding="utf-8") as fh:
        fh.write("\n".join(L))
    print("wrote %s (%d rows: %d observed, %d inferred), %s, %s" % (CANDIDATE_PATH, len(rows), n_obs, n_inf,
                                                                   STATES_PATH, DOC_PATH))
    print("unplaced types: %s" % (", ".join(unplaced) or "none"))
    return 0


if __name__ == "__main__":
    sys.exit(main())
