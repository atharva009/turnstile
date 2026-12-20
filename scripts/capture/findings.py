#!/usr/bin/env python3
"""Script-generated findings for one capture run: counts and lists only.

Usage (from the repository root):
    python3.12 scripts/capture/findings.py --run-id <run_id>
        writes docs/evidence/FINDINGS.md
    python3.12 scripts/capture/findings.py --run-id <run_id> --section <name>
        prints one section to stdout (each section names its own command)

Reads the committed fixtures in data/fixtures/stripe/ (refuses if they hold a
different run). Uses the purchase-key mapping of docs/design/DESIGN-CONTEXT.md
section 6 exactly. The preflight event appears only in the "Preflight"
section and is excluded from every other count and list.
Standard library only; Python 3.10+.
"""

import argparse
import collections
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from events import key_field, purchase_key, scope_tag_present  # noqa: E402
from fixtures import DEFAULT_DIR, RunMismatch, load_fixtures  # noqa: E402

MAPPED_PREFIXES = ("payment_intent.", "charge.", "checkout.session.", "refund.", "charge.dispute.")

# Event types that this capture could have contained but whose presence is
# only counted, never assumed (used by the "not covered" section).
NOT_EXERCISED_CHECKS = (
    ("checkout.session.", "checkout.session.* (PaymentIntents were created directly, not via Checkout)"),
    ("payment_intent.requires_action", "payment_intent.requires_action (3D Secure, flow F7)"),
    ("payment_intent.canceled", "payment_intent.canceled"),
    ("refund.failed", "refund.failed (asynchronous refund failure)"),
    ("charge.dispute.closed", "charge.dispute.closed (dispute outcome)"),
    ("charge.dispute.updated", "charge.dispute.updated"),
    ("charge.dispute.funds_reinstated", "charge.dispute.funds_reinstated"),
)


def _obj(ev):
    return (ev.get("data") or {}).get("object") or {}


class Findings:
    def __init__(self, run_id, manifest, events):
        self.run_id = run_id
        self.manifest = manifest
        self.preflight = [e for e in events if e["folder"] == "preflight"]
        self.events = [e for e in events if e["folder"] != "preflight"]
        self.tagged = {n for n, f in manifest["flows"].items() if f.get("tagged")}

    def cmd(self, section):
        return "python3.12 scripts/capture/findings.py --run-id %s --section %s" % (self.run_id, section)

    # Each section returns a list of markdown lines (without its heading).

    def s_preflight(self):
        pre = self.manifest.get("preflight") or {}
        types = collections.Counter(e["event"].get("type") for e in self.preflight)
        return ["Preflight: %d event(s) (%s), object `%s`; excluded from every other section." % (
            len(self.preflight), ", ".join("%s: %d" % kv for kv in sorted(types.items())) or "none",
            pre.get("object_id"))]

    def s_events_per_flow(self):
        by_flow = collections.defaultdict(collections.Counter)
        totals = collections.Counter()
        for e in self.events:
            t = e["event"].get("type")
            by_flow[e["folder"]][t] += 1
            totals[t] += 1
        lines = ["Events (excluding preflight): %d" % len(self.events), "",
                 "| Flow | Events |", "|---|---|"]
        for name in sorted(set(self.manifest["flows"]) | set(by_flow)):
            lines.append("| %s | %d |" % (name, sum(by_flow[name].values())))
        lines += ["", "| Flow | Type | Count |", "|---|---|---|"]
        for name in sorted(by_flow):
            for t, n in sorted(by_flow[name].items()):
                lines.append("| %s | `%s` | %d |" % (name, t, n))
        lines += ["", "| Type (all flows) | Count |", "|---|---|"]
        for t, n in sorted(totals.items()):
            lines.append("| `%s` | %d |" % (t, n))
        return lines

    def s_outside_prefixes(self):
        out = collections.Counter(e["event"].get("type") for e in self.events
                                  if key_field(e["event"].get("type", "")) is None)
        lines = ["Event types outside the mapped prefixes (%s): %d type(s), %d event(s)." % (
            ", ".join("`%s*`" % p for p in MAPPED_PREFIXES), len(out), sum(out.values()))]
        for t, n in sorted(out.items()):
            lines.append("- `%s`: %d" % (t, n))
        return lines

    def s_null_key(self):
        rows = []
        for e in self.events:
            field, key = purchase_key(e["event"])
            if field is not None and key is None:
                rows.append((e["seq"], e["event"].get("id"), e["event"].get("type"), field))
        lines = ["Mapped events whose key field is null: %d" % len(rows)]
        for seq, eid, t, field in rows:
            lines.append("- #%d `%s` `%s` (`%s`)" % (seq, eid, t, field))
        return lines

    def s_scope_tag(self):
        stats = collections.defaultdict(lambda: [0, 0, 0, 0, 0, 0])  # all, tagged, untagged: (with, total)
        for e in self.events:
            t = e["event"].get("type")
            has = scope_tag_present(e["event"])
            s = stats[t]
            s[0] += has
            s[1] += 1
            if e["folder"] in self.tagged:
                s[2] += has
                s[3] += 1
            else:
                s[4] += has
                s[5] += 1
        lines = ["Objects (`data.object`) carrying `metadata.turnstile_scope`, per event type. "
                 "Tagged flows: %s. Untagged flows: %s." % (
                     ", ".join(sorted(self.tagged & set(self.manifest["flows"]))),
                     ", ".join(sorted(set(self.manifest["flows"]) - self.tagged))),
                 "",
                 "| Type | All flows | Tagged flows | Untagged flows |", "|---|---|---|---|"]
        for t in sorted(stats):
            s = stats[t]
            lines.append("| `%s` | %d of %d | %d of %d | %d of %d |" % (t, s[0], s[1], s[2], s[3], s[4], s[5]))
        return lines

    def s_charge_refund_updated(self):
        evs = [e for e in self.events if e["event"].get("type") == "charge.refund.updated"]
        non_null = sum(1 for e in evs if _obj(e["event"]).get("payment_intent") is not None)
        kinds = collections.Counter(str(_obj(e["event"]).get("object")) for e in evs)
        flows = collections.Counter(e["folder"] for e in evs)
        lines = [
            "`charge.refund.updated` events: %d" % len(evs),
            "- with non-null `data.object.payment_intent`: %d of %d" % (non_null, len(evs)),
            "- `data.object.object` values: %s" % (
                ", ".join("`%s`: %d" % kv for kv in sorted(kinds.items())) or "none"),
            "- by flow: %s" % (", ".join("%s: %d" % kv for kv in sorted(flows.items())) or "none"),
            "- key field under the mapping (prefix `charge.*`): `%s`" % key_field("charge.refund.updated"),
        ]
        return lines

    def s_api_livemode(self):
        api = collections.Counter(str(e["event"].get("api_version")) for e in self.events)
        live = collections.Counter(str(e["event"].get("livemode")) for e in self.events)
        return ["Distinct `api_version` values: %s" % ", ".join("`%s`: %d" % kv for kv in sorted(api.items())),
                "Distinct `livemode` values: %s" % ", ".join("`%s`: %d" % kv for kv in sorted(live.items()))]

    def _by_purchase(self):
        groups = collections.OrderedDict()
        for e in self.events:
            _, key = purchase_key(e["event"])
            groups.setdefault((e["folder"], key or "(none)"), []).append(e)
        return groups

    def s_created_ties(self):
        lines = []
        n_groups = 0
        for (flow, key), evs in self._by_purchase().items():
            by_sec = collections.OrderedDict()
            for e in evs:
                by_sec.setdefault(e["event"].get("created"), []).append(e)
            for sec, same in by_sec.items():
                if len(same) > 1:
                    n_groups += 1
                    lines.append("- %s `%s`, created %s: %s" % (flow, key, sec, ", ".join(
                        "#%d `%s`" % (e["seq"], e["event"].get("type")) for e in same)))
        return ["Groups of events within one purchase sharing a `created` second: %d" % n_groups] + lines

    def s_order_inversions(self):
        lines = []
        for (flow, key), evs in self._by_purchase().items():
            for i, a in enumerate(evs):
                for b in evs[i + 1:]:
                    if a["event"].get("created") > b["event"].get("created"):
                        lines.append("- %s `%s`: #%d `%s` (created %s) arrived before #%d `%s` (created %s)" % (
                            flow, key, a["seq"], a["event"].get("type"), a["event"].get("created"),
                            b["seq"], b["event"].get("type"), b["event"].get("created")))
        return ["Pairs within one purchase where arrival order differs from `created` order "
                "(earlier arrival, strictly later `created`): %d" % len(lines)] + lines

    def s_not_covered(self):
        types = collections.Counter(e["event"].get("type") for e in self.events)
        lines = ["Flows not exercised (manifest outcome other than `ok`):"]
        for name in sorted(self.manifest["flows"]):
            f = self.manifest["flows"][name]
            if f.get("outcome") != "ok":
                lines.append("- %s: %s; %s" % (name, f.get("outcome"), f.get("note")))
        lines += ["", "Event types with zero events in this capture:"]
        for prefix, label in NOT_EXERCISED_CHECKS:
            n = sum(c for t, c in types.items() if t.startswith(prefix))
            if n == 0:
                lines.append("- %s: 0" % label)
        lines += [
            "",
            "Also not exercised by this capture:",
            "- Redelivery: the capture server answers 200 to every delivery, so Stripe retries were not exercised.",
            "- Duplicate delivery of the same event id.",
            "- Events rendered in an older API version (#12a).",
            "- Live-mode events.",
            "",
            "Where the capture ran: the capture was run from Atharva's own terminal. Two attempts "
            "from Claude Code's execution environment failed: run `20261219T022030Z` (the listener "
            "exited at once because no event selection was given) and run `20261219T024901Z` "
            "(`stripe listen` received the preflight event but its POST to the local capture "
            "server timed out at connect, so the preflight failed). The cause of the connect "
            "timeout inside that environment was not determined.",
        ]
        return lines

    def s_questions(self):
        scope = collections.defaultdict(lambda: [0, 0])
        for e in self.events:
            if e["folder"] in self.tagged:
                s = scope[e["event"].get("type")]
                s[0] += scope_tag_present(e["event"])
                s[1] += 1
        untagged_types = sorted(t for t, (w, n) in scope.items() if w < n)
        cru = [e for e in self.events if e["event"].get("type") == "charge.refund.updated"]
        cru_kinds = sorted({str(_obj(e["event"]).get("object")) for e in cru})
        ties = self.s_created_ties()[0].rsplit(": ", 1)[1]
        inv = self.s_order_inversions()[0].rsplit(": ", 1)[1]
        cu = sum(1 for e in self.events if e["event"].get("type") == "charge.updated")
        fw = collections.Counter(e["folder"] for e in self.events
                                 if e["event"].get("type") == "charge.dispute.funds_withdrawn")
        return [
            "1. In tagged flows, these types have objects without `metadata.turnstile_scope`: %s. "
            "Should their admission depend only on the purchase's admitted state?" % (
                ", ".join("`%s`" % t for t in untagged_types) or "none"),
            "2. `charge.refund.updated` matches the `charge.*` prefix, and its `data.object.object` "
            "values are %s. Is resolving it through `data.object.payment_intent` the intended rule?" % (
                ", ".join("`%s`" % k for k in cru_kinds) or "none"),
            "3. `charge.updated` appears %d time(s). Does it move the purchase state, or is it recorded only?" % cu,
            "4. `charge.dispute.funds_withdrawn` appears %d time(s) (%s). Which state, if any, does it map to?" % (
                sum(fw.values()), ", ".join("%s: %d" % kv for kv in sorted(fw.items())) or "no flow"),
            "5. %s group(s) of events in one purchase share a `created` second. "
            "What breaks the tie when ordering them?" % ties,
            "6. %s pair(s) arrive in a different order from `created`. "
            "Should the state machine order by arrival or by `created`?" % inv,
        ]


SECTIONS = (
    ("preflight", "Preflight", Findings.s_preflight),
    ("events-per-flow", "Events per flow and per type", Findings.s_events_per_flow),
    ("outside-prefixes", "Event types outside the mapped prefixes", Findings.s_outside_prefixes),
    ("null-key", "Mapped events whose key field is null", Findings.s_null_key),
    ("scope-tag", "metadata.turnstile_scope per event type", Findings.s_scope_tag),
    ("charge-refund-updated", "charge.refund.updated", Findings.s_charge_refund_updated),
    ("api-livemode", "api_version and livemode", Findings.s_api_livemode),
    ("created-ties", "Events sharing a created second, per purchase", Findings.s_created_ties),
    ("order-inversions", "Arrival order versus created order, per purchase", Findings.s_order_inversions),
    ("not-covered", "Not covered by this capture", Findings.s_not_covered),
    ("questions", "Questions for Atharva", Findings.s_questions),
)


def render(f, only=None):
    lines = []
    for name, title, fn in SECTIONS:
        if only and name != only:
            continue
        lines += ["## %s" % title, "", "Reproduce: `%s`" % f.cmd(name), ""]
        lines += fn(f)
        lines.append("")
    return lines


def main(argv=None):
    parser = argparse.ArgumentParser(description="Write FINDINGS.md for one capture run.")
    parser.add_argument("--run-id", required=True)
    parser.add_argument("--fixtures-dir", default=DEFAULT_DIR)
    parser.add_argument("--out", default=os.path.join("docs", "evidence", "FINDINGS.md"))
    parser.add_argument("--section", choices=[s[0] for s in SECTIONS])
    args = parser.parse_args(argv)
    try:
        manifest, events = load_fixtures(args.run_id, args.fixtures_dir)
    except RunMismatch as exc:
        print(exc, file=sys.stderr)
        return 2
    f = Findings(args.run_id, manifest, events)
    if args.section:
        print("\n".join(render(f, args.section)))
        return 0
    command = "python3.12 scripts/capture/findings.py --run-id %s" % args.run_id
    head = [
        "# Findings",
        "",
        "Generated by `scripts/capture/findings.py` from the committed fixtures "
        "(`data/fixtures/stripe/`). Counts and lists only. Command, from the repository root:",
        "",
        "```sh",
        command,
        "```",
        "",
        "- Run: `%s`" % args.run_id,
        "- Purchase key mapping (docs/design/DESIGN-CONTEXT.md section 6): `payment_intent.*` -> "
        "`data.object.id`; `charge.*`, `checkout.session.*`, `refund.*`, `charge.dispute.*` -> "
        "`data.object.payment_intent`.",
        "",
    ]
    os.makedirs(os.path.dirname(args.out), exist_ok=True)
    with open(args.out, "w", encoding="utf-8") as fh:
        fh.write("\n".join(head + render(f)))
    print("run %s: wrote %s (%d sections)" % (args.run_id, args.out, len(SECTIONS)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
