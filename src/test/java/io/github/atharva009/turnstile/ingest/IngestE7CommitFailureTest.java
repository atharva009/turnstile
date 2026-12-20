package io.github.atharva009.turnstile.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.atharva009.turnstile.EmbeddedPostgresSupport;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.DefaultTransactionStatus;

/**
 * E7(b): the commit fails. A TEST-ONLY transaction manager rolls back and then
 * throws on every commit; there is no such switch in shipped code. The receiver
 * must answer 500, never 200, and no row may be visible afterwards.
 */
@Import(IngestE7CommitFailureTest.FailingCommits.class)
class IngestE7CommitFailureTest extends IngestTestBase {

    @DynamicPropertySource
    static void db(DynamicPropertyRegistry r) {
        EmbeddedPostgresSupport.databaseProperties("m2_e7b").forEach((k, v) -> r.add(k, () -> v));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FailingCommits {
        @Bean
        @Primary
        PlatformTransactionManager failingCommitTransactionManager(DataSource dataSource) {
            return new JdbcTransactionManager(dataSource) {
                @Override
                protected void doCommit(DefaultTransactionStatus status) {
                    doRollback(status);
                    throw new TransactionSystemException("test-only injected commit failure");
                }
            };
        }
    }

    @Test
    void commitFailureGives500AndNoRowsVisible() throws Exception {
        jdbc.execute("TRUNCATE event_queue, purchases RESTART IDENTITY CASCADE");
        var f1 = FixtureReplay.flow("F1");
        int[] codes = new int[f1.size()];
        for (int i = 0; i < f1.size(); i++) {
            codes[i] = postSigned(f1.get(i)).statusCode();
        }
        long rows = countRows();
        long purchases = jdbc.queryForObject("SELECT count(*) FROM purchases", Long.class);
        System.out.printf("E7(b) commit failure: responses %s; rows visible %d, purchases %d%n",
                java.util.Arrays.toString(codes), rows, purchases);
        assertThat(codes).containsOnly(500);
        assertThat(rows).isZero();
        assertThat(purchases).isZero();
    }
}
