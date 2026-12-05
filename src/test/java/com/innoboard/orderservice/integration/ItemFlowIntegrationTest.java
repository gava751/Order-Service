package com.innoboard.orderservice.integration;

import com.innoboard.orderservice.domain.OrderEntity;
import com.innoboard.orderservice.domain.OrderItemEntity;
import com.innoboard.orderservice.domain.OrderStatus;
import com.innoboard.orderservice.dto.ItemResponse;
import com.innoboard.orderservice.dto.UpdateItemRequest;
import com.innoboard.orderservice.repository.OrderItemRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasKey;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("Item API end-to-end with security")
class ItemFlowIntegrationTest extends IntegrationTestBase {

    @Autowired
    private OrderItemRepository orderItemRepository;

    private static String itemJson(String name, String price) {
        return "{\"name\":\"%s\",\"price\":%s}".formatted(name, price);
    }

    private ItemResponse createItem() throws Exception {
        return createItem("Phone");
    }

    private ItemResponse createItem(String name) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/items")
                        .with(adminToken(9L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(itemJson(name, "149.99")))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readValue(result.getResponse().getContentAsString(StandardCharsets.UTF_8),
                ItemResponse.class);
    }

    private void assertCreateRejected(String body, String field) throws Exception {
        mockMvc.perform(post("/api/items")
                        .with(adminToken(9L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors", hasKey(field)));
        assertThat(itemRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("ADMIN creates an item and it is persisted")
    void adminCreatesItem() throws Exception {
        ItemResponse response = createItem();

        assertThat(response.id()).isNotNull();
        assertThat(response.name()).isEqualTo("Phone");
        assertThat(response.price()).isEqualByComparingTo("149.99");
        assertThat(response.createdAt()).isNotNull();
        assertThat(response.updatedAt()).isNotNull();
        assertThat(itemRepository.findById(response.id())).isPresent();
    }

    @Test
    @DisplayName("create requires authentication")
    void createItemRequiresAuthentication() throws Exception {
        mockMvc.perform(post("/api/items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(itemJson("Phone", "149.99")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("USER cannot create, update or delete items")
    void itemWritesAreAdminOnly() throws Exception {
        ItemResponse item = createItem();

        mockMvc.perform(post("/api/items")
                        .with(userToken(1L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(itemJson("Tablet", "10.00")))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/items/" + item.id())
                        .with(userToken(1L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(itemJson("Tablet", "10.00")))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/items/" + item.id()).with(userToken(1L)))
                .andExpect(status().isForbidden());

        assertThat(itemRepository.count()).isEqualTo(1);
        assertThat(itemRepository.findById(item.id()).orElseThrow().getName()).isEqualTo("Phone");
    }

    @Test
    @DisplayName("create with blank name returns 400")
    void createRejectsBlankName() throws Exception {
        assertCreateRejected(itemJson("   ", "149.99"), "name");
    }

    @Test
    @DisplayName("create with missing name returns 400")
    void createRejectsMissingName() throws Exception {
        assertCreateRejected("{\"price\":149.99}", "name");
    }

    @Test
    @DisplayName("create with name longer than 255 characters returns 400")
    void createRejectsTooLongName() throws Exception {
        assertCreateRejected(itemJson("x".repeat(256), "149.99"), "name");
    }

    @Test
    @DisplayName("create with missing price returns 400")
    void createRejectsMissingPrice() throws Exception {
        assertCreateRejected("{\"name\":\"Phone\"}", "price");
    }

    @Test
    @DisplayName("create with zero price returns 400")
    void createRejectsZeroPrice() throws Exception {
        assertCreateRejected(itemJson("Phone", "0"), "price");
    }

    @Test
    @DisplayName("create with negative price returns 400")
    void createRejectsNegativePrice() throws Exception {
        assertCreateRejected(itemJson("Phone", "-5"), "price");
    }

    @Test
    @DisplayName("create with more than two decimal places returns 400")
    void createRejectsTooPrecisePrice() throws Exception {
        assertCreateRejected(itemJson("Phone", "10.555"), "price");
    }

    @Test
    @DisplayName("create with price beyond numeric(12,2) returns 400")
    void createRejectsTooLargePrice() throws Exception {
        assertCreateRejected(itemJson("Phone", "12345678901.00"), "price");
    }

    @Test
    @DisplayName("create with malformed body returns 400")
    void createRejectsMalformedBody() throws Exception {
        mockMvc.perform(post("/api/items")
                        .with(adminToken(9L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Malformed request body"));
    }

    @Test
    @DisplayName("USER and ADMIN get a paginated item listing sorted by name")
    void listingIsPaginatedForEveryRole() throws Exception {
        createItem("Phone");
        createItem("Laptop");

        mockMvc.perform(get("/api/items").with(userToken(1L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].name").value("Laptop"))
                .andExpect(jsonPath("$.content[1].name").value("Phone"));

        mockMvc.perform(get("/api/items").with(adminToken(9L)).param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.content.length()").value(1));

        mockMvc.perform(get("/api/items").with(userToken(1L)).param("sort", "notAField"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("get by id returns the item and 404 when missing")
    void getByIdReturnsItemOrNotFound() throws Exception {
        ItemResponse item = createItem();

        mockMvc.perform(get("/api/items/" + item.id()).with(userToken(1L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Phone"))
                .andExpect(jsonPath("$.price").value(149.99));

        mockMvc.perform(get("/api/items/999999").with(userToken(1L)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Item with id=999999 not found"));
    }

    @Test
    @DisplayName("ADMIN updates an item, unknown item gives 404")
    void adminUpdatesItem() throws Exception {
        ItemResponse item = createItem();

        mockMvc.perform(put("/api/items/" + item.id())
                        .with(adminToken(9L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new UpdateItemRequest("Smartphone", new BigDecimal("199.00")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(item.id().intValue()))
                .andExpect(jsonPath("$.name").value("Smartphone"))
                .andExpect(jsonPath("$.price").value(199.00));

        assertThat(itemRepository.findById(item.id()).orElseThrow().getName()).isEqualTo("Smartphone");

        mockMvc.perform(put("/api/items/999999")
                        .with(adminToken(9L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(itemJson("Smartphone", "199.00")))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("update with invalid body returns 400 and keeps the item unchanged")
    void updateRejectsInvalidBody() throws Exception {
        ItemResponse item = createItem();

        mockMvc.perform(put("/api/items/" + item.id())
                        .with(adminToken(9L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(itemJson("Smartphone", "-1")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors", hasKey("price")));

        assertThat(itemRepository.findById(item.id()).orElseThrow().getPrice()).isEqualByComparingTo("149.99");
    }

    @Test
    @DisplayName("ADMIN deletes an item that is not used in orders")
    void adminDeletesUnusedItem() throws Exception {
        ItemResponse item = createItem();

        mockMvc.perform(delete("/api/items/" + item.id()).with(adminToken(9L)))
                .andExpect(status().isNoContent());

        assertThat(itemRepository.findById(item.id())).isEmpty();
        mockMvc.perform(delete("/api/items/" + item.id()).with(adminToken(9L)))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("item used in an order cannot be deleted")
    void itemUsedInOrderCannotBeDeleted() throws Exception {
        ItemResponse item = createItem();
        OrderEntity order = OrderEntity.builder()
                .userId(1L)
                .status(OrderStatus.NEW)
                .totalPrice(new BigDecimal("149.99"))
                .build();
        OrderItemEntity orderItem = OrderItemEntity.builder()
                .item(itemRepository.getReferenceById(item.id()))
                .quantity(1)
                .build();
        order.addItem(orderItem);
        orderRepository.save(order);
        orderItemRepository.saveAll(order.getOrderItems());

        mockMvc.perform(delete("/api/items/" + item.id()).with(adminToken(9L)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message")
                        .value("Item with id=" + item.id() + " is used in orders and cannot be deleted"));

        assertThat(itemRepository.findById(item.id())).isPresent();
    }
}
