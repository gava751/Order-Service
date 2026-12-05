package com.innoboard.orderservice.security;

import com.innoboard.orderservice.domain.OrderEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.stereotype.Component;

@Component
public class OrderAccessPolicy {

    private static final String USER_ID_CLAIM = "user_id";
    private static final String ADMIN_AUTHORITY = "ROLE_ADMIN";

    public Long userId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof Jwt jwt
                && jwt.getClaim(USER_ID_CLAIM) instanceof Number number) {
            return number.longValue();
        }
        throw new InvalidBearerTokenException("Missing user_id claim");
    }

    public boolean isAdmin() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(authority -> ADMIN_AUTHORITY.equals(authority.getAuthority()));
    }

    public Long ownerFilter() {
        return isAdmin() ? null : userId();
    }

    public void requireOwnerOrAdmin(OrderEntity order) {
        if (!isAdmin() && !order.getUserId().equals(userId())) {
            throw new AccessDeniedException("Order of another user cannot be accessed");
        }
    }
}
