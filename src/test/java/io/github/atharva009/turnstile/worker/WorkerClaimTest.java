package io.github.atharva009.turnstile.worker;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.atharva009.turnstile.EmbeddedPostgresSupport;
import io.github.atharva009.turnstile.stub.StubOrderService;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * The claim-query fix (D7; AI-ERROR-LOG "Claim query can stall the worker") and
 * strict per-purchase head-of-line, with the real worker running.
 *
 * <p>One worker thread: with several threads, SKIP LOCKED lets a second thread pass
 * the purchase the first one has locked, so the Step 34 stall would show only some
 * of the time. With one thread, the Step 34 query (no due filter) re-selects the
 * purchase whose head is in backoff on every poll, and B is never delivered. The
 * mutation script (M2) deletes the due filter and expects
 * {@link #purchaseBIsDeliveredWhileAsHeadIsInBackoff} to fail.
 */
@TestPropertySource(properties = {
        "turnstile.worker.enabled=true",
        "turnstile.worker.threads=1",
        "turnstile.worker.rate-per-second=1000",
        "turnstile.worker.poll-interval=10ms"})
class WorkerClaimTest extends WorkerTestBase {

    static final StubOrderService STUB = startStub();
    static final Duration BOUND = Duration.ofSeconds(3);

    static StubOrderService startStub() {
        try {
            return StubOrderService.startEphemeral(DELIVERY_SECRET);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        EmbeddedPostgresSupport.databaseProperties("m4_claim").forEach((k, v) -> r.add(k, () -> v));
        r.add("turnstile.worker.order-service-url", STUB::url);
    }

    @AfterAll
    static void stopStub() {
        STUB.close();
    }

    @BeforeEach
    void clean() {
        cleanDatabase();
        STUB.reset();
        STUB.setMode(StubOrderService.Mode.NONE);
    }

    @Test
    void purchaseBIsDeliveredWhileAsHeadIsInBackoff() throws Exception {
        purchase("pi_A", true, "new");
        purchase("pi_B", true, "new");
        // A's head: oldest row, in backoff for an hour (as after 3 failed attempts).
        pendingRow("evt_A1", "pi_A", "payment_intent.created", 10, 3600, 3);
        pendingRow("evt_A2", "pi_A", "payment_intent.succeeded", 9, -1, 0);
        // B: newer, due now.
        pendingRow("evt_B1", "pi_B", "payment_intent.created", 5, -1, 0);
        long start = System.nanoTime();

        boolean delivered = waitUntil(BOUND, () -> "delivered".equals(status("evt_B1")));
        long ms = (System.nanoTime() - start) / 1_000_000;

        long aDeliveries = STUB.deliveries().stream().filter(d -> "pi_A".equals(d.purchaseKey())).count();
        System.out.printf("Claim fix: B delivered %s after %d ms (bound %d ms); A rows pending %d; "
                        + "stub deliveries for A %d, for B %d%n", delivered, ms, BOUND.toMillis(),
                count("SELECT count(*) FROM event_queue WHERE purchase_key = 'pi_A' AND status = 'pending'"),
                aDeliveries, STUB.deliveries().stream().filter(d -> "pi_B".equals(d.purchaseKey())).count());
        assertThat(delivered).as("B delivered within %s while A's head is in backoff", BOUND).isTrue();
        assertThat(aDeliveries).isZero();
    }

    @Test
    void laterRowsOfAPurchaseWaitBehindAHeadInBackoff() throws Exception {
        purchase("pi_A", true, "new");
        purchase("pi_C", true, "new");
        pendingRow("evt_A1", "pi_A", "payment_intent.created", 10, 3600, 3);
        pendingRow("evt_A2", "pi_A", "payment_intent.created", 9, -1, 0);
        pendingRow("evt_A3", "pi_A", "payment_intent.created", 8, -1, 0);
        // C is a progress marker: once it is delivered the worker has polled past A.
        pendingRow("evt_C1", "pi_C", "payment_intent.created", 1, -1, 0);

        boolean progressed = waitUntil(BOUND, () -> "delivered".equals(status("evt_C1")));
        Thread.sleep(500); // further polls

        long aClaimed = count("SELECT claim_version FROM purchases WHERE purchase_key = 'pi_A'");
        System.out.printf("Head-of-line: C delivered %s; A rows %s/%s/%s; A claim_version %d; stub deliveries for A %d%n",
                progressed, status("evt_A1"), status("evt_A2"), status("evt_A3"), aClaimed,
                STUB.deliveries().stream().filter(d -> "pi_A".equals(d.purchaseKey())).count());
        assertThat(progressed).isTrue();
        assertThat(status("evt_A1")).isEqualTo("pending");
        assertThat(status("evt_A2")).isEqualTo("pending");
        assertThat(status("evt_A3")).isEqualTo("pending");
        assertThat(aClaimed).isZero();
        assertThat(STUB.deliveries()).noneMatch(d -> "pi_A".equals(d.purchaseKey()));
    }
}
