package com.innoboard.orderservice.service;

import com.innoboard.orderservice.domain.OrderStatus;
import com.innoboard.orderservice.dto.CreateOrderRequest;
import com.innoboard.orderservice.dto.OrderResponse;
import com.innoboard.orderservice.dto.UpdateOrderRequest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.util.Set;

public interface OrderService {

    OrderResponse create(Long userId, CreateOrderRequest request);

    OrderResponse getOrder(Long callerUserId, boolean callerIsAdmin, Long id);

    Page<OrderResponse> getAll(Instant startDate, Instant endDate, Set<OrderStatus> statuses,
                               Pageable pageable, Long callerUserId, boolean callerIsAdmin);

    Page<OrderResponse> getAllByUserId(Long userId, Pageable pageable);

    OrderResponse update(Long callerUserId, boolean callerIsAdmin, Long id, UpdateOrderRequest request);

    void delete(Long callerUserId, boolean callerIsAdmin, Long id);
}
