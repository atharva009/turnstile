package io.github.atharva009.turnstile.ingest;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Base for ingest tests: the app on a random port against embedded PostgreSQL
 * (each subclass registers its own database), turnstile.mode=test, the test
 * signing secret, and a test-only controllable clock.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "turnstile.mode=test",
        "turnstile.stripe.webhook-secret=" + FixtureReplay.TEST_SECRET,
        "turnstile.worker.enabled=false"})
@Import(IngestTestBase.TestClock.class)
abstract class IngestTestBase {

    /** A fixed "now" for signatures: 2027-01-01T00:00:00Z. */
    static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");

    @TestConfiguration(proxyBeanMethods = false)
    static class TestClock {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(NOW);
        }
    }

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    Clock clock;

    MutableClock clock() {
        return (MutableClock) clock;
    }

    void cleanDatabase() {
        jdbc.execute("TRUNCATE event_queue, purchases RESTART IDENTITY CASCADE");
        clock().set(NOW);
    }

    long countRows() {
        return jdbc.queryForObject("SELECT count(*) FROM event_queue", Long.class);
    }

    HttpResponse<String> postSigned(byte[] body) throws IOException, InterruptedException {
        return FixtureReplay.post(port, body, FixtureReplay.header(body, clock().epochSecond()));
    }

    HttpResponse<String> postSigned(FixtureReplay.Fixture f) throws IOException, InterruptedException {
        return postSigned(f.bytes());
    }
}
