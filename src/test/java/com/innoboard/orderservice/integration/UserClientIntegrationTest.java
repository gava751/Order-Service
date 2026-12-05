package com.innoboard.orderservice.integration;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.innoboard.orderservice.client.UserClient;
import com.innoboard.orderservice.dto.UserInfoResponse;
import com.innoboard.orderservice.exception.UserNotFoundException;
import com.innoboard.orderservice.exception.UserServiceUnavailableException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Duration;

import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlMatching;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

@DisplayName("UserClient over real HTTP with production circuit breaker")
class UserClientIntegrationTest extends IntegrationTestBase {

    private static final long USER_ID = 81;
    private static final long NOT_FOUND_USER_ID = 82;
    private static final long SERVER_ERROR_USER_ID = 83;
    private static final int FAILURES_TO_OPEN_BREAKER = 5;
    private static final int PERMITTED_CALLS_IN_HALF_OPEN = 3;

    @Autowired
    private UserClient userClient;

    private static String userRequest(long userId) {
        return "/api/users/" + userId;
    }

    private int userRequests() {
        return USER_SERVICE.findAll(getRequestedFor(urlMatching("/api/users/[0-9]+"))).size();
    }

    @Test
    @DisplayName("getUserById parses response and forwards the caller's JWT")
    void getUserByIdParsesResponseAndForwardsJwt() {
        authenticateAs(USER_ID, "ROLE_USER");
        stubUser(USER_ID);

        UserInfoResponse response = userClient.getUserById(USER_ID);

        assertThat(response.id()).isEqualTo(USER_ID);
        assertThat(response.name()).isEqualTo("Ivan");
        assertThat(response.userInfoAvailable()).isTrue();
        USER_SERVICE.verify(1, getRequestedFor(urlEqualTo(userRequest(USER_ID)))
                .withHeader("Authorization", WireMock.matching("Bearer test-token")));
    }

    @Test
    @DisplayName("missing security context fails without a network attempt")
    void missingSecurityContextFailsFast() {
        assertThatThrownBy(() -> userClient.getUserById(USER_ID))
                .isInstanceOf(UserServiceUnavailableException.class);
        assertThat(userRequests()).isZero();
    }

    @Test
    @DisplayName("404 from user service throws UserNotFoundException")
    void getUserByIdNotFoundThrowsUserNotFoundException() {
        authenticateAs(NOT_FOUND_USER_ID, "ROLE_USER");
        stubUserNotFound(NOT_FOUND_USER_ID);

        assertThatThrownBy(() -> userClient.getUserById(NOT_FOUND_USER_ID))
                .isInstanceOf(UserNotFoundException.class);
    }

    @Test
    @DisplayName("500 from user service throws UserServiceUnavailableException")
    void getUserByIdServerErrorThrowsUserServiceUnavailableException() {
        authenticateAs(SERVER_ERROR_USER_ID, "ROLE_USER");
        stubUserServerError(SERVER_ERROR_USER_ID);

        assertThatThrownBy(() -> userClient.getUserById(SERVER_ERROR_USER_ID))
                .isInstanceOf(UserServiceUnavailableException.class);
    }

    @Test
    @DisplayName("repeated 404 responses do not open the circuit breaker")
    void userNotFoundDoesNotOpenCircuitBreaker() {
        authenticateAs(NOT_FOUND_USER_ID, "ROLE_USER");
        stubUserNotFound(NOT_FOUND_USER_ID);

        for (int i = 0; i < FAILURES_TO_OPEN_BREAKER; i++) {
            assertThatThrownBy(() -> userClient.getUserById(NOT_FOUND_USER_ID))
                    .isInstanceOf(UserNotFoundException.class);
        }

        stubUser(USER_ID);
        authenticateAs(USER_ID, "ROLE_USER");
        UserInfoResponse response = userClient.getUserById(USER_ID);
        assertThat(response.id()).isEqualTo(USER_ID);
    }

    @Test
    @DisplayName("circuit opens after repeated failures and fails fast without network attempts")
    void circuitOpensAfterRepeatedFailuresAndFailsFast() {
        stubUserServerError(SERVER_ERROR_USER_ID);
        authenticateAs(SERVER_ERROR_USER_ID, "ROLE_USER");

        for (int i = 0; i < FAILURES_TO_OPEN_BREAKER; i++) {
            assertThatThrownBy(() -> userClient.getUserById(SERVER_ERROR_USER_ID))
                    .isInstanceOf(UserServiceUnavailableException.class);
        }
        int requestsAfterFailures = userRequests();

        assertThatThrownBy(() -> userClient.getUserById(SERVER_ERROR_USER_ID))
                .isInstanceOf(UserServiceUnavailableException.class);

        assertThat(userRequests()).isEqualTo(requestsAfterFailures);
    }

    @Test
    @DisplayName("circuit moves to half-open after the configured wait and recovers on success")
    void circuitRecoversAfterWaitDuration() {
        stubUserServerError(SERVER_ERROR_USER_ID);
        authenticateAs(SERVER_ERROR_USER_ID, "ROLE_USER");
        for (int i = 0; i < FAILURES_TO_OPEN_BREAKER; i++) {
            assertThatThrownBy(() -> userClient.getUserById(SERVER_ERROR_USER_ID))
                    .isInstanceOf(UserServiceUnavailableException.class);
        }

        stubUser(SERVER_ERROR_USER_ID);

        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(200))
                .until(() -> {
                    try {
                        authenticateAs(SERVER_ERROR_USER_ID, "ROLE_USER");
                        return fetchSucceeds(SERVER_ERROR_USER_ID);
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                });

        for (int i = 0; i < PERMITTED_CALLS_IN_HALF_OPEN; i++) {
            assertThat(userClient.getUserById(SERVER_ERROR_USER_ID).id()).isEqualTo(SERVER_ERROR_USER_ID);
        }
    }

    private boolean fetchSucceeds(long userId) {
        try {
            return userClient.getUserById(userId).userInfoAvailable();
        } catch (UserServiceUnavailableException e) {
            return false;
        }
    }
}
