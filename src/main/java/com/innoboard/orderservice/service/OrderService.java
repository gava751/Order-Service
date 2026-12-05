package com.innoboard.orderservice.service;

import com.innoboard.orderservice.domain.OrderStatus;
import com.innoboard.orderservice.dto.CreateOrderRequest;
import com.innoboard.orderservice.dto.OrderResponse;
import com.innoboard.orderservice.dto.UpdateOrderRequest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.util.Set;

/**
 * Order use cases. Access rules are enforced inside the service through
 * {@link com.innoboard.orderservice.security.OrderAccessPolicy}: a USER acts
 * only on own orders, ADMIN acts on any order.
 */
public interface OrderService {

    /**
     * Creates a NEW order for the caller resolved from the JWT. Line items are
     * validated against the local catalog (repeated item ids are merged into
     * one line) and the total is computed server-side.
     *
     * @throws com.innoboard.orderservice.exception.ItemNotFoundException
     *         when any requested item is missing from the catalog
     */
    OrderResponse create(CreateOrderRequest request);

    /**
     * Returns a single order with its line items and user info.
     *
     * @throws com.innoboard.orderservice.exception.OrderNotFoundException
     *         when the order does not exist
     * @throws org.springframework.security.access.AccessDeniedException
     *         when a USER reads someone else's order
     */
    OrderResponse getOrder(Long id);

    /**
     * Paginated order listing filtered by creation range and statuses. A USER
     * sees only own orders, ADMIN sees all orders.
     */
    Page<OrderResponse> getAll(Instant startDate, Instant endDate, Set<OrderStatus> statuses, Pageable pageable);

    /**
     * ADMIN only: paginated orders of the given user. User info is served from
     * the Redis cache with graceful degradation: an unknown user or an
     * unavailable User Service yields an empty page with placeholder user info
     * instead of 404/503.
     */
    Page<OrderResponse> getAllByUserId(Long userId, Pageable pageable);

    /**
     * Replaces the line items of the order and recalculates the total.
     *
     * @throws com.innoboard.orderservice.exception.OrderNotModifiableException
     *         when a non-ADMIN caller modifies an order that is not NEW
     */
    OrderResponse update(Long id, UpdateOrderRequest request);

    /**
     * Soft deletes the order, keeping its line items in the database.
     *
     * @throws com.innoboard.orderservice.exception.OrderNotModifiableException
     *         when a non-ADMIN caller deletes an order that is not NEW
     */
    void delete(Long id);
}
