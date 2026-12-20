package io.github.atharva009.turnstile.worker;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * C4 Worker: a pool of threads, each looping
 * <pre>
 *   take a token (margin x R)  -&gt;  claim (transaction 1, C5 inside)
 *     -&gt;  send limiter (at most R sends in any trailing 1 s, D31)  -&gt;  C7 POST (no transaction, no lock)
 *                     -&gt;  outcome (transaction 2, fenced by claim_version)
 * </pre>
 * plus the H sweeper on its own schedule. Created only when
 * turnstile.worker.enabled is true. Stops before the DataSource closes.
 */
public final class Worker implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(Worker.class);
    /**
     * One DEBUG line per send ("send event=&lt;id&gt; nanos=&lt;System.nanoTime()&gt;"), off by default.
     * The honest run enables it to measure sends per 1-s window from outside the process.
     */
    private static final Logger sendLog = LoggerFactory.getLogger("io.github.atharva009.turnstile.worker.sends");

    private final WorkerRepository repo;
    private final Forwarder forwarder;
    private final HoldSweeper sweeper;
    private final WorkerProperties props;
    private final TokenBucket bucket;
    private final SendLimiter sendLimiter;
    private final DeliveryListener listener;
    private final List<Thread> threads = new ArrayList<>();
    private ScheduledExecutorService sweeperExecutor;
    private volatile boolean running;

    public Worker(WorkerRepository repo, Forwarder forwarder, HoldSweeper sweeper, WorkerProperties props,
                  DeliveryListener listener) {
        this.listener = listener == null ? DeliveryListener.NONE : listener;
        this.repo = repo;
        this.forwarder = forwarder;
        this.sweeper = sweeper;
        this.props = props;
        this.bucket = new TokenBucket(props.pacingRate()); // rate-margin x R (D25), headroom
        this.sendLimiter = new SendLimiter(props.ratePerSecond()); // at most R sends per trailing 1 s (D31)
    }

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        running = true;
        String process = ManagementFactory.getRuntimeMXBean().getName();
        for (int i = 0; i < props.threads(); i++) {
            String id = "worker-" + i + "@" + process;
            Thread t = new Thread(() -> loop(id), "turnstile-worker-" + i);
            t.setDaemon(true);
            threads.add(t);
            t.start();
        }
        sweeperExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "turnstile-hold-sweeper");
            t.setDaemon(true);
            return t;
        });
        long every = props.sweeperInterval().toMillis();
        sweeperExecutor.scheduleWithFixedDelay(this::sweep, every, every, TimeUnit.MILLISECONDS);
        log.info("worker started: {}", props);
    }

    private void sweep() {
        try {
            sweeper.sweepOnce();
        } catch (RuntimeException e) {
            log.error("hold sweeper failed: {}", e.toString());
        }
    }

    private void loop(String workerId) {
        long poll = props.pollInterval().toMillis();
        while (running) {
            try {
                long grantNanos = bucket.acquire();
                if (!running) {
                    return;
                }
                WorkerRepository.ClaimResult r = repo.claim(workerId);
                if (r instanceof WorkerRepository.Claimed c) {
                    long sendNanos = sendLimiter.acquire(); // immediately before the HTTP call (D31)
                    sendLog.debug("send event={} nanos={}", c.eventId(), sendNanos);
                    Forwarder.Outcome outcome = forwarder.deliver(c.eventId(), c.body());
                    WorkerRepository.Completion completion = repo.complete(c, outcome);
                    listener.onDelivery(c.eventId(), grantNanos, sendNanos, outcome, completion);
                } else if (!(r instanceof WorkerRepository.Held)) {
                    Thread.sleep(poll);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (RuntimeException e) {
                log.error("worker {} iteration failed: {}", workerId, e.toString());
                try {
                    Thread.sleep(poll);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    @Override
    public synchronized void stop() {
        if (!running) {
            return;
        }
        running = false;
        if (sweeperExecutor != null) {
            sweeperExecutor.shutdownNow();
        }
        long deadline = System.currentTimeMillis()
                + props.deliveryTimeout().plus(props.commitBudget()).toMillis();
        for (Thread t : threads) {
            try {
                t.join(Math.max(1, deadline - System.currentTimeMillis()));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            if (t.isAlive()) {
                t.interrupt();
            }
        }
        threads.clear();
        log.info("worker stopped");
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
