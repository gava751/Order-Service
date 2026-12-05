package com.innoboard.orderservice.config;

import com.innoboard.orderservice.kafka.PaymentEventRejectedException;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.kafka.autoconfigure.ConcurrentKafkaListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Slf4j
@Configuration
public class KafkaConsumerConfig {

    public static final String DEAD_LETTER_SUFFIX = ".DLT";

    private static final long RETRY_INTERVAL_MILLIS = 1000L;
    private static final int RETRY_ATTEMPTS = 3;

    @Bean
    NewTopic paymentEventsTopic(@Value("${app.kafka.topics.payment-events}") String topicName) {
        return TopicBuilder.name(topicName).partitions(1).replicas(1).build();
    }

    @Bean
    NewTopic paymentEventsDeadLetterTopic(@Value("${app.kafka.topics.payment-events}") String topicName) {
        return TopicBuilder.name(topicName + DEAD_LETTER_SUFFIX).partitions(1).replicas(1).build();
    }

    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<Object, Object> kafkaTemplate) {
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(kafkaTemplate,
                (record, exception) -> new TopicPartition(
                        record.topic() + DEAD_LETTER_SUFFIX, record.partition()));
        DefaultErrorHandler errorHandler = new DefaultErrorHandler((record, exception) -> {
            log.error("Payment event with key '{}' moved to {}{}", record.key(), record.topic(),
                    DEAD_LETTER_SUFFIX, exception);
            recoverer.accept(record, exception);
        }, new FixedBackOff(RETRY_INTERVAL_MILLIS, RETRY_ATTEMPTS));
        errorHandler.addNotRetryableExceptions(PaymentEventRejectedException.class);
        return errorHandler;
    }

    @Bean
    ConcurrentKafkaListenerContainerFactory<Object, Object> kafkaListenerContainerFactory(
            ConcurrentKafkaListenerContainerFactoryConfigurer configurer,
            ConsumerFactory<Object, Object> kafkaConsumerFactory,
            DefaultErrorHandler kafkaErrorHandler) {
        ConcurrentKafkaListenerContainerFactory<Object, Object> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        configurer.setCommonErrorHandler(kafkaErrorHandler);
        configurer.configure(factory, kafkaConsumerFactory);
        return factory;
    }
}
