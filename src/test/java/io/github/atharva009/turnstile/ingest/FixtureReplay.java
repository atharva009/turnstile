package io.github.atharva009.turnstile.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Replays captured fixtures (data/fixtures/stripe/&lt;flow&gt;/NNNN.json) exactly as
 * stored, re-signed with the test secret and a controlled timestamp, to the
 * running app. Paths resolve from the project base directory (local or /work).
 */
public final class FixtureReplay {

    /** Test-only signing secret; not a Stripe secret. */
    public static final String TEST_SECRET = "turnstile-test-signing-secret-not-from-stripe";

    public record Fixture(String name, byte[] bytes, String eventId, String type) {
    }

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private FixtureReplay() {
    }

    public static Path baseDir() {
        String basedir = System.getProperty("basedir");
        return Path.of(basedir != null ? basedir : System.getProperty("user.dir")).toAbsolutePath();
    }

    /** A flow's fixtures in arrival order (file names are arrival numbers). */
    public static List<Fixture> flow(String flow) throws IOException {
        Path dir = baseDir().resolve("data/fixtures/stripe").resolve(flow);
        List<Path> files;
        try (Stream<Path> s = Files.list(dir)) {
            files = s.filter(p -> p.getFileName().toString().matches("\\d{4}\\.json")).sorted().toList();
        }
        List<Fixture> out = new ArrayList<>();
        for (Path p : files) {
            byte[] bytes = Files.readAllBytes(p);
            var node = MAPPER.readTree(bytes);
            out.add(new Fixture(flow + "/" + p.getFileName(), bytes, node.get("id").asText(), node.get("type").asText()));
        }
        return out;
    }

    public static String sign(byte[] body, long timestamp, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update(Long.toString(timestamp).getBytes(StandardCharsets.US_ASCII));
            mac.update((byte) '.');
            mac.update(body);
            return HexFormat.of().formatHex(mac.doFinal());
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String header(byte[] body, long timestamp) {
        return "t=" + timestamp + ",v1=" + sign(body, timestamp, TEST_SECRET);
    }

    /** POSTs the body with the given Stripe-Signature header (null: no header). Returns the status. */
    public static HttpResponse<String> post(int port, byte[] body, String signatureHeader) throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/webhooks/stripe"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body));
        if (signatureHeader != null) {
            b.header("Stripe-Signature", signatureHeader);
        }
        return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }
}
