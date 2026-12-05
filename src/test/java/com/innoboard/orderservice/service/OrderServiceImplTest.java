package com.innoboard.orderservice.service;

import com.innoboard.orderservice.client.CachedUserClient;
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
import com.innoboard.orderservice.repository.OrderItemRepository;
import com.innoboard.orderservice.repository.OrderRepository;
import com.innoboard.orderservice.security.OrderAccessPolicy;
import com.innoboard.orderservice.service.impl.OrderServiceImpl;
import com.innoboard.orderservice.service.impl.OrderWriter;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Root;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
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
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("OrderServiceImpl unit tests")
class OrderServiceImplTest {

    private static final long CALLER_ID = 5L;
    private static final Pageable PAGEABLE = PageRequest.of(0, 10);

    @Mock
    private OrderRepository orderRepository;
    @Mock
    private ItemRepository itemRepository;
    @Mock
    private OrderItemRepository orderItemRepository;
    @Mock
    private CachedUserClient cachedUserClient;
    @Mock
    private OrderAccessPolicy orderAccess;
    @Captor
    private ArgumentCaptor<Specification<OrderEntity>> specificationCaptor;
    @Captor
    private ArgumentCaptor<OrderEntity> orderCaptor;

    private OrderServiceImpl orderService;

    @BeforeEach
    void setUp() {
        OrderMapperImpl orderMapper = new OrderMapperImpl();
        ReflectionTestUtils.setField(orderMapper, "orderItemMapper", new OrderItemMapperImpl());
        OrderWriter orderWriter = new OrderWriter(orderRepository, itemRepository, orderItemRepository,
                new OrderItemMapperImpl(), orderAccess);
        orderService = new OrderServiceImpl(orderRepository, orderWriter, cachedUserClient, orderMapper,
                orderAccess);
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

    private void assertFiltersByUserId(Specification<OrderEntity> specification, Long expectedUserId) {
        @SuppressWarnings("unchecked")
        Root<OrderEntity> root = mock(Root.class);
        CriteriaBuilder criteriaBuilder = mock(CriteriaBuilder.class);
        @SuppressWarnings("unchecked")
        Path<Object> userIdPath = mock(Path.class);
        when(root.get("userId")).thenReturn(userIdPath);

        specification.toPredicate(root, mock(CriteriaQuery.class), criteriaBuilder);

        verify(criteriaBuilder).equal(userIdPath, expectedUserId);
    }

    private void assertNotFilteredByUser(Specification<OrderEntity> specification) {
        @SuppressWarnings("unchecked")
        Root<OrderEntity> root = mock(Root.class);
        CriteriaBuilder criteriaBuilder = mock(CriteriaBuilder.class);

        specification.toPredicate(root, mock(CriteriaQuery.class), criteriaBuilder);

        verify(criteriaBuilder, times(4)).conjunction();
        assertThat(mockingDetails(criteriaBuilder).getInvocations())
                .noneMatch(invocation -> invocation.getMethod().getName().equals("equal"));
    }

    @Nested
    @DisplayName("create")
    class Create {

        @Test
        @DisplayName("uses userId of the caller, links items, computes total, no owner check")
        void savesOrderWithCallerAndComputedTotal() {
            when(orderAccess.userId()).thenReturn(CALLER_ID);
            when(itemRepository.findAllById(Set.of(1L, 2L))).thenReturn(List.of(
                    item(1L, "Phone", "100.00"),
                    item(2L, "Laptop", "50.00")));
            when(orderRepository.save(any(OrderEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
            when(cachedUserClient.getUser(CALLER_ID)).thenReturn(user(CALLER_ID));

            OrderResponse response = orderService.create(createRequest());

            verify(orderRepository).save(orderCaptor.capture());
            OrderEntity saved = orderCaptor.getValue();
            assertThat(saved.getUserId()).isEqualTo(CALLER_ID);
            assertThat(saved.getStatus()).isEqualTo(OrderStatus.NEW);
            assertThat(saved.getTotalPrice()).isEqualByComparingTo("350.00");
            assertThat(saved.getOrderItems()).hasSize(2);
            assertThat(saved.getOrderItems().get(0).getOrder()).isSameAs(saved);
            assertThat(saved.getOrderItems().get(0).getItem().getId()).isEqualTo(1L);
            assertThat(saved.getOrderItems().get(0).getQuantity()).isEqualTo(2);
            assertThat(response.user().id()).isEqualTo(CALLER_ID);
            assertThat(response.items()).hasSize(2);
        }

        @Test
        @DisplayName("repeated item ids are merged into a single line")
        void mergesRepeatedItemIds() {
            when(orderAccess.userId()).thenReturn(CALLER_ID);
            when(itemRepository.findAllById(Set.of(1L))).thenReturn(List.of(item(1L, "Phone", "100.00")));
            when(orderRepository.save(any(OrderEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
            when(cachedUserClient.getUser(CALLER_ID)).thenReturn(user(CALLER_ID));

            orderService.create(new CreateOrderRequest(List.of(itemRequest(1L, 2), itemRequest(1L, 3))));

            verify(orderRepository).save(orderCaptor.capture());
            OrderEntity saved = orderCaptor.getValue();
            assertThat(saved.getOrderItems()).hasSize(1);
            assertThat(saved.getOrderItems().get(0).getQuantity()).isEqualTo(5);
            assertThat(saved.getTotalPrice()).isEqualByComparingTo("500.00");
        }

        @Test
        @DisplayName("missing item ids throw ItemNotFoundException and nothing is saved")
        void missingItemsThrowAndNothingIsSaved() {
            when(orderAccess.userId()).thenReturn(CALLER_ID);
            when(itemRepository.findAllById(anySet())).thenReturn(List.of(item(1L, "Phone", "100.00")));

            assertThatThrownBy(() -> orderService.create(createRequest()))
                    .isInstanceOf(ItemNotFoundException.class)
                    .hasMessageContaining("[2]");

            verify(orderRepository, never()).save(any(OrderEntity.class));
        }

        @Test
        @DisplayName("user service failure degrades gracefully with userInfoAvailable=false")
        void userFailureDegradesGracefully() {
            when(orderAccess.userId()).thenReturn(CALLER_ID);
            when(itemRepository.findAllById(anySet())).thenReturn(List.of(
                    item(1L, "Phone", "100.00"), item(2L, "Laptop", "50.00")));
            when(orderRepository.save(any(OrderEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
            when(cachedUserClient.getUser(CALLER_ID)).thenThrow(new UserServiceUnavailableException());

            OrderResponse response = orderService.create(createRequest());

            assertThat(response.user().userInfoAvailable()).isFalse();
            assertThat(response.user().id()).isEqualTo(CALLER_ID);
            assertThat(response.items()).hasSize(2);
        }
    }

    @Nested
    @DisplayName("getOrder")
    class GetOrder {

        @Test
        @DisplayName("returns order enriched with user info after the access check")
        void returnsEnrichedOrderForOwner() {
            OrderEntity order = order(10L, CALLER_ID, OrderStatus.NEW);
            when(orderRepository.findWithItemsById(10L)).thenReturn(Optional.of(order));
            when(cachedUserClient.getUser(CALLER_ID)).thenReturn(user(CALLER_ID));

            OrderResponse response = orderService.getOrder(10L);

            assertThat(response.id()).isEqualTo(10L);
            assertThat(response.user().userInfoAvailable()).isTrue();
            verify(orderAccess).requireOwnerOrAdmin(order);
        }

        @Test
        @DisplayName("another user's order is denied by the access policy before user lookup")
        void foreignOrderIsDenied() {
            OrderEntity order = order(10L, 7L, OrderStatus.NEW);
            when(orderRepository.findWithItemsById(10L)).thenReturn(Optional.of(order));
            doThrow(new AccessDeniedException("denied")).when(orderAccess).requireOwnerOrAdmin(order);

            assertThatThrownBy(() -> orderService.getOrder(10L))
                    .isInstanceOf(AccessDeniedException.class);

            verifyNoInteractions(cachedUserClient);
        }

        @Test
        @DisplayName("unknown order throws OrderNotFoundException without access check or user lookup")
        void unknownOrderThrows() {
            when(orderRepository.findWithItemsById(99L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> orderService.getOrder(99L))
                    .isInstanceOf(OrderNotFoundException.class);

            verifyNoInteractions(cachedUserClient, orderAccess);
        }
    }

    @Nested
    @DisplayName("getAll")
    class GetAll {

        @Test
        @DisplayName("USER sees only own orders, user info is loaded once per unique user")
        void restrictsToOwnerFilterAndLoadsUserInfoOncePerUser() {
            OrderEntity first = order(1L, 5L, OrderStatus.NEW);
            OrderEntity second = order(2L, 5L, OrderStatus.NEW);
            when(orderAccess.ownerFilter()).thenReturn(5L);
            when(orderRepository.findAll(any(Specification.class), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(first, second), PAGEABLE, 2));
            when(orderRepository.findAllWithItemsByIdIn(anyCollection())).thenReturn(List.of(first, second));
            when(cachedUserClient.getUser(5L)).thenReturn(user(5L));

            var page = orderService.getAll(null, null, null, PAGEABLE);

            assertThat(page.getContent()).hasSize(2);
            assertThat(page.getContent().get(1).user().id()).isEqualTo(5L);
            verify(orderRepository).findAll(specificationCaptor.capture(), any(Pageable.class));
            assertFiltersByUserId(specificationCaptor.getValue(), 5L);
            verify(cachedUserClient, times(1)).getUser(anyLong());
        }

        @Test
        @DisplayName("ADMIN sees all orders")
        void adminFilterIsNotApplied() {
            OrderEntity foreign = order(1L, 7L, OrderStatus.NEW);
            when(orderAccess.ownerFilter()).thenReturn(null);
            when(orderRepository.findAll(any(Specification.class), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(foreign), PAGEABLE, 1));
            when(orderRepository.findAllWithItemsByIdIn(anyCollection())).thenReturn(List.of(foreign));
            when(cachedUserClient.getUser(7L)).thenReturn(user(7L));

            var page = orderService.getAll(null, null, null, PAGEABLE);

            assertThat(page.getContent().get(0).user().id()).isEqualTo(7L);
            verify(orderRepository).findAll(specificationCaptor.capture(), any(Pageable.class));
            assertNotFilteredByUser(specificationCaptor.getValue());
        }

        @Test
        @DisplayName("user service failure degrades gracefully")
        void userFailureDegradesGracefully() {
            OrderEntity first = order(1L, 5L, OrderStatus.NEW);
            when(orderAccess.ownerFilter()).thenReturn(5L);
            when(orderRepository.findAll(any(Specification.class), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(first), PAGEABLE, 1));
            when(orderRepository.findAllWithItemsByIdIn(anyCollection())).thenReturn(List.of(first));
            when(cachedUserClient.getUser(5L)).thenThrow(new UserServiceUnavailableException());

            var page = orderService.getAll(null, null, null, PAGEABLE);

            assertThat(page.getContent().get(0).user().userInfoAvailable()).isFalse();
        }
    }

    @Nested
    @DisplayName("getAllByUserId")
    class GetAllByUserId {

        @Test
        @DisplayName("returns paginated orders of the user with cached user info")
        void returnsPageWithUserInfo() {
            OrderEntity first = order(1L, 5L, OrderStatus.NEW);
            when(orderRepository.findAll(any(Specification.class), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(first), PAGEABLE, 1));
            when(orderRepository.findAllWithItemsByIdIn(anyCollection())).thenReturn(List.of(first));
            when(cachedUserClient.getUser(5L)).thenReturn(user(5L));

            var page = orderService.getAllByUserId(5L, PAGEABLE);

            assertThat(page.getTotalElements()).isEqualTo(1);
            assertThat(page.getContent().get(0).user().userInfoAvailable()).isTrue();
            verify(orderRepository).findAll(specificationCaptor.capture(), any(Pageable.class));
            assertFiltersByUserId(specificationCaptor.getValue(), 5L);
            verify(orderAccess, never()).ownerFilter();
        }

        @Test
        @DisplayName("user unknown to the User Service degrades to userInfoAvailable=false instead of 404")
        void unknownUserDegradesGracefully() {
            OrderEntity orphaned = order(1L, 5L, OrderStatus.NEW);
            when(orderRepository.findAll(any(Specification.class), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(orphaned), PAGEABLE, 1));
            when(orderRepository.findAllWithItemsByIdIn(anyCollection())).thenReturn(List.of(orphaned));
            when(cachedUserClient.getUser(5L)).thenThrow(new UserNotFoundException("User not found"));

            var page = orderService.getAllByUserId(5L, PAGEABLE);

            assertThat(page.getTotalElements()).isEqualTo(1);
            assertThat(page.getContent().get(0).user().userInfoAvailable()).isFalse();
            assertThat(page.getContent().get(0).user().id()).isEqualTo(5L);
        }
    }

    @Nested
    @DisplayName("update")
    class Update {

        @Test
        @DisplayName("replaces items, recalculates total and returns enriched response")
        void replacesItemsAndRecalculatesTotal() {
            OrderEntity existing = order(10L, CALLER_ID, OrderStatus.NEW);
            when(orderRepository.findById(10L)).thenReturn(Optional.of(existing));
            when(itemRepository.findAllById(anySet())).thenReturn(List.of(item(2L, "Laptop", "50.00")));
            when(orderRepository.save(any(OrderEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
            when(cachedUserClient.getUser(CALLER_ID)).thenReturn(user(CALLER_ID));

            OrderResponse response = orderService.update(10L, new UpdateOrderRequest(List.of(itemRequest(2L, 3))));

            verify(orderAccess).requireOwnerOrAdmin(existing);
            assertThat(existing.getOrderItems()).hasSize(1);
            assertThat(existing.getOrderItems().get(0).getItem().getId()).isEqualTo(2L);
            assertThat(existing.getTotalPrice()).isEqualByComparingTo("150.00");
            assertThat(response.user().id()).isEqualTo(CALLER_ID);
        }

        @Test
        @DisplayName("USER cannot modify a PAID order")
        void userCannotModifyPaidOrder() {
            when(orderRepository.findById(10L))
                    .thenReturn(Optional.of(order(10L, CALLER_ID, OrderStatus.PAID)));

            assertThatThrownBy(() -> orderService.update(10L, new UpdateOrderRequest(List.of(itemRequest(1L, 1)))))
                    .isInstanceOf(OrderNotModifiableException.class);

            verify(orderRepository, never()).save(any(OrderEntity.class));
        }

        @Test
        @DisplayName("ADMIN can modify a PAID order")
        void adminCanModifyPaidOrder() {
            when(orderRepository.findById(10L))
                    .thenReturn(Optional.of(order(10L, CALLER_ID, OrderStatus.PAID)));
            when(orderAccess.isAdmin()).thenReturn(true);
            when(itemRepository.findAllById(anySet())).thenReturn(List.of(item(2L, "Laptop", "50.00")));
            when(orderRepository.save(any(OrderEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
            when(cachedUserClient.getUser(CALLER_ID)).thenReturn(user(CALLER_ID));

            OrderResponse response = orderService.update(10L, new UpdateOrderRequest(List.of(itemRequest(2L, 3))));

            assertThat(response.status()).isEqualTo(OrderStatus.PAID);
        }

        @Test
        @DisplayName("another user's order is denied before any modification")
        void foreignOrderIsDenied() {
            OrderEntity existing = order(10L, 7L, OrderStatus.NEW);
            when(orderRepository.findById(10L)).thenReturn(Optional.of(existing));
            doThrow(new AccessDeniedException("denied")).when(orderAccess).requireOwnerOrAdmin(existing);

            assertThatThrownBy(() -> orderService.update(10L, new UpdateOrderRequest(List.of(itemRequest(1L, 1)))))
                    .isInstanceOf(AccessDeniedException.class);

            verify(orderRepository, never()).save(any(OrderEntity.class));
            verifyNoInteractions(itemRepository, cachedUserClient);
            assertThat(existing.getOrderItems()).hasSize(1);
        }

        @Test
        @DisplayName("missing item throws ItemNotFoundException before any order modification")
        void missingItemThrowsBeforeOrderModification() {
            OrderEntity existing = order(10L, CALLER_ID, OrderStatus.NEW);
            when(orderRepository.findById(10L)).thenReturn(Optional.of(existing));
            when(itemRepository.findAllById(anySet())).thenReturn(List.of(item(1L, "Phone", "100.00")));

            assertThatThrownBy(() -> orderService.update(10L, new UpdateOrderRequest(List.of(itemRequest(2L, 1)))))
                    .isInstanceOf(ItemNotFoundException.class);

            verify(orderRepository, never()).save(any(OrderEntity.class));
            assertThat(existing.getOrderItems()).hasSize(1);
        }

        @Test
        @DisplayName("unknown order throws OrderNotFoundException without saving")
        void unknownOrderThrows() {
            when(orderRepository.findById(99L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> orderService.update(99L, new UpdateOrderRequest(List.of(itemRequest(1L, 1)))))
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
            OrderEntity existing = order(10L, CALLER_ID, OrderStatus.NEW);
            when(orderRepository.findById(10L)).thenReturn(Optional.of(existing));

            orderService.delete(10L);

            verify(orderAccess).requireOwnerOrAdmin(existing);
            verify(orderRepository).delete(existing);
        }

        @Test
        @DisplayName("PAID order deletion is denied for USER and allowed for ADMIN")
        void paidOrderDeletionControlled() {
            when(orderRepository.findById(10L))
                    .thenReturn(Optional.of(order(10L, CALLER_ID, OrderStatus.PAID)));

            assertThatThrownBy(() -> orderService.delete(10L))
                    .isInstanceOf(OrderNotModifiableException.class);

            verify(orderRepository, never()).delete(any(OrderEntity.class));

            when(orderAccess.isAdmin()).thenReturn(true);
            when(orderRepository.findById(10L))
                    .thenReturn(Optional.of(order(10L, CALLER_ID, OrderStatus.PAID)));

            orderService.delete(10L);

            verify(orderRepository).delete(any(OrderEntity.class));
        }

        @Test
        @DisplayName("another user's order cannot be deleted")
        void foreignOrderIsDenied() {
            OrderEntity existing = order(10L, 7L, OrderStatus.NEW);
            when(orderRepository.findById(10L)).thenReturn(Optional.of(existing));
            doThrow(new AccessDeniedException("denied")).when(orderAccess).requireOwnerOrAdmin(existing);

            assertThatThrownBy(() -> orderService.delete(10L))
                    .isInstanceOf(AccessDeniedException.class);

            verify(orderRepository, never()).delete(any(OrderEntity.class));
        }

        @Test
        @DisplayName("unknown order throws OrderNotFoundException")
        void unknownOrderThrows() {
            when(orderRepository.findById(99L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> orderService.delete(99L))
                    .isInstanceOf(OrderNotFoundException.class);

            verify(orderRepository, never()).delete(any(OrderEntity.class));
        }
    }
}
