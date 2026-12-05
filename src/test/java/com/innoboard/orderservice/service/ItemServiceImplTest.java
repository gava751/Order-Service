package com.innoboard.orderservice.service;

import com.innoboard.orderservice.domain.ItemEntity;
import com.innoboard.orderservice.dto.CreateItemRequest;
import com.innoboard.orderservice.dto.ItemResponse;
import com.innoboard.orderservice.dto.UpdateItemRequest;
import com.innoboard.orderservice.exception.ItemInUseException;
import com.innoboard.orderservice.exception.ItemNotFoundException;
import com.innoboard.orderservice.mapper.ItemMapperImpl;
import com.innoboard.orderservice.repository.ItemRepository;
import com.innoboard.orderservice.repository.OrderItemRepository;
import com.innoboard.orderservice.service.impl.ItemServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("ItemServiceImpl unit tests")
class ItemServiceImplTest {

    private static final Pageable PAGEABLE = PageRequest.of(0, 20);

    @Mock
    private ItemRepository itemRepository;
    @Mock
    private OrderItemRepository orderItemRepository;

    private ItemServiceImpl itemService;

    @BeforeEach
    void setUp() {
        itemService = new ItemServiceImpl(itemRepository, orderItemRepository, new ItemMapperImpl());
    }

    private ItemEntity item(Long id, String name, String price) {
        return ItemEntity.builder()
                .id(id)
                .name(name)
                .price(new BigDecimal(price))
                .build();
    }

    @Test
    @DisplayName("create maps the request and saves a new item")
    void createMapsAndSaves() {
        when(itemRepository.save(any(ItemEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ItemResponse response = itemService.create(new CreateItemRequest("Phone", new BigDecimal("149.99")));

        ArgumentCaptor<ItemEntity> captor = ArgumentCaptor.forClass(ItemEntity.class);
        verify(itemRepository).save(captor.capture());
        assertThat(captor.getValue().getId()).isNull();
        assertThat(captor.getValue().getName()).isEqualTo("Phone");
        assertThat(captor.getValue().getPrice()).isEqualByComparingTo("149.99");
        assertThat(response.name()).isEqualTo("Phone");
        assertThat(response.price()).isEqualByComparingTo("149.99");
    }

    @Test
    @DisplayName("getById returns the item or throws ItemNotFoundException")
    void getByIdReturnsItemOrThrows() {
        when(itemRepository.findById(3L)).thenReturn(Optional.of(item(3L, "Phone", "149.99")));

        ItemResponse response = itemService.getById(3L);

        assertThat(response.id()).isEqualTo(3L);
        assertThat(response.name()).isEqualTo("Phone");

        when(itemRepository.findById(4L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> itemService.getById(4L))
                .isInstanceOf(ItemNotFoundException.class)
                .hasMessage("Item with id=4 not found");
    }

    @Test
    @DisplayName("getAll maps every item of the page")
    void getAllMapsPage() {
        when(itemRepository.findAll(PAGEABLE))
                .thenReturn(new PageImpl<>(List.of(item(1L, "Laptop", "150.00")), PAGEABLE, 1));

        var page = itemService.getAll(PAGEABLE);

        assertThat(page.getTotalElements()).isEqualTo(1);
        assertThat(page.getContent().get(0).name()).isEqualTo("Laptop");
    }

    @Nested
    @DisplayName("update")
    class Update {

        @Test
        @DisplayName("maps the request onto the existing item")
        void mapsRequestOntoEntity() {
            ItemEntity existing = item(3L, "Phone", "149.99");
            when(itemRepository.findById(3L)).thenReturn(Optional.of(existing));
            when(itemRepository.save(any(ItemEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));

            ItemResponse response = itemService.update(3L, new UpdateItemRequest("Smartphone", new BigDecimal("199.00")));

            assertThat(existing.getId()).isEqualTo(3L);
            assertThat(existing.getName()).isEqualTo("Smartphone");
            assertThat(existing.getPrice()).isEqualByComparingTo("199.00");
            assertThat(response.name()).isEqualTo("Smartphone");
        }

        @Test
        @DisplayName("unknown item throws ItemNotFoundException")
        void unknownItemThrows() {
            when(itemRepository.findById(4L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> itemService.update(4L, new UpdateItemRequest("Smartphone", BigDecimal.ONE)))
                    .isInstanceOf(ItemNotFoundException.class);

            verify(itemRepository, never()).save(any(ItemEntity.class));
        }
    }

    @Nested
    @DisplayName("delete")
    class Delete {

        @Test
        @DisplayName("unused item is deleted")
        void deletesUnusedItem() {
            when(itemRepository.existsById(3L)).thenReturn(true);
            when(orderItemRepository.existsByItemId(3L)).thenReturn(false);

            itemService.delete(3L);

            verify(itemRepository).deleteById(3L);
        }

        @Test
        @DisplayName("unknown item throws ItemNotFoundException")
        void unknownItemThrows() {
            when(itemRepository.existsById(4L)).thenReturn(false);

            assertThatThrownBy(() -> itemService.delete(4L))
                    .isInstanceOf(ItemNotFoundException.class)
                    .hasMessage("Item with id=4 not found");

            verify(itemRepository, never()).deleteById(any(Long.class));
            verifyNoInteractions(orderItemRepository);
        }

        @Test
        @DisplayName("item used in orders is kept and reported with 409")
        void itemInUseThrows() {
            when(itemRepository.existsById(3L)).thenReturn(true);
            when(orderItemRepository.existsByItemId(3L)).thenReturn(true);

            assertThatThrownBy(() -> itemService.delete(3L))
                    .isInstanceOf(ItemInUseException.class)
                    .hasMessage("Item with id=3 is used in orders and cannot be deleted");

            verify(itemRepository, never()).deleteById(any(Long.class));
        }
    }
}
