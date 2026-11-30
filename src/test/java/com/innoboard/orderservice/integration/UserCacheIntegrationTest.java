package com.innoboard.orderservice.integration;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.innoboard.orderservice.client.CachedUserClient;
import com.innoboard.orderservice.dto.UserInfoResponse;
import com.innoboard.orderservice.exception.UserServiceUnavailableException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Redis caching of User Service responses")
class UserCacheIntegrationTest extends IntegrationTestBase {

    @Autowired
    private CachedUserClient cachedUserClient;

    @Test
    @DisplayName("second read of the same user is served from cache without an HTTP call")
    void cacheHitDoesNotCallUserServiceAgain() {
        stubUser(1);
        authenticateAs(1, "ROLE_USER");

        UserInfoResponse first = cachedUserClient.getUser(1L);
        UserInfoResponse second = cachedUserClient.getUser(1L);

        assertThat(first.id()).isEqualTo(1L);
        assertThat(second).isEqualTo(first);
        USER_SERVICE.verify(1, getRequestedFor(urlEqualTo("/api/users/1")));
    }

    @Test
    @DisplayName("first read reaches the User Service and fills the cache")
    void cacheMissCallsUserService() {
        stubUser(2);
        authenticateAs(2, "ROLE_USER");

        USER_SERVICE.verify(0, getRequestedFor(urlEqualTo("/api/users/2")));

        UserInfoResponse response = cachedUserClient.getUser(2L);

        assertThat(response.id()).isEqualTo(2L);
        USER_SERVICE.verify(1, getRequestedFor(urlEqualTo("/api/users/2"))
                .withHeader("Authorization", WireMock.matching("Bearer test-token")));
    }

    @Test
    @DisplayName("failed lookups are not cached: the next read hits the User Service again")
    void failuresAreNotCached() {
        authenticateAs(3, "ROLE_USER");
        stubUserServerError(3);

        assertThatThrownBy(() -> cachedUserClient.getUser(3L))
                .isInstanceOf(UserServiceUnavailableException.class);

        stubUser(3);

        UserInfoResponse response = cachedUserClient.getUser(3L);

        assertThat(response.userInfoAvailable()).isTrue();
        USER_SERVICE.verify(2, getRequestedFor(urlEqualTo("/api/users/3")));
    }

    @Test
    @DisplayName("different users are cached independently")
    void differentUsersAreCachedIndependently() {
        stubUser(4);
        stubUser(5);
        authenticateAs(4, "ROLE_USER");

        cachedUserClient.getUser(4L);
        cachedUserClient.getUser(5L);
        cachedUserClient.getUser(4L);

        USER_SERVICE.verify(1, getRequestedFor(urlEqualTo("/api/users/4")));
        USER_SERVICE.verify(1, getRequestedFor(urlEqualTo("/api/users/5")));
    }
}
