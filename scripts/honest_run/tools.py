#!/usr/bin/env python3
"""Small helpers for scripts/honest_run/honest_run.sh. Standard library only; Python 3.10+.

    tools.py redact [--out FILE]        stdin -> stdout (and appended to FILE), secrets masked;
                                        ignores SIGINT so the transcript survives Ctrl-C
    tools.py sign BODY_FILE             prints a Stripe-Signature header for the body, signed now
                                        with the secret in $STRIPE_WEBHOOK_SECRET (never printed)
    tools.py wrong-mode IN OUT NEW_ID   writes IN's event with livemode=true and id NEW_ID to OUT
    tools.py b64decode OUT              base64 on stdin -> bytes in OUT
    tools.py note FILE NAME [k=v ...]   appends {"name": NAME, k: v, ...} as one JSON line to FILE
                                        (integers and true/false are converted)
    tools.py now-ms                     prints the wall clock in epoch milliseconds
"""

import base64
import hashlib
import hmac
import json
import os
import re
import signal
import sys
import time

# A secret-shaped value: the prefix followed by at least 8 key characters. A prefix in
# prose ("the whsec_ secret", "sk_live_...") is left alone.
SECRET_PATTERNS = [
    (re.compile(r"whsec_[A-Za-z0-9]{8,}"), "whsec_<redacted>"),
    (re.compile(r"\b(sk|rk|pk)_(live|test)_[A-Za-z0-9]{8,}"), r"\1_\2_<redacted>"),
]


def redact_line(line):
    for rx, repl in SECRET_PATTERNS:
        line = rx.sub(repl, line)
    return line


def cmd_redact(args):
    signal.signal(signal.SIGINT, signal.SIG_IGN)
    signal.signal(signal.SIGHUP, signal.SIG_IGN)  # a closed terminal must not cut the transcript short
    out = None
    if len(args) == 2 and args[0] == "--out":
        out = open(args[1], "a", encoding="utf-8")
    terminal_ok = True
    for line in sys.stdin:
        clean = redact_line(line)
        if terminal_ok:
            try:
                sys.stdout.write(clean)
                sys.stdout.flush()
            except OSError:  # the terminal went away (SIGHUP): keep writing the transcript file
                terminal_ok = False
        if out:
            out.write(clean)
            out.flush()
    return 0


def stripe_header(body, secret, t):
    sig = hmac.new(secret.encode("utf-8"), str(t).encode("ascii") + b"." + body, hashlib.sha256).hexdigest()
    return "t=%d,v1=%s" % (t, sig)


def cmd_sign(args):
    secret = os.environ.get("STRIPE_WEBHOOK_SECRET", "")
    if not secret:
        sys.stderr.write("STRIPE_WEBHOOK_SECRET is not set\n")
        return 2
    with open(args[0], "rb") as fh:
        body = fh.read()
    print(stripe_header(body, secret, int(time.time())))
    return 0


def cmd_wrong_mode(args):
    src, dst, new_id = args
    with open(src, encoding="utf-8") as fh:
        event = json.load(fh)
    event["id"] = new_id
    event["livemode"] = True
    with open(dst, "w", encoding="utf-8") as fh:
        json.dump(event, fh, indent=2)
        fh.write("\n")
    return 0


def cmd_b64decode(args):
    data = base64.b64decode(sys.stdin.read().strip())
    with open(args[0], "wb") as fh:
        fh.write(data)
    return 0


def convert(v):
    if re.fullmatch(r"-?\d+", v):
        return int(v)
    if v in ("true", "false"):
        return v == "true"
    return v


def cmd_note(args):
    path, name = args[0], args[1]
    rec = {"name": name}
    for kv in args[2:]:
        k, _, v = kv.partition("=")
        rec[k] = convert(v)
    with open(path, "a", encoding="utf-8") as fh:
        fh.write(json.dumps(rec) + "\n")
    return 0


def main(argv):
    if not argv:
        sys.stderr.write(__doc__)
        return 2
    cmd, args = argv[0], argv[1:]
    if cmd == "redact":
        return cmd_redact(args)
    if cmd == "sign":
        return cmd_sign(args)
    if cmd == "wrong-mode":
        return cmd_wrong_mode(args)
    if cmd == "b64decode":
        return cmd_b64decode(args)
    if cmd == "note":
        return cmd_note(args)
    if cmd == "now-ms":
        print(int(time.time() * 1000))
        return 0
    sys.stderr.write("unknown command %s\n" % cmd)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
