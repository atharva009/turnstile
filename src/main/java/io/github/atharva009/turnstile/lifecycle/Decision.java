package io.github.atharva009.turnstile.lifecycle;

import java.util.Objects;

/**
 * The C5 lifecycle decision for one event in the purchase's current state.
 * {@link Advance} moves the purchase to the next state, {@link Noop} delivers
 * the event with the state unchanged, and {@link Hold} means the
 * (state, event type) pair is not in the transition table, so the event is
 * premature and waits for the purchase to advance.
 */
public sealed interface Decision permits Decision.Advance, Decision.Noop, Decision.Hold {

    /** Deliver the event and move the purchase to {@code nextState}. */
    record Advance(String nextState) implements Decision {
        public Advance {
            Objects.requireNonNull(nextState, "nextState");
        }
    }

    /** Deliver the event; the purchase state is unchanged. */
    record Noop() implements Decision {
    }

    /** Do not deliver yet: no transition exists for this pair in the current state. */
    record Hold() implements Decision {
    }

    Noop NOOP = new Noop();
    Hold HOLD = new Hold();
}
