package com.eventbooking.exception;

public class PaymentAfterExpiryException extends RuntimeException{
    public PaymentAfterExpiryException(String message){
        super(message);
    }
}
