package com.innoboard.orderservice.service.impl;

import com.innoboard.orderservice.client.CachedUserClient;
import com.innoboard.orderservice.domain.OrderEntity;
import com.innoboard.orderservice.domain.OrderStatus;
import com.innoboard.orderservice.dto.CreateOrderRequest;
import com.innoboard.orderservice.dto.OrderResponse;
import com.innoboard.orderservice.dto.UpdateOrderRequest;
import com.innoboard.orderservice.dto.UserInfoResponse;
import com.innoboard.orderservice.exception.OrderNotFoundException;
import com.innoboard.orderservice.exception.UserNotFoundException;
import com.innoboard.orderservice.exception.UserServiceUnavailableException;
import com.innoboard.orderservice.mapper.OrderMapper;
import com.innoboard.orderservice.repository.OrderRepository;
import com.innoboard.orderservice.repository.specification.OrderSpecifications;
import com.innoboard.orderservice.security.OrderAccessPolicy;
import com.innoboard.orderservice.service.OrderService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class OrderServiceImpl implements OrderService {

    private final OrderRepository orderRepository;
    private final OrderWriter orderWriter;
    private final CachedUserClient cachedUserClient;
    private final OrderMapper orderMapper;
    private final OrderAccessPolicy orderAccess;

    public OrderServiceImpl(OrderRepository orderRepository, OrderWriter orderWriter,
                            CachedUserClient cachedUserClient, OrderMapper orderMapper,
                            OrderAccessPolicy orderAccess) {
        this.orderRepository = orderRepository;
        this.orderWriter = orderWriter;
        this.cachedUserClient = cachedUserClient;
        this.orderMapper = orderMapper;
        this.orderAccess = orderAccess;
    }

    @Override
    public OrderResponse create(CreateOrderRequest request) {
        OrderEntity order = orderWriter.create(orderAccess.userId(), request.items());
        return orderMapper.toResponse(order, userInfo(order.getUserId()));
    }

    @Override
    public OrderResponse getOrder(Long id) {
        OrderEntity order = orderRepository.findWithItemsById(id)
                .orElseThrow(() -> new OrderNotFoundException(id));
        orderAccess.requireOwnerOrAdmin(order);
        return orderMapper.toResponse(order, userInfo(order.getUserId()));
    }

    @Override
    public Page<OrderResponse> getAll(Instant startDate, Instant endDate, Set<OrderStatus> statuses,
                                      Pageable pageable) {
        Specification<OrderEntity> spec = OrderSpecifications.hasUserId(orderAccess.ownerFilter())
                .and(OrderSpecifications.createdAfter(startDate))
                .and(OrderSpecifications.createdBefore(endDate))
                .and(OrderSpecifications.hasStatusIn(statuses));
        return toResponses(orderRepository.findAll(spec, pageable));
    }

    @Override
    public Page<OrderResponse> getAllByUserId(Long userId, Pageable pageable) {
        return toResponses(orderRepository.findAll(OrderSpecifications.hasUserId(userId), pageable));
    }

    @Override
    public OrderResponse update(Long id, UpdateOrderRequest request) {
        OrderEntity order = orderWriter.replaceItems(id, request.items());
        return orderMapper.toResponse(order, userInfo(order.getUserId()));
    }

    @Override
    public void delete(Long id) {
        orderWriter.delete(id);
    }

    private Page<OrderResponse> toResponses(Page<OrderEntity> page) {
        Map<Long, OrderEntity> ordersById = orderRepository
                .findAllWithItemsByIdIn(page.map(OrderEntity::getId).toSet()).stream()
                .collect(Collectors.toMap(OrderEntity::getId, Function.identity()));
        Map<Long, UserInfoResponse> usersById = new LinkedHashMap<>();
        for (Long userId : page.map(OrderEntity::getUserId).toSet()) {
            usersById.put(userId, userInfo(userId));
        }
        List<OrderResponse> responses = page.stream()
                .map(order -> orderMapper.toResponse(ordersById.get(order.getId()),
                        usersById.get(order.getUserId())))
                .toList();
        return new PageImpl<>(responses, page.getPageable(), page.getTotalElements());
    }

    private UserInfoResponse userInfo(Long userId) {
        try {
            return cachedUserClient.getUser(userId);
        } catch (UserServiceUnavailableException | UserNotFoundException e) {
            return UserInfoResponse.unavailable(userId);
        }
    }
}
