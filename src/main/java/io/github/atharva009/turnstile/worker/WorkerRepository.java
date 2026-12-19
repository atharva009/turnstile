package io.github.atharva009.turnstile.worker;

import io.github.atharva009.turnstile.ingest.IngestRepository;
import io.github.atharva009.turnstile.ingest.Reason;
import io.github.atharva009.turnstile.lifecycle.Decision;
import io.github.atharva009.turnstile.lifecycle.Lifecycle;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * C4's two short transactions, with C5 inside the first one. No method here
 * makes an HTTP call; the worker calls C7 between {@link #claim} and
 * {@link #complete}, with no transaction open and no lock held.
 *
 * <p>Transaction 1, {@link #claim}: the D7 claim query locks one purchases row
 * (never a queue row) whose lease is free and whose head pending row, by
 * (received_at, seq), is due; then it reads that head row. Every time comes from
 * the database clock. Then, still holding the purchase row lock:
 * <ul>
 *   <li>purchase not admitted: the head is held, reason 'purchase never admitted'
 *       (re-pended by ingest's repend when a tagged PaymentIntent admits it);</li>
 *   <li>C5 decide(current_state, head.type) = Hold: the head is held, reason
 *       'premature: awaiting predecessor', held_since = now(); no lease is taken;</li>
 *   <li>Advance or Noop: the lease is taken (claimed_by, lease_expires_at =
 *       now() + L, claim_version + 1).</li>
 * </ul>
 * The hold is decided before the lease is taken, under the purchase row lock that
 * ingest's admission and repend also take, so an admission cannot slip in between
 * the admission check and the hold.
 *
 * <p>Transaction 2, {@link #complete}: fenced by claim_version. If the fenced
 * update matches no row, the lease was lost: the outcome is discarded and
 * worker.lease_lost is incremented.
 */
@Repository
public class WorkerRepository {

    private static final Logger log = LoggerFactory.getLogger(WorkerRepository.class);

    /**
     * D7 claim query. The due filter on the head row is on its own line, which the
     * mutation script (scripts/mutation/run_mutations.sh, M2) deletes to restore the
     * Step 34 query, which has no such filter.
     */
    static final String CLAIM_SQL = """
            SELECT p.purchase_key, p.current_state, p.admitted
            FROM purchases p
            CROSS JOIN LATERAL (
                SELECT e.received_at, e.seq, e.next_attempt_at
                FROM event_queue e
                WHERE e.purchase_key = p.purchase_key AND e.status = 'pending'
                ORDER BY e.received_at, e.seq
                LIMIT 1) h
            WHERE (p.lease_expires_at IS NULL OR p.lease_expires_at < now())
              AND h.next_attempt_at <= now() -- D7 due filter
            ORDER BY h.received_at, h.seq
            LIMIT 1
            FOR UPDATE OF p SKIP LOCKED
            """;

    private static final String HEAD_SQL = """
            SELECT event_id, type, attempt, next_attempt_at <= now() AS due,
                   coalesce(raw_body, convert_to(payload::text, 'UTF8')) AS body
            FROM event_queue
            WHERE purchase_key = ? AND status = 'pending'
            ORDER BY received_at, seq
            LIMIT 1
            """;

    /** What one claim attempt did. */
    public sealed interface ClaimResult permits Nothing, NotDue, Held, Claimed {
    }

    /** No purchase is claimable now. */
    public record Nothing() implements ClaimResult {
    }

    /**
     * The selected purchase's head row is not due (only reachable without the D7 due
     * filter, i.e. under the Step 34 query): the transaction commits without leasing,
     * and later rows of that purchase are not claimed (strict head-of-line).
     */
    public record NotDue(String purchaseKey, String eventId) implements ClaimResult {
    }

    /** The head row was held; no lease, no delivery. */
    public record Held(String purchaseKey, String eventId, String type, Reason reason) implements ClaimResult {
    }

    /** A lease was taken on the purchase; deliver the head row, then call {@link #complete}. */
    public record Claimed(String purchaseKey, String eventId, String type, byte[] body, int attempt,
                          String stateBefore, Decision decision, long claimVersion, String workerId)
            implements ClaimResult {
    }

    /** What the outcome transaction did. */
    public enum Completion { DELIVERED, RETRY_SCHEDULED, LEASE_LOST }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final Lifecycle lifecycle;
    private final IngestRepository ingest;
    private final WorkerProperties props;
    private final Counter leaseLost;

    public WorkerRepository(JdbcTemplate jdbc, TransactionTemplate tx, Lifecycle lifecycle, IngestRepository ingest,
                            WorkerProperties props, MeterRegistry meters) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.lifecycle = lifecycle;
        this.ingest = ingest;
        this.props = props;
        this.leaseLost = Counter.builder("worker.lease_lost")
                .description("Outcomes discarded because the fenced update matched no row (lease lost)")
                .register(meters);
    }

    public double leaseLostCount() {
        return leaseLost.count();
    }

    /** Short transaction 1. */
    public ClaimResult claim(String workerId) {
        return tx.execute(status -> {
            List<Object[]> purchase = jdbc.query(CLAIM_SQL,
                    (rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getBoolean(3)});
            if (purchase.isEmpty()) {
                return new Nothing();
            }
            String key = (String) purchase.get(0)[0];
            String state = (String) purchase.get(0)[1];
            boolean admitted = (Boolean) purchase.get(0)[2];

            List<Object[]> head = jdbc.query(HEAD_SQL, (rs, n) -> new Object[] {
                    rs.getString(1), rs.getString(2), rs.getInt(3), rs.getBoolean(4), rs.getBytes(5)}, key);
            if (head.isEmpty()) {
                return new Nothing();
            }
            String eventId = (String) head.get(0)[0];
            String type = (String) head.get(0)[1];
            int attempt = (Integer) head.get(0)[2];
            boolean due = (Boolean) head.get(0)[3];
            byte[] body = (byte[]) head.get(0)[4];
            if (!due) {
                return new NotDue(key, eventId);
            }
            if (!admitted) {
                hold(eventId, Reason.PURCHASE_NEVER_ADMITTED);
                return new Held(key, eventId, type, Reason.PURCHASE_NEVER_ADMITTED);
            }
            Decision decision = lifecycle.decide(state, type);
            if (decision instanceof Decision.Hold) {
                hold(eventId, Reason.PREMATURE_AWAITING_PREDECESSOR);
                return new Held(key, eventId, type, Reason.PREMATURE_AWAITING_PREDECESSOR);
            }
            Long version = jdbc.queryForObject("""
                    UPDATE purchases
                    SET claimed_by = ?, lease_expires_at = now() + make_interval(secs => ?),
                        claim_version = claim_version + 1
                    WHERE purchase_key = ?
                    RETURNING claim_version
                    """, Long.class, workerId, props.lease().toMillis() / 1000.0, key);
            return new Claimed(key, eventId, type, body, attempt, state, decision, version, workerId);
        });
    }

    private void hold(String eventId, Reason reason) {
        jdbc.update("UPDATE event_queue SET status = 'held', reason = ?, held_since = now() "
                + "WHERE event_id = ? AND status = 'pending'", reason.text(), eventId);
    }

    /** Short transaction 2, fenced by claim_version. */
    public Completion complete(Claimed c, Forwarder.Outcome outcome) {
        return tx.execute(status -> {
            String nextState = outcome.ok() && c.decision() instanceof Decision.Advance a ? a.nextState() : null;
            int fenced = jdbc.update("""
                    UPDATE purchases
                    SET current_state = coalesce(?, current_state), claimed_by = NULL, lease_expires_at = NULL
                    WHERE purchase_key = ? AND claim_version = ?
                    """, nextState, c.purchaseKey(), c.claimVersion());
            if (fenced == 0) {
                leaseLost.increment();
                log.warn("lease lost on purchase {} (claim_version {}, worker {}): outcome {} for event {} discarded",
                        c.purchaseKey(), c.claimVersion(), c.workerId(), outcome, c.eventId());
                return Completion.LEASE_LOST;
            }
            if (outcome.ok()) {
                jdbc.update("UPDATE event_queue SET status = 'delivered', delivered_at = now() "
                        + "WHERE event_id = ? AND status = 'pending'", c.eventId());
                if (nextState != null) {
                    ingest.repend(c.purchaseKey(),
                            List.of(Reason.PREMATURE_AWAITING_PREDECESSOR, Reason.UNPLACEABLE_MACHINE_SUSPECT));
                }
                return Completion.DELIVERED;
            }
            int attempt = c.attempt() + 1;
            long delayMillis = backoffMillis(c.attempt());
            boolean unreachable = attempt >= props.unreachableAfterAttempts();
            jdbc.update("""
                    UPDATE event_queue
                    SET attempt = ?, next_attempt_at = now() + make_interval(secs => ?),
                        reason = CASE WHEN ? THEN ? ELSE reason END
                    WHERE event_id = ? AND status = 'pending'
                    """, attempt, delayMillis / 1000.0, unreachable, Reason.ORDER_SERVICE_UNREACHABLE.text(),
                    c.eventId());
            if (unreachable) {
                log.warn("order service unreachable: event {} on purchase {} failed attempt {} ({}); "
                        + "the row stays pending, next attempt in {} ms", c.eventId(), c.purchaseKey(), attempt,
                        outcome, delayMillis);
            }
            return Completion.RETRY_SCHEDULED;
        });
    }

    /** D3: base x 2^attempt, +/- jitter, capped at max. {@code attempt} is the count before this failure. */
    long backoffMillis(int attempt) {
        double base = props.backoff().base().toMillis();
        double max = props.backoff().max().toMillis();
        double raw = base * Math.pow(2, Math.min(attempt, 40));
        double jitter = props.backoff().jitter();
        double factor = 1 + (jitter == 0 ? 0 : ThreadLocalRandom.current().nextDouble(-jitter, jitter));
        return (long) Math.min(max, Math.min(max, raw) * factor);
    }
}
