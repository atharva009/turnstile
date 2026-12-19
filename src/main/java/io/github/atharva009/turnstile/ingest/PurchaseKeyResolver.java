package io.github.atharva009.turnstile.ingest;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * C2 purchase-key mapping (DESIGN-CONTEXT section 6), with no Stripe call:
 * <pre>
 *   payment_intent.*                                            -> data.object.id
 *   charge.* | checkout.session.* | refund.* | charge.dispute.* -> data.object.payment_intent
 * </pre>
 * Any other type is unmapped. A mapped field that is null or missing gives a null key.
 */
public final class PurchaseKeyResolver {

    /** {@code mapped=false}: type out of scope. {@code key=null} with {@code mapped=true}: no PaymentIntent yet. */
    public record Resolution(boolean mapped, String key) {
    }

    public static boolean isPaymentIntentType(String type) {
        return type.startsWith("payment_intent.");
    }

    public Resolution resolve(String type, JsonNode dataObject) {
        String field;
        if (isPaymentIntentType(type)) {
            field = "id";
        } else if (type.startsWith("charge.") || type.startsWith("checkout.session.")
                || type.startsWith("refund.") || type.startsWith("charge.dispute.")) {
            field = "payment_intent";
        } else {
            return new Resolution(false, null);
        }
        if (dataObject == null) {
            return new Resolution(true, null);
        }
        JsonNode value = dataObject.get(field);
        if (value == null || value.isNull()) {
            return new Resolution(true, null);
        }
        if (value.isObject()) { // an expanded object: use its id
            JsonNode id = value.get("id");
            return new Resolution(true, id == null || id.isNull() ? null : id.asText());
        }
        return new Resolution(true, value.asText());
    }
}
