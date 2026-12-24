package com.eventbooking.web;

import com.eventbooking.dto.CertificateDto;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/** The public certificate page's HTML: what it shows, and that nothing typed or stored can inject markup. */
class CertificatePageControllerTest {

    private static CertificateDto.Verification valid(boolean eventPublic) {
        return new CertificateDto.Verification("award", "First place – Quiz", "Asha <b>Rao</b>", "Technova 2027",
                LocalDateTime.of(2027, 2, 14, 9, 30), "Main Block", "Coimbatore", "GDG Pune", "7KQ2M9XD3P", 8L, eventPublic);
    }

    @Test
    @DisplayName("a valid certificate shows who, what, where, and the formatted ID, escaped")
    void validCertificate() {
        String html = CertificatePageController.render(valid(true), "7KQ2M9XD3P");
        assertThat(html).contains("Valid certificate", "Certificate of achievement", "First place – Quiz",
                "Asha &lt;b&gt;Rao&lt;/b&gt;", "Sunday, 14 February 2027", "Main Block, Coimbatore", "GDG Pune",
                "7KQ2M-9XD3P", "href=\"/e/8-technova-2027\"", "noindex");
        assertThat(html).doesNotContain("<b>Rao</b>");
    }

    @Test
    @DisplayName("no link to an event page that isn't public")
    void privateEvent() {
        assertThat(CertificatePageController.render(valid(false), "x")).doesNotContain("href=\"/e/");
    }

    @Test
    @DisplayName("an unknown ID says so, and the typed value comes back escaped")
    void notFound() {
        String html = CertificatePageController.render(null, "\"><script>alert(1)</script>");
        assertThat(html).contains("We couldn't find this certificate", "&quot;&gt;&lt;script&gt;");
        assertThat(html).doesNotContain("<script>");
    }
}
