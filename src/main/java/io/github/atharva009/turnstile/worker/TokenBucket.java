package io.github.atharva009.turnstile.worker;

/**
 * In-process token bucket at R tokens per second, bucket size 1 (a pacer):
 * consecutive tokens are handed out at least 1/R apart, so any half-open
 * 1-second interval contains at most R grants. Shared by all worker threads.
 * A worker takes a token before every claim (DESIGN-CONTEXT section 8).
 */
public final class TokenBucket {

    private final long intervalNanos;
    private long nextFreeNanos;

    public TokenBucket(double ratePerSecond) {
        if (!(ratePerSecond > 0)) {
            throw new IllegalArgumentException("rate must be > 0");
        }
        this.intervalNanos = Math.max(1L, Math.round(1_000_000_000L / ratePerSecond));
        this.nextFreeNanos = System.nanoTime();
    }

    /** Blocks until this caller's token is due; returns the grant instant (System.nanoTime()). */
    public long acquire() throws InterruptedException {
        long grant;
        synchronized (this) {
            long now = System.nanoTime();
            grant = Math.max(now, nextFreeNanos);
            nextFreeNanos = grant + intervalNanos;
        }
        long wait = grant - System.nanoTime();
        while (wait > 0) {
            Thread.sleep(wait / 1_000_000L, (int) (wait % 1_000_000L));
            wait = grant - System.nanoTime();
        }
        return grant;
    }

    public long intervalNanos() {
        return intervalNanos;
    }
}
