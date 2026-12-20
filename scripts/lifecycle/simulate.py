#!/usr/bin/env python3
"""Offline C5 lifecycle simulator for one purchase.

Semantics (docs/design/DESIGN-CONTEXT.md section 7):
  - the state starts at the initial state; events are processed in the given order
  - for each event: if (state, type) is in the table, apply its row (advance or
    noop); otherwise the event is held (hold(premature))
  - after every advance, held events are re-evaluated in the order they were
    held, repeatedly, until none of them has a row in the current state
  - duplicates and timeouts are out of scope (dedup is C3; H is not simulated)

Usage (from the repository root):
    python3.12 scripts/lifecycle/simulate.py --flow F3 [--order arrival|created] [--table PATH]

Reads the audited table data/transitions/transitions.csv by default (--table
data/transitions/transitions.candidate.csv reads the generator's candidate),
data/transitions/states.json
and data/fixtures/stripe/sequences.json. Standard library only; Python 3.10+.
"""

import argparse
import csv
import json
import os
import sys
from dataclasses import dataclass, field

# The audited table, promoted by Atharva by copying the candidate. No script writes it.
TABLE_PATH = os.path.join("data", "transitions", "transitions.csv")
# The generator's output (scripts/lifecycle/derive_candidate.py writes only this file).
CANDIDATE_PATH = os.path.join("data", "transitions", "transitions.candidate.csv")
STATES_PATH = os.path.join("data", "transitions", "states.json")
SEQUENCES_PATH = os.path.join("data", "fixtures", "stripe", "sequences.json")
COLUMNS = ["state_before", "event_type", "state_after", "kind", "evidence", "confidence"]
LIFECYCLE_FLOWS = ("F1", "F2", "F3", "F4", "F5")  # F6 is untagged: rejected by the resolver


@dataclass(frozen=True)
class Event:
    event_id: str
    type: str
    arrival: int = 0
    created: int = 0


@dataclass
class Delivery:
    event_id: str
    state_before: str
    type: str
    state_after: str
    kind: str
    released: bool  # True when the event was held first and released later


@dataclass
class Result:
    final_state: str
    held: list = field(default_factory=list)          # Events still held at the end
    deliveries: list = field(default_factory=list)    # Delivery, in delivery order
    ever_held: list = field(default_factory=list)     # event ids held at least once


def load_table(path=TABLE_PATH):
    """{(state_before, event_type): (state_after, kind)} from the candidate CSV."""
    table = {}
    with open(path, newline="", encoding="utf-8") as fh:
        reader = csv.DictReader(fh)
        if reader.fieldnames != COLUMNS:
            raise ValueError("unexpected columns %r" % reader.fieldnames)
        for row in reader:
            key = (row["state_before"], row["event_type"])
            if key in table:
                raise ValueError("duplicate row for %r" % (key,))
            if row["kind"] not in ("advance", "noop"):
                raise ValueError("bad kind %r" % row["kind"])
            if row["kind"] == "noop" and row["state_after"] != row["state_before"]:
                raise ValueError("noop row changes state: %r" % (key,))
            table[key] = (row["state_after"], row["kind"])
    return table


def load_initial_state(path=STATES_PATH):
    with open(path, encoding="utf-8") as fh:
        return json.load(fh)["initial_state"]


def load_flow_events(flow, path=SEQUENCES_PATH):
    """Events of one flow's single purchase, in arrival order."""
    with open(path, encoding="utf-8") as fh:
        seq = json.load(fh)
    keys = seq["flows"][flow]
    if len(keys) != 1:
        raise ValueError("flow %s has %d purchase keys, expected 1" % (flow, len(keys)))
    rows = next(iter(keys.values()))
    return [Event(r["event_id"], r["type"], r["arrival"], r["created"])
            for r in sorted(rows, key=lambda r: r["arrival"])]


def created_order(events):
    """Events sorted by created, ties broken by arrival."""
    return sorted(events, key=lambda e: (e.created, e.arrival))


def simulate(table, initial_state, events, release="fifo"):
    """release: 'fifo' re-evaluates held events oldest first (the default);
    'lifo' newest first. The design does not fix this order."""
    state = initial_state
    held = []
    deliveries = []
    ever_held = []

    def deliver(ev, released):
        nonlocal state
        after, kind = table[(state, ev.type)]
        deliveries.append(Delivery(ev.event_id, state, ev.type, after, kind, released))
        if kind == "advance":
            state = after
            return True
        return False

    def drain():
        while True:
            pool = held if release == "fifo" else list(reversed(held))
            ready = next((h for h in pool if (state, h.type) in table), None)
            if ready is None:
                return
            held.remove(ready)
            deliver(ready, True)

    for ev in events:
        if (state, ev.type) in table:
            if deliver(ev, False):
                drain()
        else:
            held.append(ev)
            if ev.event_id not in ever_held:
                ever_held.append(ev.event_id)
    return Result(state, list(held), deliveries, ever_held)


def main(argv=None):
    parser = argparse.ArgumentParser(description="Simulate one flow through the candidate table.")
    parser.add_argument("--flow", required=True, choices=LIFECYCLE_FLOWS)
    parser.add_argument("--order", choices=("arrival", "created"), default="arrival")
    parser.add_argument("--table", default=TABLE_PATH)
    args = parser.parse_args(argv)
    table = load_table(args.table)
    initial = load_initial_state()
    events = load_flow_events(args.flow)
    if args.order == "created":
        events = created_order(events)
    res = simulate(table, initial, events)
    print("flow %s, %s order, initial state %s" % (args.flow, args.order, initial))
    print("order: %s" % " ".join("#%d" % e.arrival for e in events))
    for d in res.deliveries:
        print("  %-15s %-32s -> %-15s %-7s%s" % (d.state_before, d.type, d.state_after, d.kind,
                                                 " (released from hold)" if d.released else ""))
    print("final state: %s" % res.final_state)
    print("held remaining: %d%s" % (len(res.held), "".join(" %s" % h.type for h in res.held)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
