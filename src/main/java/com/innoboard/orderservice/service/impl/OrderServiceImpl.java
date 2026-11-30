package com.innoboard.orderservice.service.impl;

import com.innoboard.orderservice.client.CachedUserClient;
import com.innoboard.orderservice.client.UserClient;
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
import com.innoboard.orderservice.service.OrderService;
import com.innoboard.orderservice.service.impl.OrderWriter;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class OrderServiceImpl implements OrderService {

    private final OrderRepository orderRepository;
    private final OrderWriter orderWriter;
    private final CachedUserClient cachedUserClient;
    private final UserClient userClient;
    private final OrderMapper orderMapper;

    public OrderServiceImpl(OrderRepository orderRepository, OrderWriter orderWriter,
                            CachedUserClient cachedUserClient, UserClient userClient,
                            OrderMapper orderMapper) {
        this.orderRepository = orderRepository;
        this.orderWriter = orderWriter;
        this.cachedUserClient = cachedUserClient;
        this.userClient = userClient;
        this.orderMapper = orderMapper;
    }

    @Override
    public OrderResponse create(Long userId, CreateOrderRequest request) {
        Objects.requireNonNull(userId, "userId must be resolved from the JWT");
        OrderEntity order = orderWriter.create(userId, request.items());
        return orderMapper.toResponse(order, userInfo(order.getUserId()));
    }

    @Override
    public OrderResponse getOrder(Long callerUserId, boolean callerIsAdmin, Long id) {
        OrderEntity order = orderRepository.findWithItemsById(id)
                .orElseThrow(() -> new OrderNotFoundException(id));
        if (!callerIsAdmin && !order.getUserId().equals(callerUserId)) {
            throw new AccessDeniedException("Order of another user cannot be accessed");
        }
        return orderMapper.toResponse(order, userInfo(order.getUserId()));
    }

    @Override
    public Page<OrderResponse> getAll(Instant startDate, Instant endDate, Set<OrderStatus> statuses,
                                      Pageable pageable, Long callerUserId, boolean callerIsAdmin) {
        Specification<OrderEntity> spec = OrderSpecifications.hasUserId(callerIsAdmin ? null : callerUserId)
                .and(OrderSpecifications.createdAfter(startDate))
                .and(OrderSpecifications.createdBefore(endDate))
                .and(OrderSpecifications.hasStatusIn(statuses));
        Page<OrderEntity> page = orderRepository.findAll(spec, pageable);
        List<OrderEntity> ordersWithItems = orderRepository
                .findAllWithItemsByIdIn(page.map(OrderEntity::getId).toSet());
        Map<Long, OrderEntity> ordersById = ordersWithItems.stream()
                .collect(Collectors.toMap(OrderEntity::getId, Function.identity()));
        Map<Long, UserInfoResponse> usersById = loadUsers(page.map(OrderEntity::getUserId).toSet());
        List<OrderResponse> responses = page.stream()
                .map(order -> orderMapper.toResponse(ordersById.get(order.getId()),
                        usersById.get(order.getUserId())))
                .toList();
        return new PageImpl<>(responses, pageable, page.getTotalElements());
    }

    @Override
    public Page<OrderResponse> getAllByUserId(Long userId, Pageable pageable) {
        UserInfoResponse user = userClient.getUserById(userId);
        Page<OrderEntity> page = orderRepository.findAll(OrderSpecifications.hasUserId(userId), pageable);
        List<OrderEntity> ordersWithItems = orderRepository
                .findAllWithItemsByIdIn(page.map(OrderEntity::getId).toSet());
        Map<Long, OrderEntity> ordersById = ordersWithItems.stream()
                .collect(Collectors.toMap(OrderEntity::getId, Function.identity()));
        List<OrderResponse> responses = page.stream()
                .map(order -> orderMapper.toResponse(ordersById.get(order.getId()), user))
                .toList();
        return new PageImpl<>(responses, pageable, page.getTotalElements());
    }

    @Override
    public OrderResponse update(Long callerUserId, boolean callerIsAdmin, Long id, UpdateOrderRequest request) {
        OrderEntity order = orderWriter.replaceItems(id, request.items(), callerIsAdmin);
        return orderMapper.toResponse(order, userInfo(order.getUserId()));
    }

    @Override
    public void delete(Long callerUserId, boolean callerIsAdmin, Long id) {
        orderWriter.delete(id, callerIsAdmin);
    }

    private Map<Long, UserInfoResponse> loadUsers(Set<Long> userIds) {
        Map<Long, UserInfoResponse> usersById = new LinkedHashMap<>();
        for (Long userId : userIds) {
            usersById.put(userId, userInfo(userId));
        }
        return usersById;
    }

    private UserInfoResponse userInfo(Long userId) {
        try {
            return cachedUserClient.getUser(userId);
        } catch (UserServiceUnavailableException | UserNotFoundException e) {
            return UserInfoResponse.unavailable(userId);
        }
    }
}
