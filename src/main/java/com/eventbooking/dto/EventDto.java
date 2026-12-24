package com.eventbooking.dto;

import com.eventbooking.entity.ApprovalStatus;
import com.eventbooking.entity.Category;
import com.eventbooking.entity.CertificateMode;
import com.eventbooking.entity.Event;
import com.eventbooking.entity.Status;
import jakarta.validation.constraints.*;
import lombok.*;

import java.util.List;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public class EventDto {
    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class CreateRequest {

        @NotBlank(message = "Event name is required")
        private String name;

        @NotBlank(message = "Venue is required")
        private String venue;

        private String city;

        @NotNull(message = "Event date is required")
        @Future(message = "Event date must be in future")
        private LocalDateTime eventDate;

        @NotNull(message = "Number of seats required")
        @Min(value = 1,message = "At least 1 seat is required")
        @Max(value = 10000,message = "Cannot exceed 10000 seats")
        private Integer totalSeats;

        @NotNull(message = "Ticket price is required")
        @DecimalMin(value = "0.00",message = "Price cannot be negative")
        @Digits(integer = 10,fraction = 2,message = "Price must have at most 2 decimal places")
        private BigDecimal ticketPrice;

        private Category category;

        @Size(max = 500, message = "Image URL is too long")
        // Uploaded posters only: an outside link lets its owner log every visitor and swap the
        // picture after the event was approved.
        @Pattern(regexp = "^/media/[0-9]{1,18}$", message = "Upload the poster image instead of linking to it")
        private String imageUrl;

        @Size(max = 4000, message = "Description is too long")
        private String description;

        /** Shortlisting: registrations wait for approval. Free events only for now. */
        private Boolean requiresApproval;

        /** Optional: no registrations after this time. Must be before the event starts. */
        private LocalDateTime registrationDeadline;

        /** Registration form. On update, leaving it out keeps the current questions; [] removes them. */
        @jakarta.validation.Valid
        @Size(max = 10, message = "An event can have at most 10 questions")
        private List<com.eventbooking.dto.RegistrationQuestion> questions;

        /**
         * Sub-events of a fest, each with its own seats and price. Leave out for a single event.
         * On update, leaving it out keeps the current ones; [] removes them all (if none has bookings).
         */
        @jakarta.validation.Valid
        @Size(max = 20, message = "An event can have at most 20 sub-events")
        private List<SubEventDto.Request> subEvents;

        /** Who gets a participation certificate: OFF, EVERYONE or CHECKED_IN. Left out: OFF (create), unchanged (update). */
        private CertificateMode certificates;

        /** Name printed under the signature line, e.g. "Dr. R. Kumar, Convener". Blank clears it. */
        @Size(max = 120, message = "Keep the signatory under 120 characters")
        private String certificateSignatory;
    }

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class UpdateRequest {
        @NotBlank(message = "Event name is required")
        private String name;

        @NotBlank(message = "Venue is required")
        private String venue;

        private String city;

        @NotNull(message = "Event date is required")
        @Future(message = "Event date must be in the future")
        private LocalDateTime eventDate;

        @NotNull(message = "Ticket price is required")
        @DecimalMin(value = "0.0", message = "Price cannot be negative")
        @Digits(integer = 10,fraction = 2,message = "Price must have at most 2 places")
        private BigDecimal ticketPrice;

        private Category category;

        @Size(max = 500, message = "Image URL is too long")
        // Uploaded posters only: an outside link lets its owner log every visitor and swap the
        // picture after the event was approved.
        @Pattern(regexp = "^/media/[0-9]{1,18}$", message = "Upload the poster image instead of linking to it")
        private String imageUrl;

        @Size(max = 4000, message = "Description is too long")
        private String description;

        /** Shortlisting: registrations wait for approval. Free events only for now. */
        private Boolean requiresApproval;

        /** Optional: no registrations after this time. Must be before the event starts. */
        private LocalDateTime registrationDeadline;

        /** Registration form. On update, leaving it out keeps the current questions; [] removes them. */
        @jakarta.validation.Valid
        @Size(max = 10, message = "An event can have at most 10 questions")
        private List<com.eventbooking.dto.RegistrationQuestion> questions;

        /**
         * Sub-events of a fest, each with its own seats and price. Leave out for a single event.
         * On update, leaving it out keeps the current ones; [] removes them all (if none has bookings).
         */
        @jakarta.validation.Valid
        @Size(max = 20, message = "An event can have at most 20 sub-events")
        private List<SubEventDto.Request> subEvents;

        /** Who gets a participation certificate: OFF, EVERYONE or CHECKED_IN. Left out: OFF (create), unchanged (update). */
        private CertificateMode certificates;

        /** Name printed under the signature line, e.g. "Dr. R. Kumar, Convener". Blank clears it. */
        @Size(max = 120, message = "Keep the signatory under 120 characters")
        private String certificateSignatory;
    }

    @Getter
    @Setter
    @AllArgsConstructor
    @NoArgsConstructor
    @Builder
    public static class Response {

        private Long id;
        private String name;
        private String venue;
        private String city;
        private LocalDateTime eventDate;
        private Integer totalSeats;
        private Integer availableSeats;
        private BigDecimal ticketPrice;
        private Status status;
        private Category category;
        private String imageUrl;
        private String description;
        private String cancellationPolicy;
        private Long organizerId;
        /** "Hosted by ..." name; filled in by HostNames on public responses. */
        private String organizerName;
        private ApprovalStatus approvalStatus;
        private String rejectionReason;
        private List<RegistrationQuestion> questions;
        private boolean requiresApproval;
        private LocalDateTime registrationDeadline;
        /** True while new registrations are accepted (deadline not passed, event still upcoming). */
        private boolean registrationOpen;
        /** The fest's sub-events, when it has them (filled in by EventService). */
        private List<SubEventDto.Response> subEvents;
        private CertificateMode certificates;
        private String certificateSignatory;
        private Long version;
        private LocalDateTime createdAt;
        private LocalDateTime updatedAt;


        public static Response from(Event event){
            return Response.builder()
                    .id(event.getId())
                    .name(event.getName())
                    .venue(event.getVenue())
                    .city(event.getCity())
                    .eventDate(event.getEventDate())
                    .totalSeats(event.getTotalSeats())
                    .availableSeats(event.getAvailableSeats())
                    .ticketPrice(event.getTicketPrice())
                    .status(event.getStatus())
                    .category(event.getCategory())
                    .imageUrl(event.getImageUrl())
                    .description(event.getDescription())
                    // Refunds are not automated yet, so promise nothing the platform can't do.
                    .cancellationPolicy(event.getTicketPrice() != null && event.getTicketPrice().signum() > 0
                            ? "Tickets can't be cancelled online yet. Contact the organizer about refunds." : null)
                    .questions(com.eventbooking.service.RegistrationForms.parse(event.getRegistrationQuestions()))
                    .requiresApproval(event.isRequiresApproval())
                    .registrationDeadline(event.getRegistrationDeadline())
                    .certificates(event.getCertificates())
                    .certificateSignatory(event.getCertificateSignatory())
                    .registrationOpen(event.getStatus() == com.eventbooking.entity.Status.UPCOMING
                            && (event.getRegistrationDeadline() == null
                                || LocalDateTime.now().isBefore(event.getRegistrationDeadline())))
                    .organizerId(event.getOrganizerId())
                    .approvalStatus(event.getApprovalStatus())
                    .rejectionReason(event.getRejectionReason())
                    .version(event.getVersion())
                    .createdAt(event.getCreatedAt())
                    .updatedAt(event.getUpdatedAt())
                    .build();

        }
    }

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RejectRequest {
        @NotBlank(message = "A reason is required so the organizer can fix the event")
        @Size(max = 500, message = "Reason is too long")
        private String reason;
    }
    public record City(String name, int events) {}
}
