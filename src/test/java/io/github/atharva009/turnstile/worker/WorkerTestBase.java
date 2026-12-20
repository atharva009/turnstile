package io.github.atharva009.turnstile.worker;

import io.github.atharva009.turnstile.ingest.FixtureReplay;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.function.BooleanSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;

/**
 * Base for worker tests: the app on a random port against embedded PostgreSQL
 * (each subclass registers its own database and, when the worker is on, its own
 * stub order service URL), turnstile.mode=test, the test Stripe secret and a test
 * delivery secret. Real clocks: the stub checks signature age against wall time.
 * Each context is closed after its class, so no worker threads outlive it.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "turnstile.mode=test",
        "turnstile.stripe.webhook-secret=" + FixtureReplay.TEST_SECRET,
        "turnstile.worker.delivery-secret=" + WorkerTestBase.DELIVERY_SECRET})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
abstract class WorkerTestBase {

    /** Test-only delivery signing secret. */
    static final String DELIVERY_SECRET = "turnstile-test-delivery-secret-not-real";

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    WorkerRepository repo;

    @Autowired
    org.springframework.transaction.support.TransactionTemplate tx;

    /**
     * Row deletes, not TRUNCATE: the worker threads keep polling with the claim query,
     * and TRUNCATE's table locks can deadlock with it. Retried if PostgreSQL still
     * picks this transaction as a deadlock victim.
     */
    void cleanDatabase() {
        for (int attempt = 1; ; attempt++) {
            try {
                tx.executeWithoutResult(s -> {
                    jdbc.update("DELETE FROM event_queue");
                    jdbc.update("DELETE FROM purchases");
                });
                return;
            } catch (org.springframework.dao.PessimisticLockingFailureException e) {
                if (attempt == 5) {
                    throw e;
                }
            }
        }
    }

    HttpResponse<String> postSigned(byte[] body) throws IOException, InterruptedException {
        return FixtureReplay.post(port, body, FixtureReplay.header(body, Instant.now().getEpochSecond()));
    }

    long count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    /** No pending row and no leased purchase: nothing left for the worker. */
    boolean drained() {
        return count("SELECT count(*) FROM event_queue WHERE status = 'pending'") == 0
                && count("SELECT count(*) FROM purchases WHERE claimed_by IS NOT NULL") == 0;
    }

    static boolean waitUntil(Duration timeout, BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(5);
        }
        return condition.getAsBoolean();
    }

    /** Inserts an admitted (or not) purchase in state {@code state}. */
    void purchase(String key, boolean admitted, String state) {
        jdbc.update("INSERT INTO purchases (purchase_key, admitted, current_state) VALUES (?, ?, ?)",
                key, admitted, state);
    }

    /**
     * Inserts one pending row directly. {@code receivedAgoSeconds} and
     * {@code dueInSeconds} are relative to the database clock.
     */
    void pendingRow(String eventId, String key, String type, double receivedAgoSeconds, double dueInSeconds,
                    int attempt) {
        String json = "{\"id\":\"" + eventId + "\",\"type\":\"" + type + "\",\"data\":{\"object\":{"
                + (type.startsWith("payment_intent.") ? "\"id\"" : "\"payment_intent\"") + ":\"" + key + "\"}}}";
        jdbc.update("""
                INSERT INTO event_queue (event_id, purchase_key, type, stripe_created, livemode, payload, raw_body,
                                         status, attempt, received_at, next_attempt_at)
                VALUES (?, ?, ?, 1, false, ?::jsonb, convert_to(?, 'UTF8'), 'pending', ?,
                        now() - make_interval(secs => ?), now() + make_interval(secs => ?))
                """, eventId, key, type, json, json, attempt, receivedAgoSeconds, dueInSeconds);
    }

    String status(String eventId) {
        return jdbc.queryForObject("SELECT status FROM event_queue WHERE event_id = ?", String.class, eventId);
    }
}
