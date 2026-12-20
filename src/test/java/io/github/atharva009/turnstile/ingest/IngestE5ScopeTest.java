package io.github.atharva009.turnstile.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.atharva009.turnstile.EmbeddedPostgresSupport;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * E5: an untagged purchase (F6) is rejected "purchase out of scope" in every
 * ordering, with nothing left pending or held. Tagged F1 is admitted in every
 * ordering. Also sticky admission and the shared repend function.
 */
class IngestE5ScopeTest extends IngestTestBase {

    @DynamicPropertySource
    static void db(DynamicPropertyRegistry r) {
        EmbeddedPostgresSupport.databaseProperties("m2_e5").forEach((k, v) -> r.add(k, () -> v));
    }

    @Autowired
    IngestRepository repository;

    @Autowired
    TransactionTemplate tx;

    static <T> void permutations(List<T> items, Consumer<List<T>> sink) {
        permute(new ArrayList<>(items), 0, sink);
    }

    private static <T> void permute(List<T> a, int k, Consumer<List<T>> sink) {
        if (k == a.size()) {
            sink.accept(List.copyOf(a));
            return;
        }
        for (int i = k; i < a.size(); i++) {
            Collections.swap(a, k, i);
            permute(a, k + 1, sink);
            Collections.swap(a, k, i);
        }
    }

    private Map<String, Object> counts() {
        return jdbc.queryForMap("SELECT count(*) AS total, "
                + "count(*) FILTER (WHERE status = 'rejected' AND reason = 'purchase out of scope') AS out_of_scope, "
                + "count(*) FILTER (WHERE status = 'pending') AS pending, "
                + "count(*) FILTER (WHERE status = 'held') AS held, "
                + "count(*) FILTER (WHERE status = 'rejected') AS rejected FROM event_queue");
    }

    @Test
    void everyOrderingOfUntaggedF6EndsRejectedOutOfScope() throws Exception {
        List<FixtureReplay.Fixture> f6 = FixtureReplay.flow("F6");
        int[] tally = new int[3]; // orderings, passing, non-200 responses
        List<String> failures = new ArrayList<>();
        permutations(f6, order -> {
            try {
                cleanDatabase();
                for (FixtureReplay.Fixture f : order) {
                    if (postSigned(f).statusCode() != 200) {
                        tally[2]++;
                    }
                }
                Map<String, Object> c = counts();
                tally[0]++;
                boolean pass = ((Number) c.get("total")).longValue() == f6.size()
                        && ((Number) c.get("out_of_scope")).longValue() == f6.size()
                        && ((Number) c.get("pending")).longValue() == 0
                        && ((Number) c.get("held")).longValue() == 0;
                Boolean outOfScope = jdbc.queryForObject("SELECT bool_and(out_of_scope) FROM purchases", Boolean.class);
                if (pass && Boolean.TRUE.equals(outOfScope)) {
                    tally[1]++;
                } else if (failures.size() < 3) {
                    failures.add(order.stream().map(FixtureReplay.Fixture::type).toList() + " -> " + c);
                }
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        System.out.printf("E5 F6: orderings %d, all rows rejected 'purchase out of scope' with 0 pending/held: %d, "
                + "non-200 responses %d%n", tally[0], tally[1], tally[2]);
        assertThat(failures).isEmpty();
        assertThat(tally[0]).isEqualTo(24);
        assertThat(tally[1]).isEqualTo(24);
        assertThat(tally[2]).isZero();
    }

    @Test
    void everyOrderingOfTaggedF1IsAdmittedAndPending() throws Exception {
        List<FixtureReplay.Fixture> f1 = FixtureReplay.flow("F1");
        int[] tally = new int[2];
        List<String> failures = new ArrayList<>();
        permutations(f1, order -> {
            try {
                cleanDatabase();
                for (FixtureReplay.Fixture f : order) {
                    postSigned(f);
                }
                Map<String, Object> c = counts();
                Map<String, Object> p = jdbc.queryForMap("SELECT count(*) AS n, bool_and(admitted) AS admitted, "
                        + "bool_or(out_of_scope) AS oos FROM purchases");
                tally[0]++;
                boolean pass = ((Number) c.get("pending")).longValue() == f1.size()
                        && ((Number) c.get("rejected")).longValue() == 0
                        && ((Number) p.get("n")).longValue() == 1
                        && Boolean.TRUE.equals(p.get("admitted")) && Boolean.FALSE.equals(p.get("oos"));
                if (pass) {
                    tally[1]++;
                } else if (failures.size() < 3) {
                    failures.add(order.stream().map(FixtureReplay.Fixture::type).toList() + " -> " + c + " " + p);
                }
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        System.out.printf("E5 F1: orderings %d, admitted with all rows pending and none rejected: %d%n",
                tally[0], tally[1]);
        assertThat(failures).isEmpty();
        assertThat(tally[1]).isEqualTo(tally[0]).isEqualTo(24);
    }

    @Test
    void stickyAdmissionTaggedThenUntaggedStaysAdmittedBothPending() throws Exception {
        cleanDatabase();
        FixtureReplay.Fixture created = FixtureReplay.flow("F1").get(0); // payment_intent.created, tagged
        assertThat(created.type()).isEqualTo("payment_intent.created");
        String untagged = new String(created.bytes(), StandardCharsets.UTF_8)
                .replace(created.eventId(), created.eventId() + "_untagged_variant")
                .replace("\"turnstile_scope\": \"one_time\"", "\"note\": \"untagged variant (test-made)\"");
        assertThat(untagged).doesNotContain("turnstile_scope");

        int s1 = postSigned(created).statusCode();
        int s2 = postSigned(untagged.getBytes(StandardCharsets.UTF_8)).statusCode();
        Map<String, Object> p = jdbc.queryForMap("SELECT admitted, out_of_scope FROM purchases");
        long pending = jdbc.queryForObject("SELECT count(*) FROM event_queue WHERE status = 'pending'", Long.class);
        System.out.printf("Sticky admission: responses %d, %d; admitted %s, out_of_scope %s; pending rows %d%n",
                s1, s2, p.get("admitted"), p.get("out_of_scope"), pending);
        assertThat(s1).isEqualTo(200);
        assertThat(s2).isEqualTo(200);
        assertThat(p.get("admitted")).isEqualTo(true);
        assertThat(p.get("out_of_scope")).isEqualTo(false);
        assertThat(pending).isEqualTo(2);
    }

    @Test
    void repend_movesMatchingHeldRowsBackToPendingWhenThePurchaseIsAdmitted() throws Exception {
        cleanDatabase();
        List<FixtureReplay.Fixture> f1 = FixtureReplay.flow("F1");
        FixtureReplay.Fixture charge = f1.get(2); // charge.succeeded
        assertThat(charge.type()).isEqualTo("charge.succeeded");
        assertThat(postSigned(charge).statusCode()).isEqualTo(200);
        String key = jdbc.queryForObject("SELECT purchase_key FROM event_queue WHERE event_id = ?", String.class,
                charge.eventId());
        // Simulate rows a worker would have held (the worker is not built yet).
        jdbc.update("UPDATE event_queue SET status = 'held', reason = 'premature: awaiting predecessor', "
                + "held_since = now() WHERE event_id = ?", charge.eventId());
        jdbc.update("INSERT INTO event_queue (event_id, purchase_key, type, stripe_created, livemode, payload, "
                + "status, reason, held_since) VALUES ('evt_test_held_never_admitted', ?, 'charge.updated', 1, false, "
                + "'{}'::jsonb, 'held', 'purchase never admitted', now())", key);
        jdbc.update("INSERT INTO event_queue (event_id, purchase_key, type, stripe_created, livemode, payload, "
                + "status, reason, held_since) VALUES ('evt_test_held_suspect', ?, 'charge.updated', 1, false, "
                + "'{}'::jsonb, 'held', 'unplaceable: machine suspect', now())", key);

        // Direct call of the shared function.
        Integer moved = tx.execute(s -> repository.repend(key,
                List.of(Reason.PURCHASE_NEVER_ADMITTED, Reason.PREMATURE_AWAITING_PREDECESSOR)));
        Map<String, Object> after = jdbc.queryForMap("SELECT "
                + "count(*) FILTER (WHERE status = 'pending' AND held_since IS NULL) AS pending, "
                + "count(*) FILTER (WHERE status = 'held') AS held FROM event_queue");
        System.out.printf("repend direct: moved %d; pending %s, held %s (the machine-suspect row stays held)%n",
                moved, after.get("pending"), after.get("held"));
        assertThat(moved).isEqualTo(2);
        assertThat(((Number) after.get("held")).longValue()).isEqualTo(1);

        // Through admission: hold one row again, then the tagged PaymentIntent arrives.
        jdbc.update("UPDATE event_queue SET status = 'held', reason = 'purchase never admitted', held_since = now() "
                + "WHERE event_id = 'evt_test_held_never_admitted'");
        assertThat(postSigned(f1.get(0)).statusCode()).isEqualTo(200); // payment_intent.created, tagged
        String status = jdbc.queryForObject("SELECT status FROM event_queue WHERE event_id = "
                + "'evt_test_held_never_admitted'", String.class);
        Boolean admitted = jdbc.queryForObject("SELECT admitted FROM purchases WHERE purchase_key = ?",
                Boolean.class, key);
        System.out.printf("repend via admission: held row now %s, purchase admitted %s%n", status, admitted);
        assertThat(status).isEqualTo("pending");
        assertThat(admitted).isTrue();
    }
}
