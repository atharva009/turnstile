package io.github.atharva009.turnstile.lifecycle;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Loads the audited transition table at startup. A missing or invalid table
 * fails application startup with a {@link TransitionTableException} naming the row.
 */
@Configuration(proxyBeanMethods = false)
public class LifecycleConfiguration {

    @Bean
    public TransitionTable transitionTable() {
        return TransitionTable.fromClasspath();
    }

    @Bean
    public Lifecycle lifecycle(TransitionTable transitionTable) {
        return new Lifecycle(transitionTable);
    }
}
