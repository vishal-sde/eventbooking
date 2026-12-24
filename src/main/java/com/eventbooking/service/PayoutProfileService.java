package com.eventbooking.service;

import com.eventbooking.dto.SettlementDto;
import com.eventbooking.entity.PayoutMethod;
import com.eventbooking.entity.PayoutProfile;
import com.eventbooking.entity.PayoutProfileStatus;
import com.eventbooking.entity.User;
import com.eventbooking.exception.ResourceNotFoundException;
import com.eventbooking.entity.PayoutStatus;
import com.eventbooking.repository.PayoutProfileRepository;
import com.eventbooking.repository.PayoutRepository;
import com.eventbooking.repository.UserRepository;
import com.eventbooking.security.SensitiveDataCipher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Organizer payout details and their verification. An organizer can only sell paid tickets once
 * an admin has checked these details, so the platform never holds money for someone it can't pay.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PayoutProfileService {

    static final Pattern PAN = Pattern.compile("^[A-Z]{5}[0-9]{4}[A-Z]$");
    static final Pattern IFSC = Pattern.compile("^[A-Z]{4}0[A-Z0-9]{6}$");
    static final Pattern ACCOUNT = Pattern.compile("^[0-9]{9,18}$");
    static final Pattern UPI = Pattern.compile("^[a-zA-Z0-9._-]{2,256}@[a-zA-Z][a-zA-Z0-9]{1,63}$");

    private final PayoutProfileRepository profileRepository;
    private final UserRepository userRepository;
    private final SensitiveDataCipher cipher;
    private final PayoutRepository payoutRepository;

    /** Called when an organizer creates a paid event or turns a free one paid. Admins are exempt. */
    @Transactional(readOnly = true)
    public void requireCanSellTickets(Actor actor, BigDecimal price) {
        if (price == null || price.signum() <= 0 || actor == null || actor.admin()) {
            return;
        }
        if (!profileRepository.existsByUserIdAndStatus(actor.userId(), PayoutProfileStatus.VERIFIED)) {
            throw new IllegalStateException("To sell paid tickets, add your payout details in Earnings and wait for "
                    + "them to be verified. Free events don't need this.");
        }
    }

    @Transactional(readOnly = true)
    public Optional<SettlementDto.Profile> get(Long userId) {
        return profileRepository.findByUserId(userId).map(PayoutProfileService::toDto);
    }

    @Transactional
    public SettlementDto.Profile submit(Long userId, SettlementDto.ProfileRequest request) {
        if (payoutRepository.existsByOrganizerIdAndStatus(userId, PayoutStatus.PENDING)) {
            throw new IllegalStateException("A payout to your current account is being processed. "
                    + "You can change your payout details once it's done.");
        }
        String pan = request.pan().trim().toUpperCase(Locale.ROOT);
        if (!PAN.matcher(pan).matches()) {
            throw new IllegalArgumentException("PAN should look like ABCDE1234F");
        }
        PayoutProfile profile = profileRepository.findByUserId(userId).orElseGet(PayoutProfile::new);
        profile.setUserId(userId);
        profile.setLegalName(request.legalName().trim());
        profile.setPanEncrypted(cipher.encrypt(pan));
        profile.setPanMasked("XXXXXX" + pan.substring(6));
        profile.setMethod(request.method());
        if (request.method() == PayoutMethod.BANK) {
            String account = digits(request.accountNumber());
            String ifsc = request.ifsc() == null ? "" : request.ifsc().trim().toUpperCase(Locale.ROOT);
            if (!ACCOUNT.matcher(account).matches()) {
                throw new IllegalArgumentException("Bank account number should be 9 to 18 digits");
            }
            if (!IFSC.matcher(ifsc).matches()) {
                throw new IllegalArgumentException("IFSC should look like HDFC0001234");
            }
            if (request.accountHolder() == null || request.accountHolder().isBlank()) {
                throw new IllegalArgumentException("Account holder name is required");
            }
            profile.setAccountHolder(request.accountHolder().trim());
            profile.setAccountEncrypted(cipher.encrypt(account));
            profile.setAccountMasked("XXXX" + account.substring(account.length() - 4));
            profile.setIfsc(ifsc);
            profile.setUpiEncrypted(null);
            profile.setUpiMasked(null);
        } else {
            String upi = request.upiId() == null ? "" : request.upiId().trim();
            if (!UPI.matcher(upi).matches()) {
                throw new IllegalArgumentException("UPI ID should look like name@okhdfcbank");
            }
            profile.setUpiEncrypted(cipher.encrypt(upi));
            profile.setUpiMasked(maskUpi(upi));
            profile.setAccountHolder(null);
            profile.setAccountEncrypted(null);
            profile.setAccountMasked(null);
            profile.setIfsc(null);
        }
        // Any change needs a fresh check: someone with the password could redirect payouts.
        profile.setStatus(PayoutProfileStatus.PENDING_REVIEW);
        profile.setRejectionReason(null);
        profile.setReviewedAt(null);
        profile.setReviewedBy(null);
        profile.setSubmittedAt(LocalDateTime.now());
        log.info("Payout details submitted for review by user {}", userId);
        return toDto(profileRepository.save(profile));
    }

    @Transactional(readOnly = true)
    public List<SettlementDto.ProfileReview> list(PayoutProfileStatus status) {
        return profileRepository.findByStatusOrderBySubmittedAtAsc(status).stream()
                .map(p -> {
                    User user = userRepository.findById(p.getUserId()).orElse(null);
                    return new SettlementDto.ProfileReview(p.getUserId(), user == null ? null : user.getName(),
                            user == null ? null : user.getEmail(), user == null ? null : HostNames.displayName(user), toDto(p));
                })
                .toList();
    }

    @Transactional
    public SettlementDto.Profile verify(Long userId, Long adminId) {
        PayoutProfile profile = find(userId);
        profile.setStatus(PayoutProfileStatus.VERIFIED);
        profile.setRejectionReason(null);
        profile.setReviewedAt(LocalDateTime.now());
        profile.setReviewedBy(adminId);
        log.info("Payout details of user {} verified by admin {}", userId, adminId);
        return toDto(profileRepository.save(profile));
    }

    @Transactional
    public SettlementDto.Profile reject(Long userId, Long adminId, String reason) {
        PayoutProfile profile = find(userId);
        profile.setStatus(PayoutProfileStatus.REJECTED);
        profile.setRejectionReason(reason.trim());
        profile.setReviewedAt(LocalDateTime.now());
        profile.setReviewedBy(adminId);
        return toDto(profileRepository.save(profile));
    }

    /** Full, decrypted destination: only for an admin about to make the transfer. */
    @Transactional(readOnly = true)
    public SettlementDto.Destination revealDestination(Long userId, Long adminId) {
        PayoutProfile p = find(userId);
        log.info("Admin {} viewed full payout details of user {}", adminId, userId);
        return new SettlementDto.Destination(p.getLegalName(), p.getMethod().name(), p.getAccountHolder(),
                cipher.decrypt(p.getAccountEncrypted()), p.getIfsc(), cipher.decrypt(p.getUpiEncrypted()));
    }

    PayoutProfile find(Long userId) {
        return profileRepository.findByUserId(userId)
                .orElseThrow(() -> new ResourceNotFoundException("No payout details for this organizer"));
    }

    static SettlementDto.Profile toDto(PayoutProfile p) {
        return new SettlementDto.Profile(p.getLegalName(), p.getPanMasked(), p.getMethod(), p.getAccountHolder(),
                p.getAccountMasked(), p.getIfsc(), p.getUpiMasked(), p.getStatus().name(), p.getRejectionReason(),
                p.getSubmittedAt(), p.getReviewedAt());
    }

    private static String digits(String value) {
        return value == null ? "" : value.replaceAll("[\\s-]", "");
    }

    static String maskUpi(String upi) {
        int at = upi.indexOf('@');
        String name = upi.substring(0, at);
        return name.substring(0, Math.min(2, name.length())) + "XXXX" + upi.substring(at);
    }
}
