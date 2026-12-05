package com.innoboard.orderservice.service.impl;

import com.innoboard.orderservice.domain.ItemEntity;
import com.innoboard.orderservice.domain.OrderEntity;
import com.innoboard.orderservice.domain.OrderItemEntity;
import com.innoboard.orderservice.domain.OrderStatus;
import com.innoboard.orderservice.dto.OrderItemRequest;
import com.innoboard.orderservice.exception.ItemNotFoundException;
import com.innoboard.orderservice.exception.OrderNotModifiableException;
import com.innoboard.orderservice.exception.OrderNotFoundException;
import com.innoboard.orderservice.mapper.OrderItemMapper;
import com.innoboard.orderservice.repository.ItemRepository;
import com.innoboard.orderservice.repository.OrderItemRepository;
import com.innoboard.orderservice.repository.OrderRepository;
import com.innoboard.orderservice.security.OrderAccessPolicy;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
public class OrderWriter {

    private final OrderRepository orderRepository;
    private final ItemRepository itemRepository;
    private final OrderItemRepository orderItemRepository;
    private final OrderItemMapper orderItemMapper;
    private final OrderAccessPolicy orderAccess;

    public OrderWriter(OrderRepository orderRepository, ItemRepository itemRepository,
                       OrderItemRepository orderItemRepository, OrderItemMapper orderItemMapper,
                       OrderAccessPolicy orderAccess) {
        this.orderRepository = orderRepository;
        this.itemRepository = itemRepository;
        this.orderItemRepository = orderItemRepository;
        this.orderItemMapper = orderItemMapper;
        this.orderAccess = orderAccess;
    }

    @Transactional
    public OrderEntity create(Long userId, List<OrderItemRequest> itemRequests) {
        Map<Long, Integer> quantities = mergeQuantities(itemRequests);
        Map<Long, ItemEntity> itemsById = loadItems(quantities.keySet());
        OrderEntity order = OrderEntity.builder()
                .userId(userId)
                .status(OrderStatus.NEW)
                .totalPrice(calculateTotalPrice(quantities, itemsById))
                .build();
        List<OrderItemEntity> orderItems = new ArrayList<>();
        quantities.forEach((itemId, quantity) ->
            orderItems.add(orderItem(order, itemId, quantity, itemsById)));
        orderRepository.save(order);
        orderItemRepository.saveAll(orderItems);
        order.setOrderItems(orderItems);
        return order;
    }

    @Transactional
    public OrderEntity replaceItems(Long orderId, List<OrderItemRequest> itemRequests) {
        OrderEntity order = orderRepository.findById(orderId)
                .orElseThrow(() -> new OrderNotFoundException(orderId));
        orderAccess.requireOwnerOrAdmin(order);
        requireModifiable(order);
        Map<Long, Integer> quantities = mergeQuantities(itemRequests);
        Map<Long, ItemEntity> itemsById = loadItems(quantities.keySet());
        List<OrderItemEntity> orderItems = new ArrayList<>();
        quantities.forEach((itemId, quantity) ->
            orderItems.add(orderItem(order, itemId, quantity, itemsById)));
        orderItemRepository.deleteAllByOrderId(orderId);
        orderItemRepository.saveAll(orderItems);
        order.setOrderItems(orderItems);
        order.setTotalPrice(calculateTotalPrice(quantities, itemsById));
        return orderRepository.save(order);
    }

    @Transactional
    public void delete(Long orderId) {
        OrderEntity order = orderRepository.findById(orderId)
                .orElseThrow(() -> new OrderNotFoundException(orderId));
        orderAccess.requireOwnerOrAdmin(order);
        requireModifiable(order);
        orderRepository.delete(order);
    }

    private void requireModifiable(OrderEntity order) {
        if (!orderAccess.isAdmin() && !OrderStatus.NEW.equals(order.getStatus())) {
            throw new OrderNotModifiableException(order.getId(), order.getStatus().name());
        }
    }

    private OrderItemEntity orderItem(OrderEntity order, Long itemId, Integer quantity,
                                       Map<Long, ItemEntity> itemsById) {
        OrderItemEntity orderItem = orderItemMapper.toEntity(new OrderItemRequest(itemId, quantity));
        orderItem.setItem(itemsById.get(itemId));
        orderItem.setOrder(order);
        return orderItem;
    }

    private Map<Long, Integer> mergeQuantities(List<OrderItemRequest> itemRequests) {
        Map<Long, Integer> quantities = new LinkedHashMap<>();
        for (OrderItemRequest itemRequest : itemRequests) {
            quantities.merge(itemRequest.itemId(), itemRequest.quantity(), Math::addExact);
        }
        return quantities;
    }

    private Map<Long, ItemEntity> loadItems(Set<Long> itemIds) {
        Map<Long, ItemEntity> itemsById = itemRepository.findAllById(itemIds).stream()
                .collect(Collectors.toMap(ItemEntity::getId, Function.identity()));
        Set<Long> missingIds = itemIds.stream()
                .filter(itemId -> !itemsById.containsKey(itemId))
                .collect(Collectors.toSet());
        if (!missingIds.isEmpty()) {
            throw new ItemNotFoundException("Items not found: " + missingIds);
        }
        return itemsById;
    }

    private BigDecimal calculateTotalPrice(Map<Long, Integer> quantities, Map<Long, ItemEntity> itemsById) {
        BigDecimal totalPrice = BigDecimal.ZERO;
        for (Map.Entry<Long, Integer> entry : quantities.entrySet()) {
            BigDecimal price = itemsById.get(entry.getKey()).getPrice();
            totalPrice = totalPrice.add(price.multiply(BigDecimal.valueOf(entry.getValue())));
        }
        return totalPrice;
    }
}
