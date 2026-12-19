package io.github.atharva009.turnstile.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import io.github.atharva009.turnstile.EmbeddedPostgresSupport;
import io.github.atharva009.turnstile.TurnstileApplication;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;

/** Step 1: worker configuration is validated at startup, and the delivery secret is never logged. */
@ExtendWith(OutputCaptureExtension.class)
class WorkerConfigStartupTests {

    private static final String DUMMY_DELIVERY_SECRET = "dummy-delivery-secret-K8vQ3nRt-must-never-appear";

    private static ConfigurableApplicationContext start(List<String> extra) {
        List<String> args = new ArrayList<>();
        EmbeddedPostgresSupport.databaseProperties("m4_config").forEach((k, v) -> args.add("--" + k + "=" + v));
        args.add("--turnstile.mode=test");
        args.add("--turnstile.stripe.webhook-secret=placeholder-not-a-real-secret");
        args.addAll(extra);
        return new SpringApplicationBuilder(TurnstileApplication.class)
                .main(TurnstileApplication.class)
                .web(WebApplicationType.NONE)
                .run(args.toArray(String[]::new));
    }

    private static Throwable rootCause(Throwable t) {
        while (t.getCause() != null) {
            t = t.getCause();
        }
        return t;
    }

    @Test
    void enabledWorkerWithoutDeliverySecretFailsStartup() {
        Throwable failure = catchThrowable(() -> start(List.of(
                "--turnstile.worker.enabled=true",
                "--turnstile.worker.order-service-url=http://127.0.0.1:9/x",
                "--turnstile.worker.delivery-secret=")).close());
        System.out.println("Config: no delivery secret -> " + rootCause(failure).getMessage());
        assertThat(rootCause(failure)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("turnstile.worker.delivery-secret is required");
    }

    @Test
    void enabledWorkerWithoutOrderServiceUrlFailsStartup() {
        Throwable failure = catchThrowable(() -> start(List.of(
                "--turnstile.worker.enabled=true",
                "--turnstile.worker.order-service-url=",
                "--turnstile.worker.delivery-secret=" + DUMMY_DELIVERY_SECRET)).close());
        System.out.println("Config: no order-service URL -> " + rootCause(failure).getMessage());
        assertThat(rootCause(failure)).hasMessageContaining("turnstile.worker.order-service-url is required");
    }

    @Test
    void leaseNotAboveTimeoutPlusCommitBudgetFailsStartup() {
        Throwable failure = catchThrowable(() -> start(List.of(
                "--turnstile.worker.enabled=false",
                "--turnstile.worker.delivery-timeout=2s",
                "--turnstile.worker.commit-budget=1s",
                "--turnstile.worker.lease=3s")).close());
        System.out.println("Config: L = T + budget -> " + rootCause(failure).getMessage());
        assertThat(rootCause(failure)).hasMessageContaining("startup invariant violated");
    }

    @Test
    void rateMarginOutsideZeroToOneFailsStartup() {
        Throwable failure = catchThrowable(() -> start(List.of(
                "--turnstile.worker.enabled=false",
                "--turnstile.worker.rate-margin=1.5")).close());
        System.out.println("Config: rate-margin 1.5 -> " + rootCause(failure).getMessage());
        assertThat(rootCause(failure)).hasMessageContaining("turnstile.worker.rate-margin must be in (0, 1]");
    }

    @Test
    void disabledWorkerNeedsNoUrlOrSecretAndLeaseDefaultsToTenTimesT() {
        try (ConfigurableApplicationContext ctx = start(List.of(
                "--turnstile.worker.enabled=false",
                "--turnstile.worker.delivery-timeout=3s",
                "--turnstile.worker.order-service-url=",
                "--turnstile.worker.delivery-secret="))) {
            WorkerProperties p = ctx.getBean(WorkerProperties.class);
            assertThat(p.lease()).isEqualTo(Duration.ofSeconds(30));
            assertThat(p.rateMargin()).isEqualTo(0.9);
            assertThat(p.pacingRate()).isEqualTo(20 * 0.9);
            assertThat(ctx.getBeansOfType(Worker.class)).isEmpty();
            assertThat(ctx.getBeansOfType(Forwarder.class)).isEmpty();
            assertThat(p.backoff().base()).isEqualTo(Duration.ofSeconds(5));
            assertThat(p.backoff().max()).isEqualTo(Duration.ofMinutes(5));
            assertThat(p.unreachableAfterAttempts()).isEqualTo(8);
            assertThat(p.holdTimeout()).isEqualTo(Duration.ofHours(1));
            assertThat(p.sweeperInterval()).isEqualTo(Duration.ofSeconds(60));
        }
    }

    @Test
    void deliverySecretNeverAppearsInLogsOrToString(CapturedOutput output) {
        try (ConfigurableApplicationContext ctx = start(List.of(
                "--turnstile.worker.enabled=true",
                "--turnstile.worker.order-service-url=http://127.0.0.1:9/x",
                "--turnstile.worker.delivery-secret=" + DUMMY_DELIVERY_SECRET,
                "--debug=true",
                "--logging.level.io.github.atharva009=TRACE",
                "--logging.level.org.springframework.boot.context.properties=TRACE"))) {
            assertThat(ctx.getBean(WorkerProperties.class).toString()).doesNotContain(DUMMY_DELIVERY_SECRET)
                    .contains("<redacted>");
            assertThat(ctx.getBean(Forwarder.class).toString()).doesNotContain(DUMMY_DELIVERY_SECRET);
        }
        assertThat(output.getAll()).contains("worker started").doesNotContain(DUMMY_DELIVERY_SECRET);
    }
}
