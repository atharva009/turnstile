package io.github.atharva009.turnstile;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.atharva009.turnstile.lifecycle.Decision;
import io.github.atharva009.turnstile.lifecycle.Lifecycle;
import io.github.atharva009.turnstile.lifecycle.TransitionTable;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "turnstile.mode=test",
            "turnstile.stripe.webhook-secret=placeholder-not-a-real-secret",
            "turnstile.worker.enabled=false"
        })
class TurnstileApplicationTests {

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        EmbeddedPostgresSupport.datasourceProperties()
                .forEach((key, value) -> registry.add(key, () -> value));
    }

    @Autowired
    private DataSource dataSource;

    @Autowired
    private Flyway flyway;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private TurnstileProperties properties;

    @Autowired
    private TransitionTable transitionTable;

    @Autowired
    private Lifecycle lifecycle;

    @Test
    void transitionTableIsLoadedAsABean() {
        assertThat(transitionTable.initialState()).isEqualTo("new");
        assertThat(transitionTable.rows()).isNotEmpty();
        assertThat(lifecycle.decide("new", "payment_intent.created")).isEqualTo(new Decision.Advance("created"));
    }

    @Test
    void contextStartsAgainstEmbeddedPostgres16() {
        String version = new JdbcTemplate(dataSource)
                .queryForObject("SHOW server_version", String.class);
        assertThat(version).startsWith("16.");
        assertThat(properties.mode()).isEqualTo(TurnstileProperties.Mode.TEST);
    }

    @Test
    void flywayAppliedV1Core() {
        assertThat(flyway.getConfiguration().getLocations())
                .extracting(Object::toString)
                .containsExactly("classpath:db/migration");
        assertThat(flyway.info().applied()).hasSize(2);
        assertThat(flyway.info().applied()[0].getVersion().getVersion()).isEqualTo("1");
        assertThat(flyway.info().applied()[0].getDescription()).isEqualTo("core");
        assertThat(flyway.info().applied()[1].getVersion().getVersion()).isEqualTo("2");
        assertThat(flyway.info().applied()[1].getDescription()).isEqualTo("raw body");
        assertThat(flyway.info().pending()).isEmpty();
    }

    @Test
    void actuatorHealthIsUp() {
        ResponseEntity<String> response = rest.getForEntity("/actuator/health", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("\"status\":\"UP\"");
    }

    @Test
    void onlyHealthIsExposed() {
        ResponseEntity<String> response = rest.getForEntity("/actuator/env", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}
