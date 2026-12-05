package com.innoboard.orderservice.kafka;

public class PaymentEventRejectedException extends RuntimeException {

    public PaymentEventRejectedException(String message) {
        super(message);
    }

    public PaymentEventRejectedException(String message, Throwable cause) {
        super(message, cause);
    }
}
