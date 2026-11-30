package com.innoboard.orderservice.kafka;

import com.innoboard.orderservice.domain.OrderEntity;
import com.innoboard.orderservice.domain.OrderStatus;
import com.innoboard.orderservice.repository.OrderRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Slf4j
public class PaymentEventHandler {

    private final OrderRepository orderRepository;

    public PaymentEventHandler(OrderRepository orderRepository) {
        this.orderRepository = orderRepository;
    }

    @Transactional
    public void handle(PaymentCompletedEvent event) {
        Long orderId = parseOrderId(event.orderId());
        if (orderId == null) {
            log.warn("PaymentCompletedEvent skipped: invalid orderId '{}'", event.orderId());
            return;
        }
        OrderEntity order = orderRepository.findByIdAndDeletedFalse(orderId).orElse(null);
        if (order == null) {
            log.warn("PaymentCompletedEvent skipped: order {} not found", event.orderId());
            return;
        }
        if (!OrderStatus.NEW.equals(order.getStatus())) {
            log.info("PaymentCompletedEvent skipped: order {} is already {}", orderId, order.getStatus());
            return;
        }
        OrderStatus target = resolveTarget(event.status());
        if (target == null) {
            log.warn("PaymentCompletedEvent skipped: unknown payment status '{}' for order {}",
                    event.status(), orderId);
            return;
        }
        order.setStatus(target);
        orderRepository.save(order);
        log.info("Order {} marked {} by payment {}", orderId, target, event.paymentId());
    }

    private Long parseOrderId(String orderId) {
        try {
            return Long.parseLong(orderId);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private OrderStatus resolveTarget(String paymentStatus) {
        if ("SUCCESS".equalsIgnoreCase(paymentStatus)) {
            return OrderStatus.PAID;
        }
        if ("FAILED".equalsIgnoreCase(paymentStatus)) {
            return OrderStatus.CANCELLED;
        }
        return null;
    }
}
