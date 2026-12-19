package io.github.atharva009.turnstile.ingest;

import io.github.atharva009.turnstile.TurnstileProperties;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wiring for the ingest path. Tests replace the Clock bean with test-only configuration. */
@Configuration(proxyBeanMethods = false)
public class IngestConfiguration {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    public StripeSignatureVerifier stripeSignatureVerifier(TurnstileProperties properties, Clock clock) {
        return new StripeSignatureVerifier(properties.stripe().webhookSecret(), clock);
    }
}
