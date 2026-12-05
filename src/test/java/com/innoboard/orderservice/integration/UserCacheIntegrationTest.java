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

    @org.junit.jupiter.api.extension.RegisterExtension
    final org.junit.jupiter.api.extension.TestWatcher failureJournal = new org.junit.jupiter.api.extension.TestWatcher() {
        @Override
        public void testFailed(org.junit.jupiter.api.extension.ExtensionContext context, Throwable cause) {
            System.out.println("### FAILED " + context.getRequiredTestMethod() + " cause=" + cause);
            for (var e : USER_SERVICE.getAllServeEvents()) {
                System.out.println("### EV " + e.getRequest().getAbsoluteUrl()
                        + " hdr=" + e.getRequest().getHeaders()
                        + " body=" + e.getRequest().getBodyAsString());
            }
        }
    };

    private static final long CACHED_USER_ID = 71;
    private static final long UNCACHED_USER_ID = 72;
    private static final long FAILING_USER_ID = 73;
    private static final long FIRST_USER_ID = 74;
    private static final long SECOND_USER_ID = 75;

    @Autowired
    private CachedUserClient cachedUserClient;

    private void authenticateAs(long userId) {
        authenticateAs(userId, "ROLE_USER");
    }

    private static String userRequest(long userId) {
        return "/api/users/" + userId;
    }

    @Test
    @DisplayName("second read of the same user is served from cache without an HTTP call")
    void cacheHitDoesNotCallUserServiceAgain() {
        stubUser(CACHED_USER_ID);
        authenticateAs(CACHED_USER_ID);
        USER_SERVICE.resetRequests();

        UserInfoResponse first = cachedUserClient.getUser(CACHED_USER_ID);
        awaitEvent(() -> redisTemplate.hasKey("users::" + CACHED_USER_ID));
        UserInfoResponse second = cachedUserClient.getUser(CACHED_USER_ID);

        assertThat(first.id()).isEqualTo(CACHED_USER_ID);
        assertThat(second).isEqualTo(first);
        USER_SERVICE.verify(1, getRequestedFor(urlEqualTo(userRequest(CACHED_USER_ID))));
    }

    @Test
    @DisplayName("first read reaches the User Service and fills the cache")
    void cacheMissCallsUserService() {
        stubUser(UNCACHED_USER_ID);
        authenticateAs(UNCACHED_USER_ID);
        USER_SERVICE.resetRequests();

        UserInfoResponse response = cachedUserClient.getUser(UNCACHED_USER_ID);

        assertThat(response.id()).isEqualTo(UNCACHED_USER_ID);
        USER_SERVICE.verify(1, getRequestedFor(urlEqualTo(userRequest(UNCACHED_USER_ID)))
                .withHeader("Authorization", WireMock.matching("Bearer test-token")));
    }

    @Test
    @DisplayName("failed lookups are not cached: the next read hits the User Service again")
    void failuresAreNotCached() {
        authenticateAs(FAILING_USER_ID);
        stubUserServerError(FAILING_USER_ID);
        USER_SERVICE.resetRequests();

        assertThatThrownBy(() -> cachedUserClient.getUser(FAILING_USER_ID))
                .isInstanceOf(UserServiceUnavailableException.class);

        stubUser(FAILING_USER_ID);

        UserInfoResponse response = cachedUserClient.getUser(FAILING_USER_ID);

        assertThat(response.userInfoAvailable()).isTrue();
        USER_SERVICE.verify(2, getRequestedFor(urlEqualTo(userRequest(FAILING_USER_ID))));
    }

    @Test
    @DisplayName("different users are cached independently")
    void differentUsersAreCachedIndependently() {
        stubUser(FIRST_USER_ID);
        stubUser(SECOND_USER_ID);
        authenticateAs(FIRST_USER_ID);
        USER_SERVICE.resetRequests();

        cachedUserClient.getUser(FIRST_USER_ID);
        cachedUserClient.getUser(SECOND_USER_ID);
        cachedUserClient.getUser(FIRST_USER_ID);

        USER_SERVICE.verify(1, getRequestedFor(urlEqualTo(userRequest(FIRST_USER_ID))));
        USER_SERVICE.verify(1, getRequestedFor(urlEqualTo(userRequest(SECOND_USER_ID))));
    }
}
