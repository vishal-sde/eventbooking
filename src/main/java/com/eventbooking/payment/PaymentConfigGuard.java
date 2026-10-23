package com.eventbooking.payment;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("prod")
public class PaymentConfigGuard {
    public PaymentConfigGuard(@Value("${app.payments.provider}") String provider) {
        if ("fake".equalsIgnoreCase(provider)) {
            throw new IllegalStateException("app.payments.provider=fake is not allowed in the prod profile");
        }
    }
}