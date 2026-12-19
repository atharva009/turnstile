package io.github.atharva009.turnstile.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.atharva009.turnstile.EmbeddedPostgresSupport;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** E3: signature and timestamp checks (D1). Failures answer 400 and write no row. */
class IngestE3SignatureTest extends IngestTestBase {

    @DynamicPropertySource
    static void db(DynamicPropertyRegistry r) {
        EmbeddedPostgresSupport.databaseProperties("m2_e3").forEach((k, v) -> r.add(k, () -> v));
    }

    private byte[] body;

    @BeforeEach
    void setUp() throws Exception {
        cleanDatabase();
        body = FixtureReplay.flow("F1").get(0).bytes();
    }

    @Test
    void tamperedBodyIs400AndNoRow() throws Exception {
        String header = FixtureReplay.header(body, clock().epochSecond());
        byte[] tampered = new String(body, StandardCharsets.UTF_8).replace("\"amount\": 2000", "\"amount\": 1")
                .getBytes(StandardCharsets.UTF_8);
        assertThat(tampered).isNotEqualTo(body);
        var res = FixtureReplay.post(port, tampered, header);
        System.out.printf("E3 tampered: %d, rows %d%n", res.statusCode(), countRows());
        assertThat(res.statusCode()).isEqualTo(400);
        assertThat(countRows()).isZero();
    }

    @Test
    void timestamp301SecondsOldIs400AndNoRow() throws Exception {
        var res = FixtureReplay.post(port, body, FixtureReplay.header(body, clock().epochSecond() - 301));
        System.out.printf("E3 301 s old: %d, rows %d%n", res.statusCode(), countRows());
        assertThat(res.statusCode()).isEqualTo(400);
        assertThat(countRows()).isZero();
    }

    @Test
    void timestampExactly300SecondsOldIsAccepted() throws Exception {
        var res = FixtureReplay.post(port, body, FixtureReplay.header(body, clock().epochSecond() - 300));
        System.out.printf("E3 300 s old: %d, rows %d%n", res.statusCode(), countRows());
        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(countRows()).isEqualTo(1);
    }

    @Test
    void secondNonMatchingV1AlongsideAMatchingOneIsAccepted() throws Exception {
        long t = clock().epochSecond();
        String wrong = FixtureReplay.sign(body, t, "some-other-secret");
        String right = FixtureReplay.sign(body, t, FixtureReplay.TEST_SECRET);
        var res = FixtureReplay.post(port, body, "t=" + t + ",v1=" + wrong + ",v1=" + right);
        System.out.printf("E3 two v1 (second matches): %d, rows %d%n", res.statusCode(), countRows());
        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(countRows()).isEqualTo(1);
    }

    @Test
    void missingHeaderIs400AndNoRow() throws Exception {
        var res = FixtureReplay.post(port, body, null);
        System.out.printf("E3 missing header: %d, rows %d%n", res.statusCode(), countRows());
        assertThat(res.statusCode()).isEqualTo(400);
        assertThat(countRows()).isZero();
    }
}
