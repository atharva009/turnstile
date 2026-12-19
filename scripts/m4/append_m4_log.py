#!/usr/bin/env python3
"""Append one RUN_LOG.md entry for a worker (Phase M4) verification run.

Usage (from the repository root), after:
    /usr/bin/time -p -o target/m4/verify-time.txt ./mvnw -B verify        (JDK 21)
    scripts/mutation/run_mutations.sh
    python3.12 scripts/m4/write_baseline.py
run:
    python3.12 scripts/m4/append_m4_log.py

Every number comes from a generated file or a command run here:
  - Maven totals, per-class times and the tests' printed result lines:
    target/surefire-reports/TEST-*.xml (<system-out>)
  - Maven wall time: target/m4/verify-time.txt ("real" line of /usr/bin/time -p), if present
  - E4 machine: target/m4/e4.json
  - mutation results: target/mutation-results.txt (written by run_mutations.sh)
  - Python tests: runs them with this interpreter and reads the summary line
  - commit: `git rev-parse HEAD`, plus the count of uncommitted paths
Standard library only; Python 3.10+.
"""

import argparse
import datetime
import glob
import json
import os
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

PREFIXES = ("Claim fix:", "Head-of-line:", "SKIP LOCKED:", "SKIP LOCKED concurrent:", "Fencing:", "Holds:",
            "Repend on advance:", "Sweeper (H", "Backoff ms", "Never exhaust:", "Forwarder valid:",
            "Forwarder signatures:", "Forwarder re-sign:", "Forwarder outcomes:", "Forwarder 3xx:",
            "SendLimiter:", "E1 end to end:", "E2 end to end", "Naive E1:", "Naive E2", "E4 (laptop", "E6 (laptop", "Config:")


def surefire():
    totals = {"tests": 0, "failures": 0, "errors": 0, "skipped": 0}
    lines = []
    class_times = {}
    files = sorted(glob.glob(os.path.join("target", "surefire-reports", "TEST-*.xml")))
    for path in files:
        root = ET.parse(path).getroot()
        for k in totals:
            totals[k] += int(root.get(k, "0"))
        class_times[root.get("name", path).rsplit(".", 1)[-1]] = float(root.get("time", "0"))
        for out in root.iter("system-out"):
            for line in (out.text or "").splitlines():
                # A printed result line can follow log output on the same line: start at the prefix.
                hits = [i for i in (line.find(p) for p in PREFIXES) if i >= 0]
                if hits:
                    text = line[min(hits):].strip()
                    if text not in lines:
                        lines.append(text)
    return totals, len(files), lines, class_times


def main(argv=None):
    parser = argparse.ArgumentParser(description="Append a RUN_LOG.md entry for a worker verification run.")
    parser.add_argument("--run-log", default="RUN_LOG.md")
    args = parser.parse_args(argv)
    totals, n_files, lines, class_times = surefire()
    wall = "not measured (target/m4/verify-time.txt missing)"
    time_path = os.path.join("target", "m4", "verify-time.txt")
    if os.path.exists(time_path):
        m = re.search(r"^real\s+([0-9.]+)", open(time_path, encoding="utf-8").read(), re.M)
        if m:
            wall = "%.1f s wall (laptop measurement, /usr/bin/time -p)" % float(m.group(1))
    machine = "unknown"
    e4_path = os.path.join("target", "m4", "e4.json")
    if os.path.exists(e4_path):
        machine = json.load(open(e4_path, encoding="utf-8")).get("machine", "unknown")
    mut_path = os.path.join("target", "mutation-results.txt")
    mutation = open(mut_path, encoding="utf-8").read().strip().replace("\n", "; ") if os.path.exists(mut_path) \
        else "not run (target/mutation-results.txt missing)"
    proc = subprocess.run([sys.executable, "-m", "unittest", "discover", "-s", "scripts", "-p", "test_*.py"],
                          capture_output=True, text=True)
    ran = re.search(r"^Ran (\d+) tests?", proc.stderr, re.M)
    commit = subprocess.run(["git", "rev-parse", "HEAD"], check=True, capture_output=True, text=True).stdout.strip()
    dirty = len([l for l in subprocess.run(["git", "status", "--porcelain"], check=True, capture_output=True,
                                           text=True).stdout.splitlines() if l.strip()])
    e6_full = "not run (target/m4/e6-60s.json missing)"
    e6_path = os.path.join("target", "m4", "e6-60s.json")
    if os.path.exists(e6_path):
        e6 = json.load(open(e6_path, encoding="utf-8"))
        if "send_max_per_1s_window" in e6:  # D31: asserted at the send
            e6_full = ("%s: R %s, rate margin %s, %s events, dropped %s; per half-open 1-s window: sends max %s "
                       "(asserted <= R = %s); stub arrivals max %s and token grants max %s (reported, not asserted; "
                       "receiver-side counts include latency after the send); all delivered after %s s" % (
                           "PASS" if e6["send_max_per_1s_window"] <= e6["rate_R"] and e6["dropped"] == 0 else "FAIL",
                           e6["rate_R"], e6["rate_margin"], e6["events"], e6["dropped"], e6["send_max_per_1s_window"],
                           e6["rate_R"], e6["stub_max_per_1s_window"], e6["token_max_per_1s_window"],
                           e6["seconds_until_all_delivered"]))
        else:  # D25 run, asserted at the stub
            e6_full = ("%s: R %s, rate margin %s, %s events, dropped %s; stub arrivals max %s per half-open 1-s "
                       "window (limit R = %s), token grants max %s; all delivered after %s s" % (
                           "PASS" if e6["stub_max_per_1s_window"] <= e6["rate_R"] and e6["dropped"] == 0 else "FAIL",
                           e6["rate_R"], e6["rate_margin"], e6["events"], e6["dropped"], e6["stub_max_per_1s_window"],
                           e6["rate_R"], e6["token_max_per_1s_window"], e6["seconds_until_all_delivered"]))
    slowest = sorted(class_times.items(), key=lambda kv: -kv[1])[:5]
    today = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%d")
    entry = "\n".join([
        "",
        "### %s: worker (C4), lifecycle integration (C5), forwarder (C7), stub order service, naive baseline" % today,
        "",
        "- **Date:** %s" % today,
        "- **Command:** `JAVA_HOME=\"$(/usr/libexec/java_home -v 21)\" /usr/bin/time -p -o target/m4/verify-time.txt "
        "./mvnw -B verify`, then `scripts/mutation/run_mutations.sh`, then `python3.12 scripts/m4/write_baseline.py`, "
        "then `python3.12 -m unittest discover -s scripts -p 'test_*.py'`",
        "- **Commit:** `%s`%s" % (commit, " (plus %d uncommitted paths in the working tree)" % dirty if dirty else ""),
        "- **Result:** Maven tests %d run, %d failures, %d errors, %d skipped (%d surefire reports); Maven run %s; "
        "Python tests %s run, exit %d; mutation: %s" % (
            totals["tests"], totals["failures"], totals["errors"], totals["skipped"], n_files, wall,
            ran.group(1) if ran else "unknown", proc.returncode, mutation),
        "- **Slowest test classes (surefire time, s):** %s" % ", ".join("%s %.1f" % kv for kv in slowest),
        "- **Machine (E4, E6 laptop measurements):** %s" % machine,
        "- **E6 full run (`scripts/e6/run_e6.sh 20 60`, from target/m4/e6-60s.json; laptop measurement):** %s"
        % e6_full,
        "- **Worker test results (printed by the tests, from the surefire reports):**",
    ] + ["  - %s" % l for l in lines] + [
        "- **Report path:** `target/surefire-reports/`, `target/m4/`, `target/mutation-results.txt`, "
        "`docs/evidence/BASELINE.md`",
        "- **Generated by:** `python3.12 scripts/m4/append_m4_log.py`",
        "",
    ])
    with open(args.run_log, "a", encoding="utf-8") as fh:
        fh.write(entry)
    sys.stdout.write(entry)
    return 0


if __name__ == "__main__":
    sys.exit(main())
