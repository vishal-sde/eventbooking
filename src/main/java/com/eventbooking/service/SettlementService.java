package com.eventbooking.service;

import com.eventbooking.dto.SettlementDto;
import com.eventbooking.entity.*;
import com.eventbooking.exception.ResourceNotFoundException;
import com.eventbooking.repository.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Organizer balances, payouts and settlement reports, all computed from the earnings ledger.
 *
 * <p>An earning is <b>payable</b> once its event has ended and the hold period has passed (so
 * refunds for that event are settled first), or straight away if the event was cancelled (its
 * sales and reversals net out to the non-refundable gateway fees, which the organizer bears).
 * Payouts take every payable, unclaimed earning of one organizer; the claim is atomic, so two
 * payouts can never include the same earning.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SettlementService {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);

    private final OrganizerEarningRepository earningRepository;
    private final PayoutRepository payoutRepository;
    private final PayoutProfileRepository profileRepository;
    private final PayoutProfileService profileService;
    private final EventRepository eventRepository;
    private final UserRepository userRepository;
    private final SettlementLedger ledger;
    private final com.eventbooking.security.SensitiveDataCipher cipher;
    private final tools.jackson.databind.ObjectMapper objectMapper;

    @Value("${app.payments.currency:INR}")
    private String currency;

    // ── organizer view ───────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public SettlementDto.Summary organizerSummary(Long organizerId) {
        List<OrganizerEarning> entries = earningRepository.findByOrganizerIdOrderByCreatedAtAsc(organizerId);
        Map<Long, Event> events = eventsFor(entries);
        List<Payout> payouts = payoutRepository.findByOrganizerIdOrderByCreatedAtDesc(organizerId);
        LocalDateTime now = LocalDateTime.now();
        int hold = ledger.holdDaysFor(organizerId);

        Map<Long, List<OrganizerEarning>> byEvent = entries.stream()
                .collect(Collectors.groupingBy(OrganizerEarning::getEventId, LinkedHashMap::new, Collectors.toList()));
        List<SettlementDto.EventLine> lines = byEvent.entrySet().stream()
                .map(e -> {
                    Event event = events.get(e.getKey());
                    List<OrganizerEarning> list = e.getValue();
                    int paidBookings = (int) (list.stream().filter(x -> x.getType() == EarningType.SALE).count()
                            - list.stream().filter(x -> x.getType() == EarningType.REVERSAL).count());
                    return new SettlementDto.EventLine(e.getKey(), event == null ? "Event " + e.getKey() : event.getName(),
                            event == null ? null : event.getEventDate(), event == null ? null : event.getStatus().name(),
                            paidBookings, sum(list, OrganizerEarning::getGross), sum(list, OrganizerEarning::getGatewayFee),
                            sum(list, OrganizerEarning::getCommission), sum(list, OrganizerEarning::getNet),
                            payableFrom(list, event, hold));
                })
                .sorted(Comparator.comparing(SettlementDto.EventLine::eventDate,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();

        return new SettlementDto.Summary(currency, ledger.commissionBpsFor(organizerId) / 100.0, hold,
                profileService.get(organizerId).orElse(null),
                totals(entries, events, payouts, now, hold), lines, payouts.stream().map(SettlementService::line).toList());
    }

    @Transactional(readOnly = true)
    public String organizerCsv(Long organizerId) {
        List<OrganizerEarning> entries = earningRepository.findByOrganizerIdOrderByCreatedAtAsc(organizerId);
        return entriesCsv(entries, eventsFor(entries));
    }

    // ── admin view ───────────────────────────────────────────────────────────

    /** Everyone with earnings or payout details, with what they can be paid right now. */
    @Transactional(readOnly = true)
    public List<SettlementDto.Balance> balances() {
        List<OrganizerEarning> all = earningRepository.findAll();
        Map<Long, Event> events = eventsFor(all);
        Map<Long, List<OrganizerEarning>> byOrganizer = all.stream()
                .collect(Collectors.groupingBy(OrganizerEarning::getOrganizerId));
        Map<Long, PayoutProfile> profiles = profileRepository.findAll().stream()
                .collect(Collectors.toMap(PayoutProfile::getUserId, Function.identity()));
        Map<Long, List<Payout>> payouts = payoutRepository.findAll().stream()
                .collect(Collectors.groupingBy(Payout::getOrganizerId));
        Set<Long> ids = new TreeSet<>(byOrganizer.keySet());
        ids.addAll(profiles.keySet());
        Map<Long, User> users = userRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(User::getId, Function.identity()));
        LocalDateTime now = LocalDateTime.now();

        return ids.stream().map(id -> {
                    User user = users.get(id);
                    SettlementDto.Totals t = totals(byOrganizer.getOrDefault(id, List.of()), events,
                            payouts.getOrDefault(id, List.of()), now, ledger.holdDaysFor(id));
                    PayoutProfile profile = profiles.get(id);
                    int bps = user != null && user.getCommissionBps() != null ? user.getCommissionBps() : ledger.defaultCommissionBps();
                    return new SettlementDto.Balance(id, user == null ? null : user.getName(),
                            user == null ? null : user.getEmail(), user == null ? null : HostNames.displayName(user),
                            profile == null ? "NONE" : profile.getStatus().name(), bps / 100.0,
                            user != null && user.getCommissionBps() != null,
                            t.available(), t.pending(), t.inPayout(), t.paidOut());
                })
                .sorted(Comparator.comparing(SettlementDto.Balance::available).reversed())
                .toList();
    }

    /** Puts every payable, unclaimed earning of this organizer into one new PENDING payout. */
    @Transactional
    public SettlementDto.PayoutLine createPayout(Long organizerId, Long adminId, String notes) {
        PayoutProfile profile = profileRepository.findByUserId(organizerId)
                .orElseThrow(() -> new IllegalStateException("This organizer hasn't added payout details yet"));
        if (profile.getStatus() != PayoutProfileStatus.VERIFIED) {
            throw new IllegalStateException("Verify this organizer's payout details before paying them");
        }
        List<OrganizerEarning> open = earningRepository.findByOrganizerIdAndPayoutIdIsNull(organizerId);
        Map<Long, Event> events = eventsFor(open);
        LocalDateTime now = LocalDateTime.now();
        int hold = ledger.holdDaysFor(organizerId);
        List<OrganizerEarning> payable = open.stream().filter(e -> isPayable(e, events.get(e.getEventId()), now, hold)).toList();
        BigDecimal amount = sum(payable, OrganizerEarning::getNet);
        if (payable.isEmpty() || amount.signum() <= 0) {
            throw new IllegalStateException("Nothing to pay yet: payable balance is " + amount + " " + currency);
        }
        Payout payout = payoutRepository.save(Payout.builder()
                .organizerId(organizerId)
                .amount(amount)
                .currency(currency)
                .entryCount(payable.size())
                .status(PayoutStatus.PENDING)
                .destinationMasked(profile.destinationMasked())
                // The verified account as of now: later edits to the profile can't redirect this payout.
                .destinationEncrypted(cipher.encrypt(objectMapper.writeValueAsString(
                        profileService.revealDestination(organizerId, adminId))))
                .notes(blankToNull(notes))
                .createdBy(adminId)
                .createdAt(now)
                .build());
        List<Long> ids = payable.stream().map(OrganizerEarning::getId).toList();
        if (earningRepository.claim(payout.getId(), ids) != ids.size()) {
            // Another payout took some of these in the meantime: roll everything back.
            throw new IllegalStateException("Another payout was just created for this organizer. Refresh and try again.");
        }
        log.info("Payout {} created for organizer {}: {} {} over {} entries", payout.getId(), organizerId,
                amount, currency, ids.size());
        return line(payout);
    }

    @Transactional
    public SettlementDto.PayoutLine markPaid(Long payoutId, String reference, String notes) {
        if (payoutRepository.markPaid(payoutId, reference.trim(), blankToNull(notes), LocalDateTime.now()) == 0) {
            throw new IllegalStateException("Only a pending payout can be marked as paid");
        }
        log.info("Payout {} marked paid, reference {}", payoutId, reference.trim());
        return line(findPayout(payoutId));
    }

    /** Cancels a payout that wasn't sent; its earnings become payable again. */
    @Transactional
    public SettlementDto.PayoutLine cancelPayout(Long payoutId) {
        if (payoutRepository.markCancelled(payoutId, LocalDateTime.now()) == 0) {
            throw new IllegalStateException("Only a pending payout can be cancelled");
        }
        earningRepository.release(payoutId);
        return line(findPayout(payoutId));
    }

    @Transactional(readOnly = true)
    public List<SettlementDto.PayoutLine> payouts(PayoutStatus status) {
        List<Payout> list = status == null ? payoutRepository.findAllByOrderByCreatedAtDesc()
                : payoutRepository.findByStatusOrderByCreatedAtDesc(status);
        return list.stream().map(SettlementService::line).toList();
    }

    /** Includes the full bank details: only for the admin making the transfer. */
    @Transactional(readOnly = true)
    public SettlementDto.PayoutDetail payoutDetail(Long payoutId, Long adminId) {
        Payout payout = findPayout(payoutId);
        User organizer = userRepository.findById(payout.getOrganizerId()).orElse(null);
        SettlementDto.Destination destination = null;
        if (payout.getStatus() == PayoutStatus.PENDING) {
            if (payout.getDestinationEncrypted() == null) {
                // Created before snapshots existed: there is no verified copy to show.
                throw new IllegalStateException("This payout has no saved bank details. Cancel it and create a new one.");
            }
            destination = objectMapper.readValue(cipher.decrypt(payout.getDestinationEncrypted()),
                    SettlementDto.Destination.class);
            log.info("Admin {} viewed the bank details of payout {}", adminId, payoutId);
        }
        return new SettlementDto.PayoutDetail(line(payout), payout.getOrganizerId(),
                organizer == null ? null : HostNames.displayName(organizer), organizer == null ? null : organizer.getEmail(),
                payout.getNotes(), destination);
    }

    @Transactional(readOnly = true)
    public String payoutCsv(Long payoutId) {
        findPayout(payoutId);
        List<OrganizerEarning> entries = earningRepository.findByPayoutIdOrderByCreatedAtAsc(payoutId);
        return entriesCsv(entries, eventsFor(entries));
    }

    @Transactional
    public double setCommission(Long organizerId, Double percent) {
        User user = userRepository.findById(organizerId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + organizerId));
        if (percent == null) {
            user.setCommissionBps(null);
        } else {
            if (percent < 0 || percent > 50) {
                throw new IllegalArgumentException("Commission must be between 0% and 50%");
            }
            user.setCommissionBps((int) Math.round(percent * 100));
        }
        userRepository.save(user);
        return ledger.commissionBpsFor(organizerId) / 100.0;
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private SettlementDto.Totals totals(List<OrganizerEarning> entries, Map<Long, Event> events,
                                        List<Payout> payouts, LocalDateTime now, int hold) {
        Map<Long, PayoutStatus> payoutStatus = payouts.stream()
                .collect(Collectors.toMap(Payout::getId, Payout::getStatus));
        List<OrganizerEarning> open = entries.stream().filter(e -> e.getPayoutId() == null).toList();
        List<OrganizerEarning> inPayout = entries.stream()
                .filter(e -> e.getPayoutId() != null && payoutStatus.get(e.getPayoutId()) == PayoutStatus.PENDING).toList();
        List<OrganizerEarning> paid = entries.stream()
                .filter(e -> e.getPayoutId() != null && payoutStatus.get(e.getPayoutId()) == PayoutStatus.PAID).toList();
        return new SettlementDto.Totals(
                sum(entries, OrganizerEarning::getGross), sum(entries, OrganizerEarning::getGatewayFee),
                sum(entries, OrganizerEarning::getCommission), sum(entries, OrganizerEarning::getNet),
                sum(open.stream().filter(e -> isPayable(e, events.get(e.getEventId()), now, hold)).toList(), OrganizerEarning::getNet),
                sum(open.stream().filter(e -> !isPayable(e, events.get(e.getEventId()), now, hold)).toList(), OrganizerEarning::getNet),
                sum(inPayout, OrganizerEarning::getNet), sum(paid, OrganizerEarning::getNet));
    }

    /**
     * A reversal always counts at once. A sale waits for the LATER of: the date fixed when it was
     * sold (moving the event earlier doesn't help) and the current event date plus the hold
     * (postponing the event postpones the money). A cancelled event has been refunded: settled now.
     */
    static boolean isPayable(OrganizerEarning e, Event event, LocalDateTime now, int hold) {
        if (e.getType() == EarningType.REVERSAL) return true;
        if (event == null) return false;
        if (event.getStatus() == Status.CANCELLED) return true;
        return !now.isBefore(payableAt(e, event, hold));
    }

    private static LocalDateTime payableAt(OrganizerEarning e, Event event, int hold) {
        LocalDateTime byEvent = event.getEventDate().plusDays(hold);
        return e.getPayableAfter() != null && e.getPayableAfter().isAfter(byEvent) ? e.getPayableAfter() : byEvent;
    }

    private static LocalDateTime payableFrom(List<OrganizerEarning> entries, Event event, int hold) {
        if (event == null || event.getStatus() == Status.CANCELLED) return null;
        return entries.stream().filter(e -> e.getType() == EarningType.SALE)
                .map(e -> payableAt(e, event, hold)).max(Comparator.naturalOrder())
                .orElse(event.getEventDate().plusDays(hold));
    }

    private Map<Long, Event> eventsFor(Collection<OrganizerEarning> entries) {
        Set<Long> ids = entries.stream().map(OrganizerEarning::getEventId).collect(Collectors.toSet());
        if (ids.isEmpty()) return Map.of();
        return eventRepository.findAllById(ids).stream().collect(Collectors.toMap(Event::getId, Function.identity()));
    }

    private String entriesCsv(List<OrganizerEarning> entries, Map<Long, Event> events) {
        StringBuilder csv = new StringBuilder("\uFEFF");
        csv.append("Date,Type,Event,Event date,Booking id,Gross,Gateway fee,Commission,Commission %,Net,Currency,Payout id\r\n");
        for (OrganizerEarning e : entries) {
            Event event = events.get(e.getEventId());
            csv.append(String.join(",",
                    CheckInService.csvCell(e.getCreatedAt().format(STAMP)),
                    CheckInService.csvCell(e.getType().name()),
                    CheckInService.csvCell(event == null ? "" : event.getName()),
                    CheckInService.csvCell(event == null ? "" : event.getEventDate().format(STAMP)),
                    CheckInService.csvCell(String.valueOf(e.getBookingId())),
                    CheckInService.csvCell(e.getGross().toPlainString()),
                    CheckInService.csvCell(e.getGatewayFee().toPlainString()),
                    CheckInService.csvCell(e.getCommission().toPlainString()),
                    CheckInService.csvCell(String.valueOf(e.getCommissionBps() / 100.0)),
                    CheckInService.csvCell(e.getNet().toPlainString()),
                    CheckInService.csvCell(e.getCurrency()),
                    CheckInService.csvCell(e.getPayoutId() == null ? "" : String.valueOf(e.getPayoutId()))))
               .append("\r\n");
        }
        return csv.toString();
    }

    private Payout findPayout(Long id) {
        return payoutRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Payout not found: " + id));
    }

    static SettlementDto.PayoutLine line(Payout p) {
        return new SettlementDto.PayoutLine(p.getId(), p.getAmount(), p.getCurrency(), p.getEntryCount(),
                p.getStatus().name(), p.getDestinationMasked(), p.getReference(), p.getCreatedAt(), p.getPaidAt());
    }

    private static BigDecimal sum(Collection<OrganizerEarning> entries, Function<OrganizerEarning, BigDecimal> field) {
        return entries.stream().map(field).reduce(ZERO, BigDecimal::add);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
