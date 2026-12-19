package io.github.atharva009.turnstile.worker;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.atharva009.turnstile.EmbeddedPostgresSupport;
import io.github.atharva009.turnstile.lifecycle.Decision;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * Claim and outcome transactions driven directly (worker threads off): SKIP LOCKED
 * on two connections, concurrent claimers, fencing after a lost lease, the H
 * sweeper with a small H, and the D3 backoff schedule.
 */
@TestPropertySource(properties = {
        "turnstile.worker.enabled=false",
        "turnstile.worker.hold-timeout=2s"})
@ExtendWith(OutputCaptureExtension.class)
class WorkerRepositoryTest extends WorkerTestBase {

    @DynamicPropertySource
    static void db(DynamicPropertyRegistry r) {
        EmbeddedPostgresSupport.databaseProperties("m4_repo").forEach((k, v) -> r.add(k, () -> v));
    }

    @Autowired
    HoldSweeper sweeper;

    @Autowired
    WorkerProperties props;

    @BeforeEach
    void clean() {
        cleanDatabase();
    }

    @Test
    void aPurchaseLockedByOneConnectionIsSkippedByAnother() throws Exception {
        purchase("pi_A", true, "new");
        purchase("pi_B", true, "new");
        pendingRow("evt_A1", "pi_A", "payment_intent.created", 10, -1, 0);
        pendingRow("evt_B1", "pi_B", "payment_intent.created", 5, -1, 0);

        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService other = Executors.newSingleThreadExecutor();
        Future<String> first = other.submit(() -> tx.execute(s -> {
            // Connection 1: the claim query alone, transaction left open (row lock held).
            String key = jdbc.queryForObject(WorkerRepository.CLAIM_SQL, (rs, n) -> rs.getString(1));
            locked.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return key;
        }));
        assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
        // Connection 2, while connection 1 holds pi_A's row lock.
        WorkerRepository.ClaimResult second = repo.claim("w2");
        release.countDown();
        String firstKey = first.get(10, TimeUnit.SECONDS);
        other.shutdown();
        // pi_A's lock is gone and no lease was taken on it: claimable again.
        WorkerRepository.ClaimResult third = repo.claim("w3");

        System.out.printf("SKIP LOCKED: connection 1 locked %s; connection 2 claimed %s; after release claimed %s%n",
                firstKey, keyOf(second), keyOf(third));
        assertThat(firstKey).isEqualTo("pi_A");
        assertThat(keyOf(second)).isEqualTo("pi_B");
        assertThat(keyOf(third)).isEqualTo("pi_A");
    }

    @Test
    void concurrentClaimersNeverClaimTheSamePurchase() throws Exception {
        int purchases = 40;
        for (int i = 0; i < purchases; i++) {
            purchase("pi_" + i, true, "new");
            pendingRow("evt_" + i + "_1", "pi_" + i, "payment_intent.created", 100 - i, -1, 0);
            pendingRow("evt_" + i + "_2", "pi_" + i, "payment_intent.succeeded", 50 - i, -1, 0);
        }
        int threads = 8;
        List<WorkerRepository.Claimed> claims = Collections.synchronizedList(new ArrayList<>());
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            String id = "w" + t;
            futures.add(pool.submit(() -> {
                start.await();
                while (true) {
                    WorkerRepository.ClaimResult r = repo.claim(id);
                    if (r instanceof WorkerRepository.Claimed c) {
                        claims.add(c); // lease kept: never completed
                    } else {
                        return null;
                    }
                }
            }));
        }
        start.countDown();
        for (Future<?> f : futures) {
            f.get(30, TimeUnit.SECONDS);
        }
        pool.shutdown();
        Set<String> keys = new HashSet<>();
        for (WorkerRepository.Claimed c : claims) {
            keys.add(c.purchaseKey());
        }
        long leased = count("SELECT count(*) FROM purchases WHERE claimed_by IS NOT NULL");
        System.out.printf("SKIP LOCKED concurrent: %d threads, %d purchases, claims %d, distinct purchases %d, "
                + "leased %d%n", threads, purchases, claims.size(), keys.size(), leased);
        assertThat(claims).hasSize(purchases);
        assertThat(keys).hasSize(purchases);
        assertThat(claims).allMatch(c -> c.eventId().endsWith("_1") && c.claimVersion() == 1);
        assertThat(leased).isEqualTo(purchases);
    }

    @Test
    void aLateOutcomeAfterTheLeaseWasLostIsDiscarded() {
        purchase("pi_F", true, "new");
        pendingRow("evt_F1", "pi_F", "payment_intent.created", 10, -1, 0);
        double before = repo.leaseLostCount();

        var c1 = (WorkerRepository.Claimed) repo.claim("w1");
        // w1's lease expires (as if its HTTP call outlived L); w2 claims the same purchase.
        jdbc.update("UPDATE purchases SET lease_expires_at = now() - interval '1 second' WHERE purchase_key = 'pi_F'");
        var c2 = (WorkerRepository.Claimed) repo.claim("w2");
        // w1's outcome arrives late: fenced by claim_version, it matches no row.
        WorkerRepository.Completion late = repo.complete(c1, new Forwarder.Ok(200));
        Map<String, Object> afterLate = jdbc.queryForMap(
                "SELECT p.current_state, p.claimed_by, e.status FROM purchases p JOIN event_queue e "
                        + "ON e.purchase_key = p.purchase_key WHERE p.purchase_key = 'pi_F'");
        WorkerRepository.Completion current = repo.complete(c2, new Forwarder.Ok(200));
        double lost = repo.leaseLostCount() - before;

        System.out.printf("Fencing: claim versions %d then %d (same event %s); late outcome %s, state after it %s; "
                        + "current outcome %s, final state %s, row %s; worker.lease_lost +%.0f%n",
                c1.claimVersion(), c2.claimVersion(), c1.eventId().equals(c2.eventId()), late,
                afterLate.get("current_state"), current,
                jdbc.queryForObject("SELECT current_state FROM purchases WHERE purchase_key = 'pi_F'", String.class),
                status("evt_F1"), lost);
        assertThat(c2.claimVersion()).isEqualTo(c1.claimVersion() + 1);
        assertThat(c2.eventId()).isEqualTo(c1.eventId()); // the duplicate delivery is accepted
        assertThat(late).isEqualTo(WorkerRepository.Completion.LEASE_LOST);
        assertThat(afterLate).containsEntry("current_state", "new").containsEntry("claimed_by", "w2")
                .containsEntry("status", "pending");
        assertThat(current).isEqualTo(WorkerRepository.Completion.DELIVERED);
        assertThat(status("evt_F1")).isEqualTo("delivered");
        assertThat(lost).isEqualTo(1.0);
    }

    @Test
    void heldAndAdmissionGapDecisionsAreTakenWithoutALease() {
        purchase("pi_H", true, "new");
        pendingRow("evt_H1", "pi_H", "charge.succeeded", 10, -1, 0); // premature in 'new'
        purchase("pi_N", false, "new");
        pendingRow("evt_N1", "pi_N", "charge.succeeded", 5, -1, 0); // purchase not admitted

        var r1 = repo.claim("w1");
        var r2 = repo.claim("w1");
        var r3 = repo.claim("w1");
        System.out.printf("Holds: %s; %s; then %s; leases %d%n", r1, r2, r3.getClass().getSimpleName(),
                count("SELECT count(*) FROM purchases WHERE claimed_by IS NOT NULL"));
        assertThat(r1).isInstanceOf(WorkerRepository.Held.class);
        assertThat(((WorkerRepository.Held) r1).reason().text()).isEqualTo("premature: awaiting predecessor");
        assertThat(((WorkerRepository.Held) r2).reason().text()).isEqualTo("purchase never admitted");
        assertThat(r3).isInstanceOf(WorkerRepository.Nothing.class);
        assertThat(count("SELECT count(*) FROM event_queue WHERE status = 'held' AND held_since IS NOT NULL"))
                .isEqualTo(2);
        assertThat(count("SELECT count(*) FROM purchases WHERE claimed_by IS NOT NULL OR claim_version > 0"))
                .isZero();
    }

    @Test
    void anAdvanceRependsPrematureAndMachineSuspectRows() {
        purchase("pi_R", true, "new");
        pendingRow("evt_R1", "pi_R", "payment_intent.succeeded", 10, -1, 0);
        jdbc.update("UPDATE event_queue SET status = 'held', reason = 'premature: awaiting predecessor', "
                + "held_since = now() WHERE event_id = 'evt_R1'");
        pendingRow("evt_R2", "pi_R", "charge.succeeded", 9, -1, 0);
        jdbc.update("UPDATE event_queue SET status = 'held', reason = 'unplaceable: machine suspect', "
                + "held_since = now() WHERE event_id = 'evt_R2'");
        pendingRow("evt_R0", "pi_R", "payment_intent.created", 20, -1, 0);

        var c = (WorkerRepository.Claimed) repo.claim("w1");
        assertThat(c.decision()).isEqualTo(new Decision.Advance("created"));
        repo.complete(c, new Forwarder.Ok(200));
        System.out.printf("Repend on advance: R1 %s, R2 %s (reason kept: %s)%n", status("evt_R1"), status("evt_R2"),
                jdbc.queryForObject("SELECT reason FROM event_queue WHERE event_id = 'evt_R2'", String.class));
        assertThat(status("evt_R1")).isEqualTo("pending");
        assertThat(status("evt_R2")).isEqualTo("pending");
    }

    @Test
    void sweeperMarksStuckHeldRowsAndNeverTouchesPendingRows(CapturedOutput output) {
        purchase("pi_adm", true, "created");
        purchase("pi_never", false, "new");
        // Held longer than H (2 s) on an admitted purchase.
        held("evt_adm_old", "pi_adm", "premature: awaiting predecessor", 10);
        // Held less than H.
        held("evt_adm_new", "pi_adm", "premature: awaiting predecessor", 0);
        // Never-admitted purchase: held at claim time with 'purchase never admitted', and one premature row.
        held("evt_never_gap", "pi_never", "purchase never admitted", 10);
        held("evt_never_prem", "pi_never", "premature: awaiting predecessor", 10);
        // A pending row, old and with a reason: must not be touched.
        pendingRow("evt_pending_old", "pi_adm", "charge.updated", 7200, -3600, 9);
        jdbc.update("UPDATE event_queue SET reason = 'order service unreachable' WHERE event_id = 'evt_pending_old'");

        List<HoldSweeper.Swept> swept = sweeper.sweepOnce();
        List<HoldSweeper.Swept> again = sweeper.sweepOnce();
        Map<String, String> reasons = new java.util.TreeMap<>();
        jdbc.query("SELECT event_id, status || ' / ' || reason FROM event_queue",
                rs -> {
                    reasons.put(rs.getString(1), rs.getString(2));
                });
        System.out.printf("Sweeper (H = %s): swept %d, second sweep %d; %s%n", props.holdTimeout(), swept.size(),
                again.size(), reasons);
        assertThat(reasons).containsEntry("evt_adm_old", "held / unplaceable: machine suspect")
                .containsEntry("evt_adm_new", "held / premature: awaiting predecessor")
                .containsEntry("evt_never_gap", "held / purchase never admitted")
                .containsEntry("evt_never_prem", "held / purchase never admitted")
                .containsEntry("evt_pending_old", "pending / order service unreachable");
        assertThat(swept).hasSize(2);
        assertThat(again).isEmpty();
        assertThat(output.getAll()).contains("unplaceable: machine suspect: event evt_adm_old")
                .contains("pi_adm")
                .doesNotContain("event evt_never_prem");
    }

    private void held(String eventId, String key, String reason, int heldAgoSeconds) {
        pendingRow(eventId, key, "charge.updated", heldAgoSeconds + 1, -1, 0);
        jdbc.update("UPDATE event_queue SET status = 'held', reason = ?, held_since = now() - make_interval(secs => ?) "
                + "WHERE event_id = ?", reason, heldAgoSeconds, eventId);
    }

    @Test
    void backoffFollowsD3() {
        // Default config: 5 s x 2^attempt, +/- 20%, capped at 5 min.
        StringBuilder printed = new StringBuilder();
        for (int attempt = 0; attempt <= 9; attempt++) {
            long min = Long.MAX_VALUE;
            long max = 0;
            for (int i = 0; i < 2000; i++) {
                long d = repo.backoffMillis(attempt);
                min = Math.min(min, d);
                max = Math.max(max, d);
            }
            double nominal = Math.min(300_000, 5_000 * Math.pow(2, attempt));
            assertThat(min).isGreaterThanOrEqualTo((long) (nominal * 0.8) - 1);
            assertThat(max).isLessThanOrEqualTo((long) Math.min(300_000, nominal * 1.2));
            printed.append(String.format(" a%d=[%d..%d]", attempt, min, max));
        }
        System.out.println("Backoff ms (2000 samples each):" + printed);
    }

    private static String keyOf(WorkerRepository.ClaimResult r) {
        return r instanceof WorkerRepository.Claimed c ? c.purchaseKey() : r.getClass().getSimpleName();
    }
}
