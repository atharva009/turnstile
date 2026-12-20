package io.github.atharva009.turnstile;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;

/** The webhook secret must never show up in toString() or in startup log output. */
@ExtendWith(OutputCaptureExtension.class)
class WebhookSecretNotLoggedTests {

    /** Distinctive dummy value: not a real secret and not key-shaped. */
    private static final String DUMMY_SECRET = "dummy-secret-7Q2xZpLw-must-never-appear";

    @Test
    void toStringNeverContainsTheSecret() {
        TurnstileProperties properties = new TurnstileProperties(
                TurnstileProperties.Mode.TEST, new TurnstileProperties.Stripe(DUMMY_SECRET));

        assertThat(properties.toString()).doesNotContain(DUMMY_SECRET).contains("<redacted>");
        assertThat(properties.stripe().toString()).doesNotContain(DUMMY_SECRET);
    }

    @Test
    void startupLogNeverContainsTheSecret(CapturedOutput output) {
        List<String> args = new ArrayList<>();
        EmbeddedPostgresSupport.datasourceProperties()
                .forEach((key, value) -> args.add("--" + key + "=" + value));
        args.add("--turnstile.mode=test");
        args.add("--turnstile.stripe.webhook-secret=" + DUMMY_SECRET);
        args.add("--turnstile.worker.enabled=false");
        // Most verbose logging Turnstile and Spring Boot produce, so a leak would show.
        args.add("--debug=true");
        args.add("--logging.level.io.github.atharva009=TRACE");
        args.add("--logging.level.org.springframework.boot.context.properties=TRACE");

        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(TurnstileApplication.class)
                .main(TurnstileApplication.class)
                .web(WebApplicationType.NONE)
                .run(args.toArray(String[]::new))) {
            assertThat(context.getBean(TurnstileProperties.class).stripe().webhookSecret())
                    .isEqualTo(DUMMY_SECRET);
        }

        assertThat(output.getAll()).contains("Started TurnstileApplication");
        assertThat(output.getAll()).doesNotContain(DUMMY_SECRET);
    }
}
