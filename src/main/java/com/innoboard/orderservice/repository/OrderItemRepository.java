package com.innoboard.orderservice.repository;

import com.innoboard.orderservice.domain.OrderItemEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface OrderItemRepository extends JpaRepository<OrderItemEntity, Long> {

    boolean existsByItemId(Long itemId);

    @Modifying
    @Query("delete from OrderItemEntity oi where oi.order.id = :orderId")
    void deleteAllByOrderId(@Param("orderId") Long orderId);
}
