package io.github.atharva009.turnstile.lifecycle;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * E2 at the Java level: every ordering of flows F1-F5 replayed through
 * Lifecycle.decide() with the simulator's hold and re-evaluation semantics.
 * The counts must equal the exhaustive counts in
 * data/transitions/simulation-summary.json (written by scripts/lifecycle/permute.py).
 * Also a mutation check on an in-memory copy of the table. The CSV on disk is
 * never modified; its sha256 is checked before and after.
 */
class LifecycleExhaustiveTest {

    private static final Path CSV = ProjectPaths.resolve("data/transitions/transitions.csv");
    private static final Path REPORT = ProjectPaths.resolve("target/lifecycle-e2-java.json");
    private static final Map<String, Object> REPORT_VALUES = new LinkedHashMap<>();
    private static String shaBefore;

    @BeforeAll
    static void hashBefore() throws Exception {
        shaBefore = sha256(CSV);
        REPORT_VALUES.put("csv_sha256_before", shaBefore);
    }

    @AfterAll
    static void hashAfterAndWriteReport() throws Exception {
        String shaAfter = sha256(CSV);
        REPORT_VALUES.put("csv_sha256_after", shaAfter);
        System.out.printf("lifecycle-e2-java: transitions.csv sha256 before %s after %s%n", shaBefore, shaAfter);
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode node = mapper.valueToTree(REPORT_VALUES);
        Files.createDirectories(REPORT.getParent());
        mapper.writerWithDefaultPrettyPrinter().writeValue(REPORT.toFile(), node);
        assertThat(shaAfter).as("transitions.csv changed during the test run").isEqualTo(shaBefore);
    }

    record FlowStats(int orderings, int passes, int failures, String referenceFinal, List<String> firstFailures) {
    }

    static FlowStats runAllOrderings(Lifecycle lifecycle, List<LifecycleReplay.Event> events) {
        LifecycleReplay.Result reference = LifecycleReplay.replay(lifecycle, events);
        int[] counts = new int[2]; // orderings, passes
        List<String> firstFailures = new ArrayList<>();
        permutations(events, order -> {
            counts[0]++;
            List<String> problems = check(lifecycle, LifecycleReplay.replay(lifecycle, order), reference.finalState());
            if (problems.isEmpty()) {
                counts[1]++;
            } else if (firstFailures.size() < 3) {
                firstFailures.add(order.stream().map(e -> "#" + e.arrival() + " " + e.type()).toList() + ": " + problems);
            }
        });
        return new FlowStats(counts[0], counts[1], counts[0] - counts[1], reference.finalState(), firstFailures);
    }

    static List<String> check(Lifecycle lifecycle, LifecycleReplay.Result result, String referenceFinal) {
        List<String> problems = new ArrayList<>();
        if (!result.finalState().equals(referenceFinal)) {
            problems.add("final state " + result.finalState() + ", reference " + referenceFinal);
        }
        if (!result.held().isEmpty()) {
            problems.add(result.held().size() + " held remaining");
        }
        for (LifecycleReplay.Delivery d : result.deliveries()) {
            var row = lifecycle.table().find(d.stateBefore(), d.type());
            if (row.isEmpty() || !row.get().stateAfter().equals(d.stateAfter()) || !row.get().kind().equals(d.kind())) {
                problems.add("delivery not in table: (" + d.stateBefore() + ", " + d.type() + ", "
                        + d.stateAfter() + ", " + d.kind() + ")");
            }
        }
        return problems;
    }

    /** Calls {@code sink} with every permutation of {@code items} (Heap's algorithm). */
    static <T> void permutations(List<T> items, Consumer<List<T>> sink) {
        List<T> a = new ArrayList<>(items);
        int n = a.size();
        int[] c = new int[n];
        sink.accept(List.copyOf(a));
        int i = 0;
        while (i < n) {
            if (c[i] < i) {
                java.util.Collections.swap(a, i % 2 == 0 ? 0 : c[i], i);
                sink.accept(List.copyOf(a));
                c[i]++;
                i = 0;
            } else {
                c[i] = 0;
                i++;
            }
        }
    }

    @Test
    void everyOrderingOfF1ToF5MatchesTheSimulatorExhaustiveCounts() throws Exception {
        JsonNode exhaustive = new ObjectMapper()
                .readTree(ProjectPaths.resolve("data/transitions/simulation-summary.json").toFile())
                .get("exhaustive");
        Lifecycle lifecycle = new Lifecycle(TransitionTable.fromClasspath());
        long start = System.nanoTime();
        Map<String, Object> perFlow = new LinkedHashMap<>();
        for (String flow : FixtureFlows.LIFECYCLE_FLOWS) {
            FlowStats s = runAllOrderings(lifecycle, FixtureFlows.arrivalOrder(flow));
            JsonNode py = exhaustive.get(flow);
            System.out.printf("lifecycle-e2-java %s: orderings %d, passes %d, failures %d, reference final %s "
                            + "(SIMULATION exhaustive: run %d, passes %d, reference final %s)%n",
                    flow, s.orderings(), s.passes(), s.failures(), s.referenceFinal(),
                    py.get("orderings_run").asInt(), py.get("passes").asInt(), py.get("reference_final").asText());
            perFlow.put(flow, Map.of("orderings", s.orderings(), "passes", s.passes(), "failures", s.failures(),
                    "reference_final", s.referenceFinal(),
                    "simulation_orderings", py.get("orderings_run").asInt(),
                    "simulation_passes", py.get("passes").asInt()));
            assertThat(s.firstFailures()).as("first failures in " + flow).isEmpty();
            assertThat(s.orderings()).as(flow + " orderings").isEqualTo(py.get("orderings_run").asInt());
            assertThat(s.passes()).as(flow + " passes").isEqualTo(py.get("passes").asInt());
            assertThat(s.referenceFinal()).as(flow + " reference final").isEqualTo(py.get("reference_final").asText());
        }
        double seconds = (System.nanoTime() - start) / 1e9;
        System.out.printf("lifecycle-e2-java: all orderings of F1-F5 in %.3f s%n", seconds);
        REPORT_VALUES.put("exhaustive", perFlow);
        REPORT_VALUES.put("exhaustive_seconds", Math.round(seconds * 1000) / 1000.0);
    }

    @Test
    void deletingTheRefundAdvanceInMemoryMakesF3OrderingsFail() throws Exception {
        TransitionTable table = TransitionTable.fromClasspath();
        List<LifecycleReplay.Event> f3 = FixtureFlows.arrivalOrder("F3");

        FlowStats intact = runAllOrderings(new Lifecycle(table), f3);
        FlowStats mutated = runAllOrderings(new Lifecycle(table.without("paid", "charge.refunded")), f3);
        System.out.printf("lifecycle-mutation-java F3: intact passes %d/%d; without (paid, charge.refunded) failures %d/%d%n",
                intact.passes(), intact.orderings(), mutated.failures(), mutated.orderings());
        REPORT_VALUES.put("mutation_f3", Map.of(
                "intact_passes", intact.passes(), "intact_orderings", intact.orderings(),
                "mutated_failures", mutated.failures(), "mutated_orderings", mutated.orderings()));

        assertThat(intact.failures()).isZero();
        assertThat(mutated.failures()).isEqualTo(mutated.orderings()).isPositive();
        assertThat(table.find("paid", "charge.refunded")).as("the loaded table itself is unchanged").isPresent();
    }

    private static String sha256(Path p) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p)));
    }
}
