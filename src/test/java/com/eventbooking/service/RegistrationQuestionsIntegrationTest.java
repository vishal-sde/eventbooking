package com.eventbooking.service;

import com.eventbooking.AbstractIntegrationTest;
import com.eventbooking.dto.BookingDto;
import com.eventbooking.dto.CheckInDto;
import com.eventbooking.dto.EventDto;
import com.eventbooking.dto.RegistrationQuestion;
import com.eventbooking.dto.RegistrationQuestion.Type;
import com.eventbooking.entity.Role;
import com.eventbooking.entity.User;
import com.eventbooking.repository.BookingRepository;
import com.eventbooking.repository.EventRepository;
import com.eventbooking.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Questions on the event and answers on the booking, through the real database. */
class RegistrationQuestionsIntegrationTest extends AbstractIntegrationTest {

    @Autowired private EventService eventService;
    @Autowired private BookingService bookingService;
    @Autowired private CheckInService checkInService;
    @Autowired private EventRepository eventRepository;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private UserRepository userRepository;

    private User organizer;
    private User attendee;
    private Long eventId;

    @AfterEach
    void cleanUp() {
        bookingRepository.deleteAll();
        if (eventId != null) eventRepository.deleteById(eventId);
        if (attendee != null) userRepository.deleteById(attendee.getId());
        if (organizer != null) userRepository.deleteById(organizer.getId());
        SecurityContextHolder.clearContext();
    }

    private User user(String prefix, Role role) {
        long n = System.nanoTime();
        return userRepository.save(User.builder().name(prefix).email(prefix + n + "@test.com")
                .phone("4" + String.format("%09d", n % 1_000_000_000L)).password("x")
                .role(role).emailVerified(true).build());
    }

    @Test
    void questionsAndAnswersSurviveTheDatabase() {
        organizer = user("org", Role.ORGANIZER);
        attendee = user("guest", Role.USER);
        EventDto.Response event = eventService.create(EventDto.CreateRequest.builder()
                .name("Workshop").venue("Lab 2").eventDate(LocalDateTime.now().plusDays(3))
                .totalSeats(30).ticketPrice(BigDecimal.ZERO)
                .questions(List.of(
                        new RegistrationQuestion(null, "College", Type.SHORT_TEXT, List.of(), true),
                        new RegistrationQuestion(null, "Tracks", Type.CHECKBOXES, List.of("Web", "AI", "Design"), false)))
                .build(), Actor.admin(organizer.getId()));
        eventId = event.getId();
        List<RegistrationQuestion> saved = eventService.get(eventId, null).getQuestions();
        assertThat(saved).extracting(RegistrationQuestion::label).containsExactly("College", "Tracks");
        String college = saved.get(0).id();
        String tracks = saved.get(1).id();

        SecurityContextHolder.setContext(new SecurityContextImpl(new UsernamePasswordAuthenticationToken(
                attendee.getEmail(), null, List.of(new SimpleGrantedAuthority("ROLE_USER")))));
        bookingService.create(BookingDto.CreateRequest.builder()
                .userId(attendee.getId()).eventId(eventId).seatsRequired(1)
                .answers(Map.of(college, "COEP Pune", tracks, List.of("AI", "Web"))).build());

        CheckInDto.AttendeeList list = checkInService.attendees(eventId, Actor.of(organizer.getId()));
        assertThat(list.questions()).hasSize(2);
        assertThat(list.attendees().get(0).answers())
                .containsEntry(college, "COEP Pune")
                .containsEntry(tracks, List.of("AI", "Web"));
        assertThat(checkInService.attendeesCsv(eventId, Actor.of(organizer.getId())))
                .contains("\"College\",\"Tracks\"").contains("\"COEP Pune\",\"AI; Web\"");
    }
}
