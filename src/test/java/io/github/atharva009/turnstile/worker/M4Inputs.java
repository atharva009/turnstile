package io.github.atharva009.turnstile.worker;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atharva009.turnstile.ingest.FixtureReplay;
import io.github.atharva009.turnstile.lifecycle.Decision;
import io.github.atharva009.turnstile.lifecycle.Lifecycle;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Inputs shared by the Turnstile end-to-end tests and the naive baseline, so both
 * see exactly the same events in exactly the same orders: the F1-F5 fixtures, the
 * seeded E2 orderings, the reference final states from simulation-summary.json
 * (written by scripts/lifecycle/permute.py, the numbers behind SIMULATION.md), and
 * the legality check of a delivered sequence against the transition table.
 */
public final class M4Inputs {

    public static final List<String> FLOWS = List.of("F1", "F2", "F3", "F4", "F5");
    /** Seed for the sampled E2 orderings (both Turnstile and the naive baseline). */
    public static final long E2_SEED = 20261219L;
    /** Orderings sampled per flow. */
    public static final int E2_ORDERINGS_PER_FLOW = 100;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private M4Inputs() {
    }

    public static Path resolve(String relative) {
        return FixtureReplay.baseDir().resolve(relative);
    }

    /** All F1-F5 fixtures in arrival order (flow by flow). */
    public static List<FixtureReplay.Fixture> allLifecycleEvents() throws IOException {
        List<FixtureReplay.Fixture> all = new ArrayList<>();
        for (String flow : FLOWS) {
            all.addAll(FixtureReplay.flow(flow));
        }
        return all;
    }

    /** The purchase key of each flow (one per flow), from sequences.json. */
    public static Map<String, String> purchaseKeys() throws IOException {
        JsonNode flows = MAPPER.readTree(resolve("data/fixtures/stripe/sequences.json").toFile()).path("flows");
        Map<String, String> out = new LinkedHashMap<>();
        for (String flow : FLOWS) {
            out.put(flow, flows.path(flow).fieldNames().next());
        }
        return out;
    }

    /** reference_final per flow from data/transitions/simulation-summary.json (permute.py). */
    public static Map<String, String> referenceFinals() throws IOException {
        JsonNode e2 = MAPPER.readTree(resolve("data/transitions/simulation-summary.json").toFile()).path("e2");
        Map<String, String> out = new LinkedHashMap<>();
        for (String flow : FLOWS) {
            out.put(flow, e2.path(flow).path("reference_final").asText());
        }
        return out;
    }

    /** The seeded sample of orderings for one flow; reproducible per flow from E2_SEED. */
    public static List<List<FixtureReplay.Fixture>> orderings(String flow, int count) throws IOException {
        List<FixtureReplay.Fixture> events = FixtureReplay.flow(flow);
        Random random = new Random(E2_SEED + FLOWS.indexOf(flow));
        List<List<FixtureReplay.Fixture>> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            List<FixtureReplay.Fixture> order = new ArrayList<>(events);
            Collections.shuffle(order, random);
            out.add(List.copyOf(order));
        }
        return out;
    }

    public static long distinctOrderings(List<List<FixtureReplay.Fixture>> orderings) {
        return orderings.stream().map(o -> o.stream().map(FixtureReplay.Fixture::eventId).toList()).distinct().count();
    }

    /** Replays a delivered type sequence from the initial state. A Hold is an illegal step (state unchanged). */
    public record Replay(int steps, int illegalSteps, String finalState, List<String> firstIllegal) {
    }

    public static Replay replay(Lifecycle lifecycle, List<String> types) {
        String state = lifecycle.initialState();
        int illegal = 0;
        List<String> firstIllegal = new ArrayList<>();
        for (String type : types) {
            Decision d = lifecycle.decide(state, type);
            if (d instanceof Decision.Hold) {
                illegal++;
                if (firstIllegal.size() < 3) {
                    firstIllegal.add(type + " in " + state);
                }
            } else if (d instanceof Decision.Advance a) {
                state = a.nextState();
            }
        }
        return new Replay(types.size(), illegal, state, firstIllegal);
    }

    /**
     * A synthetic tagged payment_intent.created event, n-th of a series: the F1
     * payment_intent.created fixture with its event id and PaymentIntent id replaced,
     * so every event is a new purchase. Used where many distinct purchases are needed
     * (E4, E6); not a captured event.
     */
    public static byte[] syntheticPaymentIntentCreated(String series, int n) throws IOException {
        FixtureReplay.Fixture template = FixtureReplay.flow("F1").get(0);
        if (!template.type().equals("payment_intent.created")) {
            throw new IllegalStateException("F1's first fixture is " + template.type());
        }
        String pi = purchaseKeys().get("F1");
        String text = new String(template.bytes(), StandardCharsets.UTF_8);
        String suffix = String.format("%s%06d", series, n);
        return text.replace(template.eventId(), "evt_syn_" + suffix).replace(pi, "pi_syn_" + suffix)
                .getBytes(StandardCharsets.UTF_8);
    }

    public static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Writes a small JSON result file under target/m4/ (read by scripts/m4/*.py). */
    public static void writeResult(String name, Map<String, Object> values) throws IOException {
        Path out = resolve("target/m4/" + name);
        Files.createDirectories(out.getParent());
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(out.toFile(), values);
    }

    /** Percentile by nearest rank on a sorted copy. */
    public static double percentile(List<Double> values, double p) {
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int rank = (int) Math.ceil(p / 100.0 * sorted.size());
        return sorted.get(Math.max(0, Math.min(sorted.size() - 1, rank - 1)));
    }

    public static Map<String, Object> machine() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("os", System.getProperty("os.name") + " " + System.getProperty("os.version"));
        m.put("arch", System.getProperty("os.arch"));
        m.put("cpus", Runtime.getRuntime().availableProcessors());
        m.put("max_heap_mb", Runtime.getRuntime().maxMemory() / (1024 * 1024));
        m.put("java", System.getProperty("java.vendor") + " " + System.getProperty("java.version"));
        return m;
    }
}
