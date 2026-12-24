package com.eventbooking.controller;

import com.eventbooking.dto.AdminPaymentDto;
import com.eventbooking.job.PaymentReconciliationJob;
import com.eventbooking.service.AdminPaymentService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/** Payment operations. Access is restricted to ADMIN in SecurityConfig (/api/admin/**). */
@RestController
@RequestMapping("/api/admin/payments")
@RequiredArgsConstructor
public class AdminPaymentController {

    private final AdminPaymentService adminPaymentService;
    private final PaymentReconciliationJob reconciliationJob;

    /** Payments that need a human: failed refunds, stuck refunds, amount mismatches. */
    @GetMapping("/issues")
    public List<AdminPaymentDto.Issue> issues() {
        return adminPaymentService.issues();
    }

    /** Runs reconciliation now instead of waiting for the next scheduled run. */
    @PostMapping("/reconcile")
    public PaymentReconciliationJob.Summary reconcile() {
        return reconciliationJob.reconcile();
    }

    /** Ledger of payments created between two dates (inclusive), for settling with organizers. */
    @GetMapping(value = "/ledger.csv", produces = "text/csv;charset=UTF-8")
    public ResponseEntity<String> ledger(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                         @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        if (to.isBefore(from)) {
            throw new IllegalArgumentException("'to' must not be before 'from'");
        }
        if (from.plusDays(366).isBefore(to)) {
            throw new IllegalArgumentException("Pick a range of at most one year");
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"payments-" + from + "-to-" + to + ".csv\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(adminPaymentService.ledgerCsv(from, to));
    }
}
