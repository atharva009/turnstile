package io.github.atharva009.turnstile.lifecycle;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The audited lifecycle transition table, loaded from the classpath.
 *
 * <p>The build copies {@code data/transitions/transitions.csv} and
 * {@code data/transitions/states.json} onto the classpath as
 * {@value #TABLE_RESOURCE} and {@value #STATES_RESOURCE}; nothing in the
 * application writes them. Loading validates the exact header, the {@code kind}
 * and {@code confidence} values, that noop rows keep the state, that no
 * (state_before, event_type) pair repeats, and that every state named in a row
 * exists in the states file. The initial state comes from the states file. Any
 * violation throws {@link TransitionTableException} naming the file and line.
 */
public final class TransitionTable {

    public static final String TABLE_RESOURCE = "turnstile/transitions.csv";
    public static final String STATES_RESOURCE = "turnstile/states.json";
    public static final List<String> HEADER =
            List.of("state_before", "event_type", "state_after", "kind", "evidence", "confidence");
    public static final Set<String> KINDS = Set.of(TransitionRow.ADVANCE, TransitionRow.NOOP);
    public static final Set<String> CONFIDENCES = Set.of("observed", "inferred");

    private record Key(String state, String eventType) {
    }

    private final String source;
    private final String initialState;
    private final Set<String> states;
    private final Map<Key, TransitionRow> rows;

    private TransitionTable(String source, String initialState, Set<String> states, Map<Key, TransitionRow> rows) {
        this.source = source;
        this.initialState = initialState;
        this.states = states;
        this.rows = rows;
    }

    /** Loads and validates the table and states from the classpath. */
    public static TransitionTable fromClasspath() {
        ClassLoader loader = TransitionTable.class.getClassLoader();
        try (InputStream csv = loader.getResourceAsStream(TABLE_RESOURCE);
             InputStream json = loader.getResourceAsStream(STATES_RESOURCE)) {
            if (csv == null) {
                throw new TransitionTableException("transition table not found on the classpath: " + TABLE_RESOURCE);
            }
            if (json == null) {
                throw new TransitionTableException("states file not found on the classpath: " + STATES_RESOURCE);
            }
            return load(new InputStreamReader(csv, StandardCharsets.UTF_8), TABLE_RESOURCE,
                    new InputStreamReader(json, StandardCharsets.UTF_8), STATES_RESOURCE);
        } catch (IOException e) {
            throw new TransitionTableException("cannot read the transition table from the classpath", e);
        }
    }

    /** Parses and validates a table CSV and a states JSON document. */
    public static TransitionTable load(Reader csv, String csvName, Reader statesJson, String statesName) {
        StatesFile statesFile = readStates(statesJson, statesName);
        List<TransitionRow> parsed = readRows(csv, csvName);
        return of(parsed, statesFile.states(), statesFile.initialState(), csvName);
    }

    /** Builds a validated table from rows already in memory (used by tests for in-memory copies). */
    public static TransitionTable of(List<TransitionRow> rows, Set<String> states, String initialState, String source) {
        if (initialState == null || !states.contains(initialState)) {
            throw new TransitionTableException(source + ": initial state '" + initialState
                    + "' is not one of the states " + states);
        }
        Map<Key, TransitionRow> byKey = new LinkedHashMap<>();
        for (TransitionRow row : rows) {
            String where = source + " line " + row.line();
            if (!KINDS.contains(row.kind())) {
                throw new TransitionTableException(where + ": kind '" + row.kind() + "' is not one of " + KINDS);
            }
            if (!CONFIDENCES.contains(row.confidence())) {
                throw new TransitionTableException(where + ": confidence '" + row.confidence()
                        + "' is not one of " + CONFIDENCES);
            }
            if (!states.contains(row.stateBefore())) {
                throw new TransitionTableException(where + ": state_before '" + row.stateBefore()
                        + "' is not a state in the states file");
            }
            if (!states.contains(row.stateAfter())) {
                throw new TransitionTableException(where + ": state_after '" + row.stateAfter()
                        + "' is not a state in the states file");
            }
            if (TransitionRow.NOOP.equals(row.kind()) && !row.stateAfter().equals(row.stateBefore())) {
                throw new TransitionTableException(where + ": noop row changes the state from '"
                        + row.stateBefore() + "' to '" + row.stateAfter() + "'");
            }
            Key key = new Key(row.stateBefore(), row.eventType());
            TransitionRow previous = byKey.putIfAbsent(key, row);
            if (previous != null) {
                throw new TransitionTableException(where + ": duplicate (state_before, event_type) = ("
                        + row.stateBefore() + ", " + row.eventType() + "), first defined on line " + previous.line());
            }
        }
        return new TransitionTable(source, initialState,
                Collections.unmodifiableSet(new LinkedHashSet<>(states)), Collections.unmodifiableMap(byKey));
    }

    public Optional<TransitionRow> find(String state, String eventType) {
        return Optional.ofNullable(rows.get(new Key(state, eventType)));
    }

    public String initialState() {
        return initialState;
    }

    public Set<String> states() {
        return states;
    }

    public List<TransitionRow> rows() {
        return List.copyOf(rows.values());
    }

    public String source() {
        return source;
    }

    /** An in-memory copy without the (state, eventType) row. The CSV is not touched. */
    public TransitionTable without(String state, String eventType) {
        List<TransitionRow> kept = new ArrayList<>();
        for (TransitionRow row : rows.values()) {
            if (!(row.stateBefore().equals(state) && row.eventType().equals(eventType))) {
                kept.add(row);
            }
        }
        return of(kept, states, initialState, source + " (in-memory copy without " + state + ", " + eventType + ")");
    }

    private record StatesFile(Set<String> states, String initialState) {
    }

    private static StatesFile readStates(Reader json, String name) {
        JsonNode root;
        try {
            root = new ObjectMapper().readTree(json);
        } catch (IOException e) {
            throw new TransitionTableException(name + ": not valid JSON", e);
        }
        JsonNode statesNode = root == null ? null : root.get("states");
        JsonNode initialNode = root == null ? null : root.get("initial_state");
        if (statesNode == null || !statesNode.isObject() || statesNode.isEmpty()) {
            throw new TransitionTableException(name + ": missing or empty \"states\" object");
        }
        if (initialNode == null || !initialNode.isTextual()) {
            throw new TransitionTableException(name + ": missing \"initial_state\"");
        }
        Set<String> states = new LinkedHashSet<>();
        Iterator<String> names = statesNode.fieldNames();
        names.forEachRemaining(states::add);
        return new StatesFile(states, initialNode.asText());
    }

    private static List<TransitionRow> readRows(Reader csv, String name) {
        List<TransitionRow> out = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(csv)) {
            String header = reader.readLine();
            if (header == null) {
                throw new TransitionTableException(name + ": empty file, expected header " + String.join(",", HEADER));
            }
            if (header.startsWith("\uFEFF")) {
                header = header.substring(1);
            }
            List<String> headerFields = splitCsvLine(header, name, 1);
            if (!headerFields.equals(HEADER)) {
                throw new TransitionTableException(name + " line 1: header must be exactly "
                        + String.join(",", HEADER) + " but was " + header);
            }
            String line;
            int lineNo = 1;
            while ((line = reader.readLine()) != null) {
                lineNo++;
                if (line.isEmpty()) {
                    continue;
                }
                List<String> f = splitCsvLine(line, name, lineNo);
                if (f.size() != HEADER.size()) {
                    throw new TransitionTableException(name + " line " + lineNo + ": expected " + HEADER.size()
                            + " fields but found " + f.size());
                }
                out.add(new TransitionRow(f.get(0), f.get(1), f.get(2), f.get(3), f.get(4), f.get(5), lineNo));
            }
        } catch (IOException e) {
            throw new TransitionTableException(name + ": cannot read", e);
        }
        return out;
    }

    /** Splits one CSV line (RFC 4180 quoting, no embedded newlines). */
    static List<String> splitCsvLine(String line, String name, int lineNo) {
        List<String> fields = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        cur.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    cur.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                fields.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        if (quoted) {
            throw new TransitionTableException(name + " line " + lineNo + ": unterminated quoted field");
        }
        fields.add(cur.toString());
        return fields;
    }
}
