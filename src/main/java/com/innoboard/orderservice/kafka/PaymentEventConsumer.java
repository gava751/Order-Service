package com.innoboard.orderservice.kafka;

import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Component
@Slf4j
public class PaymentEventConsumer {

    private final PaymentEventHandler paymentEventHandler;
    private final ObjectMapper objectMapper;

    public PaymentEventConsumer(PaymentEventHandler paymentEventHandler, ObjectMapper objectMapper) {
        this.paymentEventHandler = paymentEventHandler;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = "${app.kafka.topics.payment-events}")
    public void onMessage(String payload) {
        try {
            PaymentCompletedEvent event = objectMapper.readValue(payload, PaymentCompletedEvent.class);
            if (!PaymentCompletedEvent.PAYMENT_COMPLETED.equals(event.type())) {
                log.warn("Payment event of unknown type '{}' skipped: {}", event.type(), event.paymentId());
                return;
            }
            paymentEventHandler.handle(event);
        } catch (JacksonException e) {
            log.error("Invalid PaymentCompletedEvent payload skipped: {}", e.getMessage());
        }
    }
}
