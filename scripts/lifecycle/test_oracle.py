import os
import sys
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, HERE)

import export_oracle  # noqa: E402


class OracleUpToDateTest(unittest.TestCase):
    """data/transitions/decide-oracle.json must match a fresh export from transitions.csv."""

    def test_oracle_matches_a_fresh_export(self):
        cwd = os.getcwd()
        os.chdir(ROOT)  # the exporter reads repository-relative paths
        try:
            fresh = export_oracle.build_oracle()
            with open(export_oracle.ORACLE_PATH, encoding="utf-8") as fh:
                committed = fh.read()
        finally:
            os.chdir(cwd)
        self.assertTrue(fresh == committed,
                        "decide-oracle.json is stale: run python3.12 scripts/lifecycle/export_oracle.py")


if __name__ == "__main__":
    unittest.main()
