import hashlib
import os
import sys
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

from permute import run_flow  # noqa: E402
from simulate import Event, load_flow_events, load_initial_state, load_table, simulate  # noqa: E402

ROOT = os.path.dirname(os.path.dirname(HERE))
TABLE = os.path.join(ROOT, "data", "transitions", "transitions.csv")  # the audited table
STATES = os.path.join(ROOT, "data", "transitions", "states.json")
SEQUENCES = os.path.join(ROOT, "data", "fixtures", "stripe", "sequences.json")

# Tiny synthetic table: s0 -a-> s1 -b-> s2 -c-> s3; n is a noop in s2.
SYNTH = {
    ("s0", "a"): ("s1", "advance"),
    ("s1", "b"): ("s2", "advance"),
    ("s2", "c"): ("s3", "advance"),
    ("s2", "n"): ("s2", "noop"),
}


def ev(i, t):
    return Event("evt_%d" % i, t, arrival=i, created=i)


class KnownAnswerTests(unittest.TestCase):
    def test_early_event_held_then_released_after_predecessor(self):
        res = simulate(SYNTH, "s0", [ev(1, "b"), ev(2, "a")])
        self.assertEqual(res.final_state, "s2")
        self.assertEqual(res.held, [])
        self.assertEqual(res.ever_held, ["evt_1"])
        last = res.deliveries[-1]
        self.assertEqual((last.state_before, last.type, last.state_after, last.kind, last.released),
                         ("s1", "b", "s2", "advance", True))

    def test_release_repeats_until_nothing_changes(self):
        res = simulate(SYNTH, "s0", [ev(1, "c"), ev(2, "b"), ev(3, "a")])
        self.assertEqual(res.final_state, "s3")
        self.assertEqual(res.held, [])
        self.assertEqual([d.type for d in res.deliveries], ["a", "b", "c"])

    def test_noop_leaves_state_unchanged(self):
        res = simulate(SYNTH, "s0", [ev(1, "a"), ev(2, "b"), ev(3, "n")])
        self.assertEqual(res.final_state, "s2")
        d = res.deliveries[-1]
        self.assertEqual((d.state_before, d.type, d.state_after, d.kind), ("s2", "n", "s2", "noop"))

    def test_unknown_event_stays_held(self):
        res = simulate(SYNTH, "s0", [ev(1, "a"), ev(2, "x"), ev(3, "b")])
        self.assertEqual(res.final_state, "s2")
        self.assertEqual([h.type for h in res.held], ["x"])

    def test_permutation_checker_reports_failures(self):
        # Without the noop row, "n" arriving after "c" is never placed.
        broken = {k: v for k, v in SYNTH.items() if k != ("s2", "n")}
        stats = run_flow(broken, "s0", [ev(1, "a"), ev(2, "b"), ev(3, "n")], "exhaustive")
        self.assertEqual(stats["orderings_run"], 6)
        self.assertGreater(stats["failures"], 0)


def digest(path):
    with open(path, "rb") as fh:
        return hashlib.sha256(fh.read()).hexdigest()


class MutationTests(unittest.TestCase):
    """Delete an advance row the captured flows need, in memory only."""

    @classmethod
    def setUpClass(cls):
        cls.csv_digest = digest(TABLE)
        cls.table = load_table(TABLE)
        cls.initial = load_initial_state(STATES)
        cls.events = {f: load_flow_events(f, SEQUENCES) for f in ("F1", "F2", "F3", "F4", "F5")}

    @classmethod
    def tearDownClass(cls):
        assert digest(TABLE) == cls.csv_digest, "the CSV on disk changed during the tests"

    def assert_mutation_detected(self, row, flow):
        self.assertIn(row, self.table)
        mutated = {k: v for k, v in self.table.items() if k != row}
        broken = run_flow(mutated, self.initial, self.events[flow], "e2")
        self.assertGreater(broken["failures"], 0, "deleting %r went unnoticed in %s" % (row, flow))
        restored = run_flow(dict(self.table), self.initial, self.events[flow], "e2")
        self.assertEqual(restored["failures"], 0)
        self.assertEqual(restored["passes"], restored["orderings_run"])

    def test_delete_refund_advance_detected_in_f3(self):
        self.assert_mutation_detected(("paid", "charge.refunded"), "F3")

    def test_delete_refund_advance_detected_in_f4(self):
        self.assert_mutation_detected(("paid", "charge.refunded"), "F4")

    def test_delete_dispute_advance_detected_in_f5(self):
        self.assert_mutation_detected(("paid", "charge.dispute.created"), "F5")

    def test_delete_first_advance_detected_in_f1(self):
        self.assert_mutation_detected(("new", "payment_intent.created"), "F1")

    def test_retry_advances_are_twins_in_f2(self):
        # Either success event advances payment_failed -> paid, so deleting one
        # of the two rows alone is not detected (the other covers it), while
        # deleting both is.
        one = ("payment_failed", "charge.succeeded")
        both = {one, ("payment_failed", "payment_intent.succeeded")}
        single = {k: v for k, v in self.table.items() if k != one}
        self.assertEqual(run_flow(single, self.initial, self.events["F2"], "e2")["failures"], 0)
        pair = {k: v for k, v in self.table.items() if k not in both}
        self.assertGreater(run_flow(pair, self.initial, self.events["F2"], "e2")["failures"], 0)


class SyntheticDecisionRowTests(unittest.TestCase):
    """SYNTHETIC sequences, not captured. They exercise rows added by Atharva's
    Step 21 decisions (evidence decision:D<n>) that no captured flow reaches."""

    # SYNTHETIC (decision D16): one purchase refunded twice on the same charge.
    # Event ids are made up; the types and order follow the captured F4 refund
    # events, repeated for a second refund. Not from Stripe.
    SECOND_REFUND = [
        Event("synthetic_01", "payment_intent.created", 1, 1),
        Event("synthetic_02", "payment_intent.succeeded", 2, 2),
        Event("synthetic_03", "charge.succeeded", 3, 2),
        Event("synthetic_04", "refund.created", 4, 3),
        Event("synthetic_05", "charge.refunded", 5, 3),
        Event("synthetic_06", "refund.updated", 6, 4),
        Event("synthetic_07", "refund.created", 7, 5),
        Event("synthetic_08", "charge.refunded", 8, 5),
        Event("synthetic_09", "refund.updated", 9, 6),
    ]
    D16_ROW = ("refunded", "charge.refunded")

    @classmethod
    def setUpClass(cls):
        cls.table = load_table(TABLE)
        cls.initial = load_initial_state(STATES)

    def test_d16_row_is_in_the_table(self):
        self.assertEqual(self.table.get(self.D16_ROW), ("refunded", "noop"))

    def test_synthetic_second_refund_ends_refunded_with_nothing_held(self):
        res = simulate(self.table, self.initial, self.SECOND_REFUND)
        self.assertEqual(res.final_state, "refunded")
        self.assertEqual(res.held, [])
        second = [d for d in res.deliveries if d.event_id == "synthetic_08"][0]
        self.assertEqual((second.state_before, second.state_after, second.kind), ("refunded", "refunded", "noop"))

    def test_synthetic_second_refund_every_ordering_passes(self):
        stats = run_flow(self.table, self.initial, self.SECOND_REFUND, "e2")
        self.assertEqual(stats["reference_final"], "refunded")
        self.assertEqual(stats["failures"], 0)

    def test_mutation_deleting_d16_row_fails_the_synthetic_test(self):
        mutated = {k: v for k, v in self.table.items() if k != self.D16_ROW}
        res = simulate(mutated, self.initial, self.SECOND_REFUND)
        self.assertEqual([h.event_id for h in res.held], ["synthetic_08"])
        stats = run_flow(mutated, self.initial, self.SECOND_REFUND, "e2")
        self.assertEqual(stats["passes"], 0)
        self.assertEqual(stats["failures"], stats["orderings_run"])


if __name__ == "__main__":
    unittest.main()
