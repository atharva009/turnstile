package io.github.atharva009.turnstile.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.atharva009.turnstile.EmbeddedPostgresSupport;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** V1__core.sql applied by Flyway on embedded PostgreSQL 16 (D2-simplified design DDL). */
class SchemaMigrationTest extends IngestTestBase {

    @DynamicPropertySource
    static void db(DynamicPropertyRegistry r) {
        EmbeddedPostgresSupport.databaseProperties("m2_schema").forEach((k, v) -> r.add(k, () -> v));
    }

    @BeforeEach
    void clean() {
        cleanDatabase();
    }

    private Set<String> columns(String table) {
        return new TreeSet<>(jdbc.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_schema = 'public' AND table_name = ?",
                String.class, table));
    }

    @Test
    void tablesAndColumnsMatchTheSimplifiedDesign() {
        assertThat(columns("purchases")).containsExactlyInAnyOrder(
                "purchase_key", "admitted", "out_of_scope", "current_state", "claimed_by", "lease_expires_at",
                "claim_version");
        assertThat(columns("event_queue")).containsExactlyInAnyOrder(
                "seq", "event_id", "purchase_key", "type", "stripe_created", "api_version", "livemode", "payload",
                "received_at", "status", "reason", "attempt", "next_attempt_at", "held_since", "delivered_at",
                "raw_body"); // raw_body: V2__raw_body.sql (M4)
        assertThat(jdbc.queryForObject(
                "SELECT column_default FROM information_schema.columns WHERE table_name = 'purchases' "
                        + "AND column_name = 'current_state'", String.class)).contains("'new'");
    }

    @Test
    void removedElementsDoNotExist() {
        Set<String> all = new TreeSet<>(columns("purchases"));
        all.addAll(columns("event_queue"));
        assertThat(all).doesNotContain("blocked", "releasing", "resume_state", "released_at", "released_by",
                "source", "bypass", "revived_from_suspect");
        List<String> tables = jdbc.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'", String.class);
        assertThat(tables).contains("purchases", "event_queue", "turnstile_record")
                .doesNotContain("ops_log", "alerts");
    }

    @Test
    void checkConstraintsAndIndexesExist() {
        List<String> checks = jdbc.queryForList(
                "SELECT conname FROM pg_constraint WHERE contype = 'c' AND conrelid IN "
                        + "('purchases'::regclass, 'event_queue'::regclass)", String.class);
        assertThat(checks).contains("purchases_admitted_xor_out_of_scope", "event_queue_status_check",
                "event_queue_reason_check", "event_queue_reason_required");
        List<String> indexes = jdbc.queryForList(
                "SELECT indexname FROM pg_indexes WHERE tablename = 'event_queue'", String.class);
        assertThat(indexes).contains("eq_claim", "eq_due", "eq_reason");
        assertThat(jdbc.queryForObject("SELECT indexdef FROM pg_indexes WHERE indexname = 'eq_claim'", String.class))
                .contains("(purchase_key, status, received_at, seq)");
        assertThat(jdbc.queryForObject("SELECT indexdef FROM pg_indexes WHERE indexname = 'eq_due'", String.class))
                .contains("(status, next_attempt_at)");
        assertThat(jdbc.queryForObject("SELECT indexdef FROM pg_indexes WHERE indexname = 'eq_reason'", String.class))
                .contains("(reason, received_at)");
        assertThat(jdbc.queryForObject("SELECT definition FROM pg_views WHERE viewname = 'turnstile_record'",
                String.class)).contains("reason IS NOT NULL");
    }

    private void insert(String id, String status, String reason) {
        jdbc.update("INSERT INTO event_queue (event_id, type, stripe_created, livemode, payload, status, reason) "
                + "VALUES (?, 't', 1, false, '{}'::jsonb, ?, ?)", id, status, reason);
    }

    @Test
    void constraintsBehave() {
        assertThatThrownBy(() -> insert("e1", "waiting", "purchase never admitted"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insert("e2", "held", null)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insert("e3", "rejected", null)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insert("e4", "rejected", "waiting: purchase blocked"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insert("e5", "held", "bypassed lifecycle check: manual release"))
                .isInstanceOf(DataIntegrityViolationException.class);
        for (Reason r : Reason.values()) {
            insert("ok-" + r.name(), "rejected", r.text());
        }
        insert("p1", "pending", "order service unreachable");   // D3: reason on a pending row
        insert("d1", "delivered", "order service unreachable"); // D19: kept after delivery
        insert("p2", "pending", null);
        assertThat(countRows()).isEqualTo(Reason.values().length + 3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM turnstile_record", Long.class))
                .isEqualTo(Reason.values().length + 2);
        jdbc.update("INSERT INTO purchases (purchase_key, admitted) VALUES ('pi_x', true)");
        assertThatThrownBy(() -> jdbc.update("UPDATE purchases SET out_of_scope = true WHERE purchase_key = 'pi_x'"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
