import collections
import copy
import json
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from sanitize import protected_fields_unchanged, sanitize_event  # noqa: E402

FAKE_CLIENT_SECRET = "pi_FAKE000000000000_secret_FAKEfakeFAKE"
FAKE_EMAIL = "someone@example.com"
FAKE_ACCT = "acct_FAKE00000000000"

SYNTHETIC = {
    "id": "evt_FAKE0000000000",
    "object": "event",
    "type": "charge.succeeded",
    "created": 1800000000,
    "api_version": "2026-11-18.endive",
    "livemode": False,
    "data": {
        "object": {
            "id": "ch_FAKE0000000000",
            "object": "charge",
            "payment_intent": "pi_FAKE000000000000",
            "metadata": {"turnstile_scope": "one_time"},
            "status": "succeeded",
            "amount": 2000,
            "amount_refunded": 500,
            "client_secret": FAKE_CLIENT_SECRET,
            "receipt_email": FAKE_EMAIL,
            "description": "paid by " + FAKE_EMAIL + " via " + FAKE_ACCT,
            "on_behalf_of": FAKE_ACCT,
            "receipt_url": "https://pay.stripe.com/receipts/payment/FAKE",
            "billing_details": {"address": {"line1": "1 Fake St", "city": None}},
        }
    },
}


class SanitizeTests(unittest.TestCase):
    def setUp(self):
        self.counts = collections.Counter()
        self.clean = sanitize_event(SYNTHETIC, self.counts)
        self.text = json.dumps(self.clean)

    def test_client_secret_email_and_acct_replaced(self):
        self.assertNotIn(FAKE_CLIENT_SECRET, self.text)
        self.assertNotIn(FAKE_EMAIL, self.text)
        self.assertNotIn(FAKE_ACCT, self.text)

    def test_turnstile_read_fields_unchanged(self):
        obj, src = self.clean["data"]["object"], SYNTHETIC["data"]["object"]
        for key in ("id", "type", "created", "api_version", "livemode"):
            self.assertEqual(self.clean[key], SYNTHETIC[key])
        for key in ("id", "payment_intent", "metadata", "status", "amount", "amount_refunded"):
            self.assertEqual(obj[key], src[key])
        self.assertEqual(protected_fields_unchanged(SYNTHETIC, self.clean), [])

    def test_other_personal_fields_replaced_and_null_kept(self):
        obj = self.clean["data"]["object"]
        self.assertEqual(obj["receipt_url"], "https://example.invalid/redacted")
        self.assertNotEqual(obj["billing_details"]["address"]["line1"], "1 Fake St")
        self.assertIsNone(obj["billing_details"]["address"]["city"])

    def test_counts_name_each_replaced_path(self):
        for path in ("data.object.client_secret", "data.object.receipt_email",
                     "data.object.description", "data.object.on_behalf_of",
                     "data.object.receipt_url", "data.object.billing_details.address.line1"):
            self.assertEqual(self.counts[path], 1, path)

    def test_input_not_mutated(self):
        before = copy.deepcopy(SYNTHETIC)
        sanitize_event(SYNTHETIC)
        self.assertEqual(SYNTHETIC, before)


if __name__ == "__main__":
    unittest.main()
