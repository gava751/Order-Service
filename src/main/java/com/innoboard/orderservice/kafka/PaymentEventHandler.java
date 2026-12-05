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
        OrderEntity order = findOrder(event);
        if (!OrderStatus.NEW.equals(order.getStatus())) {
            log.info("PaymentCompletedEvent skipped: order {} is already {}", order.getId(), order.getStatus());
            return;
        }
        OrderStatus target = resolveTarget(event.status());
        if (target == null) {
            throw new PaymentEventRejectedException(
                    "Unknown payment status '" + event.status() + "' for order " + order.getId());
        }
        order.setStatus(target);
        orderRepository.save(order);
        log.info("Order {} marked {} by payment {}", order.getId(), target, event.paymentId());
    }

    private OrderEntity findOrder(PaymentCompletedEvent event) {
        Long orderId = parseOrderId(event.orderId());
        if (orderId == null) {
            throw new PaymentEventRejectedException(
                    "Invalid orderId '" + event.orderId() + "' in payment event " + event.paymentId());
        }
        OrderEntity order = orderRepository.findById(orderId).orElse(null);
        if (order == null) {
            throw new PaymentEventRejectedException(
                    "Order " + orderId + " not found for payment event " + event.paymentId());
        }
        return order;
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
            return OrderStatus.PAYMENT_FAILED;
        }
        return null;
    }
}
