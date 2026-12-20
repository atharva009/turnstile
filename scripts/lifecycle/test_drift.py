import os
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
AUDITED = os.path.join(ROOT, "data", "transitions", "transitions.csv")
CANDIDATE = os.path.join(ROOT, "data", "transitions", "transitions.candidate.csv")

MESSAGE = ("candidate changed since the last audit: re-audit and re-promote "
           "(copy the candidate to transitions.csv in a separate commit)")


class DriftTest(unittest.TestCase):
    """The audited table must equal the generator's candidate, byte for byte."""

    def test_audited_table_equals_candidate(self):
        with open(AUDITED, "rb") as fh:
            audited = fh.read()
        with open(CANDIDATE, "rb") as fh:
            candidate = fh.read()
        self.assertTrue(audited == candidate, MESSAGE)


if __name__ == "__main__":
    unittest.main()
