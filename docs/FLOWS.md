# Flows

# Capture flows (Stripe test mode)

Expected event types are my hypotheses, to be checked against the capture. Where they differ, the capture wins and the difference goes in FINDINGS/FRICTIONAL.

| Flow | What happens | Tag | Expected event types (hypothesis) | Expected Turnstile outcome |
|---|---|---|---|---|
| F1 | Card payment succeeds | yes | payment_intent.created, payment_intent.succeeded, charge.succeeded | Purchase admitted; reaches a paid state |
| F2 | Card declined, then retried successfully on the same PI | yes | payment_intent.created, payment_intent.payment_failed, charge.failed, then payment_intent.succeeded, charge.succeeded | Admitted; failure then paid, in legal order |
| F3 | Payment succeeds, then a full refund | yes | F1's events, then charge.refunded and refund.* | Paid, then refunded |
| F4 | Payment succeeds, then a partial refund | yes | F1's events, then charge.refunded and refund.* | Paid, then partially refunded |
| F5 | Payment succeeds, then a dispute | yes | F1's events, then charge.dispute.created (possibly more charge.dispute.*) | Paid, then disputed |
| F6 | Card payment succeeds, no tag | no | same as F1 | Every event rejected "purchase out of scope"; 0 delivered (E5) |
| F7 | 3D Secure (optional) | yes | includes payment_intent.requires_action | Skip if it needs a browser step |

Not covered by design: Checkout Sessions (PIs are created directly, so checkout.session.* mapping is untested against real data).