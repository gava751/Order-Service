package com.innoboard.orderservice.exception;

public class ItemNotFoundException extends RuntimeException {

    public ItemNotFoundException(Long id) {
        super("Item with id=%d not found".formatted(id));
    }

    public ItemNotFoundException(String message) {
        super(message);
    }
}
