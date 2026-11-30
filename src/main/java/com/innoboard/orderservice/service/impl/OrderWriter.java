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
import com.innoboard.orderservice.repository.OrderRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
public class OrderWriter {

    private final OrderRepository orderRepository;
    private final ItemRepository itemRepository;
    private final OrderItemMapper orderItemMapper;

    public OrderWriter(OrderRepository orderRepository, ItemRepository itemRepository,
                       OrderItemMapper orderItemMapper) {
        this.orderRepository = orderRepository;
        this.itemRepository = itemRepository;
        this.orderItemMapper = orderItemMapper;
    }

    @Transactional
    public OrderEntity create(Long userId, List<OrderItemRequest> itemRequests) {
        Map<Long, ItemEntity> itemsById = loadItems(itemRequests);
        OrderEntity order = OrderEntity.builder()
                .userId(userId)
                .status(OrderStatus.NEW)
                .totalPrice(calculateTotalPrice(itemRequests, itemsById))
                .build();
        for (OrderItemRequest itemRequest : itemRequests) {
            OrderItemEntity orderItem = orderItemMapper.toEntity(itemRequest);
            orderItem.setItem(itemsById.get(itemRequest.itemId()));
            order.addItem(orderItem);
        }
        return orderRepository.save(order);
    }

    @Transactional
    public OrderEntity replaceItems(Long orderId, List<OrderItemRequest> itemRequests, boolean allowAnyStatus) {
        OrderEntity order = orderRepository.findWithItemsById(orderId)
                .orElseThrow(() -> new OrderNotFoundException(orderId));
        if (!allowAnyStatus && !OrderStatus.NEW.equals(order.getStatus())) {
            throw new OrderNotModifiableException(orderId, order.getStatus().name());
        }
        Map<Long, ItemEntity> itemsById = loadItems(itemRequests);
        order.getOrderItems().clear();
        order.setTotalPrice(calculateTotalPrice(itemRequests, itemsById));
        for (OrderItemRequest itemRequest : itemRequests) {
            OrderItemEntity orderItem = orderItemMapper.toEntity(itemRequest);
            orderItem.setItem(itemsById.get(itemRequest.itemId()));
            order.addItem(orderItem);
        }
        return orderRepository.save(order);
    }

    @Transactional
    public void delete(Long orderId, boolean allowAnyStatus) {
        OrderEntity order = orderRepository.findWithItemsById(orderId)
                .orElseThrow(() -> new OrderNotFoundException(orderId));
        if (!allowAnyStatus && !OrderStatus.NEW.equals(order.getStatus())) {
            throw new OrderNotModifiableException(orderId, order.getStatus().name());
        }
        orderRepository.delete(order);
    }

    private Map<Long, ItemEntity> loadItems(List<OrderItemRequest> itemRequests) {
        Set<Long> itemIds = itemRequests.stream()
                .map(OrderItemRequest::itemId)
                .collect(Collectors.toSet());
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

    private BigDecimal calculateTotalPrice(List<OrderItemRequest> itemRequests,
                                           Map<Long, ItemEntity> itemsById) {
        BigDecimal totalPrice = BigDecimal.ZERO;
        for (OrderItemRequest itemRequest : itemRequests) {
            BigDecimal price = itemsById.get(itemRequest.itemId()).getPrice();
            totalPrice = totalPrice.add(price.multiply(BigDecimal.valueOf(itemRequest.quantity())));
        }
        return totalPrice;
    }
}
