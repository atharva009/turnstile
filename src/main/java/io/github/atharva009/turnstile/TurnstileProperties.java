package io.github.atharva009.turnstile;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Startup configuration under the {@code turnstile} prefix.
 *
 * <p>Both values are required and have no default. They are checked in the
 * constructors, so a missing or invalid value fails application startup.
 * An unknown {@code turnstile.mode} value fails earlier, when Spring converts
 * it to {@link Mode}.
 */
@ConfigurationProperties(prefix = "turnstile")
public record TurnstileProperties(Mode mode, Stripe stripe) {

    public enum Mode {
        TEST,
        LIVE
    }

    public TurnstileProperties {
        if (mode == null) {
            throw new IllegalArgumentException(
                    "turnstile.mode is required (set TURNSTILE_MODE to 'test' or 'live')");
        }
        if (stripe == null) {
            throw new IllegalArgumentException(
                    "turnstile.stripe.webhook-secret is required (set STRIPE_WEBHOOK_SECRET)");
        }
    }

    public record Stripe(String webhookSecret) {

        public Stripe {
            if (webhookSecret == null || webhookSecret.isBlank()) {
                throw new IllegalArgumentException(
                        "turnstile.stripe.webhook-secret is required (set STRIPE_WEBHOOK_SECRET)");
            }
        }

        /** Never expose the secret through logging or string conversion. */
        @Override
        public String toString() {
            return "Stripe[webhookSecret=<redacted>]";
        }
    }
}
