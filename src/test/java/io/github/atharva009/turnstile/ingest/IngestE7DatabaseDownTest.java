package io.github.atharva009.turnstile.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.io.UncheckedIOException;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * E7(a): the database becomes unreachable. This class starts its own embedded
 * PostgreSQL (not the shared one), proves an event is stored while it runs,
 * then stops it: the next event must get 500, never 200 or 4xx.
 */
class IngestE7DatabaseDownTest extends IngestTestBase {

    private static final EmbeddedPostgres OWN_DB;

    static {
        try {
            OWN_DB = EmbeddedPostgres.builder().start();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @DynamicPropertySource
    static void db(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> OWN_DB.getJdbcUrl("postgres", "postgres"));
        r.add("spring.datasource.username", () -> "postgres");
        r.add("spring.datasource.password", () -> "");
        // Test-only: fail fast instead of waiting 30 s for a connection.
        r.add("spring.datasource.hikari.connection-timeout", () -> "1000");
    }

    @Test
    void databaseUnreachableGives500() throws Exception {
        var f1 = FixtureReplay.flow("F1");
        int before = postSigned(f1.get(0)).statusCode();
        OWN_DB.close();
        var res = postSigned(f1.get(1));
        System.out.printf("E7(a) DB unreachable: while up %d; after the database stopped %d (%s)%n",
                before, res.statusCode(), res.body());
        assertThat(before).isEqualTo(200);
        assertThat(res.statusCode()).isEqualTo(500);
    }
}
