package io.github.atharva009.turnstile.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.atharva009.turnstile.TurnstileProperties;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

/**
 * C2 resolver and C3 queue insert for one verified event, in ONE transaction
 * (DESIGN-CONTEXT sections 4 and 6, the Step 30 logic). The caller responds only
 * after this method returns, i.e. after the commit.
 */
@Service
public class IngestService {

    public static final String PENDING = "pending";
    public static final String REJECTED = "rejected";

    /** What happened to the event. {@code duplicate=true}: nothing was written. */
    public record Outcome(boolean duplicate, String status, Reason reason) {
        static final Outcome DUPLICATE = new Outcome(true, null, null);
    }

    private final IngestRepository repo;
    private final PurchaseKeyResolver resolver = new PurchaseKeyResolver();
    private final TurnstileProperties properties;
    private final ScopeProperties scope;

    public IngestService(IngestRepository repo, TurnstileProperties properties, ScopeProperties scope) {
        this.repo = repo;
        this.properties = properties;
        this.scope = scope;
    }

    @Transactional
    public Outcome ingest(StripeEvent ev) {
        // Mode check (D1): a mismatch is recorded, with no purchase key.
        boolean liveConfigured = properties.mode() == TurnstileProperties.Mode.LIVE;
        if (ev.livemode() != liveConfigured) {
            return insert(ev, null, REJECTED, Reason.WRONG_MODE);
        }

        PurchaseKeyResolver.Resolution r = resolver.resolve(ev.type(), ev.dataObject());
        if (!r.mapped()) {
            return insert(ev, null, REJECTED, Reason.EVENT_TYPE_OUT_OF_SCOPE);
        }
        if (r.key() == null) {
            return insert(ev, null, REJECTED, Reason.NO_PAYMENT_INTENT_YET);
        }
        String key = r.key();
        repo.ensurePurchase(key);
        IngestRepository.PurchaseScope purchase = repo.lockPurchase(key);

        if (PurchaseKeyResolver.isPaymentIntentType(ev.type())) {
            if (isTagged(ev.dataObject())) {
                if (purchase.outOfScope()) {
                    // Not specified by the design: a tagged PaymentIntent for a purchase already
                    // marked out of scope. Admitting it would violate the
                    // NOT (admitted AND out_of_scope) check, so it is rejected like the purchase.
                    return insert(ev, key, REJECTED, Reason.PURCHASE_OUT_OF_SCOPE);
                }
                if (!purchase.admitted()) {
                    repo.admit(key);
                }
                repo.repend(key, List.of(Reason.PURCHASE_NEVER_ADMITTED, Reason.PREMATURE_AWAITING_PREDECESSOR));
                return insert(ev, key, PENDING, null);
            }
            if (purchase.admitted()) {
                return insert(ev, key, PENDING, null); // sticky admission
            }
            repo.markOutOfScope(key);
            Outcome outcome = insert(ev, key, REJECTED, Reason.PURCHASE_OUT_OF_SCOPE);
            repo.rejectOpenRows(key, Reason.PURCHASE_OUT_OF_SCOPE);
            return outcome;
        }

        if (purchase.outOfScope()) {
            return insert(ev, key, REJECTED, Reason.PURCHASE_OUT_OF_SCOPE);
        }
        return insert(ev, key, PENDING, null);
    }

    private boolean isTagged(JsonNode dataObject) {
        if (dataObject == null) {
            return false;
        }
        JsonNode value = dataObject.path("metadata").get(scope.tagKey());
        return value != null && value.isTextual() && value.asText().equals(scope.tagValue());
    }

    private Outcome insert(StripeEvent ev, String key, String status, Reason reason) {
        if (repo.insertEvent(ev, key, status, reason) == 0) {
            // Duplicate event_id: roll back everything this transaction did, so a
            // duplicate writes nothing, then answer 200.
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return Outcome.DUPLICATE;
        }
        return new Outcome(false, status, reason);
    }
}
