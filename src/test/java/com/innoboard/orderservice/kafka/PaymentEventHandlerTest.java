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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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

    private PaymentCompletedEvent event(String orderId, String status) {
        return new PaymentCompletedEvent(PaymentCompletedEvent.PAYMENT_COMPLETED,
                "payment-1", orderId, 1L, status, null, new BigDecimal("100.00"));
    }

    @Test
    @DisplayName("SUCCESS moves a NEW order to PAID")
    void successMovesNewOrderToPaid() {
        OrderEntity order = order(OrderStatus.NEW);
        when(orderRepository.findById(7L)).thenReturn(Optional.of(order));

        handler.handle(event("7", "SUCCESS"));

        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID);
        verify(orderRepository).save(order);
    }

    @Test
    @DisplayName("FAILED moves a NEW order to PAYMENT_FAILED")
    void failedMovesNewOrderToPaymentFailed() {
        OrderEntity order = order(OrderStatus.NEW);
        when(orderRepository.findById(7L)).thenReturn(Optional.of(order));

        handler.handle(event("7", "FAILED"));

        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAYMENT_FAILED);
        verify(orderRepository).save(order);
    }

    @Test
    @DisplayName("non-numeric orderId is rejected without a repository call")
    void invalidOrderIdRejected() {
        assertThatThrownBy(() -> handler.handle(event("not-a-number", "SUCCESS")))
                .isInstanceOf(PaymentEventRejectedException.class);

        verifyNoInteractions(orderRepository);
    }

    @Test
    @DisplayName("event for a missing order is rejected")
    void missingOrderRejected() {
        when(orderRepository.findById(7L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> handler.handle(event("7", "SUCCESS")))
                .isInstanceOf(PaymentEventRejectedException.class);

        verify(orderRepository, never()).save(any(OrderEntity.class));
    }

    @Test
    @DisplayName("event for an already processed order is skipped")
    void processedOrderSkipped() {
        OrderEntity order = order(OrderStatus.PAID);
        when(orderRepository.findById(7L)).thenReturn(Optional.of(order));

        handler.handle(event("7", "FAILED"));

        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID);
        verify(orderRepository, never()).save(any(OrderEntity.class));
    }

    @Test
    @DisplayName("unknown payment status is rejected and the order is left untouched")
    void unknownStatusRejected() {
        OrderEntity order = order(OrderStatus.NEW);
        when(orderRepository.findById(7L)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> handler.handle(event("7", "IN_PROGRESS")))
                .isInstanceOf(PaymentEventRejectedException.class);

        assertThat(order.getStatus()).isEqualTo(OrderStatus.NEW);
        verify(orderRepository, never()).save(any(OrderEntity.class));
    }
}
