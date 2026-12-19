package io.github.atharva009.turnstile.lifecycle;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Differential test: Lifecycle.decide() (Java, table from the classpath) against
 * data/transitions/decide-oracle.json, which scripts/lifecycle/export_oracle.py
 * exports from the same audited table with a plain Python lookup.
 */
class LifecycleOracleTest {

    @Test
    void decideMatchesThePythonOracleForEveryPair() throws Exception {
        JsonNode oracle = new ObjectMapper().readTree(ProjectPaths.resolve("data/transitions/decide-oracle.json").toFile());
        Lifecycle lifecycle = new Lifecycle(TransitionTable.fromClasspath());

        List<String> mismatches = new ArrayList<>();
        int pairs = 0;
        for (JsonNode p : oracle.get("pairs")) {
            pairs++;
            String state = p.get("state").asText();
            String type = p.get("event_type").asText();
            Decision expected = switch (p.get("decision").asText()) {
                case "advance" -> new Decision.Advance(p.get("next_state").asText());
                case "noop" -> Decision.NOOP;
                case "hold" -> Decision.HOLD;
                default -> throw new IllegalStateException("unknown oracle decision " + p.get("decision"));
            };
            Decision actual = lifecycle.decide(state, type);
            if (!actual.equals(expected)) {
                mismatches.add("(" + state + ", " + type + "): oracle " + expected + ", Java " + actual);
            }
        }
        System.out.printf("lifecycle-oracle: pairs %d, mismatches %d%n", pairs, mismatches.size());
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("oracle_table_sha256", oracle.get("table_sha256").asText());
        report.put("pairs", pairs);
        report.put("mismatches", mismatches.size());
        report.put("first_mismatches", mismatches.subList(0, Math.min(3, mismatches.size())));
        Path out = ProjectPaths.resolve("target/lifecycle-oracle-java.json");
        Files.createDirectories(out.getParent());
        new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(out.toFile(), report);

        assertThat(pairs).isEqualTo(oracle.get("pair_count").asInt()).isPositive();
        assertThat(mismatches).isEmpty();
    }
}
