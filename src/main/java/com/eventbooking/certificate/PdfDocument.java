package com.eventbooking.certificate;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.Deflater;

/**
 * A small PDF writer: one page size, filled and stroked shapes, and text in embedded TrueType
 * fonts (Type0 / Identity-H, with a ToUnicode map so the text can be selected, searched and read
 * by screen readers). Enough for certificates; not a general PDF library.
 *
 * Coordinates are PDF points with the origin at the bottom-left of the page.
 */
public final class PdfDocument {

    private final double width;
    private final double height;
    private final List<StringBuilder> pages = new ArrayList<>();
    private final Map<TrueTypeFont, UsedFont> fonts = new IdentityHashMap<>();
    private String title = "";

    public PdfDocument(double width, double height) {
        this.width = width;
        this.height = height;
    }

    public PdfDocument title(String title) {
        this.title = title == null ? "" : title;
        return this;
    }

    public Page newPage() {
        StringBuilder content = new StringBuilder();
        pages.add(content);
        return new Page(content);
    }

    /** Draw calls for one page. Colours are 0xRRGGBB. */
    public final class Page {
        private final StringBuilder out;

        private Page(StringBuilder out) {
            this.out = out;
        }

        public Page fillRect(double x, double y, double w, double h, int rgb) {
            fill(rgb);
            out.append(n(x)).append(' ').append(n(y)).append(' ').append(n(w)).append(' ').append(n(h)).append(" re f\n");
            return this;
        }

        public Page strokeRect(double x, double y, double w, double h, double lineWidth, int rgb) {
            stroke(rgb, lineWidth);
            out.append(n(x)).append(' ').append(n(y)).append(' ').append(n(w)).append(' ').append(n(h)).append(" re S\n");
            return this;
        }

        public Page line(double x1, double y1, double x2, double y2, double lineWidth, int rgb) {
            stroke(rgb, lineWidth);
            out.append(n(x1)).append(' ').append(n(y1)).append(" m ").append(n(x2)).append(' ').append(n(y2)).append(" l S\n");
            return this;
        }

        public Page dashedLine(double x1, double y1, double x2, double y2, double lineWidth, int rgb, double dash, double gap) {
            out.append("q [").append(n(dash)).append(' ').append(n(gap)).append("] 0 d\n");
            line(x1, y1, x2, y2, lineWidth, rgb);
            out.append("Q\n");
            return this;
        }

        public Page fillCircle(double cx, double cy, double r, int rgb) {
            fill(rgb);
            double k = 0.5523 * r;
            out.append(n(cx + r)).append(' ').append(n(cy)).append(" m\n")
                    .append(curve(cx + r, cy + k, cx + k, cy + r, cx, cy + r))
                    .append(curve(cx - k, cy + r, cx - r, cy + k, cx - r, cy))
                    .append(curve(cx - r, cy - k, cx - k, cy - r, cx, cy - r))
                    .append(curve(cx + k, cy - r, cx + r, cy - k, cx + r, cy))
                    .append("f\n");
            return this;
        }

        /** Text with its baseline starting at (x, y). */
        public Page text(TrueTypeFont font, double size, double x, double y, String text, int rgb) {
            UsedFont used = fonts.computeIfAbsent(font, f -> new UsedFont(f, "F" + (fonts.size() + 1)));
            StringBuilder hex = new StringBuilder();
            String clean = clean(text);
            for (int i = 0; i < clean.length(); ) {
                int cp = clean.codePointAt(i);
                int glyph = font.glyph(cp);
                used.glyphs.put(glyph, cp);
                hex.append(String.format(Locale.ROOT, "%04X", glyph));
                i += Character.charCount(cp);
            }
            fill(rgb);
            out.append("BT /").append(used.resourceName).append(' ').append(n(size)).append(" Tf 1 0 0 1 ")
                    .append(n(x)).append(' ').append(n(y)).append(" Tm <").append(hex).append("> Tj ET\n");
            return this;
        }

        public Page centeredText(TrueTypeFont font, double size, double centerX, double y, String text, int rgb) {
            return text(font, size, centerX - font.width(clean(text), size) / 2, y, text, rgb);
        }

        public Page rightText(TrueTypeFont font, double size, double rightX, double y, String text, int rgb) {
            return text(font, size, rightX - font.width(clean(text), size), y, text, rgb);
        }

        private void fill(int rgb) {
            out.append(rgb(rgb)).append(" rg\n");
        }

        private void stroke(int rgb, double lineWidth) {
            out.append(rgb(rgb)).append(" RG ").append(n(lineWidth)).append(" w\n");
        }
    }

    /**
     * Names arrive from user input: compose accents (so "é" is one glyph the font has) and drop
     * control characters, which would otherwise show up as boxes.
     */
    public static String clean(String text) {
        if (text == null) return "";
        String composed = Normalizer.normalize(text, Normalizer.Form.NFC);
        StringBuilder sb = new StringBuilder(composed.length());
        composed.codePoints().forEach(cp -> {
            if (cp == '\t' || cp == '\n' || cp == '\r') sb.append(' ');
            else if (!Character.isISOControl(cp)) sb.appendCodePoint(cp);
        });
        return sb.toString();
    }

    public byte[] toBytes() {
        Writer w = new Writer();
        int catalog = w.reserve(), pagesId = w.reserve(), info = w.reserve();

        Map<UsedFont, Integer> fontIds = new LinkedHashMap<>();
        for (UsedFont font : fonts.values()) {
            fontIds.put(font, w.reserve());
        }
        List<Integer> pageIds = new ArrayList<>();
        for (StringBuilder content : pages) {
            int contentId = w.stream(content.toString().getBytes(StandardCharsets.ISO_8859_1), "");
            int pageId = w.reserve();
            StringBuilder resources = new StringBuilder("<< /Font <<");
            fontIds.forEach((font, id) -> resources.append(" /").append(font.resourceName).append(' ').append(id).append(" 0 R"));
            resources.append(" >> >>");
            w.object(pageId, "<< /Type /Page /Parent " + pagesId + " 0 R /MediaBox [0 0 " + n(width) + " " + n(height)
                    + "] /Resources " + resources + " /Contents " + contentId + " 0 R >>");
            pageIds.add(pageId);
        }
        fontIds.forEach((font, id) -> writeFont(w, font, id));

        StringBuilder kids = new StringBuilder();
        pageIds.forEach(id -> kids.append(id).append(" 0 R "));
        w.object(pagesId, "<< /Type /Pages /Kids [" + kids.toString().trim() + "] /Count " + pageIds.size() + " >>");
        w.object(catalog, "<< /Type /Catalog /Pages " + pagesId + " 0 R /ViewerPreferences << /DisplayDocTitle true >> >>");
        w.object(info, "<< /Title " + textString(title) + " /Producer (Evently) /Creator (Evently) >>");
        return w.finish(catalog, info);
    }

    private static void writeFont(Writer w, UsedFont used, int type0Id) {
        TrueTypeFont font = used.font;
        String baseName = font.name().replaceAll("[^A-Za-z0-9-]", "");
        int fontFile = w.stream(font.data(), " /Length1 " + font.data().length);
        int[] bb = font.bbox1000();
        int descriptor = w.add("<< /Type /FontDescriptor /FontName /" + baseName + " /Flags 32 /FontBBox ["
                + bb[0] + " " + bb[1] + " " + bb[2] + " " + bb[3] + "] /ItalicAngle 0 /Ascent " + font.ascent1000()
                + " /Descent " + font.descent1000() + " /CapHeight " + font.capHeight1000()
                + " /StemV 80 /FontFile2 " + fontFile + " 0 R >>");

        StringBuilder widths = new StringBuilder();
        new TreeMap<>(used.glyphs).keySet().forEach(g -> widths.append(g).append(" [").append(font.advance1000(g)).append("] "));
        int cid = w.add("<< /Type /Font /Subtype /CIDFontType2 /BaseFont /" + baseName
                + " /CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0 >> /FontDescriptor "
                + descriptor + " 0 R /DW 1000 /W [" + widths.toString().trim() + "] /CIDToGIDMap /Identity >>");

        int toUnicode = w.stream(toUnicodeCMap(used.glyphs).getBytes(StandardCharsets.ISO_8859_1), "");
        w.object(type0Id, "<< /Type /Font /Subtype /Type0 /BaseFont /" + baseName + " /Encoding /Identity-H /DescendantFonts ["
                + cid + " 0 R] /ToUnicode " + toUnicode + " 0 R >>");
    }

    private static String toUnicodeCMap(Map<Integer, Integer> glyphs) {
        StringBuilder sb = new StringBuilder("/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n")
                .append("/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n")
                .append("/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n")
                .append("1 begincodespacerange\n<0000> <FFFF>\nendcodespacerange\n");
        List<Map.Entry<Integer, Integer>> entries = new ArrayList<>(new TreeMap<>(glyphs).entrySet());
        entries.removeIf(e -> e.getKey() == 0);
        for (int start = 0; start < entries.size(); start += 100) {
            List<Map.Entry<Integer, Integer>> block = entries.subList(start, Math.min(entries.size(), start + 100));
            sb.append(block.size()).append(" beginbfchar\n");
            for (Map.Entry<Integer, Integer> e : block) {
                StringBuilder utf16 = new StringBuilder();
                for (char c : Character.toChars(e.getValue())) utf16.append(String.format(Locale.ROOT, "%04X", (int) c));
                sb.append(String.format(Locale.ROOT, "<%04X> <%s>\n", e.getKey(), utf16));
            }
            sb.append("endbfchar\n");
        }
        return sb.append("endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n").toString();
    }

    /** A PDF text string as UTF-16 hex, so any name or title survives. */
    private static String textString(String s) {
        StringBuilder hex = new StringBuilder("<FEFF");
        for (char c : clean(s).toCharArray()) hex.append(String.format(Locale.ROOT, "%04X", (int) c));
        return hex.append('>').toString();
    }

    private static String curve(double x1, double y1, double x2, double y2, double x3, double y3) {
        return n(x1) + " " + n(y1) + " " + n(x2) + " " + n(y2) + " " + n(x3) + " " + n(y3) + " c\n";
    }

    private static String rgb(int rgb) {
        return n(((rgb >> 16) & 0xFF) / 255.0) + " " + n(((rgb >> 8) & 0xFF) / 255.0) + " " + n((rgb & 0xFF) / 255.0);
    }

    /** Numbers as PDF wants them: no exponent, no locale, at most 3 decimals. */
    static String n(double v) {
        if (Math.abs(v - Math.rint(v)) < 0.0005) return Long.toString(Math.round(v));
        String s = String.format(Locale.ROOT, "%.3f", v);
        return s.replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    private static final class UsedFont {
        final TrueTypeFont font;
        final String resourceName;
        final Map<Integer, Integer> glyphs = new TreeMap<>();

        UsedFont(TrueTypeFont font, String resourceName) {
            this.font = font;
            this.resourceName = resourceName;
        }
    }

    /** Objects, byte offsets and the cross-reference table. */
    private static final class Writer {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private final List<Integer> offsets = new ArrayList<>();
        private final List<byte[]> bodies = new ArrayList<>();

        int reserve() {
            offsets.add(-1);
            bodies.add(null);
            return offsets.size();
        }

        void object(int id, String body) {
            bodies.set(id - 1, (id + " 0 obj\n" + body + "\nendobj\n").getBytes(StandardCharsets.ISO_8859_1));
        }

        int add(String body) {
            int id = reserve();
            object(id, body);
            return id;
        }

        int stream(byte[] raw, String extraDict) {
            byte[] packed = deflate(raw);
            int id = reserve();
            ByteArrayOutputStream obj = new ByteArrayOutputStream();
            byte[] head = (id + " 0 obj\n<< /Length " + packed.length + " /Filter /FlateDecode" + extraDict + " >>\nstream\n")
                    .getBytes(StandardCharsets.ISO_8859_1);
            obj.writeBytes(head);
            obj.writeBytes(packed);
            obj.writeBytes("\nendstream\nendobj\n".getBytes(StandardCharsets.ISO_8859_1));
            bodies.set(id - 1, obj.toByteArray());
            return id;
        }

        byte[] finish(int root, int info) {
            out.writeBytes("%PDF-1.7\n%\u00E2\u00E3\u00CF\u00D3\n".getBytes(StandardCharsets.ISO_8859_1));
            for (int i = 0; i < bodies.size(); i++) {
                if (bodies.get(i) == null) throw new IllegalStateException("PDF object " + (i + 1) + " was never written");
                offsets.set(i, out.size());
                out.writeBytes(bodies.get(i));
            }
            int xref = out.size();
            StringBuilder table = new StringBuilder("xref\n0 ").append(bodies.size() + 1).append("\n0000000000 65535 f \n");
            for (int offset : offsets) table.append(String.format(Locale.ROOT, "%010d 00000 n \n", offset));
            table.append("trailer\n<< /Size ").append(bodies.size() + 1).append(" /Root ").append(root)
                    .append(" 0 R /Info ").append(info).append(" 0 R >>\nstartxref\n").append(xref).append("\n%%EOF\n");
            out.writeBytes(table.toString().getBytes(StandardCharsets.ISO_8859_1));
            return out.toByteArray();
        }

        private static byte[] deflate(byte[] raw) {
            Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION);
            deflater.setInput(raw);
            deflater.finish();
            ByteArrayOutputStream packed = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            while (!deflater.finished()) {
                packed.write(chunk, 0, deflater.deflate(chunk));
            }
            deflater.end();
            return packed.toByteArray();
        }
    }
}
