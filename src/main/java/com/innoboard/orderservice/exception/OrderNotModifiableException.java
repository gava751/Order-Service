package com.innoboard.orderservice.exception;

public class OrderNotModifiableException extends RuntimeException {

    public OrderNotModifiableException(Long orderId, String status) {
        super("Order " + orderId + " in status " + status + " cannot be modified");
    }
}
