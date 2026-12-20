package io.github.atharva009.turnstile.lifecycle;

/**
 * One row of the transition table. {@code line} is the 1-based line number in
 * the source CSV (the header is line 1), used in validation messages.
 */
public record TransitionRow(
        String stateBefore,
        String eventType,
        String stateAfter,
        String kind,
        String evidence,
        String confidence,
        int line) {

    public static final String ADVANCE = "advance";
    public static final String NOOP = "noop";

    public boolean isAdvance() {
        return ADVANCE.equals(kind);
    }
}
