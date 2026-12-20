# Sources

Primary sources relied on in Phase 1. Each entry gives the URL or help command, the date it was read, and what it was used for.

## Stripe documentation (read 2026-12-18)

| Source | Used for |
|---|---|
| https://docs.stripe.com/webhooks#verify-manually | Manual signature verification in `scripts/capture/capture_server.py`. The `Stripe-Signature` header carries `t=` and one or more `v1=` values; signed_payload is the timestamp, a `.`, then the raw body; HMAC-SHA256 keyed with the endpoint signing secret; accept if any `v1` matches; default tolerance 5 minutes (300 s); verify against the raw, unmodified body. The fetched copy of the manual-verification section was partly a summary, not verbatim text. |
| https://docs.stripe.com/webhooks/signature | Checked; it is the "Manage webhook endpoints" page and has no manual procedure. |
| https://docs.stripe.com/testing | Test PaymentMethods: `pm_card_visa` (success), `pm_card_visa_chargeDeclined` (generic decline, `card_declined` / `generic_decline`), `pm_card_createDispute` (charge succeeds, then disputed as fraudulent), `pm_card_threeDSecure2Required` (3D Secure must be completed). The dispute and 3D Secure rows were read from a summarized copy of the page, not verbatim. |
| https://docs.stripe.com/api/payment_intents/create | `amount`, `currency`, `payment_method`, `confirm`, `metadata`, `automatic_payment_methods[enabled]`, `automatic_payment_methods[allow_redirects]=never` (then `return_url` is not required). |
| https://docs.stripe.com/api/payment_intents/confirm | `payment_method` on confirm; after a failed payment the PaymentIntent moves to `requires_payment_method` (or `canceled` once a confirmation limit is reached). The page does not state outright that it can be confirmed again with a new payment method; the capture shows whether it can. |
| https://docs.stripe.com/api/refunds/create | `payment_intent`, `amount` (partial refund up to the unrefunded remainder; omitted means the full remainder). |
| https://docs.stripe.com/api/events/object | Event fields `id`, `type`, `created`, `api_version`, `livemode`, `data.object`. |
| https://docs.stripe.com/api/charges/object | Charge `payment_intent` (nullable). |
| https://docs.stripe.com/api/refunds/object | Refund `payment_intent` (nullable). |
| https://docs.stripe.com/api/disputes/object | Dispute `payment_intent` (nullable) and `charge`. |

## Stripe CLI help (CLI 1.57.0, read 2026-12-18)

| Command | Used for |
|---|---|
| `stripe listen --help` | `--forward-to`, `--print-secret`; test mode is the default (`--live` is needed for live events); events use the account's default API version unless `--latest`. |
| `stripe get --help` | `--live` is needed for live requests, test is the default; `--show-headers`. |
| `stripe post --help` | `stripe post <path> -d key=value` for API calls, nested fields as `-d "metadata[key]=value"`. |
| `stripe help disputes list` | `--payment-intent` filter when polling for a dispute. |
| `stripe whoami` | Shows the logged-in account is a sandbox. |
| `stripe config --help` | Located the config file; keys are not stored in it. |
