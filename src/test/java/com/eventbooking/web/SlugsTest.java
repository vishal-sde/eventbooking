package com.eventbooking.web;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SlugsTest {

    @Test
    void basicNames() {
        assertThat(Slugs.of("Tech Fest 2027!")).isEqualTo("tech-fest-2027");
        assertThat(Slugs.of("  --Rock & Roll--  ")).isEqualTo("rock-roll");
    }

    @Test
    void accentsAreFoldedToAscii() {
        assertThat(Slugs.of("Café Résumé Night")).isEqualTo("cafe-resume-night");
    }

    @Test
    void nonLatinOrEmptyFallsBackToEvent() {
        assertThat(Slugs.of("संगीत संध्या")).isEqualTo("event");
        assertThat(Slugs.of("")).isEqualTo("event");
        assertThat(Slugs.of(null)).isEqualTo("event");
    }

    @Test
    void longNamesAreCutWithoutTrailingDash() {
        String slug = Slugs.of("a".repeat(59) + " bbbbbbbbbb");
        assertThat(slug).hasSizeLessThanOrEqualTo(60).doesNotEndWith("-");
    }

    @Test
    void eventPath() {
        assertThat(Slugs.eventPath(42L, "Tech Fest")).isEqualTo("/e/42-tech-fest");
    }
}
