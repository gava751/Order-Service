package com.innoboard.orderservice.kafka;

import java.math.BigDecimal;
import java.time.Instant;

public record PaymentCompletedEvent(
        String type,
        String paymentId,
        String orderId,
        Long userId,
        String status,
        Instant timestamp,
        BigDecimal paymentAmount
) {

    public static final String PAYMENT_COMPLETED = "PAYMENT_COMPLETED";
}
