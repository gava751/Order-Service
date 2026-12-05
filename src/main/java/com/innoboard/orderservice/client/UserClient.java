package com.innoboard.orderservice.client;

import com.innoboard.orderservice.dto.UserInfoResponse;
import com.innoboard.orderservice.exception.UserNotFoundException;
import com.innoboard.orderservice.exception.UserServiceUnavailableException;
import org.springframework.cloud.client.circuitbreaker.CircuitBreakerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.concurrent.ExecutionException;

/**
 * HTTP client for the User Service public API. Every call forwards the
 * caller's JWT and runs through the {@code userService} circuit breaker. The
 * breaker call happens on its own thread, so the token is captured from the
 * security context beforehand: a missing security context fails fast without a
 * network attempt. Response mapping: 404 becomes
 * {@link com.innoboard.orderservice.exception.UserNotFoundException}, any
 * other failure becomes
 * {@link com.innoboard.orderservice.exception.UserServiceUnavailableException}.
 */
@Component
public class UserClient {

    private final RestClient userRestClient;
    private final CircuitBreakerFactory<?, ?> circuitBreakerFactory;

    public UserClient(RestClient userRestClient, CircuitBreakerFactory<?, ?> circuitBreakerFactory) {
        this.userRestClient = userRestClient;
        this.circuitBreakerFactory = circuitBreakerFactory;
    }

    /**
     * Looks up a user through the circuit breaker and maps the response to
     * {@link UserInfoResponse}; on failure the breaker fallback applies the
     * exception mapping described in the class documentation.
     */
    public UserInfoResponse getUserById(Long id) {
        String bearerToken = currentBearerToken();
        if (bearerToken == null) {
            throw new UserServiceUnavailableException();
        }
        return circuitBreakerFactory.create(UserCircuitBreakerConfig.USER_SERVICE_CIRCUIT_BREAKER)
                .run(() -> toUserInfo(fetch(id, bearerToken)), this::onFailure);
    }

    private String currentBearerToken() {
        if (SecurityContextHolder.getContext().getAuthentication()
                instanceof JwtAuthenticationToken jwtAuth) {
            return "Bearer " + jwtAuth.getToken().getTokenValue();
        }
        return null;
    }

    private UserResponse fetch(Long id, String bearerToken) {
        System.out.println("### FETCH id=" + id + " thread=" + Thread.currentThread().getName());
        try {
            UserWithCardsResponse response = userRestClient.get()
                    .uri("/api/users/{id}", id)
                    .header(HttpHeaders.AUTHORIZATION, bearerToken)
                    .retrieve()
                    .body(UserWithCardsResponse.class);
            if (response == null || response.user() == null) {
                throw new UserServiceUnavailableException();
            }
            return response.user();
        } catch (RestClientResponseException e) {
            if (e.getStatusCode() == HttpStatus.NOT_FOUND) {
                throw new UserNotFoundException("User not found in User Service");
            }
            throw e;
        }
    }

    private UserInfoResponse toUserInfo(UserResponse response) {
        return new UserInfoResponse(response.id(), response.name(), response.surname(),
                response.birthDate(), response.email(), response.active(), true);
    }

    private UserInfoResponse onFailure(Throwable throwable) {
        Throwable cause = throwable;
        while (cause instanceof ExecutionException executionException && executionException.getCause() != null) {
            cause = executionException.getCause();
        }
        if (cause instanceof UserNotFoundException userNotFoundException) {
            throw userNotFoundException;
        }
        throw new UserServiceUnavailableException();
    }
}
