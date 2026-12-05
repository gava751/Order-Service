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
        PaymentCompletedEvent event = parse(payload);
        if (!PaymentCompletedEvent.PAYMENT_COMPLETED.equals(event.type())) {
            throw new PaymentEventRejectedException(
                    "Unsupported payment event type '" + event.type() + "' for payment " + event.paymentId());
        }
        paymentEventHandler.handle(event);
    }

    private PaymentCompletedEvent parse(String payload) {
        try {
            return objectMapper.readValue(payload, PaymentCompletedEvent.class);
        } catch (JacksonException e) {
            throw new PaymentEventRejectedException("Unparseable payment event payload", e);
        }
    }
}
