package io.github.atharva009.turnstile.ingest;

import java.nio.charset.StandardCharsets;
import java.sql.Array;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** SQL for C2/C3. Every method runs inside the caller's transaction. */
@Repository
public class IngestRepository {

    public record PurchaseScope(boolean admitted, boolean outOfScope) {
    }

    private static final String INSERT_EVENT = """
            INSERT INTO event_queue (event_id, purchase_key, type, stripe_created, api_version, livemode,
                                     payload, status, reason, raw_body)
            VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?)
            ON CONFLICT (event_id) DO NOTHING
            """;

    private final JdbcTemplate jdbc;

    public IngestRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Returns the number of rows inserted: 1, or 0 for a duplicate event_id.
     * raw_body (V2) is the body as received: rawJson is its UTF-8 decoding, so
     * re-encoding gives the same bytes for any valid UTF-8 body.
     */
    public int insertEvent(StripeEvent ev, String purchaseKey, String status, Reason reason) {
        return jdbc.update(INSERT_EVENT, ev.id(), purchaseKey, ev.type(), ev.created(), ev.apiVersion(),
                ev.livemode(), ev.rawJson(), status, reason == null ? null : reason.text(),
                ev.rawJson().getBytes(StandardCharsets.UTF_8));
    }

    public void ensurePurchase(String purchaseKey) {
        jdbc.update("INSERT INTO purchases (purchase_key) VALUES (?) ON CONFLICT DO NOTHING", purchaseKey);
    }

    /** Locks the purchase row for the rest of the transaction and reads its scope columns. */
    public PurchaseScope lockPurchase(String purchaseKey) {
        return jdbc.queryForObject(
                "SELECT admitted, out_of_scope FROM purchases WHERE purchase_key = ? FOR UPDATE",
                (rs, n) -> new PurchaseScope(rs.getBoolean(1), rs.getBoolean(2)), purchaseKey);
    }

    public void admit(String purchaseKey) {
        jdbc.update("UPDATE purchases SET admitted = true WHERE purchase_key = ? AND NOT admitted", purchaseKey);
    }

    public void markOutOfScope(String purchaseKey) {
        jdbc.update("UPDATE purchases SET out_of_scope = true WHERE purchase_key = ?", purchaseKey);
    }

    /**
     * repend: moves this purchase's held rows whose reason is one of {@code reasons}
     * back to pending, clearing held_since. The reason is kept as history.
     * Returns the number of rows moved.
     */
    public int repend(String purchaseKey, List<Reason> reasons) {
        String[] texts = reasons.stream().map(Reason::text).toArray(String[]::new);
        return jdbc.execute((java.sql.Connection con) -> {
            Array arr = con.createArrayOf("text", texts);
            try (var ps = con.prepareStatement(
                    "UPDATE event_queue SET status = 'pending', held_since = NULL "
                            + "WHERE purchase_key = ? AND status = 'held' AND reason = ANY (?)")) {
                ps.setString(1, purchaseKey);
                ps.setArray(2, arr);
                return ps.executeUpdate();
            } finally {
                arr.free();
            }
        });
    }

    /** Rejects every held or pending row of the purchase with {@code reason}. Returns the count. */
    public int rejectOpenRows(String purchaseKey, Reason reason) {
        return jdbc.update("UPDATE event_queue SET status = 'rejected', reason = ?, held_since = NULL "
                + "WHERE purchase_key = ? AND status IN ('held', 'pending')", reason.text(), purchaseKey);
    }
}
