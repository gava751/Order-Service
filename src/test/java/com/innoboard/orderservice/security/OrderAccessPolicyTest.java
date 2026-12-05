package com.innoboard.orderservice.security;

import com.innoboard.orderservice.domain.OrderEntity;
import com.innoboard.orderservice.domain.OrderStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("OrderAccessPolicy branches")
class OrderAccessPolicyTest {

    private final OrderAccessPolicy policy = new OrderAccessPolicy();

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private Jwt token(Long userId) {
        return Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .claim("user_id", userId)
                .build();
    }

    private void authenticate(Jwt jwt, String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
                List.of(authorities).stream().map(SimpleGrantedAuthority::new).toList()));
    }

    private OrderEntity order(Long userId) {
        return OrderEntity.builder()
                .id(10L)
                .userId(userId)
                .status(OrderStatus.NEW)
                .totalPrice(new BigDecimal("100.00"))
                .build();
    }

    @Test
    @DisplayName("userId comes from the numeric user_id claim")
    void userIdIsReadFromClaim() {
        authenticate(token(5L));

        assertThat(policy.userId()).isEqualTo(5L);
    }

    @Test
    @DisplayName("userId claim of a non-numeric type is rejected")
    void nonNumericUserIdIsRejected() {
        authenticate(Jwt.withTokenValue("token").header("alg", "RS256").claim("user_id", "5").build());

        assertThatThrownBy(policy::userId).isInstanceOf(InvalidBearerTokenException.class);
    }

    @Test
    @DisplayName("missing user_id claim is rejected")
    void missingUserIdIsRejected() {
        authenticate(Jwt.withTokenValue("token").header("alg", "RS256").claim("sub", "user").build());

        assertThatThrownBy(policy::userId).isInstanceOf(InvalidBearerTokenException.class);
    }

    @Test
    @DisplayName("non-JWT principal is rejected")
    void nonJwtPrincipalIsRejected() {
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated("user", "password", List.of()));

        assertThatThrownBy(policy::userId).isInstanceOf(InvalidBearerTokenException.class);
        assertThat(policy.isAdmin()).isFalse();
    }

    @Test
    @DisplayName("missing authentication is rejected")
    void missingAuthenticationIsRejected() {
        assertThatThrownBy(policy::userId).isInstanceOf(InvalidBearerTokenException.class);
        assertThat(policy.isAdmin()).isFalse();
    }

    @Test
    @DisplayName("USER is not admin and is filtered by own id")
    void userIsFilteredByOwnId() {
        authenticate(token(5L), "ROLE_USER");

        assertThat(policy.isAdmin()).isFalse();
        assertThat(policy.ownerFilter()).isEqualTo(5L);
    }

    @Test
    @DisplayName("ADMIN is not filtered and may access any order")
    void adminSeesEverything() {
        authenticate(token(9L), "ROLE_ADMIN");

        assertThat(policy.isAdmin()).isTrue();
        assertThat(policy.ownerFilter()).isNull();
        assertThatCode(() -> policy.requireOwnerOrAdmin(order(7L))).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("USER may access only own orders")
    void userIsLimitedToOwnOrders() {
        authenticate(token(5L), "ROLE_USER");

        assertThatCode(() -> policy.requireOwnerOrAdmin(order(5L))).doesNotThrowAnyException();
        assertThatThrownBy(() -> policy.requireOwnerOrAdmin(order(7L)))
                .isInstanceOf(AccessDeniedException.class);
    }
}
