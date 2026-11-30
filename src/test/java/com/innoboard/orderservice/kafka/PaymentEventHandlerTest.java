package com.innoboard.orderservice.kafka;

import com.innoboard.orderservice.domain.OrderEntity;
import com.innoboard.orderservice.domain.OrderStatus;
import com.innoboard.orderservice.repository.OrderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("PaymentEventHandler branches")
class PaymentEventHandlerTest {

    @Mock
    private OrderRepository orderRepository;

    private PaymentEventHandler handler;

    @BeforeEach
    void setUp() {
        handler = new PaymentEventHandler(orderRepository);
    }

    private OrderEntity order(OrderStatus status) {
        return OrderEntity.builder()
                .id(7L)
                .userId(1L)
                .status(status)
                .totalPrice(new BigDecimal("100.00"))
                .build();
    }

    private PaymentCompletedEvent event(String status) {
        return new PaymentCompletedEvent(PaymentCompletedEvent.PAYMENT_COMPLETED,
                "payment-1", "7", 1L, status, null, new BigDecimal("100.00"));
    }

    @Test
    @DisplayName("SUCCESS moves a NEW order to PAID")
    void successMovesNewOrderToPaid() {
        OrderEntity order = order(OrderStatus.NEW);
        when(orderRepository.findById(7L)).thenReturn(Optional.of(order));

        handler.handle(event("SUCCESS"));

        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID);
        verify(orderRepository).save(order);
    }

    @Test
    @DisplayName("FAILED moves a NEW order to CANCELLED")
    void failedMovesNewOrderToCancelled() {
        OrderEntity order = order(OrderStatus.NEW);
        when(orderRepository.findById(7L)).thenReturn(Optional.of(order));

        handler.handle(event("FAILED"));

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        verify(orderRepository).save(order);
    }

    @Test
    @DisplayName("non-numeric orderId is skipped")
    void invalidOrderIdSkipped() {
        handler.handle(new PaymentCompletedEvent(PaymentCompletedEvent.PAYMENT_COMPLETED,
                "payment-1", "not-a-number", 1L, "SUCCESS", null, new BigDecimal("100.00")));

        verifyNoInteractions(orderRepository);
    }

    @Test
    @DisplayName("event for a missing order is skipped")
    void missingOrderSkipped() {
        when(orderRepository.findById(7L)).thenReturn(Optional.empty());

        handler.handle(event("SUCCESS"));

        verify(orderRepository, never()).save(any(OrderEntity.class));
    }

    @Test
    @DisplayName("event for an already processed order is skipped")
    void processedOrderSkipped() {
        OrderEntity order = order(OrderStatus.PAID);
        when(orderRepository.findById(7L)).thenReturn(Optional.of(order));

        handler.handle(event("FAILED"));

        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID);
        verify(orderRepository, never()).save(any(OrderEntity.class));
    }

    @Test
    @DisplayName("unknown payment status is skipped")
    void unknownStatusSkipped() {
        OrderEntity order = order(OrderStatus.NEW);
        when(orderRepository.findById(7L)).thenReturn(Optional.of(order));

        handler.handle(event("IN_PROGRESS"));

        assertThat(order.getStatus()).isEqualTo(OrderStatus.NEW);
        verify(orderRepository, never()).save(any(OrderEntity.class));
    }
}
