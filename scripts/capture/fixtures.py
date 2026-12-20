"""Loading committed fixtures (data/fixtures/stripe) for one named run."""

import glob
import json
import os
import re

DEFAULT_DIR = os.path.join("data", "fixtures", "stripe")
FLOW_DIR = re.compile(r"^F\d+$")


class RunMismatch(Exception):
    pass


def load_fixtures(run_id, fixtures_dir=DEFAULT_DIR):
    """(manifest, events) for run_id. events is a list of dicts with keys
    seq (arrival number), folder (flow name, 'preflight' or 'unmatched') and
    event, sorted by arrival. Raises RunMismatch if the fixtures hold a
    different run."""
    with open(os.path.join(fixtures_dir, "manifest.json"), encoding="utf-8") as fh:
        manifest = json.load(fh)
    if manifest.get("run_id") != run_id:
        raise RunMismatch("fixtures hold run %r, not %r" % (manifest.get("run_id"), run_id))
    events = []
    for path in glob.glob(os.path.join(fixtures_dir, "*", "[0-9][0-9][0-9][0-9].json")):
        folder = os.path.basename(os.path.dirname(path))
        with open(path, encoding="utf-8") as fh:
            event = json.load(fh)
        events.append({"seq": int(os.path.basename(path)[:4]), "folder": folder, "event": event})
    events.sort(key=lambda e: e["seq"])
    return manifest, events
