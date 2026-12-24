package com.eventbooking.certificate;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The PDF engine on its own: valid files, embedded fonts, wrapping, and names with accents. */
class CertificateRendererTest {

    private static CertificateRenderer renderer;

    @BeforeAll
    static void load() {
        renderer = CertificateRenderer.load();
    }

    private static CertificateRenderer.Data data(CertificateRenderer.Kind kind, String name, String award) {
        return new CertificateRenderer.Data(kind, name, award, "Technova 2027 National Level Technical Symposium",
                kind == CertificateRenderer.Kind.PARTICIPATION ? "Paper presentation, Technical quiz" : null,
                "PSG College of Technology", "Coimbatore", LocalDateTime.of(2027, 2, 14, 9, 30),
                "Department of CSE", null, "7KQ2M9XD3P", "https://evently.in/c/7KQ2M9XD3P");
    }

    @Test
    @DisplayName("participation and award certificates are complete PDFs with embedded, searchable fonts")
    void rendersPdf() {
        for (CertificateRenderer.Kind kind : CertificateRenderer.Kind.values()) {
            byte[] pdf = renderer.render(data(kind, "Srinivasan Ramakrishnan", "First place – Paper presentation"));
            String text = new String(pdf, StandardCharsets.ISO_8859_1);
            assertThat(text).startsWith("%PDF-1.7").endsWith("%%EOF\n");
            assertThat(text).contains("/FontFile2", "/ToUnicode", "/Identity-H", "/MediaBox [0 0 842 595]");
            assertThat(pdf.length).isBetween(20_000, 200_000);
        }
    }

    @Test
    @DisplayName("very long names and event titles still render (they wrap or shrink instead of failing)")
    void longText() {
        byte[] pdf = renderer.render(data(CertificateRenderer.Kind.PARTICIPATION,
                "Venkatanarasimharajuvaripeta Subrahmanya Chandrasekharan Iyer Ramaswamy Gopalakrishnan", null));
        assertThat(new String(pdf, StandardCharsets.ISO_8859_1)).endsWith("%%EOF\n");
    }

    @Test
    @DisplayName("wrapping keeps every line within the width")
    void wrapping() throws Exception {
        TrueTypeFont font = TrueTypeFont.load("t", CertificateRenderer.class.getResourceAsStream("/certificates/anek-text.ttf"));
        List<String> lines = CertificateRenderer.wrap(font, "Pune Product Managers Meetup: shipping AI features that customers pay for", 26, 300);
        assertThat(lines).hasSizeGreaterThan(1);
        lines.forEach(line -> assertThat(font.width(line, 26)).isLessThanOrEqualTo(300));
    }

    @Test
    @DisplayName("the fonts cover Indian names written in English, accents included")
    void glyphCoverage() throws Exception {
        TrueTypeFont font = TrueTypeFont.load("t", CertificateRenderer.class.getResourceAsStream("/certificates/anek-display.ttf"));
        for (int cp : "AaZz09 .,-–'’éñüçÉ".codePoints().toArray()) {
            assertThat(font.has(cp)).as("glyph for U+%04X", cp).isTrue();
        }
        // A decomposed accent (e + combining mark) becomes the single glyph the font has; tabs and control characters go.
        assertThat(PdfDocument.clean("Jose\u0301\tRao\u0007")).isEqualTo("Jos\u00e9 Rao");
    }

    @Test
    @DisplayName("IDs are printed in two halves")
    void codeFormat() {
        assertThat(CertificateRenderer.formatCode("7KQ2M9XD3P")).isEqualTo("7KQ2M-9XD3P");
        assertThat(CertificateRenderer.formatCode(null)).isEmpty();
    }
}
