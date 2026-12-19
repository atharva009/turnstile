"""Shared helpers for reading capture files and resolving purchase keys.

Purchase-key mapping, exactly as docs/design/DESIGN-CONTEXT.md section 6:
    payment_intent.*                                            -> data.object.id
    charge.* | checkout.session.* | refund.* | charge.dispute.* -> data.object.payment_intent
Any other type is outside the mapped prefixes.
"""

import base64
import glob
import json
import os

SCOPE_KEY = "turnstile_scope"

_ID_PREFIXES = ("payment_intent.",)
_PI_PREFIXES = ("charge.", "checkout.session.", "refund.", "charge.dispute.")


def key_field(event_type):
    """'data.object.id', 'data.object.payment_intent', or None if unmapped."""
    if event_type.startswith(_ID_PREFIXES):
        return "data.object.id"
    if event_type.startswith(_PI_PREFIXES):
        return "data.object.payment_intent"
    return None


def purchase_key(event):
    """(key_field, key_value). key_field is None for unmapped types;
    key_value is None when the mapped field is null or missing."""
    field = key_field(event.get("type", ""))
    if field is None:
        return None, None
    obj = (event.get("data") or {}).get("object") or {}
    value = obj.get(field.rsplit(".", 1)[1])
    if isinstance(value, dict):  # expanded object
        value = value.get("id")
    return field, value


def scope_tag_present(event):
    obj = (event.get("data") or {}).get("object") or {}
    metadata = obj.get("metadata")
    return isinstance(metadata, dict) and SCOPE_KEY in metadata


def load_raw_captures(capture_dir):
    """Raw capture records in arrival order, each with a parsed 'event'."""
    records = []
    for path in sorted(glob.glob(os.path.join(capture_dir, "[0-9][0-9][0-9][0-9].json"))):
        with open(path, encoding="utf-8") as fh:
            rec = json.load(fh)
        body = base64.b64decode(rec["raw_body_b64"])
        rec["event"] = json.loads(body.decode("utf-8"))
        rec["file"] = os.path.basename(path)
        records.append(rec)
    records.sort(key=lambda r: r["seq"])
    return records


def load_manifest(capture_dir):
    with open(os.path.join(capture_dir, "manifest.json"), encoding="utf-8") as fh:
        return json.load(fh)


def is_preflight(event, manifest):
    """True for the capture run's preflight customer.created event, which is
    reported on its own line and left out of every per-flow count and check."""
    pre = manifest.get("preflight")
    if not pre:
        return False
    obj = (event.get("data") or {}).get("object") or {}
    return event.get("type") == pre["event_type"] and obj.get("id") == pre["object_id"]


def pi_to_flow(manifest):
    return {f["payment_intent"]: name
            for name, f in manifest["flows"].items() if f.get("payment_intent")}
