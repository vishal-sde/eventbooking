package com.eventbooking.service;

import com.eventbooking.dto.RegistrationQuestion;
import com.eventbooking.dto.RegistrationQuestion.Type;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RegistrationFormsTest {

    private static RegistrationQuestion q(String id, String label, Type type, boolean required, String... options) {
        return new RegistrationQuestion(id, label, type, List.of(options), required);
    }

    private static final List<RegistrationQuestion> FORM = List.of(
            q("college", "College", Type.SHORT_TEXT, true),
            q("why", "Why do you want to attend?", Type.LONG_TEXT, false),
            q("year", "Year", Type.SELECT, true, "1st", "2nd", "3rd", "4th"),
            q("tracks", "Tracks", Type.CHECKBOXES, false, "Web", "AI", "Design"));

    private static Map<String, Object> answers(Object... keyValues) {
        Map<String, Object> map = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) map.put((String) keyValues[i], keyValues[i + 1]);
        return map;
    }

    // ── organizer's questions ────────────────────────────────────────────────

    @Test
    void savingCleansQuestionsAndKeepsIds() {
        String json = RegistrationForms.serialize(List.of(
                q("year", "  Year  ", Type.SELECT, true, " 1st ", "2nd", "2nd", " "),
                new RegistrationQuestion(null, "College", Type.SHORT_TEXT, List.of("ignored"), false)));

        List<RegistrationQuestion> saved = RegistrationForms.parse(json);

        assertThat(saved.get(0)).isEqualTo(q("year", "Year", Type.SELECT, true, "1st", "2nd"));
        assertThat(saved.get(1).id()).matches("q[0-9a-f]{8}");
        assertThat(saved.get(1).options()).isEmpty();
    }

    @Test
    void noQuestionsIsStoredAsNull() {
        assertThat(RegistrationForms.serialize(null)).isNull();
        assertThat(RegistrationForms.serialize(List.of())).isNull();
        assertThat(RegistrationForms.parse(null)).isEmpty();
    }

    @Test
    void badFormsAreRefused() {
        assertThatThrownBy(() -> RegistrationForms.serialize(List.of(q("a", "Pick", Type.SELECT, true, "Only one"))))
                .hasMessageContaining("at least 2");
        assertThatThrownBy(() -> RegistrationForms.serialize(List.of(q("a", "One", Type.SHORT_TEXT, false), q("a", "Two", Type.SHORT_TEXT, false))))
                .hasMessageContaining("same id");
        List<RegistrationQuestion> eleven = new ArrayList<>();
        for (int i = 0; i < 11; i++) eleven.add(q("q" + i, "Q" + i, Type.SHORT_TEXT, false));
        assertThatThrownBy(() -> RegistrationForms.serialize(eleven)).hasMessageContaining("at most 10");
    }

    // ── attendee's answers ───────────────────────────────────────────────────

    @Test
    void validAnswersAreCleanedAndOrdered() {
        Map<String, Object> cleaned = RegistrationForms.validateAnswers(FORM, answers(
                "tracks", List.of("AI", "Web", "AI"), "year", "2nd", "college", "  COEP  ", "unknown", "dropped", "why", "  "));

        assertThat(cleaned).containsExactly(
                Map.entry("college", "COEP"), Map.entry("year", "2nd"), Map.entry("tracks", List.of("AI", "Web")));
    }

    @Test
    void requiredQuestionsMustBeAnswered() {
        assertThatThrownBy(() -> RegistrationForms.validateAnswers(FORM, answers("year", "1st")))
                .hasMessage("Please answer \"College\"");
        assertThatThrownBy(() -> RegistrationForms.validateAnswers(FORM, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void choicesMustComeFromTheOptions() {
        assertThatThrownBy(() -> RegistrationForms.validateAnswers(FORM, answers("college", "X", "year", "5th")))
                .hasMessageContaining("Year");
        assertThatThrownBy(() -> RegistrationForms.validateAnswers(FORM, answers("college", "X", "year", "1st", "tracks", List.of("Blockchain"))))
                .hasMessageContaining("Tracks");
        assertThatThrownBy(() -> RegistrationForms.validateAnswers(FORM, answers("college", "X", "year", "1st", "tracks", "AI")))
                .hasMessageContaining("Tracks");
    }

    @Test
    void longAnswersAreLimited() {
        assertThatThrownBy(() -> RegistrationForms.validateAnswers(FORM, answers("college", "x".repeat(301), "year", "1st")))
                .hasMessageContaining("too long");
        assertThat(RegistrationForms.validateAnswers(FORM, answers("college", "X", "year", "1st", "why", "y".repeat(2000))))
                .containsKey("why");
    }

    @Test
    void eventsWithoutQuestionsAcceptAnything() {
        assertThat(RegistrationForms.validateAnswers(List.of(), answers("x", "y"))).isEmpty();
        assertThat(RegistrationForms.answersJson(Map.of())).isNull();
    }

    @Test
    void answersRoundTripAndDisplay() {
        Map<String, Object> cleaned = RegistrationForms.validateAnswers(FORM, answers("college", "COEP", "year", "1st", "tracks", List.of("AI", "Design")));
        Map<String, Object> back = RegistrationForms.parseAnswers(RegistrationForms.answersJson(cleaned));

        assertThat(back).isEqualTo(cleaned);
        assertThat(RegistrationForms.display(back.get("tracks"))).isEqualTo("AI; Design");
        assertThat(RegistrationForms.display(null)).isEmpty();
    }
}
