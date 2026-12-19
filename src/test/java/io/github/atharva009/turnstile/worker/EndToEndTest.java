package io.github.atharva009.turnstile.worker;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.atharva009.turnstile.EmbeddedPostgresSupport;
import io.github.atharva009.turnstile.ingest.FixtureReplay;
import io.github.atharva009.turnstile.lifecycle.Lifecycle;
import io.github.atharva009.turnstile.stub.StubOrderService;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * E1 and E2 end to end: HTTP POST -> C1/C2/C3 -> database -> C4 worker (C5) -> C7 ->
 * stub order service, no faults. Results go to target/m4/turnstile-e1.json and
 * turnstile-e2.json for docs/evidence/BASELINE.md. E2 here is a seeded SAMPLE of
 * orderings; the exhaustive E2 holds at the decide() level (LifecycleExhaustiveTest).
 */
@TestPropertySource(properties = {
        "turnstile.worker.enabled=true",
        "turnstile.worker.threads=4",
        "turnstile.worker.rate-per-second=5000",
        "turnstile.worker.poll-interval=5ms"})
class EndToEndTest extends WorkerTestBase {

    static final StubOrderService STUB = WorkerClaimTest.startStub();
    static final Duration DRAIN = Duration.ofSeconds(10);

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        EmbeddedPostgresSupport.databaseProperties("m4_e2e").forEach((k, v) -> r.add(k, () -> v));
        r.add("turnstile.worker.order-service-url", STUB::url);
    }

    @AfterAll
    static void stopStub() {
        STUB.close();
    }

    @Autowired
    Lifecycle lifecycle;

    @Test
    void e1EveryEventThreeTimesGivesOneSideEffectEach() throws Exception {
        cleanDatabase();
        STUB.reset();
        List<FixtureReplay.Fixture> events = M4Inputs.allLifecycleEvents();
        int posts = 0;
        int ok = 0;
        for (int round = 0; round < 3; round++) {
            for (FixtureReplay.Fixture f : events) {
                posts++;
                if (postSigned(f.bytes()).statusCode() == 200) {
                    ok++;
                }
            }
        }
        boolean drained = waitUntil(DRAIN, () -> drained()
                && count("SELECT count(*) FROM event_queue WHERE status = 'delivered'") == events.size());
        Map<String, String> keys = M4Inputs.purchaseKeys();
        Map<String, String> reference = M4Inputs.referenceFinals();
        Map<String, List<String>> sequences = STUB.sequencesByPurchase();
        int illegalPurchases = 0;
        int finalMismatches = 0;
        for (String flow : M4Inputs.FLOWS) {
            M4Inputs.Replay r = M4Inputs.replay(lifecycle, sequences.getOrDefault(keys.get(flow), List.of()));
            String dbState = jdbc.queryForObject("SELECT current_state FROM purchases WHERE purchase_key = ?",
                    String.class, keys.get(flow));
            illegalPurchases += r.illegalSteps() > 0 ? 1 : 0;
            finalMismatches += reference.get(flow).equals(dbState) ? 0 : 1;
        }
        long duplicateSideEffects = STUB.processed() - STUB.uniqueSideEffects();
        System.out.printf("E1 end to end: posts %d, responses 200 %d, distinct events %d, delivered rows %d, "
                        + "stub deliveries %d, unique side effects %d, duplicate side effects %d, "
                        + "purchases with an illegal step %d, final state mismatches %d%n",
                posts, ok, events.size(), count("SELECT count(*) FROM event_queue WHERE status = 'delivered'"),
                STUB.processed(), STUB.uniqueSideEffects(), duplicateSideEffects, illegalPurchases, finalMismatches);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("posts", posts);
        result.put("distinct_events", events.size());
        result.put("purchases", M4Inputs.FLOWS.size());
        result.put("deliveries", STUB.processed());
        result.put("unique_side_effects", STUB.uniqueSideEffects());
        result.put("duplicate_side_effects", duplicateSideEffects);
        result.put("purchases_with_illegal_step", illegalPurchases);
        result.put("final_state_mismatches", finalMismatches);
        M4Inputs.writeResult("turnstile-e1.json", result);

        assertThat(drained).isTrue();
        assertThat(ok).isEqualTo(posts);
        assertThat(STUB.uniqueSideEffects()).isEqualTo(events.size());
        assertThat(duplicateSideEffects).isZero();
        assertThat(illegalPurchases).isZero();
        assertThat(finalMismatches).isZero();
    }

    @Test
    void e2SampledOrderingsEndToEnd() throws Exception {
        Map<String, String> keys = M4Inputs.purchaseKeys();
        Map<String, String> reference = M4Inputs.referenceFinals();
        Map<String, Object> perFlow = new LinkedHashMap<>();
        List<String> failures = new ArrayList<>();
        int totalOrderings = 0;
        int totalPasses = 0;
        long totalHolds = 0;
        long start = System.nanoTime();
        for (String flow : M4Inputs.FLOWS) {
            List<List<FixtureReplay.Fixture>> orderings = M4Inputs.orderings(flow, M4Inputs.E2_ORDERINGS_PER_FLOW);
            int passes = 0;
            int illegalPurchases = 0;
            int finalMismatches = 0;
            int heldLeft = 0;
            int pendingLeft = 0;
            int duplicateSideEffects = 0;
            int bodyMismatches = 0;
            for (List<FixtureReplay.Fixture> order : orderings) {
                cleanDatabase();
                STUB.reset();
                for (FixtureReplay.Fixture f : order) {
                    int code = postSigned(f.bytes()).statusCode();
                    if (code != 200) {
                        failures.add(flow + ": POST " + f.name() + " -> " + code);
                    }
                }
                // Every POST committed before its 200, so once no row is pending and no lease is held
                // nothing can change any more (a held row is re-pended only by an advance, which runs
                // inside a leased outcome transaction).
                waitUntil(DRAIN, this::drained);
                List<String> delivered = STUB.sequencesByPurchase().getOrDefault(keys.get(flow), List.of());
                M4Inputs.Replay r = M4Inputs.replay(lifecycle, delivered);
                String dbState = jdbc.queryForObject("SELECT current_state FROM purchases WHERE purchase_key = ?",
                        String.class, keys.get(flow));
                long held = count("SELECT count(*) FROM event_queue WHERE status = 'held'");
                long pending = count("SELECT count(*) FROM event_queue WHERE status = 'pending'");
                long dups = STUB.processed() - STUB.uniqueSideEffects();
                totalHolds += count("SELECT count(*) FROM event_queue WHERE reason IS NOT NULL");
                Map<String, String> sha = new LinkedHashMap<>();
                order.forEach(f -> sha.put(f.eventId(), M4Inputs.sha256(f.bytes())));
                long badBodies = STUB.deliveries().stream()
                        .filter(d -> !d.bodySha256().equals(sha.get(d.eventId()))).count();
                boolean pass = r.illegalSteps() == 0 && reference.get(flow).equals(dbState)
                        && reference.get(flow).equals(r.finalState()) && held == 0 && pending == 0 && dups == 0
                        && delivered.size() == order.size() && badBodies == 0;
                illegalPurchases += r.illegalSteps() > 0 ? 1 : 0;
                finalMismatches += reference.get(flow).equals(dbState) ? 0 : 1;
                heldLeft += held;
                pendingLeft += pending;
                duplicateSideEffects += dups;
                bodyMismatches += badBodies;
                if (pass) {
                    passes++;
                } else if (failures.size() < 5) {
                    failures.add(flow + " " + order.stream().map(FixtureReplay.Fixture::type).toList()
                            + ": delivered " + delivered + ", db state " + dbState + ", held " + held + ", pending "
                            + pending + ", illegal " + r.firstIllegal());
                }
            }
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("orderings", orderings.size());
            f.put("distinct_orderings", M4Inputs.distinctOrderings(orderings));
            f.put("passes", passes);
            f.put("purchases_with_illegal_step", illegalPurchases);
            f.put("final_state_mismatches", finalMismatches);
            f.put("held_left", heldLeft);
            f.put("pending_left", pendingLeft);
            f.put("duplicate_side_effects", duplicateSideEffects);
            f.put("body_mismatches", bodyMismatches);
            f.put("reference_final", reference.get(flow));
            perFlow.put(flow, f);
            totalOrderings += orderings.size();
            totalPasses += passes;
            System.out.printf("E2 end to end %s: seed %d, orderings %d (distinct %d), passes %d, illegal-step "
                            + "purchases %d, final state mismatches %d, held left %d, pending left %d, duplicate "
                            + "side effects %d, body mismatches %d, reference %s%n", flow,
                    M4Inputs.E2_SEED + M4Inputs.FLOWS.indexOf(flow), orderings.size(),
                    M4Inputs.distinctOrderings(orderings), passes, illegalPurchases, finalMismatches, heldLeft,
                    pendingLeft, duplicateSideEffects, bodyMismatches, reference.get(flow));
        }
        double seconds = (System.nanoTime() - start) / 1e9;
        System.out.printf("E2 end to end: %d of %d sampled orderings pass (rows with a reason at the end of each "
                + "ordering, summed: %d) in %.1f s (laptop measurement)%n", totalPasses, totalOrderings, totalHolds,
                seconds);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("seed", M4Inputs.E2_SEED);
        result.put("seed_rule", "flow Fn uses seed + index of Fn in F1..F5");
        result.put("orderings_per_flow", M4Inputs.E2_ORDERINGS_PER_FLOW);
        result.put("orderings", totalOrderings);
        result.put("passes", totalPasses);
        result.put("flows", perFlow);
        M4Inputs.writeResult("turnstile-e2.json", result);

        assertThat(failures).isEmpty();
        assertThat(totalPasses).isEqualTo(totalOrderings);
    }
}
