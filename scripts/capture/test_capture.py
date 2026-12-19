import hashlib
import hmac
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from capture_server import redact_header, verify_signature  # noqa: E402

FAKE_SECRET = "fake-test-secret-not-from-stripe"
NOW = 1_800_000_000
BODY = b'{"id":"evt_test_fixture","object":"event","type":"payment_intent.created"}'


def sign(secret, timestamp, body):
    payload = str(timestamp).encode("ascii") + b"." + body
    return hmac.new(secret.encode("utf-8"), payload, hashlib.sha256).hexdigest()


class VerifySignatureTests(unittest.TestCase):
    def test_known_answer_valid(self):
        header = "t=%d,v1=%s" % (NOW, sign(FAKE_SECRET, NOW, BODY))
        self.assertTrue(verify_signature(BODY, header, FAKE_SECRET, now=NOW))

    def test_known_answer_digest(self):
        # Fixed vector: HMAC-SHA256 of b"1800000000." + BODY under FAKE_SECRET,
        # computed with hmac/hashlib, so the check does not just mirror the code.
        expected = hmac.new(FAKE_SECRET.encode(), b"1800000000." + BODY, hashlib.sha256).hexdigest()
        header = "t=1800000000,v1=" + expected
        self.assertTrue(verify_signature(BODY, header, FAKE_SECRET, now=NOW))

    def test_tampered_body_invalid(self):
        header = "t=%d,v1=%s" % (NOW, sign(FAKE_SECRET, NOW, BODY))
        tampered = BODY.replace(b"created", b"succeeded")
        self.assertFalse(verify_signature(tampered, header, FAKE_SECRET, now=NOW))

    def test_timestamp_301_seconds_old_invalid(self):
        old = NOW - 301
        header = "t=%d,v1=%s" % (old, sign(FAKE_SECRET, old, BODY))
        self.assertFalse(verify_signature(BODY, header, FAKE_SECRET, now=NOW))

    def test_timestamp_300_seconds_old_valid(self):
        old = NOW - 300
        header = "t=%d,v1=%s" % (old, sign(FAKE_SECRET, old, BODY))
        self.assertTrue(verify_signature(BODY, header, FAKE_SECRET, now=NOW))

    def test_two_v1_only_second_matches_valid(self):
        wrong = sign("some-other-secret", NOW, BODY)
        right = sign(FAKE_SECRET, NOW, BODY)
        header = "t=%d,v1=%s,v1=%s" % (NOW, wrong, right)
        self.assertTrue(verify_signature(BODY, header, FAKE_SECRET, now=NOW))

    def test_v0_only_invalid(self):
        header = "t=%d,v0=%s" % (NOW, sign(FAKE_SECRET, NOW, BODY))
        self.assertFalse(verify_signature(BODY, header, FAKE_SECRET, now=NOW))

    def test_missing_header_invalid(self):
        self.assertFalse(verify_signature(BODY, None, FAKE_SECRET, now=NOW))


class RedactHeaderTests(unittest.TestCase):
    def test_whsec_token_removed_and_signature_kept(self):
        token = "whsec_" + "Fake0123456789abcdef"
        header = "t=1,v1=abc,secret=" + token
        stored = redact_header(header)
        self.assertNotIn(token, stored)
        self.assertIn("v1=abc", stored)


if __name__ == "__main__":
    unittest.main()
