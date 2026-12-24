package com.eventbooking.service;

import com.eventbooking.dto.AdminPaymentDto;
import com.eventbooking.entity.Booking;
import com.eventbooking.entity.Payment;
import com.eventbooking.entity.PaymentStatus;
import com.eventbooking.entity.User;
import com.eventbooking.repository.BookingRepository;
import com.eventbooking.repository.PaymentRepository;
import com.eventbooking.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Admin views over payments: what needs attention, and a ledger for settling with organizers. */
@Service
@RequiredArgsConstructor
public class AdminPaymentService {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final PaymentRepository paymentRepository;
    private final BookingRepository bookingRepository;
    private final UserRepository userRepository;

    /**
     * REFUND_FAILED: we owe the attendee money and the automatic retries haven't worked.
     * REFUND_PENDING for a long time and FAILED amount mismatches also need a human.
     */
    @Transactional(readOnly = true)
    public List<AdminPaymentDto.Issue> issues() {
        List<Payment> payments = paymentRepository.findByStatusInOrderByUpdatedAtDesc(
                Set.of(PaymentStatus.REFUND_FAILED, PaymentStatus.REFUND_PENDING, PaymentStatus.FAILED));
        Map<Long, Booking> bookings = bookingsFor(payments);
        return payments.stream()
                .filter(p -> p.getStatus() != PaymentStatus.FAILED
                        || (p.getFailureReason() != null && p.getFailureReason().startsWith("AMOUNT_MISMATCH")))
                .map(p -> {
                    Booking b = bookings.get(p.getBookingId());
                    return new AdminPaymentDto.Issue(p.getId(), b == null ? null : b.getBookingRef(),
                            b == null ? null : b.getEvent().getName(), b == null ? null : b.getUser().getEmail(),
                            p.getStatus().name(), p.getAmount(), p.getCurrency(), p.getProviderPaymentId(),
                            p.getProviderOrderId(), p.getFailureReason(), p.getUpdatedAt());
                })
                .toList();
    }

    /**
     * Every payment created in [from, to], one row each, with the organizer it belongs to.
     * Used to pay organizers their share by hand until automatic split settlement exists.
     */
    @Transactional(readOnly = true)
    public String ledgerCsv(LocalDate from, LocalDate to) {
        List<Payment> payments = paymentRepository.findByCreatedAtBetweenOrderByCreatedAtAsc(
                from.atStartOfDay(), to.plusDays(1).atStartOfDay().minusNanos(1));
        Map<Long, Booking> bookings = bookingsFor(payments);
        Set<Long> organizerIds = bookings.values().stream()
                .map(b -> b.getEvent().getOrganizerId()).filter(java.util.Objects::nonNull).collect(Collectors.toSet());
        Map<Long, User> organizers = userRepository.findAllById(organizerIds).stream()
                .collect(Collectors.toMap(User::getId, Function.identity()));

        StringBuilder csv = new StringBuilder("\uFEFF");
        csv.append("Created,Status,Amount,Currency,Booking ref,Event,Event date,Organizer,Organizer email,"
                + "Attendee email,Provider,Provider order,Provider payment,Note\r\n");
        for (Payment p : payments) {
            Booking b = bookings.get(p.getBookingId());
            User organizer = b == null ? null : organizers.get(b.getEvent().getOrganizerId());
            csv.append(String.join(",",
                    CheckInService.csvCell(p.getCreatedAt().format(STAMP)),
                    CheckInService.csvCell(p.getStatus().name()),
                    CheckInService.csvCell(p.getAmount().toPlainString()),
                    CheckInService.csvCell(p.getCurrency()),
                    CheckInService.csvCell(b == null ? "" : b.getBookingRef()),
                    CheckInService.csvCell(b == null ? "" : b.getEvent().getName()),
                    CheckInService.csvCell(b == null ? "" : b.getEvent().getEventDate().format(STAMP)),
                    CheckInService.csvCell(organizer == null ? "" : HostNames.displayName(organizer)),
                    CheckInService.csvCell(organizer == null ? "" : organizer.getEmail()),
                    CheckInService.csvCell(b == null ? "" : b.getUser().getEmail()),
                    CheckInService.csvCell(p.getProvider()),
                    CheckInService.csvCell(p.getProviderOrderId()),
                    CheckInService.csvCell(p.getProviderPaymentId()),
                    CheckInService.csvCell(p.getFailureReason())))
               .append("\r\n");
        }
        return csv.toString();
    }

    private Map<Long, Booking> bookingsFor(List<Payment> payments) {
        Set<Long> ids = payments.stream().map(Payment::getBookingId).collect(Collectors.toSet());
        if (ids.isEmpty()) return Map.of();
        return bookingRepository.findAllByIdWithDetails(ids).stream()
                .collect(Collectors.toMap(Booking::getId, Function.identity()));
    }
}
