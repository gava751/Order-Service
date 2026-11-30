package com.innoboard.orderservice.integration;

import com.innoboard.orderservice.domain.OrderEntity;
import com.innoboard.orderservice.domain.OrderStatus;
import com.innoboard.orderservice.kafka.PaymentCompletedEvent;
import com.innoboard.orderservice.repository.OrderRepository;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Properties;
import java.util.UUID;
import java.util.function.Supplier;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.kafka.KafkaContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class PaymentEventConsumerIntegrationTest extends IntegrationTestBase {

    private static final String PAYMENT_EVENTS_TOPIC = "payment-events";

    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.0.0");

    static {
        KAFKA.start();
    }

    @DynamicPropertySource
    static void kafkaProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @Autowired
    private OrderRepository orderRepository;

    @Test
    void successEventMarksNewOrderPaid() {
        OrderEntity order = orderRepository.save(newOrder());

        publishEvent(new PaymentCompletedEvent(PaymentCompletedEvent.PAYMENT_COMPLETED, "payment-1",
                order.getId().toString(), 1L, "SUCCESS", null, new BigDecimal("100.00")));

        awaitEventApplied(() -> statusOf(order.getId()) == OrderStatus.PAID);
        assertThat(statusOf(order.getId())).isEqualTo(OrderStatus.PAID);
    }

    @Test
    void failedEventCancelsNewOrder() {
        OrderEntity order = orderRepository.save(newOrder());

        publishEvent(new PaymentCompletedEvent(PaymentCompletedEvent.PAYMENT_COMPLETED, "payment-2",
                order.getId().toString(), 1L, "FAILED", null, new BigDecimal("200.00")));

        awaitEventApplied(() -> statusOf(order.getId()) == OrderStatus.CANCELLED);
        assertThat(statusOf(order.getId())).isEqualTo(OrderStatus.CANCELLED);
    }

    @Test
    void eventForAlreadyPaidOrderIsIgnored() {
        OrderEntity order = orderRepository.save(newOrder());
        order.setStatus(OrderStatus.PAID);
        orderRepository.save(order);

        publishEvent(new PaymentCompletedEvent(PaymentCompletedEvent.PAYMENT_COMPLETED, "payment-3",
                order.getId().toString(), 1L, "FAILED", null, new BigDecimal("200.00")));

        sleepThreeSeconds();
        assertThat(statusOf(order.getId())).isEqualTo(OrderStatus.PAID);
    }

    @Test
    void eventWithUnknownTypeIsIgnored() {
        OrderEntity order = orderRepository.save(newOrder());

        publishEvent(new PaymentCompletedEvent("PAYMENT_CREATED", "payment-4",
                order.getId().toString(), 1L, "SUCCESS", null, new BigDecimal("100.00")));

        sleepThreeSeconds();
        assertThat(statusOf(order.getId())).isEqualTo(OrderStatus.NEW);
    }

    @Test
    void eventWithUnknownPaymentStatusIsIgnored() {
        OrderEntity order = orderRepository.save(newOrder());

        publishEvent(new PaymentCompletedEvent(PaymentCompletedEvent.PAYMENT_COMPLETED, "payment-5",
                order.getId().toString(), 1L, "IN_PROGRESS", null, new BigDecimal("100.00")));

        sleepThreeSeconds();
        assertThat(statusOf(order.getId())).isEqualTo(OrderStatus.NEW);
    }

    private void sleepThreeSeconds() {
        try {
            Thread.sleep(3000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private OrderEntity newOrder() {
        return OrderEntity.builder()
                .userId(1L)
                .status(OrderStatus.NEW)
                .totalPrice(new BigDecimal("100.00"))
                .build();
    }

    private OrderStatus statusOf(Long id) {
        return orderRepository.findById(id).orElseThrow().getStatus();
    }

    private void publishEvent(PaymentCompletedEvent event) {
        Properties props = new Properties();
        props.put("bootstrap.servers", KAFKA.getBootstrapServers());
        props.put("key.serializer", StringSerializer.class.getName());
        props.put("value.serializer", StringSerializer.class.getName());
        try (Producer<String, String> producer = new KafkaProducer<>(props)) {
            producer.send(new ProducerRecord<>(PAYMENT_EVENTS_TOPIC, event.orderId(),
                    objectMapper.writeValueAsString(event))).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while publishing event", e);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to publish event", e);
        }
    }

    private void awaitEventApplied(Supplier<Boolean> condition) {
        await()
                .atMost(Duration.ofSeconds(45))
                .pollInterval(Duration.ofMillis(500))
                .until(condition::get);
    }
}
