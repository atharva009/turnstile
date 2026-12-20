package io.github.atharva009.turnstile.worker;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.atharva009.turnstile.EmbeddedPostgresSupport;
import io.github.atharva009.turnstile.ingest.FixtureReplay;
import io.github.atharva009.turnstile.stub.StubOrderService;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * D3/D19, end to end: with the order service down, retries never exhaust. Attempts
 * keep growing; at the threshold (8) the reason becomes 'order service unreachable'
 * and a warning is logged, while the row stays pending. When the service is back,
 * the row is delivered and keeps the reason. Backoff is shortened (20 ms base,
 * 100 ms cap) through test configuration only.
 */
@TestPropertySource(properties = {
        "turnstile.worker.enabled=true",
        "turnstile.worker.threads=2",
        "turnstile.worker.rate-per-second=1000",
        "turnstile.worker.poll-interval=5ms",
        "turnstile.worker.backoff.base=20ms",
        "turnstile.worker.backoff.max=100ms",
        "turnstile.worker.unreachable-after-attempts=8",
        "logging.level.io.github.atharva009.turnstile.worker.sends=DEBUG"})
@ExtendWith(OutputCaptureExtension.class)
class NeverExhaustTest extends WorkerTestBase {

    static final StubOrderService STUB = WorkerClaimTest.startStub();

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        EmbeddedPostgresSupport.databaseProperties("m4_exhaust").forEach((k, v) -> r.add(k, () -> v));
        r.add("turnstile.worker.order-service-url", STUB::url);
    }

    @AfterAll
    static void stopStub() {
        STUB.close();
    }

    @Test
    void orderServiceDownNeverExhaustsAndRecovers(CapturedOutput output) throws Exception {
        cleanDatabase();
        STUB.reset();
        STUB.setMode(StubOrderService.Mode.DOWN);
        FixtureReplay.Fixture created = FixtureReplay.flow("F1").get(0);
        assertThat(postSigned(created.bytes()).statusCode()).isEqualTo(200);
        String id = created.eventId();

        assertThat(waitUntil(Duration.ofSeconds(20), () -> attempt(id) >= 8)).isTrue();
        Map<String, Object> atThreshold = row(id);
        assertThat(waitUntil(Duration.ofSeconds(20), () -> attempt(id) >= 12)).isTrue();
        Map<String, Object> beyond = row(id);
        long requestsWhileDown = STUB.requests();

        STUB.setMode(StubOrderService.Mode.NONE);
        assertThat(waitUntil(Duration.ofSeconds(20), () -> "delivered".equals(status(id)))).isTrue();
        Map<String, Object> recovered = row(id);

        System.out.printf("Never exhaust: at threshold %s; later %s; requests while down %d (503); "
                        + "after recovery %s; stub unique %d%n", atThreshold, beyond, requestsWhileDown, recovered,
                STUB.uniqueSideEffects());
        assertThat(atThreshold.get("status")).isEqualTo("pending");
        assertThat(atThreshold.get("reason")).isEqualTo("order service unreachable");
        assertThat(beyond.get("status")).isEqualTo("pending");
        assertThat(((Number) beyond.get("attempt")).intValue()).isGreaterThan(8);
        assertThat(recovered.get("status")).isEqualTo("delivered");
        assertThat(recovered.get("reason")).isEqualTo("order service unreachable");
        assertThat(recovered.get("delivered")).isEqualTo(true);
        assertThat(STUB.uniqueSideEffects()).isEqualTo(1);
        assertThat(output.getAll()).contains("order service unreachable: event " + id);
        // The send log line the honest run reads (enabled here by a logging level, off by default).
        assertThat(output.getAll()).containsPattern("send event=" + id + " nanos=-?\\d+");
        // Attempts 1-7 log nothing: the warning starts at the threshold.
        assertThat(output.getAll()).doesNotContain("failed attempt 7 ");
    }

    private int attempt(String id) {
        return jdbc.queryForObject("SELECT attempt FROM event_queue WHERE event_id = ?", Integer.class, id);
    }

    private Map<String, Object> row(String id) {
        return jdbc.queryForMap("SELECT status, reason, attempt, delivered_at IS NOT NULL AS delivered "
                + "FROM event_queue WHERE event_id = ?", id);
    }
}
