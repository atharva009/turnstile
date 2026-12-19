package io.github.atharva009.turnstile.worker;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Objects;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * C7 Forwarder: one POST to the order service, one outcome.
 *
 * <pre>
 *   POST &lt;order-service-url&gt;
 *   Content-Type: application/json
 *   X-Stripe-Event-Id: &lt;event id&gt;
 *   X-Turnstile-Signature: t=&lt;unix seconds&gt;,v1=&lt;hex HMAC-SHA256 over "{t}.{event_id}.{raw_body}"&gt;
 *   body: the original Stripe JSON bytes
 * </pre>
 *
 * Signed again on every attempt (fresh t). Timeout T for connect and for the
 * whole response. Redirects are never followed: a 3xx is {@code fail}. D2 removed
 * the bypass delivery mode, so the design's X-Turnstile-Delivery header and its
 * delivery_mode term in the signed string are dropped.
 */
public final class Forwarder {

    public static final String EVENT_ID_HEADER = "X-Stripe-Event-Id";
    public static final String SIGNATURE_HEADER = "X-Turnstile-Signature";

    /** One of ok (2xx), fail(status), timeout, conn_error. */
    public sealed interface Outcome permits Ok, Fail, Timeout, ConnError {
        default boolean ok() {
            return this instanceof Ok;
        }
    }

    public record Ok(int status) implements Outcome {
    }

    public record Fail(int status) implements Outcome {
    }

    public record Timeout() implements Outcome {
    }

    public record ConnError(String message) implements Outcome {
    }

    private final URI target;
    private final byte[] secret;
    private final Duration timeout;
    private final Clock clock;
    private final HttpClient http;

    public Forwarder(String orderServiceUrl, String deliverySecret, Duration timeout, Clock clock) {
        this.target = URI.create(Objects.requireNonNull(orderServiceUrl, "orderServiceUrl"));
        this.secret = Objects.requireNonNull(deliverySecret, "deliverySecret").getBytes(StandardCharsets.UTF_8);
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(timeout)
                .build();
    }

    public Outcome deliver(String eventId, byte[] rawBody) {
        long t = clock.instant().getEpochSecond();
        HttpRequest request = HttpRequest.newBuilder(target)
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header(EVENT_ID_HEADER, eventId)
                .header(SIGNATURE_HEADER, "t=" + t + ",v1=" + sign(secret, t, eventId, rawBody))
                .POST(HttpRequest.BodyPublishers.ofByteArray(rawBody))
                .build();
        try {
            HttpResponse<Void> response = http.send(request, HttpResponse.BodyHandlers.discarding());
            int status = response.statusCode();
            return status >= 200 && status < 300 ? new Ok(status) : new Fail(status);
        } catch (HttpTimeoutException e) {
            return new Timeout();
        } catch (IOException e) {
            return new ConnError(e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new ConnError("interrupted");
        }
    }

    /** Hex HMAC-SHA256 over "{t}.{event_id}.{raw_body}". */
    public static String sign(byte[] secret, long t, String eventId, byte[] rawBody) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            mac.update((t + "." + eventId + ".").getBytes(StandardCharsets.UTF_8));
            mac.update(rawBody);
            return HexFormat.of().formatHex(mac.doFinal());
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public String toString() {
        return "Forwarder[target=" + target + ", timeout=" + timeout + ", secret=<redacted>]";
    }
}
