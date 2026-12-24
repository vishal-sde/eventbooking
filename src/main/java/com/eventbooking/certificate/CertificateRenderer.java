package com.eventbooking.certificate;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Draws a certificate as a one-page A4 landscape PDF in Evently's "entry pass" look: a ballpoint
 * blue stub with the date, a dashed perforation with notches, the name marked with highlighter,
 * and the certificate ID with its public verify link.
 */
public final class CertificateRenderer {

    public enum Kind { PARTICIPATION, AWARD }

    /** Everything printed on one certificate. Optional fields may be null or blank. */
    public record Data(Kind kind, String recipientName, String awardTitle, String eventName, String subEvents,
                       String venue, String city, LocalDateTime eventDate, String hostName, String signatory,
                       String code, String verifyUrl) {
    }

    static final double W = 842, H = 595;           // A4 landscape, points
    private static final int BALLPOINT = 0x2442B8;
    private static final int RULE = 0xB9C6E6;
    private static final int RULE_LIGHT = 0xDCE3F2;
    private static final int HIGHLIGHTER = 0xFFE45C;
    private static final int MARGIN_RED = 0xD4383A;
    private static final int GRAPHITE = 0x1E2128;
    private static final int PENCIL = 0x666C79;
    private static final int WHITE = 0xFFFFFF;

    private static final double INSET = 22;
    private static final double STUB_RIGHT = 196;
    private static final double PERFORATION = 212;
    private static final double LEFT = 258;
    private static final double RIGHT = W - 58;
    private static final double MEASURE = RIGHT - LEFT;

    private static final DateTimeFormatter LONG_DATE = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter MONTH_YEAR = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter WEEKDAY = DateTimeFormatter.ofPattern("EEEE", Locale.ENGLISH);

    private final TrueTypeFont display;
    private final TrueTypeFont text;
    private final TrueTypeFont semibold;

    public CertificateRenderer(TrueTypeFont display, TrueTypeFont text, TrueTypeFont semibold) {
        this.display = display;
        this.text = text;
        this.semibold = semibold;
    }

    /** The bundled Anek cuts from resources/certificates. */
    public static CertificateRenderer load() {
        return new CertificateRenderer(font("AnekLatin-CondensedBold", "anek-display.ttf"),
                font("AnekLatin-Regular", "anek-text.ttf"),
                font("AnekLatin-SemiBold", "anek-text-semibold.ttf"));
    }

    private static TrueTypeFont font(String name, String file) {
        InputStream in = CertificateRenderer.class.getResourceAsStream("/certificates/" + file);
        if (in == null) throw new IllegalStateException("Missing certificate font " + file);
        try {
            return TrueTypeFont.load(name, in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public byte[] render(Data d) {
        PdfDocument pdf = new PdfDocument(W, H).title(title(d));
        PdfDocument.Page p = pdf.newPage();

        // Frame and stub.
        p.fillRect(0, 0, W, H, WHITE);
        p.strokeRect(INSET, INSET, W - 2 * INSET, H - 2 * INSET, 1.2, BALLPOINT);
        p.fillRect(INSET, INSET, STUB_RIGHT - INSET, H - 2 * INSET, BALLPOINT);
        p.dashedLine(PERFORATION, INSET + 26, PERFORATION, H - INSET - 26, 1.4, RULE, 5, 5);
        p.fillCircle(PERFORATION, INSET, 13, WHITE);
        p.fillCircle(PERFORATION, H - INSET, 13, WHITE);
        drawStub(p, d);

        // Body: measured on a scratch page first, then drawn centred between the top and the footer.
        double top = H - 92, bottom = INSET + 150;
        double used = top - body(new PdfDocument(W, H).newPage(), d, top);
        double start = Math.min(top, bottom + used + (top - bottom - used) / 2);
        body(p, d, start);

        drawFooter(p, d);
        return pdf.toBytes();
    }

    /** Draws the kicker, name and lines from baseline y downwards; returns the lowest baseline used. */
    private double body(PdfDocument.Page p, Data d, double y) {
        boolean award = d.kind() == Kind.AWARD;
        p.text(semibold, 15, LEFT, y, award ? "Certificate of achievement" : "Certificate of participation",
                award ? MARGIN_RED : BALLPOINT);
        y -= 34;
        p.text(text, 14, LEFT, y, "Presented to", PENCIL);

        // Names: one line down to 30pt; longer ones wrap onto two lines rather than shrink to nothing.
        String name = PdfDocument.clean(d.recipientName()).trim();
        double nameSize = fit(display, name, MEASURE, 62, 30);
        List<String> nameLines = List.of(name);
        if (display.width(name, nameSize) > MEASURE) {
            nameSize = 40;
            nameLines = wrap(display, name, nameSize, MEASURE);
            while (nameLines.size() > 2 && nameSize > 26) {
                nameSize -= 2;
                nameLines = wrap(display, name, nameSize, MEASURE);
            }
            if (nameLines.size() > 2) {
                nameLines = List.of(nameLines.get(0), ellipsize(display,
                        String.join(" ", nameLines.subList(1, nameLines.size())), nameSize, MEASURE));
            }
        }
        double cap = display.capHeight1000() / 1000.0 * nameSize;
        for (int i = 0; i < nameLines.size(); i++) {
            String line = ellipsize(display, nameLines.get(i), nameSize, MEASURE);
            y -= i == 0 ? nameSize * 0.98 : nameSize * 1.02;
            double lineWidth = display.width(line, nameSize);
            p.fillRect(LEFT - 6, y - nameSize * 0.12, lineWidth + 12, cap * 0.55, HIGHLIGHTER);
            p.text(display, nameSize, LEFT, y, line, GRAPHITE);
        }

        y -= 44;
        if (award) {
            p.text(text, 15, LEFT, y, "for", PENCIL);
            y = paragraph(p, semibold, 26, 20, y - 32, d.awardTitle(), GRAPHITE, 2);
            y = paragraph(p, text, 15, 13, y - 6, "at " + d.eventName(), PENCIL, 2);
        } else {
            p.text(text, 15, LEFT, y, "for taking part in", PENCIL);
            y = paragraph(p, semibold, 26, 20, y - 32, d.eventName(), GRAPHITE, 2);
            if (notBlank(d.subEvents())) {
                y = paragraph(p, text, 13.5, 12, y - 4, "Events: " + d.subEvents(), PENCIL, 2);
            }
        }
        y = paragraph(p, text, 13.5, 12, y - 8, whenAndWhere(d), PENCIL, 2);
        return y + 13.5 * 1.22;   // back up from "next line" to the last baseline drawn
    }

    private void drawStub(PdfDocument.Page p, Data d) {
        double cx = (INSET + STUB_RIGHT) / 2;
        p.centeredText(display, 26, cx, H - INSET - 52, "Evently", WHITE);
        if (d.eventDate() != null) {
            p.centeredText(text, 13, cx, H / 2 + 74, d.eventDate().format(WEEKDAY), RULE_LIGHT);
            p.centeredText(display, 92, cx, H / 2 - 4, Integer.toString(d.eventDate().getDayOfMonth()), WHITE);
            p.centeredText(semibold, 16, cx, H / 2 - 30, d.eventDate().format(MONTH_YEAR), WHITE);
        }
        p.centeredText(text, 10.5, cx, INSET + 58, "Certificate No.", RULE_LIGHT);
        p.centeredText(display, 19, cx, INSET + 36, formatCode(d.code()), WHITE);
    }

    private void drawFooter(PdfDocument.Page p, Data d) {
        double base = INSET + 52;
        String signer = notBlank(d.signatory()) ? d.signatory().trim() : d.hostName();
        String role = notBlank(d.signatory()) && notBlank(d.hostName()) ? "For " + d.hostName() : "Organiser";
        p.line(LEFT, base + 34, LEFT + 210, base + 34, 0.8, GRAPHITE);
        p.text(semibold, 12.5, LEFT, base + 16, ellipsize(semibold, signer, 12.5, 300), GRAPHITE);
        p.text(text, 11, LEFT, base + 2, ellipsize(text, role, 11, 300), PENCIL);

        p.rightText(text, 10.5, RIGHT, base + 38, "Verify this certificate", PENCIL);
        p.rightText(semibold, 12.5, RIGHT, base + 20, displayUrl(d.verifyUrl()), BALLPOINT);
        p.rightText(text, 10, RIGHT, base + 4, "Issued through Evently", PENCIL);
    }

    /** Wrapped text, shrunk until it fits maxLines. Returns where the next line's baseline would go. */
    private double paragraph(PdfDocument.Page p, TrueTypeFont font, double size, double minSize, double y,
                             String content, int rgb, int maxLines) {
        String clean = PdfDocument.clean(content).trim();
        if (clean.isEmpty()) return y;
        List<String> lines = wrap(font, clean, size, MEASURE);
        while (lines.size() > maxLines && size > minSize) {
            size -= 1;
            lines = wrap(font, clean, size, MEASURE);
        }
        if (lines.size() > maxLines) {
            lines = new ArrayList<>(lines.subList(0, maxLines));
            lines.set(maxLines - 1, ellipsize(font, lines.get(maxLines - 1) + " …", size, MEASURE));
        }
        double lineHeight = size * 1.22;
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) y -= lineHeight;
            p.text(font, size, LEFT, y, ellipsize(font, lines.get(i), size, MEASURE), rgb);
        }
        return y - lineHeight;
    }

    static List<String> wrap(TrueTypeFont font, String content, double size, double width) {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : content.split("\\s+")) {
            String candidate = line.isEmpty() ? word : line + " " + word;
            if (!line.isEmpty() && font.width(candidate, size) > width) {
                lines.add(line.toString());
                line = new StringBuilder(word);
            } else {
                line = new StringBuilder(candidate);
            }
        }
        if (!line.isEmpty()) lines.add(line.toString());
        return lines;
    }

    private static double fit(TrueTypeFont font, String s, double width, double max, double min) {
        double size = max;
        while (size > min && font.width(s, size) > width) size -= 1;
        return size;
    }

    private static String ellipsize(TrueTypeFont font, String s, double size, double width) {
        if (s == null) return "";
        if (font.width(s, size) <= width) return s;
        String cut = s;
        while (cut.length() > 1 && font.width(cut + "…", size) > width) cut = cut.substring(0, cut.length() - 1);
        return cut.trim() + "…";
    }

    private static String whenAndWhere(Data d) {
        List<String> parts = new ArrayList<>();
        if (d.eventDate() != null) parts.add(d.eventDate().format(LONG_DATE));
        String place = notBlank(d.venue()) ? d.venue().trim() : "";
        if (notBlank(d.city()) && !place.toLowerCase(Locale.ROOT).contains(d.city().trim().toLowerCase(Locale.ROOT))) {
            place = place.isEmpty() ? d.city().trim() : place + ", " + d.city().trim();
        }
        if (!place.isEmpty()) parts.add(place);
        return String.join("  ·  ", parts);
    }

    /** "7KQ2M9XD3P" → "7KQ2M-9XD3P", easier to read out and type. */
    public static String formatCode(String code) {
        if (code == null) return "";
        return code.length() == 10 ? code.substring(0, 5) + "-" + code.substring(5) : code;
    }

    private static String displayUrl(String url) {
        return url == null ? "" : url.replaceFirst("^https?://", "").replaceFirst("^www\\.", "");
    }

    private static String title(Data d) {
        String kind = d.kind() == Kind.AWARD ? "Certificate of achievement" : "Certificate of participation";
        return kind + " – " + PdfDocument.clean(d.recipientName()) + " – " + PdfDocument.clean(d.eventName());
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
