package com.eventbooking.exception;

/** The password was right but this account also needs a code from an authenticator app. */
public class SecondFactorRequiredException extends RuntimeException {
    public SecondFactorRequiredException(String message) {
        super(message);
    }
}
