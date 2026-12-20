package io.github.atharva009.turnstile.worker;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * C4/C5/C7 configuration under {@code turnstile.worker}, validated at startup
 * (the constructors throw, so an invalid value fails application startup).
 *
 * <pre>
 *   enabled                     false turns off the worker threads and the H sweeper schedule
 *   rate-per-second             R: the cap on deliveries per second at the order service (E6, D25)
 *   rate-margin                 the worker paces at rate-margin x R (default 0.9), in (0, 1] (D25)
 *   delivery-timeout            T: C7 connect and request timeout
 *   lease                       L: claim lease; default 10 x T; must exceed T + commit-budget
 *   commit-budget               time allowed for the outcome commit after the HTTP call
 *   threads                     worker thread count
 *   poll-interval               sleep after a claim attempt finds nothing
 *   backoff.base/.max/.jitter   retry delay = base x 2^attempt, +/- jitter, capped at max (D3)
 *   unreachable-after-attempts  at attempt >= this, reason 'order service unreachable' (D3)
 *   hold-timeout                H: held rows older than this are swept
 *   sweeper-interval            how often the H sweeper runs
 *   order-service-url           C7 target (required when enabled)
 *   delivery-secret             HMAC secret for X-Turnstile-Signature (required when enabled; never logged)
 * </pre>
 */
@ConfigurationProperties(prefix = "turnstile.worker")
public record WorkerProperties(
        boolean enabled,
        double ratePerSecond,
        double rateMargin,
        Duration deliveryTimeout,
        Duration lease,
        Duration commitBudget,
        int threads,
        Duration pollInterval,
        Backoff backoff,
        int unreachableAfterAttempts,
        Duration holdTimeout,
        Duration sweeperInterval,
        String orderServiceUrl,
        String deliverySecret) {

    public record Backoff(Duration base, Duration max, double jitter) {
        public Backoff {
            requirePositive(base, "turnstile.worker.backoff.base");
            requirePositive(max, "turnstile.worker.backoff.max");
            if (max.compareTo(base) < 0) {
                throw new IllegalArgumentException("turnstile.worker.backoff.max must be >= backoff.base");
            }
            if (jitter < 0 || jitter >= 1) {
                throw new IllegalArgumentException("turnstile.worker.backoff.jitter must be in [0, 1)");
            }
        }
    }

    public WorkerProperties {
        if (!(ratePerSecond > 0)) {
            throw new IllegalArgumentException("turnstile.worker.rate-per-second (R) must be > 0");
        }
        if (!(rateMargin > 0 && rateMargin <= 1)) {
            throw new IllegalArgumentException("turnstile.worker.rate-margin must be in (0, 1]");
        }
        requirePositive(deliveryTimeout, "turnstile.worker.delivery-timeout (T)");
        requirePositive(commitBudget, "turnstile.worker.commit-budget");
        if (lease == null) {
            lease = deliveryTimeout.multipliedBy(10);
        }
        if (lease.compareTo(deliveryTimeout.plus(commitBudget)) <= 0) {
            throw new IllegalArgumentException("startup invariant violated: turnstile.worker.lease (L = " + lease
                    + ") must be greater than delivery-timeout (T = " + deliveryTimeout + ") + commit-budget ("
                    + commitBudget + ")");
        }
        if (threads < 1) {
            throw new IllegalArgumentException("turnstile.worker.threads must be >= 1");
        }
        requirePositive(pollInterval, "turnstile.worker.poll-interval");
        if (backoff == null) {
            throw new IllegalArgumentException("turnstile.worker.backoff is required");
        }
        if (unreachableAfterAttempts < 1) {
            throw new IllegalArgumentException("turnstile.worker.unreachable-after-attempts must be >= 1");
        }
        requirePositive(holdTimeout, "turnstile.worker.hold-timeout (H)");
        requirePositive(sweeperInterval, "turnstile.worker.sweeper-interval");
        if (orderServiceUrl != null && orderServiceUrl.isBlank()) {
            orderServiceUrl = null;
        }
        if (deliverySecret != null && deliverySecret.isBlank()) {
            deliverySecret = null;
        }
        if (enabled) {
            if (orderServiceUrl == null) {
                throw new IllegalArgumentException(
                        "turnstile.worker.order-service-url is required when the worker is enabled "
                                + "(set TURNSTILE_ORDER_SERVICE_URL, or TURNSTILE_WORKER_ENABLED=false)");
            }
            URI uri;
            try {
                uri = URI.create(orderServiceUrl);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("turnstile.worker.order-service-url is not a valid URI");
            }
            if (!"http".equals(uri.getScheme()) && !"https".equals(uri.getScheme())) {
                throw new IllegalArgumentException("turnstile.worker.order-service-url must be http or https");
            }
            if (deliverySecret == null) {
                throw new IllegalArgumentException(
                        "turnstile.worker.delivery-secret is required when the worker is enabled "
                                + "(set TURNSTILE_DELIVERY_SECRET, or TURNSTILE_WORKER_ENABLED=false)");
            }
        }
    }

    /** The token-bucket rate: rate-margin x R (D25). */
    public double pacingRate() {
        return ratePerSecond * rateMargin;
    }

    private static void requirePositive(Duration d, String name) {
        if (d == null || d.isNegative() || d.isZero()) {
            throw new IllegalArgumentException(name + " must be a positive duration");
        }
    }

    /** Never expose the delivery secret through logging or string conversion. */
    @Override
    public String toString() {
        return "WorkerProperties[enabled=" + enabled + ", ratePerSecond=" + ratePerSecond + ", rateMargin=" + rateMargin + ", deliveryTimeout="
                + deliveryTimeout + ", lease=" + lease + ", commitBudget=" + commitBudget + ", threads=" + threads
                + ", pollInterval=" + pollInterval + ", backoff=" + backoff + ", unreachableAfterAttempts="
                + unreachableAfterAttempts + ", holdTimeout=" + holdTimeout + ", sweeperInterval=" + sweeperInterval
                + ", orderServiceUrl=" + orderServiceUrl + ", deliverySecret="
                + (deliverySecret == null ? "<unset>" : "<redacted>") + "]";
    }
}
