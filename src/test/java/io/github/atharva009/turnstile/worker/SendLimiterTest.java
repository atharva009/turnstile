package io.github.atharva009.turnstile.worker;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** D31: the send limiter admits at most R sends in any half-open 1-s window, across threads. */
class SendLimiterTest {

    @Test
    void atMostLimitSendsInAnyHalfOpenSecondAcrossThreads() throws Exception {
        SendLimiter limiter = new SendLimiter(5);
        List<Long> sends = Collections.synchronizedList(new ArrayList<>());
        ExecutorService pool = Executors.newFixedThreadPool(4);
        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < 4; t++) {
            futures.add(pool.submit(() -> {
                for (int i = 0; i < 4; i++) {
                    sends.add(limiter.acquire());
                }
                return null;
            }));
        }
        for (Future<?> f : futures) {
            f.get(30, TimeUnit.SECONDS);
        }
        pool.shutdown();
        List<Long> sorted = new ArrayList<>(sends);
        Collections.sort(sorted);
        int max = E6RateCapTest.maxPerHalfOpenSecond(sorted);
        double spanSeconds = (sorted.get(sorted.size() - 1) - sorted.get(0)) / 1e9;
        System.out.printf("SendLimiter: limit %d, 4 threads x 4 sends, max per half-open 1-s window %d, span %.2f s%n",
                limiter.limit(), max, spanSeconds);
        assertThat(sorted).hasSize(16);
        assertThat(max).isLessThanOrEqualTo(5);
        assertThat(spanSeconds).isGreaterThan(3.0); // 16 sends at 5 per second need more than 3 s
        assertThat(new SendLimiter(2.7).limit()).isEqualTo(2);
    }
}
