package io.github.atharva009.turnstile.worker;

import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Worker wiring. WorkerRepository and HoldSweeper always exist (they need only
 * the database); the Forwarder and the Worker threads exist only when
 * turnstile.worker.enabled is true. The ingest tests run with it false.
 */
@Configuration(proxyBeanMethods = false)
public class WorkerConfiguration {

    @Bean
    @ConditionalOnProperty(prefix = "turnstile.worker", name = "enabled", havingValue = "true")
    public Forwarder forwarder(WorkerProperties props, Clock clock) {
        return new Forwarder(props.orderServiceUrl(), props.deliverySecret(), props.deliveryTimeout(), clock);
    }

    @Bean
    @ConditionalOnProperty(prefix = "turnstile.worker", name = "enabled", havingValue = "true")
    public Worker worker(WorkerRepository repo, Forwarder forwarder, HoldSweeper sweeper, WorkerProperties props,
                         ObjectProvider<DeliveryListener> listener) {
        return new Worker(repo, forwarder, sweeper, props, listener.getIfAvailable());
    }
}
