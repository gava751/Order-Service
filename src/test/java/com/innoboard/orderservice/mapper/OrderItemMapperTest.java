package com.innoboard.orderservice.mapper;

import com.innoboard.orderservice.domain.OrderItemEntity;
import com.innoboard.orderservice.dto.OrderItemRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("OrderItemMapper null-handling branches")
class OrderItemMapperTest {

    private final OrderItemMapperImpl mapper = new OrderItemMapperImpl();

    @Test
    @DisplayName("toEntity maps null quantity and null item reference")
    void toEntityHandlesNulls() {
        OrderItemEntity entity = mapper.toEntity(new OrderItemRequest(null, null));

        assertThat(entity.getId()).isNull();
        assertThat(entity.getItem()).isNull();
        assertThat(entity.getQuantity()).isNull();
    }

    @Test
    @DisplayName("toEntity maps quantity")
    void toEntityMapsQuantity() {
        OrderItemEntity entity = mapper.toEntity(new OrderItemRequest(5L, 3));

        assertThat(entity.getQuantity()).isEqualTo(3);
        assertThat(entity.getItem()).isNull();
    }

    @Test
    @DisplayName("toResponse handles null item")
    void toResponseHandlesNullItem() {
        OrderItemEntity entity = mapper.toEntity(new OrderItemRequest(null, null));

        com.innoboard.orderservice.dto.OrderItemResponse response = mapper.toResponse(entity);

        assertThat(response.itemId()).isNull();
        assertThat(response.itemName()).isNull();
        assertThat(response.price()).isNull();
    }
}
