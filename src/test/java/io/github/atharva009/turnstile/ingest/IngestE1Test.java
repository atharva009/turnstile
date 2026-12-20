package io.github.atharva009.turnstile.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.atharva009.turnstile.EmbeddedPostgresSupport;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** E1 (ingest part): every F1-F5 event POSTed three times gives exactly one row per event_id. */
class IngestE1Test extends IngestTestBase {

    @DynamicPropertySource
    static void db(DynamicPropertyRegistry r) {
        EmbeddedPostgresSupport.databaseProperties("m2_e1").forEach((k, v) -> r.add(k, () -> v));
    }

    @Test
    void everyEventThreeTimesGivesOneRowPerEventId() throws Exception {
        cleanDatabase();
        List<FixtureReplay.Fixture> events = new ArrayList<>();
        for (String flow : List.of("F1", "F2", "F3", "F4", "F5")) {
            events.addAll(FixtureReplay.flow(flow));
        }
        Set<String> distinct = new HashSet<>();
        int posts = 0;
        int ok = 0;
        List<String> bad = new ArrayList<>();
        for (int round = 0; round < 3; round++) {
            for (FixtureReplay.Fixture f : events) {
                var res = postSigned(f);
                posts++;
                if (res.statusCode() == 200) {
                    ok++;
                } else if (bad.size() < 3) {
                    bad.add(f.name() + " round " + round + ": " + res.statusCode() + " " + res.body());
                }
                distinct.add(f.eventId());
            }
        }
        long rows = countRows();
        long distinctRows = jdbc.queryForObject("SELECT count(DISTINCT event_id) FROM event_queue", Long.class);
        System.out.printf("E1: posts %d, responses 200 %d, rows %d, distinct event_ids posted %d, distinct rows %d%n",
                posts, ok, rows, distinct.size(), distinctRows);

        assertThat(bad).isEmpty();
        assertThat(ok).isEqualTo(posts);
        assertThat(rows).isEqualTo(distinct.size()).isEqualTo(distinctRows);
    }
}
