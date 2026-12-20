"""Offline tests for scripts/check-honesty.py, on SYNTHETIC files in a temp folder."""

import importlib.util
import io
import os
import shutil
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
_spec = importlib.util.spec_from_file_location("check_honesty", os.path.join(HERE, "check-honesty.py"))
honesty = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(honesty)


class HonestyGateTests(unittest.TestCase):

    def setUp(self):
        self.root = tempfile.mkdtemp(prefix="honesty-synthetic-")
        os.makedirs(os.path.join(self.root, "docs", "evidence"))
        with open(os.path.join(self.root, "docs", "evidence", "E.md"), "w") as fh:
            fh.write("deliveries 96, unique 32, p99 10.8 ms, events 1,000\n")

    def tearDown(self):
        shutil.rmtree(self.root)

    def run_on(self, *lines):
        with open(os.path.join(self.root, "T.md"), "w") as fh:
            fh.write("\n".join(lines) + "\n")
        buf = io.StringIO()
        code = honesty.main(["T.md"], root=self.root, out=buf)
        return code, buf.getvalue()

    def test_sourced_number_passes(self):
        code, out = self.run_on("The stub received 96 deliveries (`docs/evidence/E.md`).")
        self.assertEqual(code, 0, out)
        self.assertIn("PASS T.md:1", out)

    def test_unsourced_number_fails(self):
        code, out = self.run_on("The stub received 96 deliveries.")
        self.assertEqual(code, 1)
        self.assertIn("FAIL T.md:1", out)
        self.assertIn("no existing source cited", out)

    def test_source_without_the_number_fails(self):
        code, out = self.run_on("p99 was 9.9 ms (docs/evidence/E.md).")
        self.assertEqual(code, 1)
        self.assertIn("not found in docs/evidence/E.md: 9.9", out)

    def test_a_code_path_is_not_a_source(self):
        with open(os.path.join(self.root, "run.sh"), "w") as fh:
            fh.write("echo 96\n")
        code, out = self.run_on("96 deliveries (run.sh).")
        self.assertEqual(code, 1)
        self.assertIn("no existing source cited", out)

    def test_missing_source_file_fails(self):
        code, out = self.run_on("96 deliveries (docs/evidence/NOPE.md).")
        self.assertEqual(code, 1)
        self.assertIn("no existing source cited (cited: docs/evidence/NOPE.md)", out)

    def test_identifiers_dates_and_code_blocks_are_not_numbers(self):
        code, out = self.run_on("Run honest-4 on 2026-12-19 with python3.12: D7, F1, E2, p99.",
                                "```sh", "scripts/e6/run_e6.sh 20 60", "```")
        self.assertEqual(code, 0, out)
        self.assertIn("0 lines with numbers checked, 0 exempt, 1 code-block lines skipped", out)

    def test_block_marker_sources_a_copied_table(self):
        code, out = self.run_on("<!-- source: docs/evidence/E.md -->", "| Deliveries | 96 |", "| Unique | 32 |",
                                "", "| Not covered | 7 |")
        self.assertEqual(code, 1)
        self.assertIn("PASS T.md:2", out)
        self.assertIn("PASS T.md:3", out)
        self.assertIn("FAIL T.md:5", out)  # the marker stops at the blank line

    def test_marked_signature_line_is_exempt_and_printed(self):
        code, out = self.run_on("Signed: A Date: 12/19/2026 <!-- honesty-exempt: signature date -->",
                                "96 deliveries (docs/evidence/E.md).")
        self.assertEqual(code, 0, out)
        self.assertIn("EXEMPT T.md:1 (signature date)", out)
        self.assertIn("1 lines with numbers checked, 1 exempt, 0 code-block lines skipped", out)

    def test_marker_with_another_reason_fails(self):
        code, out = self.run_on("Throughput 9999 per second <!-- honesty-exempt: trust me -->")
        self.assertEqual(code, 1)
        self.assertIn("FAIL T.md:1 exemption reason not accepted: 'trust me'", out)

    def test_unmarked_unsourced_number_still_fails_beside_an_exemption(self):
        code, out = self.run_on("Signed: A Date: 12/19/2026 <!-- honesty-exempt: signature date -->",
                                "Throughput 9999 per second.")
        self.assertEqual(code, 1)
        self.assertIn("EXEMPT T.md:1 (signature date)", out)
        self.assertIn("FAIL T.md:2", out)

    def test_thousands_separator_matches_either_way(self):
        code, out = self.run_on("1000 events (docs/evidence/E.md).")
        self.assertEqual(code, 0, out)

    def test_default_targets_include_the_case_study(self):
        self.assertIn("docs/portfolio/CASE-STUDY.md", honesty.DEFAULT_TARGETS)
        os.makedirs(os.path.join(self.root, "docs", "portfolio"))
        with open(os.path.join(self.root, "README.md"), "w") as fh:
            fh.write("## How I validated it\n32 unique (docs/evidence/E.md)\n")
        with open(os.path.join(self.root, "docs", "ATTESTATION.md"), "w") as fh:
            fh.write("96 deliveries (docs/evidence/E.md)\n")
        with open(os.path.join(self.root, "docs", "portfolio", "CASE-STUDY.md"), "w") as fh:
            fh.write("p99 10.8 ms <!-- source: docs/evidence/E.md -->\nan unsourced 42\n")
        buf = io.StringIO()
        code = honesty.main([], root=self.root, out=buf)
        self.assertEqual(code, 1)
        self.assertIn("PASS docs/portfolio/CASE-STUDY.md:1", buf.getvalue())
        self.assertIn("FAIL docs/portfolio/CASE-STUDY.md:2", buf.getvalue())

    def test_section_selection(self):
        with open(os.path.join(self.root, "R.md"), "w") as fh:
            fh.write("## Other\n99 unsourced\n## How I validated it\n32 unique (docs/evidence/E.md)\n## Next\n7\n")
        buf = io.StringIO()
        code = honesty.main(["R.md#How I validated it"], root=self.root, out=buf)
        self.assertEqual(code, 0, buf.getvalue())
        self.assertIn("1 lines with numbers checked, 0 exempt", buf.getvalue())


if __name__ == "__main__":
    unittest.main()
