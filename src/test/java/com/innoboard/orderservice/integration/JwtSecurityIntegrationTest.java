package com.innoboard.orderservice.integration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.security.KeyPair;
import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("JWT validation with real RS256 tokens against a served JWKS")
class JwtSecurityIntegrationTest extends IntegrationTestBase {

    private static final KeyPair FOREIGN_KEY = generateKeyPair();
    private static final Duration TOKEN_TTL = Duration.ofMinutes(15);

    private RequestPostProcessor rawBearer(String token) {
        return request -> {
            request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token);
            return request;
        };
    }

    private RequestPostProcessor validToken(String role, long userId) {
        return signedIn(role, userId, "access", Instant.now().plus(TOKEN_TTL), SIGNING_KEY);
    }

    @Test
    @DisplayName("valid USER token is accepted")
    void validUserTokenIsAccepted() throws Exception {
        mockMvc.perform(get("/api/orders").with(validToken("USER", 1L)))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("valid ADMIN token is accepted and USER gets 403 on ADMIN endpoints")
    void validAdminTokenIsAccepted() throws Exception {
        mockMvc.perform(get("/api/orders/user/1").with(validToken("ADMIN", 9L)))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/orders/user/1").with(validToken("USER", 1L)))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("missing or malformed token gives 401")
    void missingTokenIsRejected() throws Exception {
        mockMvc.perform(get("/api/orders"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/orders").with(rawBearer("not-a-jwt")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("expired token gives 401")
    void expiredTokenIsRejected() throws Exception {
        mockMvc.perform(get("/api/orders")
                        .with(signedIn("USER", 1L, "access", Instant.now().minus(Duration.ofMinutes(10)),
                                SIGNING_KEY)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("refresh token gives 401")
    void refreshTokenIsRejected() throws Exception {
        mockMvc.perform(get("/api/orders")
                        .with(signedIn("USER", 1L, "refresh", Instant.now().plus(TOKEN_TTL), SIGNING_KEY)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("token without type claim gives 401")
    void tokenWithoutTypeIsRejected() throws Exception {
        mockMvc.perform(get("/api/orders")
                        .with(signedIn("USER", 1L, null, Instant.now().plus(TOKEN_TTL), SIGNING_KEY)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("token signed by an unknown key gives 401")
    void foreignSignatureIsRejected() throws Exception {
        mockMvc.perform(get("/api/orders")
                        .with(signedIn("USER", 1L, "access", Instant.now().plus(TOKEN_TTL), FOREIGN_KEY)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("access token without user_id claim gives 401 and creates nothing")
    void tokenWithoutUserIdIsRejected() throws Exception {
        RequestPostProcessor token = signedIn("USER", null, "access", Instant.now().plus(TOKEN_TTL), SIGNING_KEY);

        mockMvc.perform(get("/api/orders").with(token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid or missing token"));

        mockMvc.perform(post("/api/orders")
                        .with(token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"itemId\":1,\"quantity\":1}]}"))
                .andExpect(status().isUnauthorized());

        assertThat(orderRepository.count()).isZero();
    }
}
