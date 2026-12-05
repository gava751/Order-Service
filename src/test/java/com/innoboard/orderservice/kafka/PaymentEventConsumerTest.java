package com.innoboard.orderservice.kafka;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("PaymentEventConsumer parsing of Payment Service payloads")
class PaymentEventConsumerTest {

    private static final String PRODUCER_JSON = "{\"type\":\"PAYMENT_COMPLETED\",\"paymentId\":\"pay-1\","
            + "\"orderId\":\"42\",\"userId\":1,\"status\":\"SUCCESS\",\"timestamp\":\"2026-11-21T12:00:00Z\","
            + "\"paymentAmount\":100.50}";

    @Mock
    private PaymentEventHandler paymentEventHandler;

    private PaymentEventConsumer consumer;

    @BeforeEach
    void setUp() {
        consumer = new PaymentEventConsumer(paymentEventHandler, new ObjectMapper());
    }

    @Test
    @DisplayName("exact JSON sent by Payment Service is parsed field by field")
    void parsesProducerJson() {
        consumer.onMessage(PRODUCER_JSON);

        ArgumentCaptor<PaymentCompletedEvent> captor = ArgumentCaptor.forClass(PaymentCompletedEvent.class);
        verify(paymentEventHandler).handle(captor.capture());
        PaymentCompletedEvent event = captor.getValue();
        assertThat(event.type()).isEqualTo(PaymentCompletedEvent.PAYMENT_COMPLETED);
        assertThat(event.paymentId()).isEqualTo("pay-1");
        assertThat(event.orderId()).isEqualTo("42");
        assertThat(event.userId()).isEqualTo(1L);
        assertThat(event.status()).isEqualTo("SUCCESS");
        assertThat(event.timestamp()).isEqualTo(Instant.parse("2026-11-21T12:00:00Z"));
        assertThat(event.paymentAmount()).isEqualByComparingTo("100.50");
    }

    @Test
    @DisplayName("FAILED event of Payment Service is parsed with its status")
    void parsesFailedEvent() {
        consumer.onMessage(PRODUCER_JSON.replace("\"SUCCESS\"", "\"FAILED\""));

        ArgumentCaptor<PaymentCompletedEvent> captor = ArgumentCaptor.forClass(PaymentCompletedEvent.class);
        verify(paymentEventHandler).handle(captor.capture());
        assertThat(captor.getValue().status()).isEqualTo("FAILED");
    }

    @Test
    @DisplayName("unparseable payload is rejected before the handler is called")
    void unparseablePayloadRejected() {
        assertThatThrownBy(() -> consumer.onMessage("{not-json"))
                .isInstanceOf(PaymentEventRejectedException.class);

        verifyNoInteractions(paymentEventHandler);
    }

    @Test
    @DisplayName("event with unknown type is rejected before the handler is called")
    void unknownTypeRejected() {
        assertThatThrownBy(() -> consumer.onMessage(PRODUCER_JSON.replace("PAYMENT_COMPLETED", "PAYMENT_CREATED")))
                .isInstanceOf(PaymentEventRejectedException.class);

        verifyNoInteractions(paymentEventHandler);
    }
}
