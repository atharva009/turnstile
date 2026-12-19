package io.github.atharva009.turnstile;

import static org.assertj.core.api.Assertions.assertThat;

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
            "turnstile.stripe.webhook-secret=placeholder-not-a-real-secret"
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

    @Test
    void contextStartsAgainstEmbeddedPostgres16() {
        String version = new JdbcTemplate(dataSource)
                .queryForObject("SHOW server_version", String.class);
        assertThat(version).startsWith("16.");
        assertThat(properties.mode()).isEqualTo(TurnstileProperties.Mode.TEST);
    }

    @Test
    void flywayRanWithZeroMigrations() {
        assertThat(flyway.getConfiguration().getLocations())
                .extracting(Object::toString)
                .containsExactly("classpath:db/migration");
        assertThat(flyway.info().all()).isEmpty();
        assertThat(flyway.info().applied()).isEmpty();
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
