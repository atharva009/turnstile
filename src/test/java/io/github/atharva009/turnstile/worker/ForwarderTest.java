package io.github.atharva009.turnstile.worker;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import io.github.atharva009.turnstile.ingest.FixtureReplay;
import io.github.atharva009.turnstile.stub.StubOrderService;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** C7 against the stub: signing, outcome classes, no redirects. No Spring, no database. */
class ForwarderTest {

    static final String SECRET = WorkerTestBase.DELIVERY_SECRET;
    static final Duration T = Duration.ofMillis(500);

    StubOrderService stub;
    Forwarder forwarder;
    FixtureReplay.Fixture event;

    @BeforeEach
    void setUp() throws Exception {
        stub = StubOrderService.startEphemeral(SECRET);
        forwarder = new Forwarder(stub.url(), SECRET, T, Clock.systemUTC());
        event = FixtureReplay.flow("F1").get(0);
    }

    @AfterEach
    void tearDown() {
        stub.close();
    }

    @Test
    void validSignatureIsAcceptedAndTheBytesArriveUnchanged() {
        Forwarder.Outcome o = forwarder.deliver(event.eventId(), event.bytes());
        var d = stub.deliveries().get(0);
        System.out.printf("Forwarder valid: %s; stub recorded %s %s %s; body sha256 equal %s%n", o, d.eventId(),
                d.type(), d.purchaseKey(), d.bodySha256().equals(M4Inputs.sha256(event.bytes())));
        assertThat(o).isEqualTo(new Forwarder.Ok(200));
        assertThat(d.eventId()).isEqualTo(event.eventId());
        assertThat(d.type()).isEqualTo("payment_intent.created");
        assertThat(d.bodySha256()).isEqualTo(M4Inputs.sha256(event.bytes()));
    }

    @Test
    void recordFileKeepsOneJsonLinePerDeliveryAcrossRestarts(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
            throws Exception {
        java.nio.file.Path file = dir.resolve("deliveries.jsonl");
        stub.setRecordFile(file);
        forwarder.deliver(event.eventId(), event.bytes());
        stub.close();
        // A second stub process appends to the same file (the honest run's outage restart).
        try (StubOrderService second = StubOrderService.startEphemeral(SECRET)) {
            second.setRecordFile(file);
            new Forwarder(second.url(), SECRET, T, Clock.systemUTC()).deliver(event.eventId(), event.bytes());
        }
        List<String> lines = java.nio.file.Files.readAllLines(file);
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var first = mapper.readTree(lines.get(0));
        System.out.printf("Stub record file: %d lines; first %s%n", lines.size(), lines.get(0));
        assertThat(lines).hasSize(2);
        assertThat(first.get("event_id").asText()).isEqualTo(event.eventId());
        assertThat(first.get("type").asText()).isEqualTo("payment_intent.created");
        assertThat(first.get("purchase_key").asText()).startsWith("pi_");
        assertThat(first.get("arrival_epoch_ms").asLong()).isPositive();
        assertThat(mapper.readTree(lines.get(1)).get("duplicate_in_process").asBoolean()).isFalse();
        stub = StubOrderService.startEphemeral(SECRET); // for tearDown
    }

    @Test
    void tamperedOrStaleSignaturesAreRejectedWith401() throws Exception {
        long now = Instant.now().getEpochSecond();
        byte[] secret = SECRET.getBytes(StandardCharsets.UTF_8);
        String good = Forwarder.sign(secret, now, event.eventId(), event.bytes());
        byte[] tamperedBody = new String(event.bytes(), StandardCharsets.UTF_8).replace("2000", "2001")
                .getBytes(StandardCharsets.UTF_8);
        int tamperedBodyStatus = raw(event.eventId(), tamperedBody, "t=" + now + ",v1=" + good);
        int otherEventId = raw("evt_other", event.bytes(), "t=" + now + ",v1=" + good);
        int wrongSecret = raw(event.eventId(), event.bytes(), "t=" + now + ",v1="
                + Forwarder.sign("wrong".getBytes(StandardCharsets.UTF_8), now, event.eventId(), event.bytes()));
        long old = now - 301;
        int stale = raw(event.eventId(), event.bytes(),
                "t=" + old + ",v1=" + Forwarder.sign(secret, old, event.eventId(), event.bytes()));
        int missing = raw(event.eventId(), event.bytes(), null);
        int rotation = raw(event.eventId(), event.bytes(), "t=" + now + ",v1=" + "0".repeat(64) + ",v1=" + good);
        System.out.printf("Forwarder signatures: tampered body %d, other event id %d, wrong secret %d, 301 s old %d, "
                        + "missing %d, second v1 matches %d; stub processed %d, bad signatures %d%n",
                tamperedBodyStatus, otherEventId, wrongSecret, stale, missing, rotation, stub.processed(),
                stub.badSignatures());
        assertThat(tamperedBodyStatus).isEqualTo(401);
        assertThat(otherEventId).isEqualTo(401);
        assertThat(wrongSecret).isEqualTo(401);
        assertThat(stale).isEqualTo(401);
        assertThat(missing).isEqualTo(401);
        assertThat(rotation).isEqualTo(200);
        assertThat(stub.processed()).isEqualTo(1);
    }

    @Test
    void everyAttemptIsSignedAgainWithAFreshTimestamp() throws Exception {
        Instant[] now = {Instant.parse("2027-01-01T00:00:00Z")};
        Clock moving = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now[0];
            }
        };
        AtomicInteger seen = new AtomicInteger();
        String[] headers = new String[2];
        try (var capture = new Capture(200, h -> headers[seen.getAndIncrement()] = h)) {
            Forwarder f = new Forwarder(capture.url(), SECRET, T, moving);
            f.deliver(event.eventId(), event.bytes());
            now[0] = now[0].plusSeconds(7);
            f.deliver(event.eventId(), event.bytes());
        }
        System.out.printf("Forwarder re-sign: attempt 1 %s; attempt 2 %s%n", headers[0].substring(0, 12),
                headers[1].substring(0, 12));
        assertThat(headers[0]).startsWith("t=1798761600,v1=");
        assertThat(headers[1]).startsWith("t=1798761607,v1=");
        assertThat(headers[0]).isNotEqualTo(headers[1]);
    }

    @Test
    void outcomeClasses() throws Exception {
        stub.setMode(StubOrderService.Mode.DOWN);
        Forwarder.Outcome down = forwarder.deliver(event.eventId(), event.bytes());
        stub.setMode(StubOrderService.Mode.ERROR500);
        Forwarder.Outcome error = forwarder.deliver(event.eventId(), event.bytes());
        stub.setMode(StubOrderService.Mode.SLOW);
        stub.setSlowDelay(T.multipliedBy(3));
        Forwarder.Outcome slow = forwarder.deliver(event.eventId(), event.bytes());
        Thread.sleep(T.multipliedBy(3).toMillis()); // let the stub finish processing the slow request
        long processedAfterSlow = stub.processed();
        stub.setMode(StubOrderService.Mode.DROP_AFTER_PROCESS);
        Forwarder.Outcome dropped = forwarder.deliver(event.eventId(), event.bytes());
        long processedAfterDrop = stub.processed();
        int freePort;
        try (ServerSocket s = new ServerSocket(0)) {
            freePort = s.getLocalPort();
        }
        Forwarder.Outcome refused = new Forwarder("http://127.0.0.1:" + freePort + "/x", SECRET, T, Clock.systemUTC())
                .deliver(event.eventId(), event.bytes());
        System.out.printf("Forwarder outcomes: down %s, error500 %s, slow %s (processed %d), drop_after_process %s "
                        + "(processed %d, duplicates %d), connection refused %s%n", down, error, slow,
                processedAfterSlow, dropped, processedAfterDrop, stub.duplicateDeliveries(), refused);
        assertThat(down).isEqualTo(new Forwarder.Fail(503));
        assertThat(error).isEqualTo(new Forwarder.Fail(500));
        assertThat(slow).isEqualTo(new Forwarder.Timeout());
        assertThat(processedAfterSlow).isEqualTo(1);
        assertThat(dropped).isInstanceOf(Forwarder.ConnError.class);
        assertThat(processedAfterDrop).isEqualTo(2);
        assertThat(stub.duplicateDeliveries()).isEqualTo(1);
        assertThat(refused).isInstanceOf(Forwarder.ConnError.class);
    }

    @Test
    void aRedirectIsAFailureAndIsNotFollowed() throws Exception {
        AtomicInteger targetHits = new AtomicInteger();
        try (var target = new Capture(200, h -> targetHits.incrementAndGet());
             var redirect = new Capture(302, h -> { }, target.url())) {
            Forwarder.Outcome o = new Forwarder(redirect.url(), SECRET, T, Clock.systemUTC())
                    .deliver(event.eventId(), event.bytes());
            System.out.printf("Forwarder 3xx: %s; redirect target hits %d%n", o, targetHits.get());
            assertThat(o).isEqualTo(new Forwarder.Fail(302));
            assertThat(targetHits.get()).isZero();
        }
    }

    private int raw(String eventId, byte[] body, String signature) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(stub.url()))
                .header(Forwarder.EVENT_ID_HEADER, eventId)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body));
        if (signature != null) {
            b.header(Forwarder.SIGNATURE_HEADER, signature);
        }
        return HttpClient.newHttpClient().send(b.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    /** A tiny server answering a fixed status, passing each X-Turnstile-Signature header to a callback. */
    static final class Capture implements AutoCloseable {
        private final HttpServer server;

        Capture(int status, java.util.function.Consumer<String> onRequest) throws java.io.IOException {
            this(status, onRequest, null);
        }

        Capture(int status, java.util.function.Consumer<String> onRequest, String location)
                throws java.io.IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", ex -> {
                try (ex) {
                    ex.getRequestBody().readAllBytes();
                    onRequest.accept(ex.getRequestHeaders().getFirst(Forwarder.SIGNATURE_HEADER));
                    if (location != null) {
                        ex.getResponseHeaders().set("Location", location);
                    }
                    ex.sendResponseHeaders(status, -1);
                }
            });
            server.start();
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort() + "/hook";
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
