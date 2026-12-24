package com.eventbooking.service;

import com.eventbooking.dto.RegistrationQuestion;
import com.eventbooking.dto.RegistrationQuestion.Type;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.security.SecureRandom;
import java.util.*;

/**
 * Registration questions (stored on the event as JSON) and the answers to them (stored on the
 * booking as JSON). Everything an attendee submits is checked here against the organizer's form:
 * the browser's checks are a convenience, not a guarantee.
 */
public final class RegistrationForms {

    public static final int MAX_QUESTIONS = 10;
    static final int MAX_SHORT_ANSWER = 300;
    static final int MAX_LONG_ANSWER = 2000;

    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final SecureRandom RANDOM = new SecureRandom();

    private RegistrationForms() {}

    public static List<RegistrationQuestion> parse(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        return JSON.readValue(json, new TypeReference<List<RegistrationQuestion>>() {});
    }

    /**
     * Cleans and checks an organizer's questions and returns them as JSON (null for none).
     * Questions without an id get a new random one; ids sent back from an earlier save are kept.
     */
    public static String serialize(List<RegistrationQuestion> questions) {
        if (questions == null || questions.isEmpty()) {
            return null;
        }
        if (questions.size() > MAX_QUESTIONS) {
            throw new IllegalArgumentException("An event can have at most " + MAX_QUESTIONS + " questions");
        }
        Set<String> ids = new HashSet<>();
        List<RegistrationQuestion> cleaned = new ArrayList<>();
        for (RegistrationQuestion q : questions) {
            if (q == null || q.label() == null || q.label().isBlank() || q.type() == null) {
                throw new IllegalArgumentException("Every question needs a label and a type");
            }
            String label = q.label().trim();
            String id = q.id() != null && q.id().matches("^[A-Za-z0-9_-]{1,40}$") ? q.id() : newId();
            if (!ids.add(id)) {
                throw new IllegalArgumentException("Two questions have the same id");
            }
            List<String> options = List.of();
            if (q.type().hasOptions()) {
                LinkedHashSet<String> unique = new LinkedHashSet<>();
                for (String option : q.options() == null ? List.<String>of() : q.options()) {
                    if (option != null && !option.isBlank()) unique.add(option.trim());
                }
                if (unique.size() < 2) {
                    throw new IllegalArgumentException("\"" + label + "\" needs at least 2 different options");
                }
                options = List.copyOf(unique);
            }
            cleaned.add(new RegistrationQuestion(id, label, q.type(), options, q.required()));
        }
        return JSON.writeValueAsString(cleaned);
    }

    /**
     * Checks an attendee's answers against the form and returns them cleaned, in question order:
     * text as a String, checkboxes as a List. Answers to unknown questions are dropped.
     */
    public static Map<String, Object> validateAnswers(List<RegistrationQuestion> questions, Map<String, Object> answers) {
        Map<String, Object> given = answers == null ? Map.of() : answers;
        Map<String, Object> cleaned = new LinkedHashMap<>();
        for (RegistrationQuestion q : questions) {
            Object raw = given.get(q.id());
            switch (q.type()) {
                case SHORT_TEXT, LONG_TEXT -> {
                    String text = raw instanceof String s ? s.trim() : "";
                    int max = q.type() == Type.SHORT_TEXT ? MAX_SHORT_ANSWER : MAX_LONG_ANSWER;
                    if (text.length() > max) {
                        throw new IllegalArgumentException("The answer to \"" + q.label() + "\" is too long (max " + max + " characters)");
                    }
                    if (!text.isEmpty()) cleaned.put(q.id(), text);
                }
                case SELECT -> {
                    String choice = raw instanceof String s ? s.trim() : "";
                    if (!choice.isEmpty()) {
                        if (!q.options().contains(choice)) {
                            throw new IllegalArgumentException("Pick one of the listed options for \"" + q.label() + "\"");
                        }
                        cleaned.put(q.id(), choice);
                    }
                }
                case CHECKBOXES -> {
                    List<String> picked = new ArrayList<>();
                    if (raw instanceof Collection<?> values) {
                        for (Object value : values) {
                            String choice = value instanceof String s ? s.trim() : null;
                            if (choice == null || !q.options().contains(choice)) {
                                throw new IllegalArgumentException("Pick from the listed options for \"" + q.label() + "\"");
                            }
                            if (!picked.contains(choice)) picked.add(choice);
                        }
                    } else if (raw != null && !(raw instanceof String s && s.isBlank())) {
                        throw new IllegalArgumentException("Pick from the listed options for \"" + q.label() + "\"");
                    }
                    if (!picked.isEmpty()) cleaned.put(q.id(), picked);
                }
            }
            if (q.required() && !cleaned.containsKey(q.id())) {
                throw new IllegalArgumentException("Please answer \"" + q.label() + "\"");
            }
        }
        return cleaned;
    }

    public static String answersJson(Map<String, Object> answers) {
        return answers == null || answers.isEmpty() ? null : JSON.writeValueAsString(answers);
    }

    public static Map<String, Object> parseAnswers(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        return JSON.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() {});
    }

    /** One answer as text for a spreadsheet cell or a list: checkbox choices joined with "; ". */
    public static String display(Object answer) {
        if (answer == null) return "";
        if (answer instanceof Collection<?> values) {
            return String.join("; ", values.stream().map(String::valueOf).toList());
        }
        return String.valueOf(answer);
    }

    private static String newId() {
        byte[] bytes = new byte[4];
        RANDOM.nextBytes(bytes);
        return "q" + HexFormat.of().formatHex(bytes);   // e.g. q3f9a01bc
    }
}
