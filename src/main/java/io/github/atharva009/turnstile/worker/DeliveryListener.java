package io.github.atharva009.turnstile.worker;

/**
 * Optional observer of each delivery attempt the worker makes, called after the
 * outcome transaction. It only observes: it cannot change what the worker does.
 * No bean is defined in the application; when none exists, nothing is called.
 * The E6 test registers one to read the token-grant and send instants of every delivery.
 */
@FunctionalInterface
public interface DeliveryListener {

    DeliveryListener NONE = (eventId, grantNanos, sendNanos, outcome, completion) -> { };

    /**
     * @param grantNanos the System.nanoTime() instant of the token this attempt was claimed with
     * @param sendNanos  the System.nanoTime() instant the send limiter admitted this attempt's HTTP call
     */
    void onDelivery(String eventId, long grantNanos, long sendNanos, Forwarder.Outcome outcome,
                    WorkerRepository.Completion completion);
}
