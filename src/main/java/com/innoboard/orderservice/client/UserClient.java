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

@Component
public class UserClient {

    private final RestClient userRestClient;
    private final CircuitBreakerFactory<?, ?> circuitBreakerFactory;

    public UserClient(RestClient userRestClient, CircuitBreakerFactory<?, ?> circuitBreakerFactory) {
        this.userRestClient = userRestClient;
        this.circuitBreakerFactory = circuitBreakerFactory;
    }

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
        try {
            UserResponse response = userRestClient.get()
                    .uri("/api/users/{id}", id)
                    .header(HttpHeaders.AUTHORIZATION, bearerToken)
                    .retrieve()
                    .body(UserResponse.class);
            if (response == null) {
                throw new UserServiceUnavailableException();
            }
            return response;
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
