package io.github.atharva009.turnstile.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.atharva009.turnstile.EmbeddedPostgresSupport;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 413 for an oversized body; 200 + a 'wrong mode' row for a livemode mismatch. */
class IngestResponseCodesTest extends IngestTestBase {

    @DynamicPropertySource
    static void db(DynamicPropertyRegistry r) {
        EmbeddedPostgresSupport.databaseProperties("m2_codes").forEach((k, v) -> r.add(k, () -> v));
    }

    @BeforeEach
    void clean() {
        cleanDatabase();
    }

    @Test
    void bodyOneByteOver512KbIs413AndNoRow() throws Exception {
        byte[] body = new byte[StripeWebhookController.MAX_BODY_BYTES + 1];
        Arrays.fill(body, (byte) ' ');
        var res = postSigned(body);
        System.out.printf("413: body %d bytes -> %d, rows %d%n", body.length, res.statusCode(), countRows());
        assertThat(res.statusCode()).isEqualTo(413);
        assertThat(countRows()).isZero();
    }

    @Test
    void unknownTypeIsRejectedEventTypeOutOfScopeWithNoKey() throws Exception {
        FixtureReplay.Fixture f = FixtureReplay.flow("preflight").get(0);
        assertThat(f.type()).isEqualTo("customer.created");
        var res = postSigned(f);
        Map<String, Object> row = jdbc.queryForMap("SELECT status, reason, purchase_key FROM event_queue");
        System.out.printf("Unknown type %s: %d; row %s%n", f.type(), res.statusCode(), row);
        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(row.get("status")).isEqualTo("rejected");
        assertThat(row.get("reason")).isEqualTo("event type out of scope");
        assertThat(row.get("purchase_key")).isNull();
    }

    @Test
    void mappedTypeWithNullKeyIsRejectedNoPaymentIntentYet() throws Exception {
        FixtureReplay.Fixture f = FixtureReplay.flow("F1").get(2); // charge.succeeded
        assertThat(f.type()).isEqualTo("charge.succeeded");
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var root = (com.fasterxml.jackson.databind.node.ObjectNode) mapper.readTree(f.bytes());
        ((com.fasterxml.jackson.databind.node.ObjectNode) root.path("data").path("object")).putNull("payment_intent");
        var res = postSigned(mapper.writeValueAsBytes(root));
        Map<String, Object> row = jdbc.queryForMap("SELECT status, reason, purchase_key FROM event_queue");
        System.out.printf("Null key (charge without payment_intent): %d; row %s%n", res.statusCode(), row);
        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(row.get("status")).isEqualTo("rejected");
        assertThat(row.get("reason")).isEqualTo("no PaymentIntent yet");
        assertThat(row.get("purchase_key")).isNull();
    }

    @Test
    void livemodeTrueWithModeTestIs200AndAWrongModeRow() throws Exception {
        FixtureReplay.Fixture f = FixtureReplay.flow("F1").get(0);
        String live = new String(f.bytes(), StandardCharsets.UTF_8).replace("\"livemode\": false", "\"livemode\": true");
        assertThat(live).contains("\"livemode\": true");
        var res = postSigned(live.getBytes(StandardCharsets.UTF_8));
        Map<String, Object> row = jdbc.queryForMap("SELECT status, reason, purchase_key FROM event_queue");
        long purchases = jdbc.queryForObject("SELECT count(*) FROM purchases", Long.class);
        System.out.printf("Wrong mode: %d; row status %s, reason %s, purchase_key %s; purchases %d%n",
                res.statusCode(), row.get("status"), row.get("reason"), row.get("purchase_key"), purchases);
        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(row.get("status")).isEqualTo("rejected");
        assertThat(row.get("reason")).isEqualTo("wrong mode");
        assertThat(row.get("purchase_key")).isNull();
        assertThat(purchases).isZero();
    }
}
