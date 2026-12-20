package io.github.atharva009.turnstile.lifecycle;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;

/**
 * Loads one flow's events from data/fixtures/stripe/sequences.json in arrival
 * order, as scripts/lifecycle/simulate.py does (one purchase key per flow).
 */
final class FixtureFlows {

    static final List<String> LIFECYCLE_FLOWS = List.of("F1", "F2", "F3", "F4", "F5");

    private FixtureFlows() {
    }

    static List<LifecycleReplay.Event> arrivalOrder(String flow) throws IOException {
        JsonNode root = new ObjectMapper().readTree(ProjectPaths.resolve("data/fixtures/stripe/sequences.json").toFile());
        JsonNode keys = root.path("flows").path(flow);
        if (keys.size() != 1) {
            throw new IllegalStateException("flow " + flow + " has " + keys.size() + " purchase keys, expected 1");
        }
        Iterator<JsonNode> purchases = keys.elements();
        List<LifecycleReplay.Event> events = new ArrayList<>();
        for (JsonNode row : purchases.next()) {
            events.add(new LifecycleReplay.Event(row.get("arrival").asInt(), row.get("type").asText()));
        }
        events.sort(Comparator.comparingInt(LifecycleReplay.Event::arrival));
        return events;
    }
}
