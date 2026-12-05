package com.innoboard.orderservice.client;

import com.innoboard.orderservice.exception.UserNotFoundException;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.circuitbreaker.resilience4j.Resilience4JCircuitBreakerFactory;
import org.springframework.cloud.client.circuitbreaker.Customizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Production configuration of the {@code userService} circuit breaker. All
 * thresholds come from {@link UserCircuitBreakerProperties} (env variables
 * {@code USER_SERVICE_CB_*}) so they can be tuned per environment and
 * shortened in tests.
 */
@Configuration
@EnableConfigurationProperties(UserCircuitBreakerProperties.class)
public class UserCircuitBreakerConfig {

    public static final String USER_SERVICE_CIRCUIT_BREAKER = "userService";

    @Bean
    /** Applies the configured thresholds; a missing user is ignored by the breaker because 404 is not a service failure. */
    public Customizer<Resilience4JCircuitBreakerFactory> userServiceCircuitBreakerCustomizer(
            UserCircuitBreakerProperties properties) {
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .slidingWindowSize(properties.slidingWindowSize())
                .minimumNumberOfCalls(properties.minimumNumberOfCalls())
                .failureRateThreshold(properties.failureRateThreshold())
                .waitDurationInOpenState(properties.waitDurationInOpenState())
                .permittedNumberOfCallsInHalfOpenState(properties.permittedNumberOfCallsInHalfOpenState())
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .ignoreExceptions(UserNotFoundException.class)
                .build();
        return factory -> factory.configure(
                builder -> builder.circuitBreakerConfig(config),
                USER_SERVICE_CIRCUIT_BREAKER);
    }
}
