package com.eventbooking.service;

import com.eventbooking.dto.EventDto;
import com.eventbooking.entity.User;
import com.eventbooking.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class HostNamesTest {

    @Mock private UserRepository userRepository;
    @InjectMocks private HostNames hostNames;

    @Test
    void usesTheHostNameThenTheOrganizersOwnName() {
        when(userRepository.findAllById(anyIterable())).thenReturn(List.of(
                user(1L, "Priya Shah", "priya@example.com", "GDG Pune"),
                user(2L, "Rohan Mehta", "rohan@example.com", "  ")));
        EventDto.Response a = event(1L), b = event(2L), c = event(1L);

        hostNames.fill(List.of(a, b, c));

        assertThat(a.getOrganizerName()).isEqualTo("GDG Pune");
        assertThat(b.getOrganizerName()).isEqualTo("Rohan Mehta");
        assertThat(c.getOrganizerName()).isEqualTo("GDG Pune");
    }

    @Test
    void deletedOrganizersAreNotNamed() {
        when(userRepository.findAllById(anyIterable())).thenReturn(List.of(
                user(3L, "Deleted user", "deleted-3@deleted.invalid", null)));
        EventDto.Response event = event(3L);

        hostNames.fill(event);

        assertThat(event.getOrganizerName()).isNull();
    }

    @Test
    void eventsWithoutAnOrganizerSkipTheLookup() {
        EventDto.Response event = event(null);

        hostNames.fill(event);

        assertThat(event.getOrganizerName()).isNull();
        verify(userRepository, never()).findAllById(anyIterable());
    }

    private static EventDto.Response event(Long organizerId) {
        return EventDto.Response.builder().id(1L).organizerId(organizerId).build();
    }

    private static User user(Long id, String name, String email, String hostName) {
        User user = User.builder().name(name).email(email).hostName(hostName).build();
        user.setId(id);
        return user;
    }
}
