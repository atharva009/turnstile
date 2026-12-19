package io.github.atharva009.turnstile.lifecycle;

import java.util.Objects;

/**
 * C5, the lifecycle decision. {@link #decide} reads only the purchase's current
 * state and the event type (D10: no payload argument). It is pure: no side
 * effects, no state of its own beyond the immutable table. Re-evaluating held
 * events after an advance belongs to the queue, not to this class.
 */
public final class Lifecycle {

    private final TransitionTable table;

    public Lifecycle(TransitionTable table) {
        this.table = Objects.requireNonNull(table, "table");
    }

    public Decision decide(String currentState, String eventType) {
        Objects.requireNonNull(currentState, "currentState");
        Objects.requireNonNull(eventType, "eventType");
        return table.find(currentState, eventType)
                .<Decision>map(row -> row.isAdvance() ? new Decision.Advance(row.stateAfter()) : Decision.NOOP)
                .orElse(Decision.HOLD);
    }

    public String initialState() {
        return table.initialState();
    }

    public TransitionTable table() {
        return table;
    }
}
