package io.github.atharva009.turnstile.worker;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.atharva009.turnstile.EmbeddedPostgresSupport;
import io.github.atharva009.turnstile.stub.StubOrderService;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * E6 (D31: measured at the send): a burst at 5 x R events per second for a number of
 * seconds. The worker takes a token at rate-margin x R (default 0.9) before each claim
 * and passes a shared sliding-window send limiter (at most R sends in any trailing
 * 1 s) immediately before each HTTP call.
 *
 * <p>Window definition: a 1-second window is half-open, [t, t + 1 s), for ANY t. The
 * maximum over all such windows of a set of instants is attained at a window starting
 * at one of them, so it is computed as max over i of the instants in [x_i, x_i + 1 s).
 *
 * <p>Asserted: every event is delivered (0 dropped), and the send instants (the
 * limiter's admission instant, recorded immediately before the HTTP call, observed
 * through DeliveryListener) number at most R in every such window.
 * Reported, NOT asserted: the same maximum over stub arrival instants and over token
 * grants. Receiver-side counts include latency after the send (HTTP, scheduling, GC
 * on either side), which Turnstile cannot control.
 * Suite version: R = 20, 10 s (1,000 events, about 56 s to drain at 0.9 x R).
 * The full 60 s version (D6) is scripts/e6/run_e6.sh, which sets -De6.seconds=60;
 * it is not run in the suite. Each event is a distinct synthetic purchase.
 */
@Import(E6RateCapTest.Grants.class)
class E6RateCapTest extends WorkerTestBase {

    /** Token-grant and send instants of delivered events, from the worker's DeliveryListener hook. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Grants {
        static final List<Long> DELIVERED_GRANTS = Collections.synchronizedList(new ArrayList<>());
        static final List<Long> DELIVERED_SENDS = Collections.synchronizedList(new ArrayList<>());

        @Bean
        DeliveryListener e6InstantRecorder() {
            return (eventId, grantNanos, sendNanos, outcome, completion) -> {
                if (completion == WorkerRepository.Completion.DELIVERED) {
                    DELIVERED_GRANTS.add(grantNanos);
                    DELIVERED_SENDS.add(sendNanos);
                }
            };
        }
    }

    static final int R = Integer.getInteger("e6.rate", 20);
    static final int SECONDS = Integer.getInteger("e6.seconds", 10);
    static final StubOrderService STUB = WorkerClaimTest.startStub();

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        EmbeddedPostgresSupport.databaseProperties("m4_e6").forEach((k, v) -> r.add(k, () -> v));
        r.add("turnstile.worker.order-service-url", STUB::url);
        r.add("turnstile.worker.enabled", () -> "true");
        r.add("turnstile.worker.rate-per-second", () -> String.valueOf(R));
        r.add("turnstile.worker.threads", () -> "4");
        r.add("turnstile.worker.poll-interval", () -> "10ms");
    }

    @Autowired
    WorkerProperties props;

    /** Max number of instants (sorted, nanos) in any half-open window [t, t + 1 s). */
    static int maxPerHalfOpenSecond(List<Long> sorted) {
        int max = 0;
        for (int i = 0, j = 0; i < sorted.size(); i++) {
            while (j < sorted.size() && sorted.get(j) - sorted.get(i) < 1_000_000_000L) {
                j++;
            }
            max = Math.max(max, j - i);
        }
        return max;
    }

    @AfterAll
    static void stopStub() {
        STUB.close();
    }

    @Test
    void deliveriesNeverExceedRPerSecondAndNothingIsDropped() throws Exception {
        cleanDatabase();
        STUB.reset();
        Grants.DELIVERED_GRANTS.clear();
        Grants.DELIVERED_SENDS.clear();
        int total = 5 * R * SECONDS;
        long periodMicros = 1_000_000L / (5L * R);
        List<byte[]> bodies = new ArrayList<>();
        for (int i = 0; i < total; i++) {
            bodies.add(M4Inputs.syntheticPaymentIntentCreated("e6", i));
        }
        List<Integer> codes = Collections.synchronizedList(new ArrayList<>());
        ScheduledExecutorService senders = Executors.newScheduledThreadPool(8);
        List<ScheduledFuture<?>> futures = new ArrayList<>();
        long start = System.nanoTime();
        for (int i = 0; i < total; i++) {
            byte[] body = bodies.get(i);
            futures.add(senders.schedule(() -> {
                codes.add(postSigned(body).statusCode());
                return null;
            }, i * periodMicros, TimeUnit.MICROSECONDS));
        }
        for (ScheduledFuture<?> f : futures) {
            f.get(SECONDS + 60L, TimeUnit.SECONDS);
        }
        double sendSeconds = (System.nanoTime() - start) / 1e9;
        senders.shutdown();
        Duration drainBound = Duration.ofSeconds((long) Math.ceil(total / props.pacingRate()) + 60);
        boolean allDelivered = waitUntil(drainBound, () -> STUB.uniqueSideEffects() >= total && drained());
        double totalSeconds = (System.nanoTime() - start) / 1e9;

        List<StubOrderService.Delivery> ds = STUB.deliveries();
        long t0 = ds.get(0).arrivalNanos();
        Map<Long, Integer> perWindow = new TreeMap<>();
        for (StubOrderService.Delivery d : ds) {
            perWindow.merge((d.arrivalNanos() - t0) / 1_000_000_000L, 1, Integer::sum);
        }
        int maxAligned = perWindow.values().stream().max(Integer::compare).orElse(0);
        List<Long> arrivals = new ArrayList<>(ds.stream().map(StubOrderService.Delivery::arrivalNanos).toList());
        Collections.sort(arrivals);
        int maxStub = maxPerHalfOpenSecond(arrivals); // reported
        List<Long> sends = new ArrayList<>(Grants.DELIVERED_SENDS);
        Collections.sort(sends);
        int maxSend = maxPerHalfOpenSecond(sends); // asserted
        List<Long> grants = new ArrayList<>(Grants.DELIVERED_GRANTS);
        Collections.sort(grants);
        int maxGrants = maxPerHalfOpenSecond(grants); // reported
        long ok = codes.stream().filter(c -> c == 200).count();
        long dropped = total - STUB.uniqueSideEffects();
        System.out.printf("E6 (laptop measurement): R %d, rate margin %.2f (pacing %.1f/s), burst %d/s for %d s = %d "
                        + "events (sent in %.1f s, 200 responses %d); delivered unique %d, dropped %d, duplicate "
                        + "deliveries %d; windows are half-open [t, t + 1 s) for any t: sends max %d (asserted <= R); "
                        + "stub arrivals max %d and token grants max %d (reported, not asserted; receiver-side counts "
                        + "include latency after the send, which Turnstile cannot control); stub arrivals per aligned "
                        + "window max %d over %d windows (reported); all delivered after %.1f s%n",
                R, props.rateMargin(), props.pacingRate(), 5 * R, SECONDS, total, sendSeconds, ok,
                STUB.uniqueSideEffects(), dropped, STUB.duplicateDeliveries(), maxSend, maxStub, maxGrants,
                maxAligned, perWindow.size(), totalSeconds);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("label", "laptop measurement");
        result.put("rate_R", R);
        result.put("rate_margin", props.rateMargin());
        result.put("pacing_per_second", props.pacingRate());
        result.put("window_definition", "half-open [t, t + 1 s) for any t; max computed over windows starting at each instant");
        result.put("burst_per_second", 5 * R);
        result.put("burst_seconds", SECONDS);
        result.put("events", total);
        result.put("responses_200", ok);
        result.put("delivered_unique", STUB.uniqueSideEffects());
        result.put("dropped", dropped);
        result.put("duplicate_deliveries", STUB.duplicateDeliveries());
        result.put("send_max_per_1s_window", maxSend);
        result.put("delivered_sends", sends.size());
        result.put("stub_max_per_1s_window", maxStub);
        result.put("receiver_side_note", "stub-side counts include latency after the send, which Turnstile cannot control; reported, not asserted");
        result.put("token_max_per_1s_window", maxGrants);
        result.put("delivered_grants", grants.size());
        result.put("stub_max_per_aligned_1s_window", maxAligned);
        result.put("aligned_windows", perWindow.size());
        result.put("seconds_until_all_delivered", Math.round(totalSeconds * 10) / 10.0);
        result.put("machine", M4Inputs.machine());
        M4Inputs.writeResult(SECONDS == 10 ? "e6.json" : "e6-" + SECONDS + "s.json", result);

        assertThat(ok).isEqualTo(total);
        assertThat(allDelivered).isTrue();
        assertThat(dropped).isZero();
        assertThat(sends).hasSize(total);
        assertThat(maxSend).as("sends in any half-open 1-s window [t, t + 1 s)").isLessThanOrEqualTo(R);
    }
}
