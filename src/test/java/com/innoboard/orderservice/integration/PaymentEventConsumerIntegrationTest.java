package com.innoboard.orderservice.integration;

import com.innoboard.orderservice.domain.OrderEntity;
import com.innoboard.orderservice.domain.OrderStatus;
import com.innoboard.orderservice.kafka.PaymentEventRejectedException;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@DisplayName("Kafka consumer of payment events: retry and dead-letter policy")
class PaymentEventConsumerIntegrationTest extends IntegrationTestBase {

    private static final String DEAD_LETTER_EXCEPTION_HEADER = "kafka_dlt-exception-cause-fqcn";

    private static String producerJson(Object orderId, String paymentId, String status) {
        return ("{\"type\":\"PAYMENT_COMPLETED\",\"paymentId\":\"%s\",\"orderId\":\"%s\",\"userId\":1,"
                + "\"status\":\"%s\",\"timestamp\":\"2026-11-21T12:00:00Z\",\"paymentAmount\":100.50}")
                .formatted(paymentId, orderId, status);
    }

    private OrderStatus statusOf(Long orderId) {
        return orderRepository.findById(orderId).orElseThrow().getStatus();
    }

    private void assertDeadLetteredWithoutRetries(String key, String payload, Class<?> cause) {
        ConsumerRecord<String, String> deadLetter = awaitDeadLetter(record -> payload.equals(record.value()));
        assertThat(header(deadLetter, DEAD_LETTER_EXCEPTION_HEADER)).isEqualTo(cause.getName());
        verify(paymentEventConsumer, times(1)).onMessage(payload);
        assertThat(deadLettersFor(key)).extracting(ConsumerRecord::value).containsExactly(payload);
    }

    @Test
    @DisplayName("exact JSON of Payment Service with SUCCESS moves a NEW order to PAID")
    void successEventMarksNewOrderPaid() {
        OrderEntity order = newOrder(1L);
        String payload = producerJson(order.getId(), "pay-1", "SUCCESS");

        publishAndAwaitBarrier(order.getId().toString(), payload);

        assertThat(statusOf(order.getId())).isEqualTo(OrderStatus.PAID);
        verify(paymentEventConsumer, times(1)).onMessage(payload);
        assertOnlyBarrierDeadLettered(order.getId().toString());
    }

    @Test
    @DisplayName("exact JSON of Payment Service with FAILED moves a NEW order to PAYMENT_FAILED")
    void failedEventMarksNewOrderPaymentFailed() {
        OrderEntity order = newOrder(1L);
        String payload = producerJson(order.getId(), "pay-2", "FAILED");

        publishAndAwaitBarrier(order.getId().toString(), payload);

        assertThat(statusOf(order.getId())).isEqualTo(OrderStatus.PAYMENT_FAILED);
        verify(paymentEventConsumer, times(1)).onMessage(payload);
        assertOnlyBarrierDeadLettered(order.getId().toString());
    }

    @Test
    @DisplayName("duplicate and late events for an already processed order are skipped")
    void eventsForProcessedOrderAreSkipped() {
        OrderEntity order = newOrder(1L);
        String first = producerJson(order.getId(), "pay-3", "SUCCESS");
        String duplicate = producerJson(order.getId(), "pay-3", "SUCCESS");
        String late = producerJson(order.getId(), "pay-4", "FAILED");

        publishPaymentEvent(order.getId().toString(), first);
        publishPaymentEvent(order.getId().toString(), duplicate);
        publishAndAwaitBarrier(order.getId().toString(), late);

        assertThat(statusOf(order.getId())).isEqualTo(OrderStatus.PAID);
        verify(paymentEventConsumer, times(2)).onMessage(first);
        verify(paymentEventConsumer, times(1)).onMessage(late);
        assertOnlyBarrierDeadLettered(order.getId().toString());
    }

    @Test
    @DisplayName("malformed payload is dead-lettered without retries")
    void malformedPayloadIsDeadLettered() {
        String key = UUID.randomUUID().toString();
        String payload = "{not-json";

        publishPaymentEvent(key, payload);

        assertDeadLetteredWithoutRetries(key, payload, PaymentEventRejectedException.class);
    }

    @Test
    @DisplayName("event with unknown type is dead-lettered without retries")
    void unknownEventTypeIsDeadLettered() {
        String key = UUID.randomUUID().toString();
        OrderEntity order = newOrder(1L);
        String payload = producerJson(order.getId(), "pay-5", "SUCCESS")
                .replace("\"PAYMENT_COMPLETED\"", "\"PAYMENT_CREATED\"");

        publishPaymentEvent(key, payload);

        assertDeadLetteredWithoutRetries(key, payload, PaymentEventRejectedException.class);
        assertThat(statusOf(order.getId())).isEqualTo(OrderStatus.NEW);
    }

    @Test
    @DisplayName("event with invalid orderId is dead-lettered without retries")
    void invalidOrderIdIsDeadLettered() {
        String key = UUID.randomUUID().toString();
        String payload = producerJson("not-a-number", "pay-6", "SUCCESS");

        publishPaymentEvent(key, payload);

        assertDeadLetteredWithoutRetries(key, payload, PaymentEventRejectedException.class);
    }

    @Test
    @DisplayName("event for an unknown order is dead-lettered without retries")
    void unknownOrderIsDeadLettered() {
        String key = UUID.randomUUID().toString();
        String payload = producerJson("999999999", "pay-7", "SUCCESS");

        publishPaymentEvent(key, payload);

        assertDeadLetteredWithoutRetries(key, payload, PaymentEventRejectedException.class);
    }

    @Test
    @DisplayName("event with unknown payment status is dead-lettered and the order stays NEW")
    void unknownStatusIsDeadLettered() {
        String key = UUID.randomUUID().toString();
        OrderEntity order = newOrder(1L);
        String payload = producerJson(order.getId(), "pay-8", "IN_PROGRESS");

        publishPaymentEvent(key, payload);

        assertDeadLetteredWithoutRetries(key, payload, PaymentEventRejectedException.class);
        assertThat(statusOf(order.getId())).isEqualTo(OrderStatus.NEW);
    }

    @Test
    @DisplayName("transient listener failure is retried and the event is then applied")
    void transientFailureIsRetriedAndApplied() {
        OrderEntity order = newOrder(1L);
        String payload = producerJson(order.getId(), "pay-9", "SUCCESS");
        doThrow(new IllegalStateException("db down")).doCallRealMethod()
                .when(paymentEventConsumer).onMessage(payload);

        publishAndAwaitBarrier(order.getId().toString(), payload);

        assertThat(statusOf(order.getId())).isEqualTo(OrderStatus.PAID);
        verify(paymentEventConsumer, times(2)).onMessage(payload);
        assertOnlyBarrierDeadLettered(order.getId().toString());
    }

    @Test
    @DisplayName("persistent listener failure is retried three times and then dead-lettered")
    void persistentFailureIsDeadLetteredAfterRetries() {
        OrderEntity order = newOrder(1L);
        String payload = producerJson(order.getId(), "pay-10", "SUCCESS");
        doThrow(new IllegalStateException("db down")).when(paymentEventConsumer).onMessage(payload);

        publishPaymentEvent(order.getId().toString(), payload);

        ConsumerRecord<String, String> deadLetter = awaitDeadLetter(record -> payload.equals(record.value()));
        assertThat(statusOf(order.getId())).isEqualTo(OrderStatus.NEW);
        verify(paymentEventConsumer, times(4)).onMessage(payload);
        assertThat(header(deadLetter, DEAD_LETTER_EXCEPTION_HEADER)).isEqualTo(IllegalStateException.class.getName());
        assertThat(deadLettersFor(order.getId().toString())).extracting(ConsumerRecord::value)
                .containsExactly(payload);
    }
}
