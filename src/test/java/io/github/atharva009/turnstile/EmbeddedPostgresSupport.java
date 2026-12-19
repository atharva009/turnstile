package io.github.atharva009.turnstile;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;

/**
 * One real embedded PostgreSQL 16 server per test JVM (io.zonky.test).
 * No Docker and no network: the binaries come from a Maven test dependency.
 */
final class EmbeddedPostgresSupport {

    private static EmbeddedPostgres server;

    private EmbeddedPostgresSupport() {
    }

    static synchronized EmbeddedPostgres server() {
        if (server == null) {
            try {
                server = EmbeddedPostgres.builder().start();
            } catch (IOException e) {
                throw new UncheckedIOException("Could not start embedded PostgreSQL", e);
            }
            EmbeddedPostgres started = server;
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try {
                    started.close();
                } catch (IOException ignored) {
                    // JVM is exiting; nothing else to do.
                }
            }));
        }
        return server;
    }

    /** Datasource properties pointing at the embedded server's default "postgres" database. */
    static Map<String, String> datasourceProperties() {
        EmbeddedPostgres pg = server();
        return Map.of(
                "spring.datasource.url", pg.getJdbcUrl("postgres", "postgres"),
                "spring.datasource.username", "postgres",
                "spring.datasource.password", "");
    }
}
