import os
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, HERE)

import audit_checks  # noqa: E402


class AuditChecksRunTests(unittest.TestCase):
    """audit_checks.py runs offline and writes every expected section."""

    @classmethod
    def setUpClass(cls):
        cls.cwd = os.getcwd()
        os.chdir(ROOT)  # the script reads repository-relative paths
        cls.tmp = tempfile.TemporaryDirectory()
        cls.out = os.path.join(cls.tmp.name, "AUDIT-CHECKS.md")
        cls.code = audit_checks.main(["--out", cls.out])
        with open(cls.out, encoding="utf-8") as fh:
            cls.text = fh.read()

    @classmethod
    def tearDownClass(cls):
        os.chdir(cls.cwd)
        cls.tmp.cleanup()

    def test_exit_code_zero(self):
        self.assertEqual(self.code, 0)

    def test_expected_sections_present(self):
        for heading in ("# Audit checks (design Step 21)",
                        "## C: charge.updated (F2-F5)",
                        "## D: refund events before charge.refunded (F3, F4)",
                        "## E: charge.dispute.funds_withdrawn before charge.dispute.created (F5)",
                        "## F: which decline event comes first (F2)",
                        "## L: secret-shaped values in data/fixtures/"):
            self.assertIn(heading, self.text)

    def test_each_section_names_the_reproducing_command(self):
        self.assertEqual(self.text.count("Reproduce: `python3.12 scripts/lifecycle/audit_checks.py`"), 5)

    def test_does_not_overwrite_the_committed_report(self):
        self.assertNotEqual(os.path.abspath(self.out),
                            os.path.abspath(os.path.join(ROOT, "docs", "evidence", "AUDIT-CHECKS.md")))


if __name__ == "__main__":
    unittest.main()
