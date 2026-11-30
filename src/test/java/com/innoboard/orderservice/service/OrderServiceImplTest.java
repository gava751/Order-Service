package com.innoboard.orderservice.service;

import com.innoboard.orderservice.client.CachedUserClient;
import com.innoboard.orderservice.client.UserClient;
import com.innoboard.orderservice.domain.ItemEntity;
import com.innoboard.orderservice.domain.OrderEntity;
import com.innoboard.orderservice.domain.OrderItemEntity;
import com.innoboard.orderservice.domain.OrderStatus;
import com.innoboard.orderservice.dto.CreateOrderRequest;
import com.innoboard.orderservice.dto.OrderItemRequest;
import com.innoboard.orderservice.dto.OrderResponse;
import com.innoboard.orderservice.dto.UpdateOrderRequest;
import com.innoboard.orderservice.dto.UserInfoResponse;
import com.innoboard.orderservice.exception.ItemNotFoundException;
import com.innoboard.orderservice.exception.OrderNotModifiableException;
import com.innoboard.orderservice.exception.OrderNotFoundException;
import com.innoboard.orderservice.exception.UserNotFoundException;
import com.innoboard.orderservice.exception.UserServiceUnavailableException;
import com.innoboard.orderservice.mapper.OrderItemMapperImpl;
import com.innoboard.orderservice.mapper.OrderMapperImpl;
import com.innoboard.orderservice.repository.ItemRepository;
import com.innoboard.orderservice.repository.OrderRepository;
import com.innoboard.orderservice.service.impl.OrderServiceImpl;
import com.innoboard.orderservice.service.impl.OrderWriter;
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
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("OrderServiceImpl unit tests")
class OrderServiceImplTest {

    private static final Pageable PAGEABLE = PageRequest.of(0, 10);

    @Mock
    private OrderRepository orderRepository;
    @Mock
    private ItemRepository itemRepository;
    @Mock
    private CachedUserClient cachedUserClient;
    @Mock
    private UserClient userClient;

    private OrderServiceImpl orderService;

    @BeforeEach
    void setUp() {
        OrderMapperImpl orderMapper = new OrderMapperImpl();
        ReflectionTestUtils.setField(orderMapper, "orderItemMapper", new OrderItemMapperImpl());
        OrderWriter orderWriter = new OrderWriter(orderRepository, itemRepository, new OrderItemMapperImpl());
        orderService = new OrderServiceImpl(orderRepository, orderWriter, cachedUserClient,
                userClient, orderMapper);
    }

    private UserInfoResponse user(Long id) {
        return new UserInfoResponse(id, "Ivan", "Ivanov", LocalDate.of(1990, 1, 1),
                "user%s@example.com".formatted(id), true, true);
    }

    private ItemEntity item(Long id, String name, String price) {
        return ItemEntity.builder()
                .id(id)
                .name(name)
                .price(new BigDecimal(price))
                .build();
    }

    private OrderItemRequest itemRequest(Long itemId, int quantity) {
        return new OrderItemRequest(itemId, quantity);
    }

    private CreateOrderRequest createRequest() {
        return new CreateOrderRequest(List.of(itemRequest(1L, 2), itemRequest(2L, 3)));
    }

    private OrderEntity order(Long id, Long userId, OrderStatus status) {
        OrderItemEntity orderItem = OrderItemEntity.builder()
                .id(100L)
                .item(item(1L, "Phone", "100.00"))
                .quantity(2)
                .build();
        OrderEntity order = OrderEntity.builder()
                .id(id)
                .userId(userId)
                .status(status)
                .totalPrice(new BigDecimal("200.00"))
                .build();
        order.addItem(orderItem);
        return order;
    }

    @Nested
    @DisplayName("create")
    class Create {

        @Test
        @DisplayName("uses userId from JWT, links items, computes total, no user lookup")
        void savesOrderWithJwtUserAndComputedTotal() {
            when(itemRepository.findAllById(anySet())).thenReturn(List.of(
                    item(1L, "Phone", "100.00"),
                    item(2L, "Laptop", "50.00")));
            when(orderRepository.save(any(OrderEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
            when(cachedUserClient.getUser(5L)).thenReturn(user(5L));

            OrderResponse response = orderService.create(5L, createRequest());

            ArgumentCaptor<OrderEntity> captor = ArgumentCaptor.forClass(OrderEntity.class);
            verify(orderRepository).save(captor.capture());
            OrderEntity saved = captor.getValue();
            assertThat(saved.getUserId()).isEqualTo(5L);
            assertThat(saved.getStatus()).isEqualTo(OrderStatus.NEW);
            assertThat(saved.getTotalPrice()).isEqualByComparingTo("350.00");
            assertThat(saved.getOrderItems()).hasSize(2);
            assertThat(saved.getOrderItems().get(0).getOrder()).isSameAs(saved);
            assertThat(saved.getOrderItems().get(0).getItem().getId()).isEqualTo(1L);
            assertThat(saved.getOrderItems().get(0).getQuantity()).isEqualTo(2);
            assertThat(response.user().id()).isEqualTo(5L);
            assertThat(response.items()).hasSize(2);
            verifyNoInteractions(userClient);
        }

        @Test
        @DisplayName("missing item ids throw ItemNotFoundException and nothing is saved")
        void missingItemsThrowAndNothingIsSaved() {
            when(itemRepository.findAllById(anySet())).thenReturn(List.of(item(1L, "Phone", "100.00")));

            assertThatThrownBy(() -> orderService.create(5L, createRequest()))
                    .isInstanceOf(ItemNotFoundException.class);

            verify(orderRepository, never()).save(any(OrderEntity.class));
        }

        @Test
        @DisplayName("user service failure degrades gracefully with userInfoAvailable=false")
        void userFailureDegradesGracefully() {
            when(itemRepository.findAllById(anySet())).thenReturn(List.of(
                    item(1L, "Phone", "100.00"), item(2L, "Laptop", "50.00")));
            when(orderRepository.save(any(OrderEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
            when(cachedUserClient.getUser(5L)).thenThrow(new UserServiceUnavailableException());

            OrderResponse response = orderService.create(5L, createRequest());

            assertThat(response.user().userInfoAvailable()).isFalse();
            assertThat(response.user().id()).isEqualTo(5L);
            assertThat(response.items()).hasSize(2);
        }
    }

    @Nested
    @DisplayName("getOrder")
    class GetOrder {

        @Test
        @DisplayName("returns order enriched with user info for owner")
        void returnsEnrichedOrderForOwner() {
            when(orderRepository.findWithItemsById(10L)).thenReturn(Optional.of(order(10L, 5L, OrderStatus.NEW)));
            when(cachedUserClient.getUser(5L)).thenReturn(user(5L));

            OrderResponse response = orderService.getOrder(5L, false, 10L);

            assertThat(response.id()).isEqualTo(10L);
            assertThat(response.user().id()).isEqualTo(5L);
            assertThat(response.user().userInfoAvailable()).isTrue();
            verifyNoInteractions(userClient);
        }

        @Test
        @DisplayName("unknown order throws OrderNotFoundException without user lookup")
        void unknownOrderThrowsWithoutUserLookup() {
            when(orderRepository.findWithItemsById(99L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> orderService.getOrder(5L, false, 99L))
                    .isInstanceOf(OrderNotFoundException.class);

            verifyNoInteractions(cachedUserClient, userClient);
        }

        @Test
        @DisplayName("another user's order is denied for USER and allowed for ADMIN")
        void foreignOrderAccessControlled() {
            when(orderRepository.findWithItemsById(10L)).thenReturn(Optional.of(order(10L, 7L, OrderStatus.NEW)));

            assertThatThrownBy(() -> orderService.getOrder(5L, false, 10L))
                    .isInstanceOf(AccessDeniedException.class);

            when(orderRepository.findWithItemsById(10L)).thenReturn(Optional.of(order(10L, 7L, OrderStatus.NEW)));
            when(cachedUserClient.getUser(7L)).thenReturn(user(7L));

            OrderResponse response = orderService.getOrder(5L, true, 10L);

            assertThat(response.user().id()).isEqualTo(7L);
        }
    }

    @Nested
    @DisplayName("getAll")
    class GetAll {

        @Test
        @DisplayName("loads user info once per unique user id")
        void loadsUserInfoOncePerUniqueUser() {
            OrderEntity first = order(1L, 5L, OrderStatus.NEW);
            OrderEntity second = order(2L, 5L, OrderStatus.NEW);
            OrderEntity third = order(3L, 7L, OrderStatus.NEW);
            when(orderRepository.findAll(any(Specification.class), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(first, second, third), PAGEABLE, 3));
            when(orderRepository.findAllWithItemsByIdIn(anyCollection())).thenReturn(List.of(first, second, third));
            when(cachedUserClient.getUser(5L)).thenReturn(user(5L));
            when(cachedUserClient.getUser(7L)).thenReturn(user(7L));

            var page = orderService.getAll(null, null, null, PAGEABLE, 1L, true);

            assertThat(page.getContent()).hasSize(3);
            assertThat(page.getContent().get(2).user().id()).isEqualTo(7L);
            verify(cachedUserClient, times(2)).getUser(anyLong());
        }
    }

    @Nested
    @DisplayName("getAllByUserId")
    class GetAllByUserId {

        @Test
        @DisplayName("validates user first and returns paginated orders with the same user info")
        void validatesUserAndReturnsPage() {
            when(userClient.getUserById(5L)).thenReturn(user(5L));
            OrderEntity first = order(1L, 5L, OrderStatus.NEW);
            OrderEntity second = order(2L, 5L, OrderStatus.NEW);
            when(orderRepository.findAll(any(Specification.class), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(first, second), PAGEABLE, 2));
            when(orderRepository.findAllWithItemsByIdIn(anyCollection())).thenReturn(List.of(first, second));

            var page = orderService.getAllByUserId(5L, PAGEABLE);

            assertThat(page.getContent()).hasSize(2);
            assertThat(page.getTotalElements()).isEqualTo(2);
            assertThat(page.getContent().get(0).user().id()).isEqualTo(5L);
            verify(cachedUserClient, never()).getUser(anyLong());
        }

        @Test
        @DisplayName("nonexistent user propagates 404 without repository query")
        void nonexistentUserPropagatesWithoutRepositoryQuery() {
            when(userClient.getUserById(5L)).thenThrow(new UserNotFoundException("User not found"));

            assertThatThrownBy(() -> orderService.getAllByUserId(5L, PAGEABLE))
                    .isInstanceOf(UserNotFoundException.class);

            verify(orderRepository, never()).findAll(any(Specification.class), any(Pageable.class));
        }
    }

    @Nested
    @DisplayName("update")
    class Update {

        @Test
        @DisplayName("replaces items, recalculates total and returns enriched response")
        void replacesItemsAndRecalculatesTotal() {
            when(orderRepository.findWithItemsById(10L))
                    .thenReturn(Optional.of(order(10L, 5L, OrderStatus.NEW)));
            when(itemRepository.findAllById(anySet())).thenReturn(List.of(item(2L, "Laptop", "50.00")));
            when(orderRepository.save(any(OrderEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
            when(cachedUserClient.getUser(5L)).thenReturn(user(5L));

            OrderResponse response = orderService.update(5L, false, 10L,
                    new UpdateOrderRequest(List.of(itemRequest(2L, 3))));

            ArgumentCaptor<OrderEntity> captor = ArgumentCaptor.forClass(OrderEntity.class);
            verify(orderRepository).save(captor.capture());
            OrderEntity saved = captor.getValue();
            assertThat(saved.getOrderItems()).hasSize(1);
            assertThat(saved.getOrderItems().get(0).getItem().getId()).isEqualTo(2L);
            assertThat(saved.getTotalPrice()).isEqualByComparingTo("150.00");
            assertThat(response.user().id()).isEqualTo(5L);
        }

        @Test
        @DisplayName("USER cannot modify a PAID order")
        void userCannotModifyPaidOrder() {
            when(orderRepository.findWithItemsById(10L))
                    .thenReturn(Optional.of(order(10L, 5L, OrderStatus.PAID)));

            assertThatThrownBy(() -> orderService.update(5L, false, 10L,
                    new UpdateOrderRequest(List.of(itemRequest(1L, 1)))))
                    .isInstanceOf(OrderNotModifiableException.class);

            verify(orderRepository, never()).save(any(OrderEntity.class));
        }

        @Test
        @DisplayName("ADMIN can modify a PAID order")
        void adminCanModifyPaidOrder() {
            when(orderRepository.findWithItemsById(10L))
                    .thenReturn(Optional.of(order(10L, 5L, OrderStatus.PAID)));
            when(itemRepository.findAllById(anySet())).thenReturn(List.of(item(2L, "Laptop", "50.00")));
            when(orderRepository.save(any(OrderEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
            when(cachedUserClient.getUser(5L)).thenReturn(user(5L));

            OrderResponse response = orderService.update(5L, true, 10L,
                    new UpdateOrderRequest(List.of(itemRequest(2L, 3))));

            assertThat(response.status()).isEqualTo(OrderStatus.PAID);
        }

        @Test
        @DisplayName("missing item throws ItemNotFoundException before any order modification")
        void missingItemThrowsBeforeOrderModification() {
            OrderEntity existing = order(10L, 5L, OrderStatus.NEW);
            when(orderRepository.findWithItemsById(10L)).thenReturn(Optional.of(existing));
            when(itemRepository.findAllById(anySet())).thenReturn(List.of(item(1L, "Phone", "100.00")));

            assertThatThrownBy(() -> orderService.update(5L, false, 10L,
                    new UpdateOrderRequest(List.of(itemRequest(2L, 1)))))
                    .isInstanceOf(ItemNotFoundException.class);

            verify(orderRepository, never()).save(any(OrderEntity.class));
            assertThat(existing.getOrderItems()).hasSize(1);
        }

        @Test
        @DisplayName("unknown order throws OrderNotFoundException without saving")
        void unknownOrderThrowsWithoutSaving() {
            when(orderRepository.findWithItemsById(99L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> orderService.update(5L, false, 99L,
                    new UpdateOrderRequest(List.of(itemRequest(1L, 1)))))
                    .isInstanceOf(OrderNotFoundException.class);

            verify(orderRepository, never()).save(any(OrderEntity.class));
        }
    }

    @Nested
    @DisplayName("delete")
    class Delete {

        @Test
        @DisplayName("NEW order is deleted for USER")
        void deletesNewOrderForUser() {
            OrderEntity existing = order(10L, 5L, OrderStatus.NEW);
            when(orderRepository.findWithItemsById(10L)).thenReturn(Optional.of(existing));

            orderService.delete(5L, false, 10L);

            verify(orderRepository).delete(existing);
        }

        @Test
        @DisplayName("PAID order deletion is denied for USER and allowed for ADMIN")
        void paidOrderDeletionControlled() {
            when(orderRepository.findWithItemsById(10L))
                    .thenReturn(Optional.of(order(10L, 5L, OrderStatus.PAID)));

            assertThatThrownBy(() -> orderService.delete(5L, false, 10L))
                    .isInstanceOf(OrderNotModifiableException.class);

            verify(orderRepository, never()).delete(any(OrderEntity.class));

            when(orderRepository.findWithItemsById(10L))
                    .thenReturn(Optional.of(order(10L, 5L, OrderStatus.PAID)));

            orderService.delete(5L, true, 10L);

            verify(orderRepository).delete(any(OrderEntity.class));
        }

        @Test
        @DisplayName("unknown order throws OrderNotFoundException")
        void unknownOrderThrows() {
            when(orderRepository.findWithItemsById(99L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> orderService.delete(5L, false, 99L))
                    .isInstanceOf(OrderNotFoundException.class);

            verify(orderRepository, never()).delete(any(OrderEntity.class));
        }
    }
}
