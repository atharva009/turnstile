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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * E4: acknowledgement latency of POST /webhooks/stripe under a burst of 1,000
 * POSTs from 16 concurrent clients, with the worker running and delivering to the
 * stub. Each event is a distinct synthetic purchase (M4Inputs). LAPTOP MEASUREMENT:
 * the percentiles depend on the machine, which is recorded in target/m4/e4.json.
 */
@TestPropertySource(properties = {
        "turnstile.worker.enabled=true",
        "turnstile.worker.threads=4",
        "turnstile.worker.rate-per-second=200",
        "turnstile.worker.poll-interval=10ms"})
class E4AckLatencyTest extends WorkerTestBase {

    static final StubOrderService STUB = WorkerClaimTest.startStub();
    static final int POSTS = 1000;
    static final int CLIENTS = 16;
    static final int WARMUP = 50;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        EmbeddedPostgresSupport.databaseProperties("m4_e4").forEach((k, v) -> r.add(k, () -> v));
        r.add("turnstile.worker.order-service-url", STUB::url);
    }

    @AfterAll
    static void stopStub() {
        STUB.close();
    }

    @Test
    void ackLatencyUnderABurst() throws Exception {
        cleanDatabase();
        STUB.reset();
        for (int i = 0; i < WARMUP; i++) { // JIT and connection warm-up, not measured
            postSigned(M4Inputs.syntheticPaymentIntentCreated("e4warm", i));
        }
        List<byte[]> bodies = new ArrayList<>();
        for (int i = 0; i < POSTS; i++) {
            bodies.add(M4Inputs.syntheticPaymentIntentCreated("e4burst", i));
        }
        List<Double> latenciesMs = Collections.synchronizedList(new ArrayList<>());
        List<Integer> statuses = Collections.synchronizedList(new ArrayList<>());
        ExecutorService clients = Executors.newFixedThreadPool(CLIENTS);
        List<Future<?>> futures = new ArrayList<>();
        long start = System.nanoTime();
        for (byte[] body : bodies) {
            futures.add(clients.submit(() -> {
                long t0 = System.nanoTime();
                int code = postSigned(body).statusCode();
                latenciesMs.add((System.nanoTime() - t0) / 1e6);
                statuses.add(code);
                return null;
            }));
        }
        for (Future<?> f : futures) {
            f.get(120, TimeUnit.SECONDS);
        }
        double wallSeconds = (System.nanoTime() - start) / 1e9;
        clients.shutdown();
        long ok = statuses.stream().filter(c -> c == 200).count();
        double p50 = M4Inputs.percentile(latenciesMs, 50);
        double p95 = M4Inputs.percentile(latenciesMs, 95);
        double p99 = M4Inputs.percentile(latenciesMs, 99);
        double max = Collections.max(latenciesMs);
        long rows = count("SELECT count(*) FROM event_queue WHERE event_id LIKE 'evt_syn_e4burst%'");
        Map<String, Object> machine = M4Inputs.machine();
        System.out.printf("E4 (laptop measurement): %d POSTs from %d clients in %.2f s; 200 responses %d; rows %d; "
                        + "ack latency ms p50 %.1f, p95 %.1f, p99 %.1f, max %.1f; machine %s%n", POSTS, CLIENTS,
                wallSeconds, ok, rows, p50, p95, p99, max, machine);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("label", "laptop measurement");
        result.put("posts", POSTS);
        result.put("clients", CLIENTS);
        result.put("warmup_posts_not_measured", WARMUP);
        result.put("wall_seconds", Math.round(wallSeconds * 100) / 100.0);
        result.put("responses_200", ok);
        result.put("rows", rows);
        result.put("p50_ms", Math.round(p50 * 10) / 10.0);
        result.put("p95_ms", Math.round(p95 * 10) / 10.0);
        result.put("p99_ms", Math.round(p99 * 10) / 10.0);
        result.put("max_ms", Math.round(max * 10) / 10.0);
        result.put("worker_running", true);
        result.put("machine", machine);
        M4Inputs.writeResult("e4.json", result);

        assertThat(ok).isEqualTo(POSTS);
        assertThat(rows).isEqualTo(POSTS);
        assertThat(p99).as("ack p99 (ms)").isLessThan(1000.0);
    }
}
