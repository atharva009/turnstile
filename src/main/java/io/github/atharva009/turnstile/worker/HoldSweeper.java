package io.github.atharva009.turnstile.worker;

import io.github.atharva009.turnstile.ingest.Reason;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * C5's H sweeper (DESIGN-CONTEXT section 7). Held rows whose held_since is older
 * than H get a new reason:
 * <ul>
 *   <li>purchase admitted: 'unplaceable: machine suspect', with a warning log
 *       naming the purchase (D2 removed the alert component; recovery is the SQL
 *       re-queue under D4);</li>
 *   <li>purchase never admitted: 'purchase never admitted' (no warning).</li>
 * </ul>
 * Only rows held as 'premature: awaiting predecessor' or 'purchase never
 * admitted' are considered; a row already marked machine suspect is left alone.
 * Status stays 'held', so an advance still re-pends the row. Pending rows are
 * never touched. Times come from the database clock.
 */
@Component
public class HoldSweeper {

    private static final Logger log = LoggerFactory.getLogger(HoldSweeper.class);

    public record Swept(String eventId, String purchaseKey, String type, String reason) {
    }

    private static final String SWEEP_SQL = """
            UPDATE event_queue e
            SET reason = CASE WHEN p.admitted THEN ? ELSE ? END
            FROM purchases p
            WHERE e.purchase_key = p.purchase_key
              AND e.status = 'held'
              AND e.held_since < now() - make_interval(secs => ?)
              AND e.reason IN (?, ?)
              AND e.reason <> CASE WHEN p.admitted THEN ? ELSE ? END
            RETURNING e.event_id, e.purchase_key, e.type, e.reason
            """;

    private final JdbcTemplate jdbc;
    private final WorkerProperties props;

    public HoldSweeper(JdbcTemplate jdbc, WorkerProperties props) {
        this.jdbc = jdbc;
        this.props = props;
    }

    /** One sweep; returns the rows whose reason changed. */
    public List<Swept> sweepOnce() {
        String suspect = Reason.UNPLACEABLE_MACHINE_SUSPECT.text();
        String neverAdmitted = Reason.PURCHASE_NEVER_ADMITTED.text();
        List<Swept> swept = jdbc.query(SWEEP_SQL,
                (rs, n) -> new Swept(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)),
                suspect, neverAdmitted, props.holdTimeout().toMillis() / 1000.0,
                Reason.PREMATURE_AWAITING_PREDECESSOR.text(), neverAdmitted, suspect, neverAdmitted);
        for (Swept s : swept) {
            if (suspect.equals(s.reason())) {
                log.warn("unplaceable: machine suspect: event {} ({}) on admitted purchase {} held longer than H = {}",
                        s.eventId(), s.type(), s.purchaseKey(), props.holdTimeout());
            }
        }
        return swept;
    }
}
