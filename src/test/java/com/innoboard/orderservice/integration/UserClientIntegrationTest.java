package com.innoboard.orderservice.integration;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.innoboard.orderservice.client.UserClient;
import com.innoboard.orderservice.dto.UserInfoResponse;
import com.innoboard.orderservice.exception.UserNotFoundException;
import com.innoboard.orderservice.exception.UserServiceUnavailableException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("UserClient over real HTTP with production circuit breaker")
class UserClientIntegrationTest extends IntegrationTestBase {

    private static final long USER_ID = 1L;
    private static final long NOT_FOUND_USER_ID = 2L;
    private static final long SERVER_ERROR_USER_ID = 3L;

    @Autowired
    private UserClient userClient;

    @Test
    @DisplayName("getUserById parses response and forwards the caller's JWT")
    void getUserByIdParsesResponseAndForwardsJwt() {
        authenticateAs(USER_ID, "ROLE_USER");
        stubUser(USER_ID);

        UserInfoResponse response = userClient.getUserById(USER_ID);

        assertThat(response.id()).isEqualTo(USER_ID);
        assertThat(response.name()).isEqualTo("Ivan");
        assertThat(response.userInfoAvailable()).isTrue();
        USER_SERVICE.verify(1, getRequestedFor(urlEqualTo("/api/users/" + USER_ID))
                .withHeader("Authorization", WireMock.matching("Bearer test-token")));
    }

    @Test
    @DisplayName("missing security context fails without a network attempt")
    void missingSecurityContextFailsFast() {
        assertThatThrownBy(() -> userClient.getUserById(USER_ID))
                .isInstanceOf(UserServiceUnavailableException.class);
        USER_SERVICE.verify(0, getRequestedFor(urlEqualTo("/api/users/" + USER_ID)));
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

        for (int i = 0; i < 5; i++) {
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

        for (int i = 0; i < 5; i++) {
            authenticateAs(SERVER_ERROR_USER_ID, "ROLE_USER");
            assertThatThrownBy(() -> userClient.getUserById(SERVER_ERROR_USER_ID))
                    .isInstanceOf(UserServiceUnavailableException.class);
        }
        int requestsAfterFailures = USER_SERVICE.getAllServeEvents().size();

        authenticateAs(SERVER_ERROR_USER_ID, "ROLE_USER");
        assertThatThrownBy(() -> userClient.getUserById(SERVER_ERROR_USER_ID))
                .isInstanceOf(UserServiceUnavailableException.class);
        assertThat(USER_SERVICE.getAllServeEvents().size()).isEqualTo(requestsAfterFailures);
    }
}
