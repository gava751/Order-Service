package com.innoboard.orderservice.integration;

import com.innoboard.orderservice.repository.ItemRepository;
import com.innoboard.orderservice.repository.OrderRepository;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.cloud.circuitbreaker.resilience4j.Resilience4JCircuitBreakerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlMatching;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
public abstract class IntegrationTestBase {

    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18-alpine");

    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7"))
            .withExposedPorts(6379);

    static final WireMockServer USER_SERVICE = new WireMockServer(WireMockConfiguration.options().dynamicPort());

    static {
        POSTGRES.start();
        REDIS.start();
        USER_SERVICE.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.services.user-url", USER_SERVICE::baseUrl);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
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
    private Resilience4JCircuitBreakerFactory circuitBreakerFactory;

    @Autowired
    protected StringRedisTemplate redisTemplate;

    protected RequestPostProcessor userToken(long userId) {
        return jwt()
                .jwt(jwt -> jwt.claim("user_id", userId))
                .authorities(new SimpleGrantedAuthority("ROLE_USER"));
    }

    protected RequestPostProcessor adminToken(long userId) {
        return jwt()
                .jwt(jwt -> jwt.claim("user_id", userId))
                .authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }

    protected void authenticateAs(long userId, String role) {
        Jwt jwt = Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .claim("user_id", userId)
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
                List.of(new SimpleGrantedAuthority(role))));
    }

    protected void stubUser(long id) {
        USER_SERVICE.stubFor(get(urlEqualTo("/api/users/" + id))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(userJson(id, "user%s@example.com".formatted(id)))));
    }

    protected void stubUserNotFound(long id) {
        USER_SERVICE.stubFor(get(urlEqualTo("/api/users/" + id))
                .willReturn(aResponse().withStatus(404)));
    }

    protected void stubUserServerError(long id) {
        USER_SERVICE.stubFor(get(urlEqualTo("/api/users/" + id))
                .willReturn(aResponse().withStatus(500).withBody("boom")));
    }

    protected void flushUserCache() {
        redisTemplate.execute((org.springframework.data.redis.core.RedisCallback<Object>) connection -> {
            connection.serverCommands().flushAll();
            return null;
        });
    }

    protected void resetCircuitBreaker() {
        CircuitBreaker breaker = circuitBreakerFactory.getCircuitBreakerRegistry()
                .circuitBreaker("userService");
        breaker.transitionToClosedState();
    }

    @BeforeEach
    void cleanState() {
        orderRepository.deleteAll();
        itemRepository.deleteAll();
        USER_SERVICE.resetAll();
        redisTemplate.execute((org.springframework.data.redis.core.RedisCallback<Object>) connection -> {
            connection.serverCommands().flushAll();
            return null;
        });
        stubDefaultUsers();
    }

    @AfterEach
    void resetBreakerState() {
        resetCircuitBreaker();
        SecurityContextHolder.clearContext();
    }

    private void stubDefaultUsers() {
        USER_SERVICE.stubFor(get(urlEqualTo("/api/users/999")).atPriority(1)
                .willReturn(aResponse().withStatus(404)));
        USER_SERVICE.stubFor(get(urlMatching("/api/users/[0-9]+")).atPriority(5)
                .willReturn(aResponse()
                        .withTransformers("response-template")
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {"id":{{request.pathSegments.[2]}},"name":"Ivan","surname":"Ivanov",
                                "birthDate":"1990-01-01","email":"user{{request.pathSegments.[2]}}@example.com",
                                "active":true}
                                """)));
    }

    private static String userJson(long id, String email) {
        return """
                {"id":%d,"name":"Ivan","surname":"Ivanov","birthDate":"1990-01-01","email":"%s","active":true}
                """.formatted(id, email);
    }
}
