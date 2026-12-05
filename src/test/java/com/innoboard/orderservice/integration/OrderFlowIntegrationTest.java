package com.innoboard.orderservice.integration;

import com.innoboard.orderservice.domain.ItemEntity;
import com.innoboard.orderservice.domain.OrderEntity;
import com.innoboard.orderservice.domain.OrderStatus;
import com.innoboard.orderservice.dto.OrderItemRequest;
import com.innoboard.orderservice.dto.OrderResponse;
import com.innoboard.orderservice.dto.UpdateOrderRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasKey;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("Order API end-to-end with security")
class OrderFlowIntegrationTest extends IntegrationTestBase {

    private List<ItemEntity> seededItems;

    @BeforeEach
    void seedItems() {
        seededItems = itemRepository.saveAll(List.of(
                ItemEntity.builder().name("Phone").price(new BigDecimal("100.00")).build(),
                ItemEntity.builder().name("Laptop").price(new BigDecimal("150.00")).build()));
    }

    private String itemsJson() {
        return "[{\"itemId\":%d,\"quantity\":2},{\"itemId\":%d,\"quantity\":1}]"
                .formatted(seededItems.get(0).getId(), seededItems.get(1).getId());
    }

    private OrderResponse createOrderAs(RequestPostProcessor token, long ownerId) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/orders")
                        .with(token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":" + itemsJson() + "}"))
                .andExpect(status().isCreated())
                .andReturn();
        OrderResponse response = objectMapper.readValue(
                result.getResponse().getContentAsString(StandardCharsets.UTF_8), OrderResponse.class);
        assertThat(response.user().id()).isEqualTo(ownerId);
        return response;
    }

    private OrderResponse createDefaultOrder() throws Exception {
        return createOrderAs(userToken(1L), 1L);
    }

    private OrderResponse getOrder(Long id, RequestPostProcessor token) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/orders/" + id).with(token))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readValue(
                result.getResponse().getContentAsString(StandardCharsets.UTF_8), OrderResponse.class);
    }

    private void markStatus(Long id, OrderStatus status) {
        OrderEntity order = orderRepository.findById(id).orElseThrow();
        order.setStatus(status);
        orderRepository.save(order);
    }

    @Test
    @DisplayName("create returns 201 with owner from JWT, items and computed total")
    void createOrderReturnsCreatedOrderWithItems() throws Exception {
        OrderResponse response = createDefaultOrder();

        assertThat(response.id()).isNotNull();
        assertThat(response.status()).isEqualTo(OrderStatus.NEW);
        assertThat(response.totalPrice()).isEqualByComparingTo("350.00");
        assertThat(response.user().id()).isEqualTo(1L);
        assertThat(response.user().userInfoAvailable()).isTrue();
        assertThat(response.items()).hasSize(2);
        assertThat(response.items().get(0).itemId()).isEqualTo(seededItems.get(0).getId());
        assertThat(response.items().get(0).itemName()).isEqualTo("Phone");
        assertThat(response.items().get(0).quantity()).isEqualTo(2);
    }

    @Test
    @DisplayName("create requires authentication")
    void createOrderRequiresAuthentication() throws Exception {
        mockMvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":" + itemsJson() + "}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("create with missing items returns 400")
    void createOrderWithMissingItemsReturnsBadRequest() throws Exception {
        mockMvc.perform(post("/api/orders")
                        .with(userToken(1L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.items").exists());
    }

    @Test
    @DisplayName("create with non-positive quantity returns 400")
    void createOrderWithZeroQuantityReturnsBadRequest() throws Exception {
        mockMvc.perform(post("/api/orders")
                        .with(userToken(1L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"itemId\":%d,\"quantity\":0}]}"
                                .formatted(seededItems.get(0).getId())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors", hasKey("items[0].quantity")));
    }

    @Test
    @DisplayName("create with missing item id returns 400")
    void createOrderWithMissingItemIdReturnsBadRequest() throws Exception {
        mockMvc.perform(post("/api/orders")
                        .with(userToken(1L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"itemId\":null,\"quantity\":1}]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors", hasKey("items[0].itemId")));
    }

    @Test
    @DisplayName("create with unsupported content type returns 415")
    void createOrderWithUnsupportedMediaTypeReturnsUnsupported() throws Exception {
        mockMvc.perform(post("/api/orders")
                        .with(userToken(1L))
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("order"))
                .andExpect(status().isUnsupportedMediaType());
    }

    @Test
    @DisplayName("owner reads own order with user info")
    void ownerReadsOwnOrder() throws Exception {
        OrderResponse created = createDefaultOrder();

        OrderResponse response = getOrder(created.id(), userToken(1L));

        assertThat(response.id()).isEqualTo(created.id());
        assertThat(response.status()).isEqualTo(OrderStatus.NEW);
        assertThat(response.user().id()).isEqualTo(1L);
        assertThat(response.items()).hasSize(2);
    }

    @Test
    @DisplayName("another user's order returns 403 for USER and 200 for ADMIN")
    void foreignOrderAccessControlled() throws Exception {
        OrderResponse created = createOrderAs(userToken(2L), 2L);

        mockMvc.perform(get("/api/orders/" + created.id()).with(userToken(1L)))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/orders/" + created.id()).with(adminToken(1L)))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("another user cannot update or delete a foreign order")
    void foreignOrderCannotBeUpdatedOrDeletedByUser() throws Exception {
        OrderResponse created = createOrderAs(userToken(2L), 2L);
        String replacement = objectMapper.writeValueAsString(new UpdateOrderRequest(
                List.of(new OrderItemRequest(seededItems.get(1).getId(), 3))));

        mockMvc.perform(put("/api/orders/" + created.id())
                        .with(userToken(1L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(replacement))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));

        mockMvc.perform(delete("/api/orders/" + created.id()).with(userToken(1L)))
                .andExpect(status().isForbidden());

        assertThat(getOrder(created.id(), userToken(2L)).items()).hasSize(2);
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from orders where id = ? and deleted = false", Integer.class, created.id()))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("ADMIN updates and deletes a foreign order")
    void adminUpdatesAndDeletesForeignOrder() throws Exception {
        OrderResponse created = createOrderAs(userToken(2L), 2L);

        mockMvc.perform(put("/api/orders/" + created.id())
                        .with(adminToken(9L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdateOrderRequest(
                                List.of(new OrderItemRequest(seededItems.get(1).getId(), 3))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.id").value(2));

        mockMvc.perform(delete("/api/orders/" + created.id()).with(adminToken(9L)))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/orders/" + created.id()).with(userToken(2L)))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("get unknown order returns 404")
    void getUnknownOrderReturnsNotFound() throws Exception {
        mockMvc.perform(get("/api/orders/999999").with(userToken(1L)))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("update replaces items and recalculates total")
    void updateOrderReplacesItemsAndRecalculatesTotal() throws Exception {
        OrderResponse created = createDefaultOrder();

        MvcResult result = mockMvc.perform(put("/api/orders/" + created.id())
                        .with(userToken(1L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdateOrderRequest(
                                List.of(new OrderItemRequest(seededItems.get(1).getId(), 3))))))
                .andExpect(status().isOk())
                .andReturn();

        OrderResponse updated = objectMapper.readValue(
                result.getResponse().getContentAsString(StandardCharsets.UTF_8), OrderResponse.class);
        assertThat(updated.items()).hasSize(1);
        assertThat(updated.items().get(0).itemId()).isEqualTo(seededItems.get(1).getId());
        assertThat(updated.totalPrice()).isEqualByComparingTo("450.00");
    }

    @Test
    @DisplayName("USER cannot modify a PAID order: 409, ADMIN can")
    void paidOrderModificationControlled() throws Exception {
        OrderResponse created = createDefaultOrder();
        markStatus(created.id(), OrderStatus.PAID);

        mockMvc.perform(put("/api/orders/" + created.id())
                        .with(userToken(1L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdateOrderRequest(
                                List.of(new OrderItemRequest(seededItems.get(1).getId(), 3))))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(
                        "Order " + created.id() + " in status PAID cannot be modified"));

        mockMvc.perform(delete("/api/orders/" + created.id()).with(userToken(1L)))
                .andExpect(status().isConflict());

        mockMvc.perform(put("/api/orders/" + created.id())
                        .with(adminToken(9L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdateOrderRequest(
                                List.of(new OrderItemRequest(seededItems.get(1).getId(), 3))))))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("delete hides order from reads, keeps its row and its line items")
    void deleteOrderSoftDeletes() throws Exception {
        OrderResponse created = createDefaultOrder();

        mockMvc.perform(delete("/api/orders/" + created.id()).with(userToken(1L)))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/orders/" + created.id()).with(userToken(1L)))
                .andExpect(status().isNotFound());

        Boolean deleted = jdbcTemplate.queryForObject(
                "select deleted from orders where id = ?", Boolean.class, created.id());
        Integer lineItems = jdbcTemplate.queryForObject(
                "select count(*) from order_items where order_id = ?", Integer.class, created.id());
        assertThat(deleted).isTrue();
        assertThat(lineItems).isEqualTo(2);
    }

    @Test
    @DisplayName("create merges repeated item ids into a single line")
    void createMergesRepeatedItemLines() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/orders")
                        .with(userToken(1L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"itemId\":%d,\"quantity\":2},{\"itemId\":%d,\"quantity\":3},{\"itemId\":%d,\"quantity\":1}]}"
                                .formatted(seededItems.get(0).getId(), seededItems.get(0).getId(),
                                        seededItems.get(1).getId())))
                .andExpect(status().isCreated())
                .andReturn();

        OrderResponse response = objectMapper.readValue(
                result.getResponse().getContentAsString(StandardCharsets.UTF_8), OrderResponse.class);
        assertThat(response.items()).hasSize(2);
        assertThat(response.items().get(0).itemId()).isEqualTo(seededItems.get(0).getId());
        assertThat(response.items().get(0).quantity()).isEqualTo(5);
        assertThat(response.totalPrice()).isEqualByComparingTo("650.00");
    }

    @Test
    @DisplayName("get all filters by status")
    void getAllFiltersByStatus() throws Exception {
        OrderResponse first = createDefaultOrder();
        OrderResponse second = createDefaultOrder();
        markStatus(first.id(), OrderStatus.PAID);

        mockMvc.perform(get("/api/orders").with(userToken(1L)).param("status", "PAID"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].id").value(first.id().intValue()));
        mockMvc.perform(get("/api/orders").with(userToken(1L)).param("status", "NEW"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].id").value(second.id().intValue()));
    }

    @Test
    @DisplayName("get all filters by creation date range")
    void getAllFiltersByCreationDateRange() throws Exception {
        createDefaultOrder();

        mockMvc.perform(get("/api/orders")
                        .with(userToken(1L))
                        .param("startDate", "2000-01-01T00:00:00Z")
                        .param("endDate", "2100-01-01T00:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1));
        mockMvc.perform(get("/api/orders")
                        .with(userToken(1L))
                        .param("startDate", "2100-01-01T00:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0));
    }

    @Test
    @DisplayName("get all paginates")
    void getAllPaginates() throws Exception {
        createDefaultOrder();
        createDefaultOrder();
        createDefaultOrder();

        mockMvc.perform(get("/api/orders").with(userToken(1L)).param("page", "0").param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2));
        mockMvc.perform(get("/api/orders").with(userToken(1L)).param("page", "1").param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1));
    }

    @Test
    @DisplayName("get all for USER returns only own orders, for ADMIN all orders")
    void getAllRestrictsToOwnOrdersForUser() throws Exception {
        createDefaultOrder();
        createOrderAs(userToken(2L), 2L);

        mockMvc.perform(get("/api/orders").with(userToken(1L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].user.id").value(1));

        mockMvc.perform(get("/api/orders").with(adminToken(9L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2));
    }

    @Test
    @DisplayName("get all with invalid sort returns 400")
    void getAllWithInvalidSortReturnsBadRequest() throws Exception {
        mockMvc.perform(get("/api/orders").with(userToken(1L)).param("sort", "notAField"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("get orders by user id is ADMIN only")
    void getOrdersByUserIdIsAdminOnly() throws Exception {
        createDefaultOrder();
        createDefaultOrder();

        mockMvc.perform(get("/api/orders/user/1").with(userToken(1L)))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/orders/user/1").with(adminToken(9L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.content[0].user.id").value(1));
    }

    @Test
    @DisplayName("order reads degrade gracefully when user service is down")
    void orderReadsDegradeGracefullyWhenUserServiceIsDown() throws Exception {
        OrderResponse created = createDefaultOrder();
        stubUserServerError(1);
        flushUserCache();

        mockMvc.perform(get("/api/orders/" + created.id()).with(userToken(1L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.userInfoAvailable").value(false))
                .andExpect(jsonPath("$.items.length()").value(2));

        mockMvc.perform(get("/api/orders").with(userToken(1L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].user.userInfoAvailable").value(false));
    }

    @Test
    @DisplayName("get orders of an unknown user returns an empty page")
    void getOrdersByUnknownUserReturnsEmptyPage() throws Exception {
        createDefaultOrder();

        mockMvc.perform(get("/api/orders/user/999").with(adminToken(9L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    @DisplayName("orders of a user are served with degraded user info when the User Service is down")
    void ordersByUserIdDegradeWhenUserServiceIsDown() throws Exception {
        OrderResponse created = createDefaultOrder();
        stubUserServerError(1);
        flushUserCache();

        mockMvc.perform(get("/api/orders/user/1").with(adminToken(9L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(created.id().intValue()))
                .andExpect(jsonPath("$.content[0].user.id").value(1))
                .andExpect(jsonPath("$.content[0].user.userInfoAvailable").value(false));
    }

    @Test
    @DisplayName("orders of a user are served from the User Service cache on repeated reads")
    void ordersByUserIdUseUserCache() throws Exception {
        createDefaultOrder();
        flushUserCache();
        USER_SERVICE.resetRequests();

        mockMvc.perform(get("/api/orders/user/1").with(adminToken(9L))).andExpect(status().isOk());
        mockMvc.perform(get("/api/orders/user/1").with(adminToken(9L))).andExpect(status().isOk());

        USER_SERVICE.verify(1, getRequestedFor(urlEqualTo("/api/users/1")));
    }
}
