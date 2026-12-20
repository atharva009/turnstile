package io.github.atharva009.turnstile.worker;

import java.util.ArrayDeque;

/**
 * D31: a sliding-window limiter on sends, shared by all worker threads and taken
 * immediately before each HTTP call. It records the instant of each admitted send
 * and admits a new one only when fewer than {@code limit} sends were admitted in the
 * trailing second, i.e. it blocks until the oldest of the last {@code limit} sends is
 * more than 1 s old. So any half-open window [t, t + 1 s) contains at most
 * {@code limit} send instants. With R not a whole number, limit = floor(R) (at least 1).
 *
 * <p>The token bucket (margin x R, before the claim) stays as headroom; this limiter
 * is what bounds the sends. A thread waiting here holds its lease (the wait is short
 * next to L) but no database lock or transaction.
 */
public final class SendLimiter {

    private static final long WINDOW_NANOS = 1_000_000_000L;

    private final int limit;
    private final ArrayDeque<Long> sends = new ArrayDeque<>();

    public SendLimiter(double ratePerSecond) {
        if (!(ratePerSecond > 0)) {
            throw new IllegalArgumentException("rate must be > 0");
        }
        this.limit = Math.max(1, (int) Math.floor(ratePerSecond));
    }

    public int limit() {
        return limit;
    }

    /** Blocks until a send is allowed; returns the recorded send instant (System.nanoTime()). */
    public synchronized long acquire() throws InterruptedException {
        while (true) {
            long now = System.nanoTime();
            if (sends.size() < limit) {
                sends.addLast(now);
                return now;
            }
            long oldest = sends.peekFirst();
            long age = now - oldest;
            if (age > WINDOW_NANOS) {
                sends.pollFirst();
                sends.addLast(now);
                return now;
            }
            long waitNanos = WINDOW_NANOS - age + 1;
            wait(waitNanos / 1_000_000L, (int) (waitNanos % 1_000_000L));
        }
    }
}
