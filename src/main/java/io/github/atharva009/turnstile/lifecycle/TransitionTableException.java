package io.github.atharva009.turnstile.lifecycle;

/** The transition table or its states file is missing or invalid. */
public class TransitionTableException extends RuntimeException {

    public TransitionTableException(String message) {
        super(message);
    }

    public TransitionTableException(String message, Throwable cause) {
        super(message, cause);
    }
}
