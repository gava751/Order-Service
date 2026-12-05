package com.innoboard.orderservice.integration;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.innoboard.orderservice.client.UserCircuitBreakerConfig;
import com.innoboard.orderservice.config.KafkaConsumerConfig;
import com.innoboard.orderservice.domain.OrderEntity;
import com.innoboard.orderservice.domain.OrderStatus;
import com.innoboard.orderservice.kafka.PaymentEventConsumer;
import com.innoboard.orderservice.repository.ItemRepository;
import com.innoboard.orderservice.repository.OrderRepository;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.cloud.circuitbreaker.resilience4j.Resilience4JCircuitBreakerFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlMatching;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
public abstract class IntegrationTestBase {

    protected static final String PAYMENT_EVENTS_TOPIC = "payment-events";
    protected static final String DEAD_LETTER_TOPIC =
            PAYMENT_EVENTS_TOPIC + KafkaConsumerConfig.DEAD_LETTER_SUFFIX;
    private static final String KEY_ID = "order-service-test-key";
    private static final Duration ACCESS_TOKEN_TTL = Duration.ofMinutes(15);
    private static final String JWKS_PATH = "/.well-known/jwks.json";
    private static final String USER_ID_CLAIM = "user_id";
    private static final String ROLE_CLAIM = "role";
    private static final String TYPE_CLAIM = "type";
    private static final Duration EVENT_TIMEOUT = Duration.ofSeconds(30);
    private static final String BARRIER_PAYLOAD = "barrier-not-json";

    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18-alpine");

    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7"))
            .withExposedPorts(6379);

    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.0.0");

    static final WireMockServer USER_SERVICE = new WireMockServer(WireMockConfiguration.options()
            .dynamicPort()
            .jettyIdleTimeout(60_000L));

    protected static final KeyPair SIGNING_KEY = generateKeyPair();

    static {
        System.setProperty("jdk.httpclient.connectionPoolIdleTimeout", "10");
        System.setProperty("jdk.httpclient.keepalive.timeout", "10");
        POSTGRES.start();
        REDIS.start();
        KAFKA.start();
        USER_SERVICE.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.services.user-url", USER_SERVICE::baseUrl);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri",
                () -> USER_SERVICE.baseUrl() + JWKS_PATH);
        registry.add("app.services.circuit-breaker.wait-duration-in-open-state", () -> "1s");
    }

    @Autowired
    protected MockMvc mockMvc;

    @Autowired
    protected ObjectMapper objectMapper;

    @Autowired
    protected OrderRepository orderRepository;

    @Autowired
    protected ItemRepository itemRepository;

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    @Autowired
    protected StringRedisTemplate redisTemplate;

    @Autowired
    protected KafkaTemplate<String, String> kafkaTemplate;

    @MockitoSpyBean
    protected PaymentEventConsumer paymentEventConsumer;

    @Autowired
    private Resilience4JCircuitBreakerFactory circuitBreakerFactory;

    protected RequestPostProcessor userToken(long userId) {
        return bearerToken("USER", userId);
    }

    protected RequestPostProcessor adminToken(long userId) {
        return bearerToken("ADMIN", userId);
    }

    protected void authenticateAs(long userId, String role) {
        Jwt jwt = Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .claim("user_id", userId)
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
                List.of(new SimpleGrantedAuthority(role))));
    }

    protected static String signedToken(String role, Long userId, String type, Instant expiresAt,
                                        KeyPair keyPair) {
        Instant issuedAt = expiresAt.minus(ACCESS_TOKEN_TTL);
        JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder()
                .issueTime(Date.from(issuedAt))
                .expirationTime(Date.from(expiresAt));
        if (userId != null) {
            builder.subject(String.valueOf(userId)).claim(USER_ID_CLAIM, userId);
        }
        if (role != null) {
            builder.claim(ROLE_CLAIM, role);
        }
        if (type != null) {
            builder.claim(TYPE_CLAIM, type);
        }
        JWTClaimsSet claims = builder.build();
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY_ID).build(), claims);
            jwt.sign(new RSASSASigner(keyPair.getPrivate()));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    protected static KeyPair generateKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    protected void stubUser(long id) {
        USER_SERVICE.stubFor(get(urlEqualTo("/api/users/" + id)).atPriority(2)
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(userJson(id, "user%s@example.com".formatted(id)))));
    }

    protected void stubUserNotFound(long id) {
        USER_SERVICE.stubFor(get(urlEqualTo("/api/users/" + id)).atPriority(2)
                .willReturn(aResponse().withStatus(404)));
    }

    protected void stubUserServerError(long id) {
        USER_SERVICE.stubFor(get(urlEqualTo("/api/users/" + id)).atPriority(2)
                .willReturn(aResponse().withStatus(500).withBody("boom")));
    }

    protected void flushUserCache() {
        redisTemplate.execute((RedisCallback<Object>) connection -> {
            connection.serverCommands().flushAll();
            return null;
        });
    }

    protected void resetCircuitBreaker() {
        circuitBreakerFactory.getCircuitBreakerRegistry()
                .find(UserCircuitBreakerConfig.USER_SERVICE_CIRCUIT_BREAKER)
                .ifPresent(CircuitBreaker::reset);
    }

    protected OrderEntity newOrder(Long userId) {
        return orderRepository.save(OrderEntity.builder()
                .userId(userId)
                .status(OrderStatus.NEW)
                .totalPrice(new BigDecimal("100.00"))
                .build());
    }

    protected void publishAndAwaitBarrier(String key, String payload) {
        publishPaymentEvent(key, payload);
        publishPaymentEvent(key, BARRIER_PAYLOAD);
        awaitDeadLetter(record -> key.equals(record.key()) && BARRIER_PAYLOAD.equals(record.value()));
    }

    protected void publishPaymentEvent(String key, String payload) {
        try {
            kafkaTemplate.send(PAYMENT_EVENTS_TOPIC, key, payload).get(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while publishing a payment event", e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("Failed to publish a payment event", e);
        }
    }

    protected void awaitEvent(Supplier<Boolean> condition) {
        await().atMost(EVENT_TIMEOUT).pollInterval(Duration.ofMillis(200)).until(condition::get);
    }

    protected ConsumerRecord<String, String> awaitDeadLetter(Predicate<ConsumerRecord<String, String>> matches) {
        awaitEvent(() -> readDeadLetters().stream().anyMatch(matches));
        return readDeadLetters().stream().filter(matches).findFirst().orElseThrow();
    }

    protected List<ConsumerRecord<String, String>> deadLettersFor(String key) {
        return readDeadLetters().stream()
                .filter(record -> key.equals(record.key()))
                .toList();
    }

    protected void assertOnlyBarrierDeadLettered(String key) {
        List<String> deadLettered = deadLettersFor(key).stream().map(ConsumerRecord::value).toList();
        assertThat(deadLettered).containsExactly(BARRIER_PAYLOAD);
    }

    protected static String header(ConsumerRecord<String, String> record, String name) {
        return Optional.ofNullable(record.headers().lastHeader(name))
                .map(value -> new String(value.value(), StandardCharsets.UTF_8))
                .orElse(null);
    }

    protected List<ConsumerRecord<String, String>> readDeadLetters() {
        Properties props = new Properties();
        props.put("bootstrap.servers", KAFKA.getBootstrapServers());
        props.put("group.id", "it-dead-letter-" + UUID.randomUUID());
        props.put("enable.auto.commit", "false");
        props.put("key.deserializer", StringDeserializer.class.getName());
        props.put("value.deserializer", StringDeserializer.class.getName());

        List<ConsumerRecord<String, String>> records = new ArrayList<>();
        TopicPartition partition = new TopicPartition(DEAD_LETTER_TOPIC, 0);
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            if (!consumer.listTopics().containsKey(DEAD_LETTER_TOPIC)) {
                return records;
            }
            consumer.assign(List.of(partition));
            consumer.seekToBeginning(List.of(partition));
            long endOffset = consumer.endOffsets(List.of(partition)).get(partition);
            int idlePolls = 0;
            while (consumer.position(partition) < endOffset && idlePolls < 20) {
                List<ConsumerRecord<String, String>> polled = consumer.poll(Duration.ofMillis(250)).records(partition);
                idlePolls = polled.isEmpty() ? idlePolls + 1 : 0;
                records.addAll(polled);
            }
        }
        return records;
    }

    @BeforeEach
    void cleanState() {
        jdbcTemplate.update("delete from order_items");
        jdbcTemplate.update("delete from orders");
        jdbcTemplate.update("delete from items");
        USER_SERVICE.resetAll();
        flushUserCache();
        stubDefaultUsers();
    }

    @AfterEach
    void resetBreakerState() {
        resetCircuitBreaker();
        SecurityContextHolder.clearContext();
    }

    protected RequestPostProcessor signedIn(String role, Long userId, String type, Instant expiresAt,
                                            KeyPair keyPair) {
        String token = signedToken(role, userId, type, expiresAt, keyPair);
        return request -> {
            request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token);
            return request;
        };
    }

    private RequestPostProcessor bearerToken(String role, long userId) {
        return signedIn(role, userId, "access", Instant.now().plus(ACCESS_TOKEN_TTL), SIGNING_KEY);
    }

    private void stubDefaultUsers() {
        USER_SERVICE.stubFor(get(urlEqualTo(JWKS_PATH)).atPriority(1)
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(jwksJson())));
        USER_SERVICE.stubFor(get(urlEqualTo("/api/users/999")).atPriority(1)
                .willReturn(aResponse().withStatus(404)));
        USER_SERVICE.stubFor(get(urlMatching("/api/users/[0-9]+")).atPriority(5)
                .willReturn(aResponse()
                        .withTransformers("response-template")
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {"user":{"id":{{request.pathSegments.[2]}},"name":"Ivan","surname":"Ivanov",
                                "birthDate":"1990-01-01","email":"user{{request.pathSegments.[2]}}@example.com",
                                "active":true},"cards":[]}
                                """)));
    }

    private static String jwksJson() {
        RSAKey jwk = new RSAKey.Builder((RSAPublicKey) SIGNING_KEY.getPublic()).keyID(KEY_ID).build();
        return "{\"keys\":[" + jwk.toJSONString() + "]}";
    }

    private static String userJson(long id, String email) {
        return """
                {"user":{"id":%d,"name":"Ivan","surname":"Ivanov","birthDate":"1990-01-01",
                "email":"%s","active":true},"cards":[]}
                """.formatted(id, email);
    }
}
