package io.github.atharva009.turnstile.worker;

import com.sun.net.httpserver.HttpServer;
import io.github.atharva009.turnstile.ingest.FixtureReplay;
import io.github.atharva009.turnstile.ingest.StripeEvent;
import io.github.atharva009.turnstile.ingest.StripeSignatureVerifier;
import io.github.atharva009.turnstile.lifecycle.Lifecycle;
import io.github.atharva009.turnstile.lifecycle.TransitionTable;
import io.github.atharva009.turnstile.stub.StubOrderService;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The naive baseline (D6 validation addition): the usual inline handler. It verifies
 * the Stripe signature and forwards the event to the order service at once, inside
 * the webhook request, with no dedup, no ordering and no rate cap. It runs the SAME
 * inputs as Turnstile's E1 (every F1-F5 event three times) and E2 (the same seeded
 * orderings, M4Inputs) against the same stub. Counts go to target/m4/naive-e1.json
 * and naive-e2.json for docs/evidence/BASELINE.md. This test asserts nothing about
 * the counts: they are measurements of the baseline, not requirements.
 */
class NaiveBaselineTest {

    /** Test scope only: the naive inline handler. */
    static final class NaiveInlineHandler implements AutoCloseable {
        private final HttpServer server;

        NaiveInlineHandler(StripeSignatureVerifier verifier, Forwarder forwarder) throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 64);
            server.createContext("/webhooks/stripe", ex -> {
                try (ex) {
                    byte[] body = ex.getRequestBody().readAllBytes();
                    int status;
                    if (!verifier.verify(body, ex.getRequestHeaders().getFirst("Stripe-Signature"))) {
                        status = 400;
                    } else {
                        try {
                            StripeEvent ev = StripeEvent.parse(body);
                            status = forwarder.deliver(ev.id(), body).ok() ? 200 : 500;
                        } catch (StripeEvent.MalformedEventException e) {
                            status = 400;
                        }
                    }
                    ex.sendResponseHeaders(status, -1);
                }
            });
            server.setExecutor(Executors.newFixedThreadPool(8));
            server.start();
        }

        int port() {
            return server.getAddress().getPort();
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }

    StubOrderService stub;
    NaiveInlineHandler naive;
    Lifecycle lifecycle;

    @BeforeEach
    void setUp() throws Exception {
        stub = StubOrderService.startEphemeral(WorkerTestBase.DELIVERY_SECRET);
        naive = new NaiveInlineHandler(new StripeSignatureVerifier(FixtureReplay.TEST_SECRET, Clock.systemUTC()),
                new Forwarder(stub.url(), WorkerTestBase.DELIVERY_SECRET, Duration.ofSeconds(2), Clock.systemUTC()));
        lifecycle = new Lifecycle(TransitionTable.fromClasspath());
    }

    @AfterEach
    void tearDown() {
        naive.close();
        stub.close();
    }

    private int post(byte[] body) throws Exception {
        return FixtureReplay.post(naive.port(), body, FixtureReplay.header(body, Instant.now().getEpochSecond()))
                .statusCode();
    }

    @Test
    void naiveE1() throws Exception {
        List<FixtureReplay.Fixture> events = M4Inputs.allLifecycleEvents();
        int posts = 0;
        int ok = 0;
        for (int round = 0; round < 3; round++) {
            for (FixtureReplay.Fixture f : events) {
                posts++;
                ok += post(f.bytes()) == 200 ? 1 : 0;
            }
        }
        Map<String, String> keys = M4Inputs.purchaseKeys();
        Map<String, String> reference = M4Inputs.referenceFinals();
        Map<String, List<String>> sequences = stub.sequencesByPurchase();
        int illegalPurchases = 0;
        int finalMismatches = 0;
        for (String flow : M4Inputs.FLOWS) {
            M4Inputs.Replay r = M4Inputs.replay(lifecycle, sequences.getOrDefault(keys.get(flow), List.of()));
            illegalPurchases += r.illegalSteps() > 0 ? 1 : 0;
            finalMismatches += reference.get(flow).equals(r.finalState()) ? 0 : 1;
        }
        long duplicateSideEffects = stub.processed() - stub.uniqueSideEffects();
        System.out.printf("Naive E1: posts %d, responses 200 %d, distinct events %d, stub deliveries %d, unique side "
                        + "effects %d, duplicate side effects (non-idempotent counter) %d, purchases with an illegal "
                        + "step %d, final state mismatches %d%n", posts, ok, events.size(), stub.processed(),
                stub.uniqueSideEffects(), duplicateSideEffects, illegalPurchases, finalMismatches);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("posts", posts);
        result.put("distinct_events", events.size());
        result.put("purchases", M4Inputs.FLOWS.size());
        result.put("deliveries", stub.processed());
        result.put("unique_side_effects", stub.uniqueSideEffects());
        result.put("duplicate_side_effects", duplicateSideEffects);
        result.put("purchases_with_illegal_step", illegalPurchases);
        result.put("final_state_mismatches", finalMismatches);
        M4Inputs.writeResult("naive-e1.json", result);
    }

    @Test
    void naiveE2() throws Exception {
        Map<String, String> keys = M4Inputs.purchaseKeys();
        Map<String, String> reference = M4Inputs.referenceFinals();
        Map<String, Object> perFlow = new LinkedHashMap<>();
        int totalOrderings = 0;
        int totalPasses = 0;
        for (String flow : M4Inputs.FLOWS) {
            List<List<FixtureReplay.Fixture>> orderings = M4Inputs.orderings(flow, M4Inputs.E2_ORDERINGS_PER_FLOW);
            int passes = 0;
            int illegalPurchases = 0;
            int finalMismatches = 0;
            int illegalSteps = 0;
            for (List<FixtureReplay.Fixture> order : orderings) {
                stub.reset();
                for (FixtureReplay.Fixture f : order) {
                    post(f.bytes());
                }
                M4Inputs.Replay r = M4Inputs.replay(lifecycle,
                        stub.sequencesByPurchase().getOrDefault(keys.get(flow), List.of()));
                boolean mismatch = !reference.get(flow).equals(r.finalState());
                illegalPurchases += r.illegalSteps() > 0 ? 1 : 0;
                illegalSteps += r.illegalSteps();
                finalMismatches += mismatch ? 1 : 0;
                passes += r.illegalSteps() == 0 && !mismatch ? 1 : 0;
            }
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("orderings", orderings.size());
            f.put("distinct_orderings", M4Inputs.distinctOrderings(orderings));
            f.put("passes", passes);
            f.put("purchases_with_illegal_step", illegalPurchases);
            f.put("illegal_steps", illegalSteps);
            f.put("final_state_mismatches", finalMismatches);
            f.put("reference_final", reference.get(flow));
            perFlow.put(flow, f);
            totalOrderings += orderings.size();
            totalPasses += passes;
            System.out.printf("Naive E2 %s: seed %d, orderings %d, passes %d, purchases with an illegal step %d "
                            + "(illegal steps %d), final state mismatches %d%n", flow,
                    M4Inputs.E2_SEED + M4Inputs.FLOWS.indexOf(flow), orderings.size(), passes, illegalPurchases,
                    illegalSteps, finalMismatches);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("seed", M4Inputs.E2_SEED);
        result.put("orderings_per_flow", M4Inputs.E2_ORDERINGS_PER_FLOW);
        result.put("orderings", totalOrderings);
        result.put("passes", totalPasses);
        result.put("flows", perFlow);
        M4Inputs.writeResult("naive-e2.json", result);
    }
}
