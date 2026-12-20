package io.github.atharva009.turnstile.stub;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The stub order service: the ONE implementation used by the tests (in-process)
 * and by the demo (standalone). JDK only, so it runs as a single source file:
 *
 * <pre>
 *   TURNSTILE_DELIVERY_SECRET=... java src/test/java/io/github/atharva009/turnstile/stub/StubOrderService.java \
 *       [--port 8090] [--mode none|down|error500|slow|drop_after_process] [--slow-ms 5000] [--record-file PATH]
 * </pre>
 *
 * POST any path: verifies X-Turnstile-Signature (t=&lt;ts&gt;,v1=&lt;hex HMAC-SHA256 over
 * "{t}.{X-Stripe-Event-Id}.{raw body}"&gt;, any matching v1, |now - t| &lt;= tolerance),
 * answering 401 to a bad, missing or stale signature. A verified delivery is recorded
 * (event id, type, purchase key, arrival order) and its side effect applied
 * idempotently by event id: unique side effects and duplicate deliveries are counted
 * separately. {@code processed()} is a non-idempotent counter (every processed
 * delivery). GET /stats returns the counts as JSON.
 *
 * <p>Fault modes: none (200), down (503, nothing processed), error500 (500, nothing
 * processed), slow (waits slow-ms, then processes and answers 200), drop_after_process
 * (processes, then closes the connection without a response).
 */
public final class StubOrderService implements AutoCloseable {

    public enum Mode { NONE, DOWN, ERROR500, SLOW, DROP_AFTER_PROCESS }

    /** One verified delivery, in arrival order (seq from 1). */
    public record Delivery(long seq, long arrivalNanos, long arrivalEpochMillis, String eventId, String type,
                           String purchaseKey, boolean duplicate, String bodySha256) {
    }

    public static final Duration DEFAULT_TOLERANCE = Duration.ofSeconds(300);

    static {
        // The JDK HttpServer leaves TCP_NODELAY off by default; on Linux, Nagle plus delayed ACKs then
        // add about 40 ms to each small response. Must be set before the first HttpServer is created.
        if (System.getProperty("sun.net.httpserver.nodelay") == null) {
            System.setProperty("sun.net.httpserver.nodelay", "true");
        }
    }

    private final byte[] secret;
    private final Duration tolerance;
    private final Clock clock;
    private final HttpServer server;
    private volatile Mode mode = Mode.NONE;
    private volatile Duration slowDelay = Duration.ofSeconds(5);
    private final Object lock = new Object();
    private final List<Delivery> deliveries = new ArrayList<>();
    private final Set<String> applied = ConcurrentHashMap.newKeySet();
    private long requests;
    private long badSignatures;
    private long faulted;
    private boolean verbose;
    private java.io.Writer recordFile;

    public StubOrderService(int port, String secret, Duration tolerance, Clock clock) throws IOException {
        if (secret == null || secret.isEmpty()) {
            throw new IllegalArgumentException("delivery secret is required");
        }
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.tolerance = tolerance;
        this.clock = clock;
        this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 256);
        this.server.createContext("/", this::handle);
        this.server.setExecutor(Executors.newFixedThreadPool(32, r -> {
            Thread t = new Thread(r, "stub-order-service");
            t.setDaemon(true);
            return t;
        }));
    }

    /** In-process use: an ephemeral port on 127.0.0.1, started. */
    public static StubOrderService startEphemeral(String secret) throws IOException {
        StubOrderService s = new StubOrderService(0, secret, DEFAULT_TOLERANCE, Clock.systemUTC());
        s.start();
        return s;
    }

    public void start() {
        server.start();
    }

    @Override
    public void close() {
        server.stop(0);
        ((java.util.concurrent.ExecutorService) server.getExecutor()).shutdownNow();
        if (recordFile != null) {
            try {
                recordFile.close();
            } catch (IOException ignored) {
                // closing on shutdown; nothing else to do
            }
        }
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public String url() {
        return "http://127.0.0.1:" + port() + "/orders/stripe-events";
    }

    public void setMode(Mode mode) {
        this.mode = mode;
    }

    public void setSlowDelay(Duration d) {
        this.slowDelay = d;
    }

    /**
     * Appends one JSON line per processed delivery to {@code path} (created if missing),
     * so the records survive a restart of the stub (the honest run's outage test):
     * {"seq", "arrival_epoch_ms", "event_id", "type", "purchase_key", "duplicate_in_process", "body_sha256"}.
     * No secret and no body is written.
     */
    public void setRecordFile(java.nio.file.Path path) throws IOException {
        this.recordFile = java.nio.file.Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
    }

    private static String jsonString(String s) {
        if (s == null) {
            return "null";
        }
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') {
                b.append('\\').append(c);
            } else if (c < 0x20) {
                b.append(String.format("\\u%04x", (int) c));
            } else {
                b.append(c);
            }
        }
        return b.append('"').toString();
    }

    /** Forgets every delivery and count (the mode is kept). */
    public void reset() {
        synchronized (lock) {
            deliveries.clear();
            applied.clear();
            requests = 0;
            badSignatures = 0;
            faulted = 0;
        }
    }

    public List<Delivery> deliveries() {
        synchronized (lock) {
            return List.copyOf(deliveries);
        }
    }

    /** Every processed delivery (a non-idempotent counter). */
    public long processed() {
        synchronized (lock) {
            return deliveries.size();
        }
    }

    /** Side effects applied once per event id. */
    public long uniqueSideEffects() {
        return applied.size();
    }

    /** Processed deliveries whose event id had already been applied. */
    public long duplicateDeliveries() {
        synchronized (lock) {
            return deliveries.stream().filter(Delivery::duplicate).count();
        }
    }

    public long requests() {
        synchronized (lock) {
            return requests;
        }
    }

    public long badSignatures() {
        synchronized (lock) {
            return badSignatures;
        }
    }

    public long faulted() {
        synchronized (lock) {
            return faulted;
        }
    }

    /** Event types delivered for each purchase key, in arrival order. */
    public Map<String, List<String>> sequencesByPurchase() {
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (Delivery d : deliveries()) {
            out.computeIfAbsent(String.valueOf(d.purchaseKey()), k -> new ArrayList<>()).add(d.type());
        }
        return out;
    }

    private void handle(HttpExchange ex) throws IOException {
        try (ex) {
            if ("GET".equals(ex.getRequestMethod()) && ex.getRequestURI().getPath().equals("/stats")) {
                respond(ex, 200, statsJson());
                return;
            }
            if (!"POST".equals(ex.getRequestMethod())) {
                respond(ex, 405, "method not allowed");
                return;
            }
            byte[] body;
            try (InputStream in = ex.getRequestBody()) {
                body = in.readAllBytes();
            }
            long arrivalNanos = System.nanoTime();
            long arrivalMillis = System.currentTimeMillis();
            Mode m = mode;
            synchronized (lock) {
                requests++;
                if (m == Mode.DOWN || m == Mode.ERROR500) {
                    faulted++;
                }
            }
            if (m == Mode.DOWN) {
                respond(ex, 503, "down");
                return;
            }
            if (m == Mode.ERROR500) {
                respond(ex, 500, "error");
                return;
            }
            String eventId = ex.getRequestHeaders().getFirst("X-Stripe-Event-Id");
            if (eventId == null || !verify(ex.getRequestHeaders().getFirst("X-Turnstile-Signature"), eventId, body)) {
                synchronized (lock) {
                    badSignatures++;
                }
                respond(ex, 401, "bad signature");
                return;
            }
            if (m == Mode.SLOW) {
                try {
                    Thread.sleep(slowDelay.toMillis());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            Delivery d = process(eventId, body, arrivalNanos, arrivalMillis);
            if (verbose) {
                System.out.printf("delivery #%d event=%s type=%s purchase=%s duplicate=%s (unique %d, duplicates %d)%n",
                        d.seq(), d.eventId(), d.type(), d.purchaseKey(), d.duplicate(), uniqueSideEffects(),
                        duplicateDeliveries());
            }
            if (m == Mode.DROP_AFTER_PROCESS) {
                return; // closing the exchange without a response drops the connection
            }
            respond(ex, 200, "ok");
        }
    }

    private Delivery process(String eventId, byte[] body, long arrivalNanos, long arrivalMillis) {
        String type = null;
        String key = null;
        try {
            Object root = new Json(new String(body, StandardCharsets.UTF_8)).parse();
            if (root instanceof Map<?, ?> event) {
                type = event.get("type") instanceof String s ? s : null;
                Object data = event.get("data");
                Object obj = data instanceof Map<?, ?> dm ? dm.get("object") : null;
                if (obj instanceof Map<?, ?> o && type != null) {
                    Object k = type.startsWith("payment_intent.") ? o.get("id") : o.get("payment_intent");
                    if (k instanceof Map<?, ?> expanded) {
                        k = expanded.get("id");
                    }
                    key = k instanceof String s ? s : null;
                }
            }
        } catch (RuntimeException e) {
            type = "<unparseable>";
        }
        synchronized (lock) {
            boolean duplicate = !applied.add(eventId);
            Delivery d = new Delivery(deliveries.size() + 1L, arrivalNanos, arrivalMillis, eventId, type, key,
                    duplicate, sha256(body));
            deliveries.add(d);
            if (recordFile != null) {
                try {
                    recordFile.write("{\"seq\":" + d.seq() + ",\"arrival_epoch_ms\":" + d.arrivalEpochMillis()
                            + ",\"event_id\":" + jsonString(d.eventId()) + ",\"type\":" + jsonString(d.type())
                            + ",\"purchase_key\":" + jsonString(d.purchaseKey()) + ",\"duplicate_in_process\":"
                            + d.duplicate() + ",\"body_sha256\":" + jsonString(d.bodySha256()) + "}\n");
                    recordFile.flush();
                } catch (IOException e) {
                    System.err.println("stub: could not write the record file: " + e);
                }
            }
            return d;
        }
    }

    boolean verify(String header, String eventId, byte[] body) {
        if (header == null) {
            return false;
        }
        Long t = null;
        List<String> v1 = new ArrayList<>();
        for (String part : header.split(",")) {
            int eq = part.indexOf('=');
            if (eq < 0) {
                continue;
            }
            String k = part.substring(0, eq).trim();
            String v = part.substring(eq + 1).trim();
            if (k.equals("t")) {
                try {
                    t = Long.parseLong(v);
                } catch (NumberFormatException e) {
                    return false;
                }
            } else if (k.equals("v1")) {
                v1.add(v.toLowerCase(Locale.ROOT));
            }
        }
        if (t == null || v1.isEmpty()) {
            return false;
        }
        if (Math.abs(clock.instant().getEpochSecond() - t) > tolerance.toSeconds()) {
            return false;
        }
        byte[] expected = HexFormat.of().formatHex(hmac(t, eventId, body)).getBytes(StandardCharsets.US_ASCII);
        for (String candidate : v1) {
            if (MessageDigest.isEqual(expected, candidate.getBytes(StandardCharsets.US_ASCII))) {
                return true;
            }
        }
        return false;
    }

    private byte[] hmac(long t, String eventId, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            mac.update((t + "." + eventId + ".").getBytes(StandardCharsets.UTF_8));
            mac.update(body);
            return mac.doFinal();
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String sha256(byte[] body) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private String statsJson() {
        synchronized (lock) {
            return "{\"mode\":\"" + mode.name().toLowerCase(Locale.ROOT) + "\",\"requests\":" + requests
                    + ",\"processed\":" + deliveries.size() + ",\"unique_side_effects\":" + applied.size()
                    + ",\"duplicate_deliveries\":" + deliveries.stream().filter(Delivery::duplicate).count()
                    + ",\"bad_signatures\":" + badSignatures + ",\"faulted\":" + faulted + "}\n";
        }
    }

    private static void respond(HttpExchange ex, int status, String text) throws IOException {
        byte[] b = text.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", text.startsWith("{") ? "application/json" : "text/plain");
        ex.sendResponseHeaders(status, b.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(b);
        }
    }

    /** Minimal JSON reader (objects, arrays, strings, numbers, true/false/null), enough to read an event. */
    static final class Json {
        private final String s;
        private int i;

        Json(String s) {
            this.s = s;
        }

        Object parse() {
            Object v = value();
            ws();
            if (i != s.length()) {
                throw new IllegalArgumentException("trailing characters at " + i);
            }
            return v;
        }

        private void ws() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
                i++;
            }
        }

        private Object value() {
            ws();
            if (i >= s.length()) {
                throw new IllegalArgumentException("unexpected end");
            }
            char c = s.charAt(i);
            switch (c) {
                case '{': return object();
                case '[': return array();
                case '"': return string();
                case 't': return literal("true", Boolean.TRUE);
                case 'f': return literal("false", Boolean.FALSE);
                case 'n': return literal("null", null);
                default: return number();
            }
        }

        private Object literal(String word, Object v) {
            if (!s.startsWith(word, i)) {
                throw new IllegalArgumentException("bad literal at " + i);
            }
            i += word.length();
            return v;
        }

        private Map<String, Object> object() {
            Map<String, Object> m = new LinkedHashMap<>();
            i++;
            ws();
            if (s.charAt(i) == '}') {
                i++;
                return m;
            }
            while (true) {
                ws();
                String k = string();
                ws();
                if (s.charAt(i++) != ':') {
                    throw new IllegalArgumentException("expected : at " + (i - 1));
                }
                m.put(k, value());
                ws();
                char c = s.charAt(i++);
                if (c == '}') {
                    return m;
                }
                if (c != ',') {
                    throw new IllegalArgumentException("expected , or } at " + (i - 1));
                }
            }
        }

        private List<Object> array() {
            List<Object> a = new ArrayList<>();
            i++;
            ws();
            if (s.charAt(i) == ']') {
                i++;
                return a;
            }
            while (true) {
                a.add(value());
                ws();
                char c = s.charAt(i++);
                if (c == ']') {
                    return a;
                }
                if (c != ',') {
                    throw new IllegalArgumentException("expected , or ] at " + (i - 1));
                }
            }
        }

        private String string() {
            if (s.charAt(i) != '"') {
                throw new IllegalArgumentException("expected string at " + i);
            }
            i++;
            StringBuilder b = new StringBuilder();
            while (true) {
                char c = s.charAt(i++);
                if (c == '"') {
                    return b.toString();
                }
                if (c != '\\') {
                    b.append(c);
                    continue;
                }
                char e = s.charAt(i++);
                switch (e) {
                    case 'n' -> b.append('\n');
                    case 't' -> b.append('\t');
                    case 'r' -> b.append('\r');
                    case 'b' -> b.append('\b');
                    case 'f' -> b.append('\f');
                    case 'u' -> {
                        b.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                        i += 4;
                    }
                    default -> b.append(e);
                }
            }
        }

        private Object number() {
            int start = i;
            while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) {
                i++;
            }
            if (start == i) {
                throw new IllegalArgumentException("unexpected character at " + i);
            }
            return Double.parseDouble(s.substring(start, i));
        }
    }

    /** Standalone demo entry point. The secret comes only from TURNSTILE_DELIVERY_SECRET and is never printed. */
    public static void main(String[] args) throws IOException {
        int port = 8090;
        Mode mode = Mode.NONE;
        long slowMs = 5000;
        String recordPath = null;
        for (int a = 0; a < args.length; a++) {
            switch (args[a]) {
                case "--port" -> port = Integer.parseInt(args[++a]);
                case "--mode" -> mode = Mode.valueOf(args[++a].toUpperCase(Locale.ROOT));
                case "--slow-ms" -> slowMs = Long.parseLong(args[++a]);
                case "--record-file" -> recordPath = args[++a];
                default -> {
                    System.err.println("usage: java StubOrderService.java [--port N] "
                            + "[--mode none|down|error500|slow|drop_after_process] [--slow-ms N] [--record-file PATH]");
                    System.exit(2);
                }
            }
        }
        String secret = System.getenv("TURNSTILE_DELIVERY_SECRET");
        if (secret == null || secret.isEmpty()) {
            System.err.println("set TURNSTILE_DELIVERY_SECRET (the same value Turnstile signs with)");
            System.exit(2);
        }
        StubOrderService stub = new StubOrderService(port, secret, DEFAULT_TOLERANCE, Clock.systemUTC());
        stub.setMode(mode);
        stub.setSlowDelay(Duration.ofMillis(slowMs));
        stub.verbose = true;
        if (recordPath != null) {
            stub.setRecordFile(java.nio.file.Path.of(recordPath));
        }
        stub.start();
        System.out.printf("stub order service on http://127.0.0.1:%d/ (mode %s); GET /stats for counts%n",
                stub.port(), mode.name().toLowerCase(Locale.ROOT));
    }
}
