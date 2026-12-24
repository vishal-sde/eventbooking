package com.eventbooking.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TicketTokenServiceTest {

    private static final String JWT_SECRET = "test-secret-test-secret-test-secret-32chars";
    private final TicketTokenService tokens = new TicketTokenService("", JWT_SECRET);

    @Test
    void issuedTokenVerifiesBackToItsReference() {
        String token = tokens.issue("BK-1A2B3C4D");

        assertThat(token).startsWith("EVT1.BK-1A2B3C4D.");
        assertThat(tokens.verify(token)).contains("BK-1A2B3C4D");
        assertThat(tokens.verify("  " + token + "\n")).contains("BK-1A2B3C4D");
    }

    @Test
    void signatureCannotBeMovedToAnotherBooking() {
        String token = tokens.issue("BK-1A2B3C4D");
        String signature = token.substring(token.lastIndexOf('.') + 1);

        assertThat(tokens.verify("EVT1.BK-99999999." + signature)).isEmpty();
    }

    @Test
    void tamperedOrMalformedTokensAreRejected() {
        String token = tokens.issue("BK-1A2B3C4D");
        char last = token.charAt(token.length() - 1);

        assertThat(tokens.verify(token.substring(0, token.length() - 1) + (last == 'A' ? 'B' : 'A'))).isEmpty();
        assertThat(tokens.verify("BK-1A2B3C4D")).isEmpty();
        assertThat(tokens.verify("{\"ref\":\"BK-1A2B3C4D\"}")).isEmpty();
        assertThat(tokens.verify("EVT1.BK-1A2B3C4D.!!!")).isEmpty();
        assertThat(tokens.verify("EVT2" + token.substring(4))).isEmpty();
        assertThat(tokens.verify(null)).isEmpty();
        assertThat(tokens.verify("x".repeat(500))).isEmpty();
    }

    @Test
    void tokensFromAnotherSecretAreRejected() {
        TicketTokenService other = new TicketTokenService("a-completely-different-ticket-secret-123", JWT_SECRET);

        assertThat(tokens.verify(other.issue("BK-1A2B3C4D"))).isEmpty();
    }

    @Test
    void shortExplicitSecretIsRefused() {
        assertThatThrownBy(() -> new TicketTokenService("too-short", JWT_SECRET))
                .isInstanceOf(IllegalStateException.class);
    }
}
