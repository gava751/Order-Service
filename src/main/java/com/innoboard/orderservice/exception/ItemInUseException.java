package com.innoboard.orderservice.exception;

public class ItemInUseException extends RuntimeException {

    public ItemInUseException(Long id) {
        super("Item with id=%d is used in orders and cannot be deleted".formatted(id));
    }
}
