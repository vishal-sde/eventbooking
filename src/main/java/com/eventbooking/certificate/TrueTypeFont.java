package com.eventbooking.certificate;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;

/**
 * Just enough of a TrueType file to lay out text and embed the font in a PDF: the character to
 * glyph map, glyph advance widths and the few metrics a PDF font descriptor asks for.
 * The fonts are ours (static, Latin-only cuts of Anek in resources/certificates), so this does not
 * try to cope with every font in the wild.
 */
public final class TrueTypeFont {

    private final String name;
    private final byte[] data;
    private final int unitsPerEm;
    private final int ascender;
    private final int descender;
    private final int capHeight;
    private final int[] bbox;
    private final int[] advances;
    private final Map<Integer, Integer> cmap;

    private TrueTypeFont(String name, byte[] data) {
        this.name = name;
        this.data = data;
        ByteBuffer buf = ByteBuffer.wrap(data);
        Map<String, Integer> tables = new HashMap<>();
        int numTables = u16(buf, 4);
        for (int i = 0; i < numTables; i++) {
            int rec = 12 + i * 16;
            String tag = new String(data, rec, 4, java.nio.charset.StandardCharsets.ISO_8859_1);
            tables.put(tag, (int) u32(buf, rec + 8));
        }
        int head = require(tables, "head");
        unitsPerEm = u16(buf, head + 18);
        bbox = new int[]{s16(buf, head + 36), s16(buf, head + 38), s16(buf, head + 40), s16(buf, head + 42)};

        int hhea = require(tables, "hhea");
        ascender = s16(buf, hhea + 4);
        descender = s16(buf, hhea + 6);
        int numberOfHMetrics = u16(buf, hhea + 34);

        int numGlyphs = u16(buf, require(tables, "maxp") + 4);
        int hmtx = require(tables, "hmtx");
        advances = new int[numGlyphs];
        int last = 0;
        for (int g = 0; g < numGlyphs; g++) {
            if (g < numberOfHMetrics) {
                last = u16(buf, hmtx + g * 4);
            }
            advances[g] = last;
        }

        Integer os2 = tables.get("OS/2");
        capHeight = os2 != null && u16(buf, os2) >= 2 ? s16(buf, os2 + 88) : (int) (ascender * 0.7);

        cmap = readCmap(buf, require(tables, "cmap"));
    }

    public static TrueTypeFont load(String name, InputStream in) throws IOException {
        try (in) {
            return new TrueTypeFont(name, in.readAllBytes());
        }
    }

    public String name() { return name; }
    public byte[] data() { return data; }
    public int unitsPerEm() { return unitsPerEm; }

    /** Metrics scaled to PDF's 1000-unit text space. */
    public int ascent1000() { return scale(ascender); }
    public int descent1000() { return scale(descender); }
    public int capHeight1000() { return scale(capHeight); }
    public int[] bbox1000() { return new int[]{scale(bbox[0]), scale(bbox[1]), scale(bbox[2]), scale(bbox[3])}; }

    /** Glyph for a code point, 0 (the "missing" box) when the font doesn't have it. */
    public int glyph(int codePoint) {
        Integer g = cmap.get(codePoint);
        return g == null ? 0 : g;
    }

    public boolean has(int codePoint) {
        return cmap.containsKey(codePoint);
    }

    public int advance1000(int glyph) {
        return scale(glyph < advances.length ? advances[glyph] : advances[advances.length - 1]);
    }

    /** Width of the text in points at the given size. */
    public double width(String text, double size) {
        long units = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            units += glyph(cp) < advances.length ? advances[glyph(cp)] : 0;
            i += Character.charCount(cp);
        }
        return units * size / unitsPerEm;
    }

    private int scale(int units) {
        return (int) Math.round(units * 1000.0 / unitsPerEm);
    }

    private static Map<Integer, Integer> readCmap(ByteBuffer buf, int cmapOffset) {
        int count = u16(buf, cmapOffset + 2);
        int format12 = -1, format4 = -1;
        for (int i = 0; i < count; i++) {
            int rec = cmapOffset + 4 + i * 8;
            int platform = u16(buf, rec), encoding = u16(buf, rec + 2);
            int sub = cmapOffset + (int) u32(buf, rec + 4);
            int format = u16(buf, sub);
            if (format == 12 && (platform == 3 && encoding == 10 || platform == 0)) format12 = sub;
            if (format == 4 && (platform == 3 && encoding == 1 || platform == 0)) format4 = sub;
        }
        Map<Integer, Integer> map = new HashMap<>();
        if (format12 >= 0) {
            long groups = u32(buf, format12 + 12);
            for (int i = 0; i < groups; i++) {
                int g = format12 + 16 + i * 12;
                long start = u32(buf, g), end = u32(buf, g + 4), gid = u32(buf, g + 8);
                for (long cp = start; cp <= end; cp++) {
                    map.put((int) cp, (int) (gid + cp - start));
                }
            }
            return map;
        }
        if (format4 < 0) {
            throw new IllegalArgumentException("Font has no Unicode character map");
        }
        int segCount = u16(buf, format4 + 6) / 2;
        int ends = format4 + 14;
        int starts = ends + segCount * 2 + 2;
        int deltas = starts + segCount * 2;
        int rangeOffsets = deltas + segCount * 2;
        for (int s = 0; s < segCount; s++) {
            int end = u16(buf, ends + s * 2), start = u16(buf, starts + s * 2);
            int delta = s16(buf, deltas + s * 2);
            int rangeAt = rangeOffsets + s * 2;
            int rangeOffset = u16(buf, rangeAt);
            for (int cp = start; cp <= end && cp != 0xFFFF; cp++) {
                int gid;
                if (rangeOffset == 0) {
                    gid = (cp + delta) & 0xFFFF;
                } else {
                    int at = rangeAt + rangeOffset + (cp - start) * 2;
                    gid = u16(buf, at);
                    if (gid != 0) gid = (gid + delta) & 0xFFFF;
                }
                if (gid != 0) map.put(cp, gid);
            }
        }
        return map;
    }

    private static int require(Map<String, Integer> tables, String tag) {
        Integer at = tables.get(tag);
        if (at == null) throw new IllegalArgumentException("Font is missing the " + tag + " table");
        return at;
    }

    private static int u16(ByteBuffer b, int at) { return b.getShort(at) & 0xFFFF; }
    private static int s16(ByteBuffer b, int at) { return b.getShort(at); }
    private static long u32(ByteBuffer b, int at) { return b.getInt(at) & 0xFFFFFFFFL; }
}
