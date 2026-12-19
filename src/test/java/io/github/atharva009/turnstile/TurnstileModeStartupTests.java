package io.github.atharva009.turnstile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.context.ConfigurableApplicationContext;

/** Startup must fail when turnstile.mode is missing or not one of test | live. */
class TurnstileModeStartupTests {

    @Test
    void startupFailsWhenModeIsMissing() {
        Throwable failure = catchThrowable(() -> start(List.of()));

        assertThat(failure).isNotNull();
        assertThat(failure).rootCause()
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("turnstile.mode is required");
    }

    @Test
    void startupFailsWhenModeIsInvalid() {
        Throwable failure = catchThrowable(() -> start(List.of("--turnstile.mode=staging")));

        assertThat(failure).isNotNull();
        BindException bind = findCause(failure, BindException.class);
        assertThat(bind).as("a BindException in the cause chain").isNotNull();
        assertThat(bind.getName().toString()).isEqualTo("turnstile.mode");
    }

    private static void start(List<String> extraArgs) {
        List<String> args = new ArrayList<>();
        EmbeddedPostgresSupport.datasourceProperties()
                .forEach((key, value) -> args.add("--" + key + "=" + value));
        args.add("--turnstile.stripe.webhook-secret=placeholder-not-a-real-secret");
        args.add("--turnstile.worker.enabled=false");
        args.addAll(extraArgs);
        ConfigurableApplicationContext context = new SpringApplicationBuilder(TurnstileApplication.class)
                .web(WebApplicationType.NONE)
                .run(args.toArray(String[]::new));
        context.close();
    }

    private static <T extends Throwable> T findCause(Throwable failure, Class<T> type) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (type.isInstance(t)) {
                return type.cast(t);
            }
        }
        return null;
    }
}
