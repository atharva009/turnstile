package io.github.atharva009.turnstile.ingest;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The one-time-purchase tag on the PaymentIntent's metadata (not secret;
 * defaults in application.yml: turnstile_scope = one_time).
 */
@ConfigurationProperties(prefix = "turnstile.scope")
public record ScopeProperties(String tagKey, String tagValue) {

    public ScopeProperties {
        if (tagKey == null || tagKey.isBlank()) {
            throw new IllegalArgumentException("turnstile.scope.tag-key is required");
        }
        if (tagValue == null || tagValue.isBlank()) {
            throw new IllegalArgumentException("turnstile.scope.tag-value is required");
        }
    }
}
