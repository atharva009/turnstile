#!/usr/bin/env python3
"""Local capture server for Stripe test-mode webhook deliveries.

Binds 127.0.0.1 only. For every POST it writes one JSON file:
data/private/captures/<run_id>/<NNNN>.json holding the arrival sequence
number, the UTC receive time, the raw body (base64), the Stripe-Signature
header, and whether the signature verified. It always answers 200.

The signing secret is read from the STRIPE_CAPTURE_SECRET environment
variable and is never printed, logged or written.

Signature check follows https://docs.stripe.com/webhooks#verify-manually:
HMAC-SHA256 over "{t}.{raw_body}" keyed with the signing secret, accepted
if any v1 value matches and |now - t| <= 300 seconds.

Standard library only; Python 3.10+.
"""

import argparse
import base64
import datetime
import hashlib
import hmac
import json
import os
import re
import signal
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, HTTPServer

TOLERANCE_SECONDS = 300


def parse_signature_header(header):
    """Return (timestamp_or_None, [v1 signatures]) from a Stripe-Signature header."""
    timestamp = None
    v1 = []
    if not header:
        return None, v1
    for part in header.split(","):
        key, sep, value = part.strip().partition("=")
        if not sep:
            continue
        if key == "t":
            try:
                timestamp = int(value)
            except ValueError:
                return None, []
        elif key == "v1":
            v1.append(value)
    return timestamp, v1


_WHSEC = re.compile(r"whsec_[A-Za-z0-9]+")


def redact_header(header):
    """Header as stored on disk: any whsec_ token (Stripe documents unsigned
    debug fields such as secret= in this header) is replaced."""
    if header is None:
        return None
    return _WHSEC.sub("whsec_<redacted>", header)


def compute_signature(secret, timestamp, raw_body):
    signed_payload = str(timestamp).encode("ascii") + b"." + raw_body
    return hmac.new(secret.encode("utf-8"), signed_payload, hashlib.sha256).hexdigest()


def verify_signature(raw_body, header, secret, now=None, tolerance=TOLERANCE_SECONDS):
    """True when some v1 value matches and the timestamp is within tolerance."""
    if not secret:
        return False
    timestamp, signatures = parse_signature_header(header)
    if timestamp is None or not signatures:
        return False
    expected = compute_signature(secret, timestamp, raw_body)
    matched = False
    for candidate in signatures:
        if hmac.compare_digest(expected, candidate):
            matched = True
    if not matched:
        return False
    if now is None:
        now = int(time.time())
    return abs(now - timestamp) <= tolerance


class CaptureState:
    def __init__(self, out_dir, secret):
        self.out_dir = out_dir
        self.secret = secret
        self.lock = threading.Lock()
        self.seq = 0


def make_handler(state):
    class Handler(BaseHTTPRequestHandler):
        def do_POST(self):
            length = int(self.headers.get("Content-Length") or 0)
            raw_body = self.rfile.read(length) if length > 0 else b""
            received = datetime.datetime.now(datetime.timezone.utc)
            header = self.headers.get("Stripe-Signature")
            sig_valid = verify_signature(raw_body, header, state.secret,
                                         now=int(received.timestamp()))
            with state.lock:
                state.seq += 1
                seq = state.seq
                record = {
                    "seq": seq,
                    "received_at_utc": received.isoformat(timespec="microseconds"),
                    "path": self.path,
                    "raw_body_b64": base64.b64encode(raw_body).decode("ascii"),
                    "stripe_signature": redact_header(header),
                    "sig_valid": sig_valid,
                }
                path = os.path.join(state.out_dir, "%04d.json" % seq)
                tmp = path + ".tmp"
                with open(tmp, "w", encoding="utf-8") as fh:
                    json.dump(record, fh, indent=2)
                    fh.write("\n")
                os.replace(tmp, path)
            self.send_response(200)
            self.send_header("Content-Type", "text/plain")
            self.send_header("Content-Length", "2")
            self.end_headers()
            self.wfile.write(b"ok")
            print("captured %04d sig_valid=%s bytes=%d" % (seq, sig_valid, len(raw_body)),
                  flush=True)

        def log_message(self, fmt, *args):
            # Default access logging is replaced by the single line in do_POST,
            # which never includes headers.
            return

    return Handler


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--port", type=int, required=True)
    parser.add_argument("--run-id", required=True)
    parser.add_argument("--captures-dir", default=os.path.join("data", "private", "captures"))
    args = parser.parse_args(argv)

    secret = os.environ.get("STRIPE_CAPTURE_SECRET", "")
    if not secret:
        print("STRIPE_CAPTURE_SECRET is not set; refusing to start", file=sys.stderr)
        return 2

    out_dir = os.path.join(args.captures_dir, args.run_id)
    os.makedirs(out_dir, exist_ok=True)
    state = CaptureState(out_dir, secret)
    server = HTTPServer(("127.0.0.1", args.port), make_handler(state))
    def _stop(signum, frame):
        raise KeyboardInterrupt

    signal.signal(signal.SIGTERM, _stop)
    print("capture server listening on 127.0.0.1:%d, writing to %s" % (args.port, out_dir),
          flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
        print("capture server stopped after %d deliveries" % state.seq, flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
