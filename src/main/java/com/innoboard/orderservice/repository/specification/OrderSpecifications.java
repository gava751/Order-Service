package com.innoboard.orderservice.repository.specification;

import com.innoboard.orderservice.domain.OrderEntity;
import com.innoboard.orderservice.domain.OrderStatus;
import org.springframework.data.jpa.domain.Specification;

import java.time.Instant;
import java.util.Collection;

/**
 * Composable filters for order listings. Every predicate is null-tolerant and
 * degrades to a conjunction when its parameter is absent, so callers may pass
 * only the filters they need.
 */
public final class OrderSpecifications {

    private OrderSpecifications() {
    }

    /** Matches orders of the given user; a null user keeps all orders (ADMIN path). */
    public static Specification<OrderEntity> hasUserId(Long userId) {
        return (root, query, cb) ->
                userId == null
                        ? cb.conjunction()
                        : cb.equal(root.get("userId"), userId);
    }

    /** Matches orders with any of the given statuses; an empty collection keeps all. */
    public static Specification<OrderEntity> hasStatusIn(Collection<OrderStatus> statuses) {
        return (root, query, cb) ->
                statuses == null || statuses.isEmpty()
                        ? cb.conjunction()
                        : root.<OrderStatus>get("status").in(statuses);
    }

    /** Matches orders created at or after the given instant; null keeps all. */
    public static Specification<OrderEntity> createdAfter(Instant from) {
        return (root, query, cb) ->
                from == null
                        ? cb.conjunction()
                        : cb.greaterThanOrEqualTo(root.<Instant>get("createdAt"), from);
    }

    /** Matches orders created at or before the given instant; null keeps all. */
    public static Specification<OrderEntity> createdBefore(Instant to) {
        return (root, query, cb) ->
                to == null
                        ? cb.conjunction()
                        : cb.lessThanOrEqualTo(root.<Instant>get("createdAt"), to);
    }
}
