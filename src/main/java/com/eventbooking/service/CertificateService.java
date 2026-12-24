package com.eventbooking.service;

import com.eventbooking.certificate.CertificateRenderer;
import com.eventbooking.dto.CertificateDto;
import com.eventbooking.entity.ApprovalStatus;
import com.eventbooking.entity.Award;
import com.eventbooking.entity.Booking;
import com.eventbooking.entity.BookingStatus;
import com.eventbooking.entity.CertificateMode;
import com.eventbooking.entity.Event;
import com.eventbooking.entity.Status;
import com.eventbooking.entity.User;
import com.eventbooking.exception.DuplicateResourceException;
import com.eventbooking.exception.ResourceNotFoundException;
import com.eventbooking.repository.AwardRepository;
import com.eventbooking.repository.BookingRepository;
import com.eventbooking.repository.EventRepository;
import com.eventbooking.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Participation and award certificates: who can download which, the organizer's awards, the
 * all-in-one ZIP, and the public check behind /c/{code}.
 *
 * Every certificate has a 10-character public ID. A participation certificate's ID is stored on
 * the booking the first time it is issued; an award's ID is created with the award.
 */
@Service
@Slf4j
public class CertificateService {

    /** No 0/O or 1/I, so an ID read out over the phone or typed from paper comes out right. */
    static final String ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    static final int CODE_LENGTH = 10;
    private static final Pattern CODE = Pattern.compile("^[" + ALPHABET + "]{" + CODE_LENGTH + "}$");
    static final int MAX_AWARDS_PER_EVENT = 500;
    static final int MAX_CERTIFICATES_PER_ZIP = 3000;

    private final BookingRepository bookingRepository;
    private final EventRepository eventRepository;
    private final AwardRepository awardRepository;
    private final UserRepository userRepository;
    private final CertificateRenderer renderer;
    private final SecureRandom random = new SecureRandom();

    public CertificateService(BookingRepository bookingRepository, EventRepository eventRepository,
                              AwardRepository awardRepository, UserRepository userRepository) {
        this.bookingRepository = bookingRepository;
        this.eventRepository = eventRepository;
        this.awardRepository = awardRepository;
        this.userRepository = userRepository;
        this.renderer = CertificateRenderer.load();
    }

    /** A rendered certificate, ready to send. */
    public record Pdf(String fileName, byte[] bytes) {
    }

    /** One certificate's content and file name, collected inside a transaction and drawn after. */
    public record Named(String fileName, CertificateRenderer.Data data) {
    }

    // ---- Attendees -------------------------------------------------------------------------

    /** The certificates this booking has, issuing the participation ID on first use. */
    @Transactional
    public List<CertificateDto.Item> forBooking(String reference, Actor actor) {
        Booking booking = booking(reference);
        requireCanSee(booking, actor);
        LocalDateTime now = LocalDateTime.now();
        List<CertificateDto.Item> items = new ArrayList<>();
        if (CertificateRules.participation(booking, now)) {
            String code = ensureCode(booking);
            items.add(new CertificateDto.Item("participation", null, code, fileName(booking, null)));
        }
        if (CertificateRules.award(booking, now)) {
            for (Award award : awardRepository.findByBookingIdOrderByCreatedAtAscIdAsc(booking.getId())) {
                items.add(new CertificateDto.Item("award", award.getTitle(), award.getCode(),
                        fileName(booking, award.getTitle())));
            }
        }
        return items;
    }

    /** One certificate of this booking as a PDF. */
    @Transactional(readOnly = true)
    public Pdf pdf(String reference, String rawCode, Actor actor, String baseUrl) {
        Booking booking = booking(reference);
        requireCanSee(booking, actor);
        String code = normalizeCode(rawCode);
        LocalDateTime now = LocalDateTime.now();
        String host = hostName(booking.getEvent());
        if (code.equals(booking.getCertificateCode()) && CertificateRules.participation(booking, now)) {
            return new Pdf(fileName(booking, null), renderer.render(data(booking, null, code, host, baseUrl)));
        }
        Optional<Award> award = awardRepository.findByCode(code)
                .filter(a -> a.getBookingId().equals(booking.getId()));
        if (award.isPresent() && CertificateRules.award(booking, now)) {
            return new Pdf(fileName(booking, award.get().getTitle()),
                    renderer.render(data(booking, award.get().getTitle(), code, host, baseUrl)));
        }
        throw new ResourceNotFoundException("This certificate isn't available");
    }

    // ---- Public check ----------------------------------------------------------------------

    /** What /c/{code} shows; empty when there is no such certificate (or it was withdrawn). */
    @Transactional(readOnly = true)
    public Optional<CertificateDto.Verification> verify(String rawCode) {
        String code = normalizeCode(rawCode);
        if (!CODE.matcher(code).matches()) {
            return Optional.empty();
        }
        LocalDateTime now = LocalDateTime.now();
        Optional<Booking> participant = bookingRepository.findByCertificateCode(code);
        if (participant.isPresent()) {
            Booking b = participant.get();
            return CertificateRules.participation(b, now) && isLive(b.getUser())
                    ? Optional.of(verification(b, "participation", null, code)) : Optional.empty();
        }
        Optional<Award> award = awardRepository.findByCode(code);
        if (award.isEmpty()) {
            return Optional.empty();
        }
        Optional<Booking> winner = bookingRepository.findByIdWithDetails(award.get().getBookingId());
        return winner.filter(b -> CertificateRules.award(b, now) && isLive(b.getUser()))
                .map(b -> verification(b, "award", award.get().getTitle(), code));
    }

    // ---- Organizers ------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public CertificateDto.Overview overview(Long eventId, Actor actor) {
        Event event = manageableEvent(eventId, actor);
        List<Booking> confirmed = bookingRepository.findConfirmedForEvent(eventId);
        int checkedIn = (int) confirmed.stream().filter(b -> b.getCheckedInAt() != null).count();
        int eligible = switch (event.getCertificates() == null ? CertificateMode.OFF : event.getCertificates()) {
            case OFF -> 0;
            case EVERYONE -> confirmed.size();
            case CHECKED_IN -> checkedIn;
        };
        return new CertificateDto.Overview(event.getCertificates(), event.getCertificateSignatory(),
                event.getEventDate() != null && !LocalDateTime.now().isBefore(event.getEventDate()),
                eligible, confirmed.size(), checkedIn, awards(eventId, confirmed));
    }

    /**
     * Who gets certificates and who signs them. Allowed after the event too, which is when most
     * organizers think of it. Turning them off withdraws issued certificates (they stop verifying).
     */
    @Transactional
    public CertificateDto.Overview updateSettings(Long eventId, CertificateDto.Settings settings, Actor actor) {
        Event event = manageableEvent(eventId, actor);
        if (event.getStatus() == Status.CANCELLED) {
            throw new IllegalStateException("This event was cancelled");
        }
        event.setCertificates(settings.mode());
        String signatory = tidy(settings.signatory());
        event.setCertificateSignatory(signatory.isEmpty() ? null : signatory);
        eventRepository.save(event);
        return overview(eventId, actor);
    }

    @Transactional
    public CertificateDto.Award addAward(Long eventId, CertificateDto.AwardRequest request, Actor actor) {
        Event event = manageableEvent(eventId, actor);
        if (event.getCertificates() == null || event.getCertificates() == CertificateMode.OFF) {
            throw new IllegalStateException("Turn on certificates for this event first (edit the event)");
        }
        if (event.getStatus() == Status.CANCELLED) {
            throw new IllegalStateException("This event was cancelled");
        }
        if (LocalDateTime.now().isBefore(event.getEventDate())) {
            throw new IllegalStateException("You can add winners once the event has started");
        }
        String reference = request.bookingRef() == null ? "" : request.bookingRef().trim().toUpperCase(Locale.ROOT);
        Booking booking = bookingRepository.findByBookingRefWithDetails(reference)
                .filter(b -> b.getEvent().getId().equals(eventId))
                .orElseThrow(() -> new ResourceNotFoundException("No registration with that reference at this event"));
        if (booking.getStatus() != BookingStatus.CONFIRMED) {
            throw new IllegalStateException("Only confirmed registrations can get an award");
        }
        if (event.getCertificates() == CertificateMode.CHECKED_IN && booking.getCheckedInAt() == null) {
            throw new IllegalStateException(booking.getUser().getName() + " wasn't checked in at the door, and this "
                    + "event gives certificates only to people who were. Check them in first.");
        }
        String title = tidy(request.title());
        if (title.length() < 2 || title.length() > 120) {
            throw new IllegalArgumentException("Keep the award between 2 and 120 characters");
        }
        if (awardRepository.countByEventId(eventId) >= MAX_AWARDS_PER_EVENT) {
            throw new IllegalStateException("An event can have at most " + MAX_AWARDS_PER_EVENT + " awards");
        }
        if (awardRepository.existsByBookingIdAndTitle(booking.getId(), title)) {
            throw new DuplicateResourceException(booking.getUser().getName() + " already has this award");
        }
        Award saved = awardRepository.save(Award.builder()
                .eventId(eventId)
                .bookingId(booking.getId())
                .title(title)
                .code(newCode())
                .createdBy(actor.userId())
                .createdAt(LocalDateTime.now())
                .build());
        log.info("Award {} added to booking {} at event {}", saved.getId(), booking.getBookingRef(), eventId);
        return toDto(saved, booking);
    }

    @Transactional
    public void removeAward(Long eventId, Long awardId, Actor actor) {
        manageableEvent(eventId, actor);
        Award award = awardRepository.findById(awardId)
                .filter(a -> a.getEventId().equals(eventId))
                .orElseThrow(() -> new ResourceNotFoundException("Award not found"));
        awardRepository.delete(award);
    }

    /**
     * Every certificate of the event, for the organizer's ZIP. Issues missing participation IDs.
     * Returns content only, so the PDFs can be drawn and streamed after the transaction.
     */
    @Transactional
    public List<Named> allForEvent(Long eventId, Actor actor, String baseUrl) {
        Event event = manageableEvent(eventId, actor);
        LocalDateTime now = LocalDateTime.now();
        if (event.getCertificates() == null || event.getCertificates() == CertificateMode.OFF) {
            throw new IllegalStateException("Certificates are off for this event");
        }
        if (!CertificateRules.eventReady(event, now)) {
            throw new IllegalStateException("Certificates are ready once the event has started");
        }
        String host = hostName(event);
        List<Booking> confirmed = bookingRepository.findConfirmedForEvent(eventId);
        Map<Long, Booking> byId = confirmed.stream().collect(Collectors.toMap(Booking::getId, Function.identity()));
        List<Named> all = new ArrayList<>();
        Set<String> names = new LinkedHashSet<>();
        for (Booking booking : confirmed) {
            if (CertificateRules.participation(booking, now)) {
                String code = ensureCode(booking);
                all.add(new Named(unique(names, fileName(booking, null)), data(booking, null, code, host, baseUrl)));
            }
        }
        for (Award award : awardRepository.findByEventIdOrderByCreatedAtAscIdAsc(eventId)) {
            Booking booking = byId.get(award.getBookingId());
            if (booking != null && CertificateRules.award(booking, now)) {
                all.add(new Named(unique(names, fileName(booking, award.getTitle())),
                        data(booking, award.getTitle(), award.getCode(), host, baseUrl)));
            }
        }
        if (all.isEmpty()) {
            throw new IllegalStateException(event.getCertificates() == CertificateMode.CHECKED_IN
                    ? "No one has a certificate yet: only people checked in at the door get one"
                    : "No one has a certificate yet");
        }
        if (all.size() > MAX_CERTIFICATES_PER_ZIP) {
            throw new IllegalStateException("Too many certificates for one download (" + all.size() + ")");
        }
        return all;
    }

    public byte[] render(CertificateRenderer.Data data) {
        return renderer.render(data);
    }

    // ---- Helpers ---------------------------------------------------------------------------

    private Booking booking(String reference) {
        String ref = reference == null ? "" : reference.trim().toUpperCase(Locale.ROOT);
        return bookingRepository.findByBookingRefWithDetails(ref)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found: " + reference));
    }

    /** The attendee, the event's organizer, or an admin. */
    private static void requireCanSee(Booking booking, Actor actor) {
        boolean allowed = actor != null && actor.userId() != null
                && (actor.admin() || actor.userId().equals(booking.getUser().getId())
                    || actor.owns(booking.getEvent().getOrganizerId()));
        if (!allowed) {
            throw new AccessDeniedException("You can only see your own certificates");
        }
    }

    private Event manageableEvent(Long eventId, Actor actor) {
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found: " + eventId));
        if (actor == null || !(actor.admin() || actor.owns(event.getOrganizerId()))) {
            throw new AccessDeniedException("You can only manage certificates for your own events");
        }
        return event;
    }

    /** The booking's participation ID, creating it once. Safe if two requests race. */
    private String ensureCode(Booking booking) {
        if (booking.getCertificateCode() != null) {
            return booking.getCertificateCode();
        }
        String code = newCode();
        if (bookingRepository.assignCertificateCode(booking.getId(), code) == 1) {
            booking.setCertificateCode(code);
            return code;
        }
        // Someone else issued it first: use theirs.
        String existing = bookingRepository.findById(booking.getId()).map(Booking::getCertificateCode)
                .orElseThrow(() -> new IllegalStateException("Booking disappeared while issuing its certificate"));
        booking.setCertificateCode(existing);
        return existing;
    }

    String newCode() {
        for (int attempt = 0; attempt < 10; attempt++) {
            StringBuilder sb = new StringBuilder(CODE_LENGTH);
            for (int i = 0; i < CODE_LENGTH; i++) {
                sb.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
            }
            String code = sb.toString();
            if (!bookingRepository.existsByCertificateCode(code) && !awardRepository.existsByCode(code)) {
                return code;
            }
        }
        throw new IllegalStateException("Couldn't create a certificate ID");
    }

    /** "7kq2m-9xd3p " → "7KQ2M9XD3P". */
    static String normalizeCode(String raw) {
        return raw == null ? "" : raw.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    private CertificateRenderer.Data data(Booking booking, String awardTitle, String code, String host, String baseUrl) {
        Event event = booking.getEvent();
        String base = baseUrl == null ? "" : baseUrl.replaceAll("/+$", "");
        return new CertificateRenderer.Data(
                awardTitle == null ? CertificateRenderer.Kind.PARTICIPATION : CertificateRenderer.Kind.AWARD,
                booking.getUser().getName(), awardTitle, event.getName(),
                awardTitle == null ? booking.getSessionNames() : null,
                event.getVenue(), event.getCity(), event.getEventDate(), host, event.getCertificateSignatory(),
                code, base + "/c/" + code);
    }

    private CertificateDto.Verification verification(Booking booking, String kind, String title, String code) {
        Event event = booking.getEvent();
        return new CertificateDto.Verification(kind, title, booking.getUser().getName(), event.getName(),
                event.getEventDate(), event.getVenue(), event.getCity(), hostName(event), code, event.getId(),
                event.getApprovalStatus() == ApprovalStatus.APPROVED);
    }

    private String hostName(Event event) {
        if (event.getOrganizerId() == null) {
            return "Evently";
        }
        String name = userRepository.findById(event.getOrganizerId()).map(HostNames::displayName).orElse(null);
        return name == null || name.isBlank() ? "Evently" : name;
    }

    private static boolean isLive(User user) {
        return user != null && user.getEmail() != null
                && !user.getEmail().endsWith(AccountDeletionService.DELETED_EMAIL_DOMAIN);
    }

    private List<CertificateDto.Award> awards(Long eventId, List<Booking> confirmed) {
        Map<Long, Booking> byId = new HashMap<>();
        confirmed.forEach(b -> byId.put(b.getId(), b));
        List<CertificateDto.Award> out = new ArrayList<>();
        for (Award award : awardRepository.findByEventIdOrderByCreatedAtAscIdAsc(eventId)) {
            Booking booking = byId.get(award.getBookingId());
            if (booking == null) {
                booking = bookingRepository.findByIdWithDetails(award.getBookingId()).orElse(null);
            }
            if (booking != null) {
                out.add(toDto(award, booking));
            }
        }
        return out;
    }

    private static CertificateDto.Award toDto(Award award, Booking booking) {
        return new CertificateDto.Award(award.getId(), booking.getBookingRef(), booking.getUser().getName(),
                award.getTitle(), award.getCode(), award.getCreatedAt());
    }

    /** "certificate-asha-rao.pdf", "certificate-asha-rao-first-place-quiz.pdf". */
    static String fileName(Booking booking, String awardTitle) {
        // Slugs.of gives "event" when nothing Latin is left (e.g. a name in Tamil script): use the reference.
        String name = com.eventbooking.web.Slugs.of(booking.getUser().getName());
        String base = "certificate-" + ("event".equals(name) ? booking.getBookingRef().toLowerCase(Locale.ROOT) : name);
        if (awardTitle != null) {
            String award = com.eventbooking.web.Slugs.of(awardTitle);
            if (!"event".equals(award)) base += "-" + award;
        }
        return base + ".pdf";
    }

    /** Two attendees with the same name still get two files in the ZIP. */
    private static String unique(Set<String> taken, String fileName) {
        String candidate = fileName;
        int n = 2;
        while (!taken.add(candidate)) {
            candidate = fileName.replaceFirst("\\.pdf$", "-" + n++ + ".pdf");
        }
        return candidate;
    }

    private static String tidy(String s) {
        return s == null ? "" : s.trim().replaceAll("\\s+", " ");
    }
}
