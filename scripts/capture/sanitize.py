#!/usr/bin/env python3
"""Turn one raw capture run into committed fixtures.

Usage (from the repository root):
    python3.12 scripts/capture/sanitize.py --run-id <run_id>

Reads data/private/captures/<run_id>/ (raw deliveries and manifest.json) and
writes data/fixtures/stripe/<flow>/<NNNN>.json with the parsed event JSON
only (no signature header, no receive time). NNNN is the arrival sequence
number, so file names keep arrival order. The preflight event goes to
data/fixtures/stripe/preflight/. A sanitized copy of the manifest goes to
data/fixtures/stripe/manifest.json.

Replaced with fixed placeholders (non-null values only):
  - client_secret values
  - email, receipt_email, name, phone values, and every value inside an
    "address" object
  - receipt_url and any other URL that is not a public Stripe docs page
    (https://docs.stripe.com/... or https://stripe.com/docs/...)
  - card fingerprint values
  - IP addresses (ip_address keys and any IPv4-looking string)
  - email addresses inside any other string
  - acct_ ids inside any string
Never changed: id, type, created, api_version, livemode, data.object.id,
data.object.payment_intent, data.object.metadata, data.object.status, and
every key containing "amount". The script checks this after sanitizing and
exits non-zero if any of them differ.

Prints every replaced field path with its count and writes the same list to
docs/evidence/SANITIZE-REPORT.md. Standard library only; Python 3.10+.
"""

import argparse
import collections
import copy
import glob
import json
import os
import re
import shutil
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from events import is_preflight, load_manifest, load_raw_captures, pi_to_flow, purchase_key  # noqa: E402

PLACEHOLDERS = {
    "client_secret": "REDACTED_CLIENT_SECRET",
    "email": "redacted@example.invalid",
    "name": "REDACTED NAME",
    "phone": "+10000000000",
    "address": "REDACTED",
    "url": "https://example.invalid/redacted",
    "fingerprint": "REDACTED_FINGERPRINT",
    "ip": "192.0.2.1",  # TEST-NET-1, RFC 5737
    "acct": "acct_REDACTED",
}

EMAIL_KEYS = {"email", "receipt_email"}
PERSON_KEYS = {"name": "name", "phone": "phone"}
IP_KEYS = {"ip_address", "ip"}
ALLOWED_URL = re.compile(r"^https://(docs\.stripe\.com/|stripe\.com/docs/)")  # public docs pages
URL = re.compile(r"^https?://")
EMAIL_IN_TEXT = re.compile(r"[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}")
IPV4 = re.compile(r"^\d{1,3}(\.\d{1,3}){3}$")
ACCT = re.compile(r"acct_[A-Za-z0-9]+")

PROTECTED_PATHS = (
    ("id",), ("type",), ("created",), ("api_version",), ("livemode",),
    ("data", "object", "id"), ("data", "object", "payment_intent"),
    ("data", "object", "metadata"), ("data", "object", "status"),
)


def _norm(path):
    return re.sub(r"\[\d+\]", "[]", path)


def _replace_string(key, value, path, counts, in_address):
    """Return the sanitized value of one string leaf."""
    def hit(kind):
        counts[_norm(path)] += 1
        return PLACEHOLDERS[kind]

    if "amount" in key:
        return value
    if key == "client_secret":
        return hit("client_secret")
    if in_address:
        return hit("address")
    if key in EMAIL_KEYS:
        return hit("email")
    if key in PERSON_KEYS:
        return hit(PERSON_KEYS[key])
    if key == "fingerprint":
        return hit("fingerprint")
    if key in IP_KEYS or IPV4.match(value):
        return hit("ip")
    if URL.match(value) and not ALLOWED_URL.match(value):
        return hit("url")
    new = EMAIL_IN_TEXT.sub(PLACEHOLDERS["email"], value)
    new = ACCT.sub(PLACEHOLDERS["acct"], new)
    if new != value:
        counts[_norm(path)] += 1
    return new


def _walk(value, key, path, counts, in_address):
    if isinstance(value, dict):
        out = {}
        for k, v in value.items():
            p = "%s.%s" % (path, k) if path else k
            protected = tuple(p.split(".")) in PROTECTED_PATHS
            if protected:
                out[k] = v
            else:
                out[k] = _walk(v, k, p, counts, in_address or k == "address")
        return out
    if isinstance(value, list):
        return [_walk(v, key, "%s[%d]" % (path, i), counts, in_address)
                for i, v in enumerate(value)]
    if isinstance(value, str):
        return _replace_string(key, value, path, counts, in_address)
    return value


def sanitize_event(event, counts=None):
    """Sanitized deep copy of one event; counts collects replaced paths."""
    if counts is None:
        counts = collections.Counter()
    return _walk(copy.deepcopy(event), "", "", counts, False)


def _get(d, path):
    for k in path:
        if not isinstance(d, dict) or k not in d:
            return ("<absent>",)
        d = d[k]
    return d


def _amount_leaves(value, path=""):
    if isinstance(value, dict):
        for k, v in value.items():
            p = "%s.%s" % (path, k) if path else k
            if "amount" in k and not isinstance(v, (dict, list)):
                yield p, v
            yield from _amount_leaves(v, p)
    elif isinstance(value, list):
        for i, v in enumerate(value):
            yield from _amount_leaves(v, "%s[%d]" % (path, i))


def protected_fields_unchanged(original, sanitized):
    """List of protected field paths whose values differ (empty when all kept)."""
    diffs = [".".join(p) for p in PROTECTED_PATHS if _get(original, p) != _get(sanitized, p)]
    if dict(_amount_leaves(original)) != dict(_amount_leaves(sanitized)):
        diffs.append("amount fields")
    return diffs


SECRET_SHAPES = (
    ("Stripe key `sk_`/`rk_`/`pk_` + `live_`/`test_`", re.compile(r"(sk|rk|pk)_(live|test)_[A-Za-z0-9]+")),
    ("webhook secret `whsec_...`", re.compile(r"whsec_[A-Za-z0-9]+")),
    ("client secret pattern `_secret_...`", re.compile(r"_secret_[A-Za-z0-9]+")),
    ("email address", EMAIL_IN_TEXT),
    ("`acct_` id", ACCT),
)


def scan_fixtures(fixtures_dir):
    """[(label, match count)] over every JSON file under fixtures_dir."""
    counts = collections.Counter()
    for dirpath, _, names in os.walk(fixtures_dir):
        for name in names:
            if name.endswith(".json"):
                with open(os.path.join(dirpath, name), encoding="utf-8") as fh:
                    text = fh.read()
                for label, rx in SECRET_SHAPES:
                    counts[label] += len(rx.findall(text))
    return [(label, counts[label]) for label, _ in SECRET_SHAPES]


def main(argv=None):
    parser = argparse.ArgumentParser(description="Sanitize one capture run into fixtures.")
    parser.add_argument("--run-id", required=True)
    parser.add_argument("--captures-dir", default=os.path.join("data", "private", "captures"))
    parser.add_argument("--fixtures-dir", default=os.path.join("data", "fixtures", "stripe"))
    parser.add_argument("--report", default=os.path.join("docs", "evidence", "SANITIZE-REPORT.md"))
    args = parser.parse_args(argv)

    capture_dir = os.path.join(args.captures_dir, args.run_id)
    if not os.path.isdir(capture_dir):
        print("no such capture run: %s" % capture_dir, file=sys.stderr)
        return 2
    manifest = load_manifest(capture_dir)
    if manifest.get("run_id") != args.run_id:
        print("manifest run_id %r does not match --run-id %r" % (manifest.get("run_id"), args.run_id),
              file=sys.stderr)
        return 2

    existing = os.path.join(args.fixtures_dir, "manifest.json")
    if os.path.exists(existing):
        with open(existing, encoding="utf-8") as fh:
            old_run = json.load(fh).get("run_id")
        if old_run != args.run_id:
            print("fixtures already hold run %r; refusing to mix in %r" % (old_run, args.run_id),
                  file=sys.stderr)
            return 2
        # Same run: rewrite the fixture files this script owns.
        for sub in glob.glob(os.path.join(args.fixtures_dir, "*")):
            if os.path.isdir(sub):
                shutil.rmtree(sub)

    flows = pi_to_flow(manifest)
    records = load_raw_captures(capture_dir)
    counts = collections.Counter()
    written = collections.Counter()
    failures = []
    for rec in records:
        event = rec["event"]
        if is_preflight(event, manifest):
            folder = "preflight"
        else:
            _, key = purchase_key(event)
            folder = flows.get(key) or "unmatched"
        clean = sanitize_event(event, counts)
        diffs = protected_fields_unchanged(event, clean)
        if diffs:
            failures.append((rec["seq"], diffs))
        out_dir = os.path.join(args.fixtures_dir, folder)
        os.makedirs(out_dir, exist_ok=True)
        with open(os.path.join(out_dir, "%04d.json" % rec["seq"]), "w", encoding="utf-8") as fh:
            json.dump(clean, fh, indent=2, sort_keys=False)
            fh.write("\n")
        written[folder] += 1

    fixture_manifest = {
        "run_id": manifest["run_id"],
        "source": "data/private/captures/%s (not committed)" % manifest["run_id"],
        "preflight": manifest.get("preflight"),
        "flows": manifest["flows"],
    }
    with open(existing, "w", encoding="utf-8") as fh:
        json.dump(fixture_manifest, fh, indent=2)
        fh.write("\n")

    if failures:
        for seq, diffs in failures:
            print("PROTECTED FIELD CHANGED in %04d: %s" % (seq, ", ".join(diffs)), file=sys.stderr)
        return 1

    command = "python3.12 scripts/capture/sanitize.py --run-id %s" % args.run_id
    lines = [
        "# Sanitize report",
        "",
        "Generated by `scripts/capture/sanitize.py`. Command, from the repository root:",
        "",
        "```sh",
        command,
        "```",
        "",
        "- Run: `%s`" % args.run_id,
        "- Events read: %d" % len(records),
        "- Fixture files written: %d (%s)" % (sum(written.values()), ", ".join(
            "%s: %d" % (k, v) for k, v in sorted(written.items()))),
        "- Protected fields changed: %d" % len(failures),
        "",
        "## Field paths replaced",
        "",
        "`[]` stands for any list index. Counts are replaced values; null values are left null and not counted.",
        "",
        "| Field path | Replaced |",
        "|---|---|",
    ]
    for path, n in sorted(counts.items()):
        lines.append("| `%s` | %d |" % (path, n))
    if not counts:
        lines.append("| (none) | 0 |")
    lines += [
        "",
        "## Kept unchanged by rule",
        "",
        "`id`, `type`, `created`, `api_version`, `livemode`, `data.object.id`, "
        "`data.object.payment_intent`, `data.object.metadata`, `data.object.status`, "
        "and every key containing `amount`.",
        "",
    ]
    scan = scan_fixtures(args.fixtures_dir)
    lines += [
        "## Secret-shaped values in the written fixtures",
        "",
        "Scan of every JSON file under `%s` after writing:" % args.fixtures_dir,
        "",
        "| Pattern | Matches |",
        "|---|---|",
    ]
    for label, n in scan:
        lines.append("| %s | %d |" % (label, n))
    lines += [
        "",
        "## Accepted items",
        "",
        "- Fixture ids are kept unchanged (decision D20). The test-mode account segment that appears inside "
        "object and event ids is an object identifier, not a credential.",
        "",
    ]
    os.makedirs(os.path.dirname(args.report), exist_ok=True)
    with open(args.report, "w", encoding="utf-8") as fh:
        fh.write("\n".join(lines))

    print("run %s: %d events -> %s" % (args.run_id, len(records), args.fixtures_dir))
    for k, v in sorted(written.items()):
        print("  %s: %d files" % (k, v))
    print("replaced field paths:")
    for path, n in sorted(counts.items()):
        print("  %-70s %d" % (path, n))
    print("report: %s" % args.report)
    return 0


if __name__ == "__main__":
    sys.exit(main())
