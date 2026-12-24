package com.eventbooking.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * One organizer-defined question on an event's registration form, like a Google Form field.
 * The id stays fixed when the label changes, so answers already given stay attached to it.
 */
public record RegistrationQuestion(
        @Size(max = 40) String id,
        @NotBlank(message = "Every question needs a label") @Size(max = 200) String label,
        @NotNull(message = "Every question needs a type") Type type,
        @Size(max = 20, message = "At most 20 options per question") List<@NotBlank @Size(max = 100) String> options,
        boolean required) {

    public enum Type {
        SHORT_TEXT,
        LONG_TEXT,
        /** Pick exactly one option. */
        SELECT,
        /** Pick any number of options. */
        CHECKBOXES;

        public boolean hasOptions() {
            return this == SELECT || this == CHECKBOXES;
        }
    }
}
