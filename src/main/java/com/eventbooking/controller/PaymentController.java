package com.eventbooking.controller;

import com.eventbooking.dto.BookingDto;
import com.eventbooking.dto.PaymentDto;
import com.eventbooking.service.PaymentService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/bookings/{reference}/payment")
@RequiredArgsConstructor
public class PaymentController {

    private final PaymentService paymentService;

    @PostMapping
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<PaymentDto.OrderResponse> createOrder(@PathVariable String reference) {
        return ResponseEntity.ok(paymentService.createOrder(reference));
    }

    @PostMapping("/verify")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<BookingDto.Response> verify(@PathVariable String reference,
                                                      @Valid @RequestBody PaymentDto.VerifyRequest request) {
        return ResponseEntity.ok(paymentService.verify(reference, request));
    }
}