"""Row counts and the validation-limits statement (decision D18).

Shared by permute.py (SIMULATION.md) and derive_candidate.py
(TRANSITIONS-CANDIDATE.md), so both files carry the same text built from
the same computed values. Standard library only; Python 3.10+.
"""

import csv

_WORDS = {1: "one", 2: "two", 3: "three", 4: "four", 5: "five"}


def load_rows(path):
    with open(path, newline="", encoding="utf-8") as fh:
        return list(csv.DictReader(fh))


def row_counts(rows):
    """total, observed, inferred, and rows added by a decision (evidence 'decision:...')."""
    observed = sum(r["confidence"] == "observed" for r in rows)
    decision = sum(any(part.startswith("decision:") for part in r["evidence"].split(";")) for r in rows)
    return {"total": len(rows), "observed": observed, "inferred": len(rows) - observed,
            "decision_rows": decision}


def observed_only_table(rows):
    return {(r["state_before"], r["event_type"]): (r["state_after"], r["kind"])
            for r in rows if r["confidence"] == "observed"}


def validation_statement(n_events, counts, observed_only, all_pass):
    """observed_only: {flow: (passes, orderings_run)} from exhaustive runs of
    the observed rows only. all_pass: every exhaustive ordering of the full
    table passed (the statement's first claim needs it)."""
    if not all_pass:
        return ("Statement withheld: not every exhaustive ordering of the table passes, so the "
                "convergence claim does not hold. See the exhaustive results.")
    d = counts["decision_rows"]
    flows = sorted(observed_only)
    candidate = ""
    if d:
        candidate = " (%d of %d in the candidate, before decision H added %s)" % (
            counts["inferred"] - d, counts["total"] - d, _WORDS.get(d, str(d)))
    return (
        "The permutation test shows the table is internally consistent on the captured flows: for each of "
        "%s–%s, every ordering of its events (%d events in total) converges to that flow's arrival-order final "
        "state. It does not show the table matches Stripe's behaviour on flows that were not captured. "
        "%d of %d rows in the table are inferred%s; without them, exhaustive passes drop to %s. "
        "Independent evidence comes from the mutation tests, the naive-baseline comparison (listed in D6, "
        "not yet built), and my audit." % (
            flows[0], flows[-1], n_events, counts["inferred"], counts["total"], candidate,
            ", ".join("%s %d/%d" % (f, observed_only[f][0], observed_only[f][1]) for f in flows)))
