"""Offline tests for the honest-run report generator and helpers.

All run data here is SYNTHETIC: a made-up run directory in a temp folder, with
fake ids (evt_SYN..., pi_SYN...). No Stripe call, no database, no network.
"""

import copy
import hashlib
import hmac
import json
import os
import shutil
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

import report  # noqa: E402
import tools  # noqa: E402

T0_MS = 1_900_000_000_000  # synthetic wall clock

# Legal sequences through the audited table (same transitions as data/transitions/transitions.csv).
FLOWS = {
    "F1": ["payment_intent.created", "payment_intent.succeeded", "charge.succeeded", "charge.updated"],
    "F2": ["payment_intent.created", "charge.failed", "payment_intent.payment_failed", "charge.succeeded",
           "payment_intent.succeeded"],
    "F3": ["payment_intent.created", "payment_intent.succeeded", "charge.succeeded", "charge.refunded",
           "refund.created"],
    "F4": ["payment_intent.created", "payment_intent.succeeded", "charge.succeeded", "charge.refunded"],
    "F5": ["payment_intent.created", "payment_intent.succeeded", "charge.dispute.created"],
    "B1": ["payment_intent.created", "payment_intent.succeeded"],
}
FINAL = {"F1": "paid", "F2": "paid", "F3": "refunded", "F4": "refunded", "F5": "disputed", "B1": "paid"}


def synthetic_run():
    """A good (all checks pass) synthetic run as a dict of file name -> content."""
    events, purchases, stub, sends = [], [], [], []
    seq = 0
    t_ms = T0_MS
    restart_ms = None
    for flow, types in FLOWS.items():
        key = "pi_SYN_%s" % flow
        purchases.append({"purchase_key": key, "admitted": True, "out_of_scope": False,
                          "current_state": FINAL[flow], "claimed_by": None, "claim_version": len(types)})
        if flow == "B1":
            restart_ms = t_ms + 100
            t_ms += 500
        for i, typ in enumerate(types):
            seq += 1
            ev = "evt_SYN_%s_%d" % (flow, i)
            events.append({"seq": seq, "event_id": ev, "purchase_key": key, "type": typ, "status": "delivered",
                           "reason": "order service unreachable" if flow == "B1" and i == 0 else None,
                           "attempt": 2 if flow == "B1" and i == 0 else 0, "livemode": False})
            t_ms += 60
            stub.append({"seq": len(stub) + 1, "arrival_epoch_ms": t_ms, "event_id": ev, "type": typ,
                         "purchase_key": key, "duplicate_in_process": False, "body_sha256": "x"})
            sends.append("2026-12-19 DEBUG send event=%s nanos=%d" % (ev, (t_ms - T0_MS) * 1_000_000 - 5_000_000))
    for i in range(3):
        seq += 1
        events.append({"seq": seq, "event_id": "evt_SYN_F6_%d" % i, "purchase_key": "pi_SYN_F6",
                       "type": "payment_intent.created" if i == 0 else "charge.succeeded", "status": "rejected",
                       "reason": "purchase out of scope", "attempt": 0, "livemode": False})
    purchases.append({"purchase_key": "pi_SYN_F6", "admitted": False, "out_of_scope": True, "current_state": "new",
                      "claimed_by": None, "claim_version": 0})
    seq += 1
    events.append({"seq": seq, "event_id": "evt_honest_wrongmode_SYN", "purchase_key": None,
                   "type": "payment_intent.created", "status": "rejected", "reason": "wrong mode", "attempt": 0,
                   "livemode": True})
    flows = {f: {"flow": f, "payment_intent": "pi_SYN_%s" % f, "tagged": f != "F6", "outcome": "ok",
                 "note": "synthetic"} for f in ["F1", "F2", "F3", "F4", "F5", "F6"]}
    flows["F7"] = {"flow": "F7", "payment_intent": None, "tagged": True, "outcome": "skipped", "note": "synthetic"}
    rows = len(events)
    breaks = [
        {"name": "tampered_signature", "fixture": "data/fixtures/stripe/F1/0002.json", "http": 400,
         "rows_before": rows, "rows_after": rows},
        {"name": "duplicate", "event_id": "evt_SYN_F1_0", "http": 200, "body": "duplicate", "rows_before": rows,
         "rows_after": rows},
        {"name": "outage", "payment_intent": "pi_SYN_B1", "stopped_epoch_ms": restart_ms - 5000,
         "first_event_attempt": 1, "waited_s": 6, "restarted_epoch_ms": restart_ms},
        {"name": "wrong_mode", "event_id": "evt_honest_wrongmode_SYN", "http": 200, "body": "rejected: wrong mode"},
    ]
    phases = [{"name": "phase", "phase": p, "status": "pass", "detail": "synthetic"}
              for p in ["preflight", "start", "flows", "breaks", "settle"]]
    access = "\n".join(["POST /webhooks/stripe 200 %d" % (2000 + 100 * i) for i in range(rows + 1)]
                       + ["POST /webhooks/stripe 400 900", "GET /actuator/health 200 300"]) + "\n"
    return {
        "meta.json": {"run_id": "SYN", "rate_R": 20, "rate_margin": 0.9, "started_at": "synthetic",
                      "termination": "completed", "last_phase": "settle"},
        "phases.jsonl": phases,
        "db.json": {"events": events, "purchases": purchases},
        "stub-deliveries.jsonl": stub,
        "app.log": "\n".join(sends) + "\n",
        "access/access.log": access,
        "manifest.json": {"run_id": "SYN", "flows": flows},
        "b1.json": {"flow": "B1", "payment_intent": "pi_SYN_B1", "outcome": "ok"},
        "breaks.jsonl": breaks,
        "settle.json": {"settled": True, "pending_left": 0, "leased_left": 0, "waited_s": 5, "timeout_s": 300},
    }


def write_run(files, d):
    for name, content in files.items():
        path = os.path.join(d, name)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w", encoding="utf-8") as fh:
            if name.endswith(".jsonl"):
                fh.write("".join(json.dumps(r) + "\n" for r in content))
            elif name.endswith(".json") and not isinstance(content, str):
                json.dump(content, fh)
            else:
                fh.write(content)


class SyntheticRunTests(unittest.TestCase):
    """SYNTHETIC run directories: every check passes on the good state and fails on a planted bad state."""

    def setUp(self):
        self.tmp = tempfile.mkdtemp(prefix="honest-run-synthetic-")

    def tearDown(self):
        shutil.rmtree(self.tmp)

    def build(self, files):
        d = os.path.join(self.tmp, "run%d" % len(os.listdir(self.tmp)))
        os.makedirs(d)
        write_run(files, d)
        return report.build(d)

    def results(self, summary):
        return {c["name"]: c["result"] for c in summary["checks"]}

    def find(self, summary, prefix):
        hits = [c["result"] for c in summary["checks"] if c["name"].startswith(prefix)]
        self.assertEqual(len(hits), 1, prefix)
        return hits[0]

    def test_good_state_passes_every_check(self):
        text, summary = self.build(synthetic_run())
        failing = [n for n, r in self.results(summary).items() if r != "PASS"]
        self.assertEqual(failing, [])
        self.assertEqual(summary["overall"], "PASS")
        self.assertIn("What the machine could not know", text)
        self.assertIn("Draft: for Atharva to review and edit", text)
        self.assertIn("this is a short stop, not a sustained outage", text)
        self.assertIn("stub stopped for 5.0 s", text)
        self.assertNotIn("retried while down", text)
        m = summary["metrics"]
        self.assertEqual(m["max sends per half-open 1-s window"], 17)  # 60 ms apart
        self.assertEqual(m["duplicates suppressed at ingest (200 responses - rows)"], 1)
        self.assertEqual(m["stub duplicate deliveries"], 0)

    def test_illegal_sequence_fails_legality(self):
        files = synthetic_run()
        stub = files["stub-deliveries.jsonl"]
        f1 = [i for i, s in enumerate(stub) if s["purchase_key"] == "pi_SYN_F1"]
        stub[f1[0]], stub[f1[1]] = stub[f1[1]], stub[f1[0]]  # succeeded before created
        _, summary = self.build(files)
        self.assertEqual(self.find(summary, "every stub delivery sequence is legal"), "FAIL")
        self.assertEqual(summary["overall"], "FAIL")

    def test_duplicate_delivery_fails(self):
        files = synthetic_run()
        dup = copy.deepcopy(files["stub-deliveries.jsonl"][0])
        dup["arrival_epoch_ms"] += 10_000
        files["stub-deliveries.jsonl"].append(dup)
        _, summary = self.build(files)
        self.assertEqual(self.find(summary, "deliveries == unique event ids"), "FAIL")
        self.assertEqual(self.find(summary, "b. duplicate"), "FAIL")

    def test_row_without_reason_fails(self):
        files = synthetic_run()
        files["db.json"]["events"].append({"seq": 999, "event_id": "evt_SYN_noreason", "purchase_key": "pi_SYN_F1",
                                           "type": "charge.updated", "status": "held", "reason": None,
                                           "attempt": 0, "livemode": False})
        _, summary = self.build(files)
        self.assertEqual(self.find(summary, "every non-delivered row has a reason"), "FAIL")
        self.assertEqual(self.find(summary, "no rows left held"), "FAIL")

    def test_window_over_r_fails(self):
        files = synthetic_run()
        files["app.log"] += "".join("DEBUG send event=evt_SYN_burst_%d nanos=%d\n" % (i, 10**12 + i * 40_000_000)
                                    for i in range(21))  # 21 sends within 0.84 s
        _, summary = self.build(files)
        self.assertEqual(self.find(summary, "sends per half-open 1-s window <= R"), "FAIL")

    def test_wrong_final_state_and_f6_delivery_fail(self):
        files = synthetic_run()
        files["db.json"]["purchases"][0]["current_state"] = "created"
        files["stub-deliveries.jsonl"].append({"seq": 99, "arrival_epoch_ms": T0_MS + 99_000,
                                               "event_id": "evt_SYN_F6_0", "type": "payment_intent.created",
                                               "purchase_key": "pi_SYN_F6", "duplicate_in_process": False,
                                               "body_sha256": "x"})
        _, summary = self.build(files)
        self.assertEqual(self.find(summary, "final purchase state per flow"), "FAIL")
        self.assertEqual(self.find(summary, "e. untagged purchase"), "FAIL")

    def test_failed_break_attempts_fail(self):
        files = synthetic_run()
        for b in files["breaks.jsonl"]:
            if b["name"] == "tampered_signature":
                b["http"], b["rows_after"] = 200, b["rows_before"] + 1
            if b["name"] == "outage":
                b["restarted_epoch_ms"] = T0_MS + 10**9  # every B1 delivery before the restart
        files["breaks.jsonl"] = [b for b in files["breaks.jsonl"] if b["name"] != "wrong_mode"]
        _, summary = self.build(files)
        self.assertEqual(self.find(summary, "a. tampered signature"), "FAIL")
        self.assertEqual(self.find(summary, "c. stub stopped"), "FAIL")
        self.assertEqual(self.find(summary, "d. wrong mode"), "FAIL")

    def test_failed_phase_and_missing_files_fail_overall(self):
        files = synthetic_run()
        files["phases.jsonl"][-1]["status"] = "fail"
        del files["db.json"], files["app.log"]
        text, summary = self.build(files)
        self.assertEqual(summary["overall"], "FAIL")
        self.assertIn("db.json missing", text)
        self.assertIn("app.log missing", text)
        self.assertEqual(self.find(summary, "c. stub stopped"), "FAIL")  # no rows to confirm delivery
        self.assertIn("duplicates suppressed at ingest (200 responses - rows): not measured", text)

    def test_interrupted_run_is_marked_interrupted(self):
        files = synthetic_run()
        files["meta.json"]["termination"] = "interrupted (SIGINT)"
        files["meta.json"]["last_phase"] = "start"
        text, summary = self.build(files)
        self.assertEqual(summary["overall"], "INTERRUPTED")
        self.assertEqual((summary["termination"], summary["last_phase"]), ("interrupted (SIGINT)", "start"))
        self.assertIn("Termination: interrupted (SIGINT); last phase reached: start", text)

    def test_failed_termination_is_not_pass(self):
        files = synthetic_run()
        files["meta.json"]["termination"] = "failed"
        _, summary = self.build(files)
        self.assertEqual(summary["overall"], "FAIL")

    def test_empty_or_corrupt_files_are_reported_not_fatal(self):
        files = synthetic_run()
        files["db.json"] = ""              # e.g. an export that produced nothing
        files["settle.json"] = "{not json"
        files["breaks.jsonl"] = []
        text, summary = self.build({k: v for k, v in files.items()})
        self.assertEqual(summary["overall"], "FAIL")
        self.assertIn("Unreadable files (treated as missing): db.json, settle.json", text)
        self.assertIn("db.json missing", text)

    def test_unsettled_run_fails(self):
        files = synthetic_run()
        files["db.json"]["events"][0]["status"] = "pending"
        files["settle.json"] = {"settled": False, "pending_left": 1, "leased_left": 0, "waited_s": 300,
                                "timeout_s": 300}
        _, summary = self.build(files)
        self.assertEqual(self.find(summary, "settled"), "FAIL")


class HelperTests(unittest.TestCase):

    def test_half_open_windows(self):
        s = 1_000_000_000
        self.assertEqual(report.max_per_half_open_second([0, s]), 1)  # exactly 1 s apart: different windows
        self.assertEqual(report.max_per_half_open_second([0, s - 1]), 2)
        self.assertEqual(report.max_per_half_open_second([i * 50_000_000 for i in range(20)]), 20)
        self.assertEqual(report.max_per_half_open_second([i * 50_000_000 for i in range(21)]), 20)
        self.assertEqual(report.max_per_half_open_second([]), 0)

    def test_redactor_masks_secret_values_and_keeps_prose(self):
        line = ("Ready! Your webhook signing secret is whsec_abcDEF1234567890 (^C to quit); keys "
                "sk_test_51ABCDEFghijklmn rk_live_ZZZZZZZZ12345678 pk_test_abcdefgh123")
        out = tools.redact_line(line)
        for secret in ["whsec_abcDEF1234567890", "sk_test_51ABCDEFghijklmn", "rk_live_ZZZZZZZZ12345678",
                       "pk_test_abcdefgh123"]:
            self.assertNotIn(secret, out)
        self.assertIn("whsec_<redacted>", out)
        self.assertIn("sk_test_<redacted>", out)
        self.assertIn("rk_live_<redacted>", out)
        self.assertIn("pk_test_<redacted>", out)
        prose = "the whsec_ secret, sk_live_... and pk_ prefixes, rk_test_ and whsec_short stay as written"
        self.assertEqual(tools.redact_line(prose), prose)

    def test_sign_matches_the_stripe_scheme(self):
        body = b'{"id":"evt_SYN"}'
        header = tools.stripe_header(body, "synthetic-secret", 1800000000)
        expected = hmac.new(b"synthetic-secret", b"1800000000." + body, hashlib.sha256).hexdigest()
        self.assertEqual(header, "t=1800000000,v1=" + expected)

    def test_wrong_mode_rewrites_id_and_livemode(self):
        d = tempfile.mkdtemp()
        try:
            src, dst = os.path.join(d, "in.json"), os.path.join(d, "out.json")
            with open(src, "w") as fh:
                json.dump({"id": "evt_SYN", "livemode": False, "type": "payment_intent.created"}, fh)
            tools.cmd_wrong_mode([src, dst, "evt_SYN_wm"])
            with open(dst) as fh:
                out = json.load(fh)
            self.assertEqual((out["id"], out["livemode"], out["type"]), ("evt_SYN_wm", True, "payment_intent.created"))
        finally:
            shutil.rmtree(d)

    def test_note_converts_numbers_and_booleans(self):
        d = tempfile.mkdtemp()
        try:
            path = os.path.join(d, "n.jsonl")
            tools.cmd_note([path, "x", "http=400", "ok=true", "body=rejected: wrong mode"])
            self.assertEqual(json.loads(open(path).read()),
                             {"name": "x", "http": 400, "ok": True, "body": "rejected: wrong mode"})
        finally:
            shutil.rmtree(d)


if __name__ == "__main__":
    unittest.main()
