package io.github.atharva009.turnstile.lifecycle;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Loading failures use temporary files only; the real CSV is never touched.
 */
class TransitionTableLoadingTest {

    private static final String HEADER = "state_before,event_type,state_after,kind,evidence,confidence\n";
    private static final String STATES = """
            {"initial_state": "new", "states": {"new": "n", "created": "c", "paid": "p"}}
            """;

    @TempDir
    Path tmp;

    private TransitionTable loadTemp(String csvBody) throws Exception {
        Path csv = tmp.resolve("transitions.csv");
        Path states = tmp.resolve("states.json");
        Files.writeString(csv, HEADER + csvBody, StandardCharsets.UTF_8);
        Files.writeString(states, STATES, StandardCharsets.UTF_8);
        try (Reader c = Files.newBufferedReader(csv); Reader s = Files.newBufferedReader(states)) {
            return TransitionTable.load(c, "tmp/transitions.csv", s, "tmp/states.json");
        }
    }

    @Test
    void realTableLoadsFromTheClasspath() {
        TransitionTable table = TransitionTable.fromClasspath();
        assertThat(table.initialState()).isEqualTo("new");
        assertThat(table.rows()).isNotEmpty();
    }

    @Test
    void validTempTableLoads() throws Exception {
        TransitionTable t = loadTemp("new,payment_intent.created,created,advance,x,observed\n"
                + "created,charge.updated,created,noop,x,inferred\n");
        assertThat(t.rows()).hasSize(2);
    }

    @Test
    void duplicateKeyFailsNamingTheRow() {
        assertThatThrownBy(() -> loadTemp("new,payment_intent.created,created,advance,x,observed\n"
                + "new,payment_intent.created,paid,advance,x,observed\n"))
                .isInstanceOf(TransitionTableException.class)
                .hasMessageContaining("tmp/transitions.csv line 3")
                .hasMessageContaining("duplicate (state_before, event_type) = (new, payment_intent.created)")
                .hasMessageContaining("first defined on line 2");
    }

    @Test
    void unknownKindFailsNamingTheRow() {
        assertThatThrownBy(() -> loadTemp("new,payment_intent.created,created,skip,x,observed\n"))
                .isInstanceOf(TransitionTableException.class)
                .hasMessageContaining("tmp/transitions.csv line 2")
                .hasMessageContaining("kind 'skip'");
    }

    @Test
    void unknownStateFailsNamingTheRow() {
        assertThatThrownBy(() -> loadTemp("new,payment_intent.created,created,advance,x,observed\n"
                + "created,charge.succeeded,settled,advance,x,inferred\n"))
                .isInstanceOf(TransitionTableException.class)
                .hasMessageContaining("tmp/transitions.csv line 3")
                .hasMessageContaining("state_after 'settled' is not a state");
    }

    @Test
    void wrongHeaderFails() {
        assertThatThrownBy(() -> {
            Path csv = tmp.resolve("bad.csv");
            Path states = tmp.resolve("states.json");
            Files.writeString(csv, "state_before,event_type,state_after,kind\n", StandardCharsets.UTF_8);
            Files.writeString(states, STATES, StandardCharsets.UTF_8);
            try (Reader c = Files.newBufferedReader(csv); Reader s = Files.newBufferedReader(states)) {
                TransitionTable.load(c, "tmp/bad.csv", s, "tmp/states.json");
            }
        }).isInstanceOf(TransitionTableException.class).hasMessageContaining("tmp/bad.csv line 1: header must be exactly");
    }

    @Test
    void unknownConfidenceAndNoopStateChangeFail() {
        assertThatThrownBy(() -> loadTemp("new,payment_intent.created,created,advance,x,guessed\n"))
                .isInstanceOf(TransitionTableException.class).hasMessageContaining("confidence 'guessed'");
        assertThatThrownBy(() -> loadTemp("new,payment_intent.created,created,noop,x,observed\n"))
                .isInstanceOf(TransitionTableException.class).hasMessageContaining("noop row changes the state");
    }
}
