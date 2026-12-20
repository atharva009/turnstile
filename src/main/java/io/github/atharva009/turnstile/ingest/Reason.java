package io.github.atharva009.turnstile.ingest;

/**
 * The event_queue reason vocabulary, exactly as in the V1__core.sql CHECK
 * constraint (D2 removed the waiting and manual-release reasons).
 */
public enum Reason {
    WRONG_MODE("wrong mode"),
    EVENT_TYPE_OUT_OF_SCOPE("event type out of scope"),
    NO_PAYMENT_INTENT_YET("no PaymentIntent yet"),
    PURCHASE_OUT_OF_SCOPE("purchase out of scope"),
    PURCHASE_NEVER_ADMITTED("purchase never admitted"),
    UNPLACEABLE_MACHINE_SUSPECT("unplaceable: machine suspect"),
    ORDER_SERVICE_UNREACHABLE("order service unreachable"),
    PREMATURE_AWAITING_PREDECESSOR("premature: awaiting predecessor");

    private final String text;

    Reason(String text) {
        this.text = text;
    }

    public String text() {
        return text;
    }
}
