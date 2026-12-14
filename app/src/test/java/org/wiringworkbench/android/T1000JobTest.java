package org.wiringworkbench.android;

import static org.junit.Assert.*;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/**
 * The encoder must reproduce Promark Creator byte for byte. t1000_creator_golden.tsv was produced 25.10.2026 by calling
 * Creator's own command service (PrinterNativeCommandsService, Promark.Printers.T1000.dll) on the owner's PC.
 */
public class T1000JobTest {

    private static Map<String, String> golden;

    private static Map<String, String> golden() throws Exception {
        if (golden != null) return golden;
        Map<String, String> g = new HashMap<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(T1000JobTest.class.getResourceAsStream("/t1000_creator_golden.tsv"), StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null; ) { String[] p = l.split("\t", -1); g.put(p[0] + "|" + p[1], p[2]); }
        }
        return golden = g;
    }

    private static String g(String kind, String key) throws Exception {
        String v = golden().get(kind + "|" + key);
        assertNotNull(kind + " " + key, v);
        return v;
    }

    private static String hex(byte[] b) { return T1000Protocol.hex(b); }

    private static String line(String s) { T1000Job.Bytes b = new T1000Job.Bytes(); T1000Job.text(b, s); return hex(b.toByteArray()); }

    @Test public void lineTextMatchesCreator() throws Exception {
        for (String s : new String[]{"", "A", "AB", "A B", "Ж", "Ёё", "№1", "²", "і", "XT036:1", "-KM1/A1"}) assertEquals(s, g("line", s), line(s));
    }

    @Test public void everyCreatorCharacterAllowedOnT1000EncodesTheSame() throws Exception {
        int checked = 0;
        for (Map.Entry<String, String> e : golden().entrySet()) {
            if (!e.getKey().startsWith("char|")) continue;
            char c = (char) Integer.parseInt(e.getKey().substring(5), 16);
            String[] b = e.getValue().split(" ");
            int code = Integer.parseInt(b[0], 16) << 8 | Integer.parseInt(b[1], 16);
            boolean blocked = (code >= 0x320 && code <= 0x32C) || (code >= 0x330 && code <= 0x33C); // Czech/Turkish: Creator refuses them on the T-1000
            if (c >= 0xE000 && c <= 0xF8FF) continue; // private-use symbol glyphs, no text maps to them
            assertEquals(String.format("U+%04X", (int) c), blocked ? -1 : code, T1000Job.code(c));
            checked++;
        }
        assertTrue(checked > 170);
        for (char c = 'А'; c <= 'я'; c++) assertTrue("Cyrillic " + c, T1000Job.code(c) > 0);
        assertEquals(-1, T1000Job.code('°'));
        assertEquals(-1, T1000Job.code('Č'));
    }

    @Test public void commandsMatchCreator() throws Exception {
        String[] fonts = {"1.3", "2", "3", "6"};
        for (String f : fonts) assertEquals("font " + f, g("font", f + "/Standard"), "1B 53 " + String.format("%02X", T1000Job.fontByte(f, false)));
        for (String f : new String[]{"2", "3", "6"}) assertEquals("narrow " + f, g("font", f + "/Narrow"), "1B 53 " + String.format("%02X", T1000Job.fontByte(f, true)));
        assertEquals("ERR", g("font", "1.3/Narrow"));
        try { T1000Job.fontByte("1.3", true); fail(); } catch (IllegalArgumentException expected) { }
        assertEquals("00", T1000Job.mediaId("PO-01"));
        assertEquals("31", T1000Job.mediaId("PHZ20032"));
        assertEquals("70", T1000Job.mediaId("PROMARK-PLL33"));
    }

    private static T1000Job.Settings settings(String media) { T1000Job.Settings s = new T1000Job.Settings(); s.media = media; return s; }

    /** Creator's PrintDocument for one batch, assembled from fragments its own service returned. */
    private static String creatorBatch(String media, String font, int lines, String size, String half, String full, String[][] markers, int setCopies) throws Exception {
        List<String> p = new ArrayList<>(Arrays.asList(g("cmd", "deleteAll"), g("orient", "Horizontal"), g("frame", "None"), g("lines", "1"),
                g("font", font + "/Standard"), g("lines", "" + lines), g("spacing", "Standard"), g("size", size)));
        for (String[] m : markers) {
            p.add(g("copies", m[0]));
            for (int i = 1; i < m.length; i++) { if (i > 1) p.add(g("cmd", "newLine")); p.add(g("line", m[i])); }
            p.add(g("cmd", "newPage"));
        }
        p.addAll(Arrays.asList(g("center", "False"), g("underline", "False"), g("halfcut", half), g("fullcut", full), g("lenadj", media + "/0/0"),
                g("print", media + "/0/" + setCopies)));
        return String.join(" ", p);
    }

    @Test public void batchMatchesCreatorLayout() throws Exception {
        T1000Job.Settings s = settings("PHZ20032");
        s.narrow = false; s.narrowSpacing = false; // Creator's own defaults for this comparison
        List<T1000Job.Marker> m = Arrays.asList(new T1000Job.Marker("XT036:1", 1), new T1000Job.Marker("-KM1/A1", 10), new T1000Job.Marker("A B", 1));
        assertEquals(creatorBatch("PHZ20032", "3", 1, "Normal/0/1/Center", "HalfCut", "EndOnly",
                new String[][]{{"1", "XT036:1"}, {"10", "-KM1/A1"}, {"1", "A B"}}, 1), hex(T1000Job.batch(m, s)));

        s.lengthMm = 30; s.separator = T1000Job.SEP_NONE; s.cutEachSet = true; s.setCopies = 10; s.fontMm = "2";
        assertEquals(creatorBatch("PHZ20032", "2", 2, "Normal/30/1/Center", "None", "EachSet", new String[][]{{"1", "AB", "Ж"}}, 10),
                hex(T1000Job.batch(Collections.singletonList(new T1000Job.Marker("AB\nЖ", 1)), s)));
    }

    @Test public void defaultsFollowOwnersPrinterPanel() throws Exception {
        String b = hex(T1000Job.forJob(Collections.singletonList("A"), 1, "half", 0, "PHZ20032", 1000).get(0));
        // 3 mm at 50 %, narrow spacing, automatic length; half cut between sleeves, full cut only at the end
        assertTrue(b, b.contains(g("font", "3/Narrow") + " " + g("lines", "1") + " " + g("spacing", "Narrow") + " " + g("size", "Normal/0/1/Center")));
        assertTrue(b, b.contains(g("halfcut", "HalfCut") + " " + g("fullcut", "EndOnly")));
        assertTrue(b, b.endsWith(g("print", "PHZ20032/0/1")));
    }

    @Test public void markerCopiesAbove100AreSplitLikeCreator() throws Exception {
        String b = hex(T1000Job.batch(Collections.singletonList(new T1000Job.Marker("A", 150)), settings("PO-01")));
        assertTrue(b.contains(g("copies", "100") + " 41 " + g("cmd", "newPage") + " " + "1B 52 30 35 30 41 " + g("cmd", "newPage")));
    }

    @Test public void unprintableInputIsRefusedBeforeSending() {
        T1000Job.Settings s = settings("PO-01");
        String[][] bad = {{"A°", ""}, {"A\nB\nC", "3 lines need 1.3"}, {"A\nB\nC\nD", "4 lines"}};
        for (String[] t : bad) try { T1000Job.batch(Collections.singletonList(new T1000Job.Marker(t[0], 1)), s); fail(t[0]); } catch (IllegalArgumentException expected) { }
        s.fontMm = "6";
        try { T1000Job.batch(Collections.singletonList(new T1000Job.Marker("A\nB", 1)), s); fail("6 mm in two lines"); } catch (IllegalArgumentException expected) { }
        s.fontMm = "3"; s.lengthMm = 5;
        try { T1000Job.batch(Collections.singletonList(new T1000Job.Marker("A", 1)), s); fail("shorter than 8 mm"); } catch (IllegalArgumentException expected) { }
        try { T1000Job.batch(Collections.singletonList(new T1000Job.Marker("A", 1)), settings("XX-99")); fail("unknown media"); } catch (IllegalArgumentException expected) { }
        try { T1000Job.batch(Arrays.asList(new T1000Job.Marker("A", 1), new T1000Job.Marker("A\nB", 1)), settings("PO-01")); fail("mixed lines"); } catch (IllegalArgumentException expected) { }
    }

    @Test public void cutModesOfTheJobMapToCreatorSettings() throws Exception {
        List<String> texts = Arrays.asList("A", "AB");
        List<byte[]> full = T1000Job.forJob(texts, 3, "full", 0, "PO-01", 1000);
        assertEquals("one run per marker, so every sleeve is cut off", 2, full.size());
        assertTrue(hex(full.get(0)).endsWith(g("halfcut", "None") + " " + g("fullcut", "EachSet") + " " + g("lenadj", "PO-01/0/0") + " 1B 4A 30 35 31 00 1B 49 30 30 30 33"));
        List<byte[]> half = T1000Job.forJob(texts, 3, "half", 0, "PO-01", 1000);
        assertEquals(1, half.size());
        assertTrue(hex(half.get(0)).contains("1B 52 30 30 33 41 1B 45"));
        assertTrue(hex(half.get(0)).contains(g("halfcut", "HalfCut") + " " + g("fullcut", "EndOnly")));
        assertTrue(hex(T1000Job.forJob(texts, 1, "none", 0, "PO-01", 1000).get(0)).contains(g("halfcut", "None") + " " + g("fullcut", "EndOnly")));
        List<String> mixed = Arrays.asList("X1", "A\nB", "X2");
        List<byte[]> strip = T1000Job.forJob(mixed, 2, "half", 0, "PO-01", 1000);
        assertEquals("one strip, one final cut", 1, strip.size());
        String pages = hex(strip.get(0));
        assertTrue(pages.contains("1B 52 30 30 32 58 31 1B 43 20 1B 45 1B 52 30 30 32 41 1B 43 42 1B 45 1B 52 30 30 32 58 32 1B 43 20 1B 45"));
        assertEquals(3, T1000Job.forJob(mixed, 2, "full", 0, "PO-01", 1000).size());
        try { T1000Job.forJob(Collections.emptyList(), 1, "half", 0, "PO-01", 1000); fail("empty job"); } catch (IllegalArgumentException expected) { }
        assertEquals("a Cyrillic character counts its 6 bytes", 9, T1000Job.contentLength(new T1000Job.Marker("Ж", 1)));
        assertTrue("three lines switch to 1.3 mm", hex(T1000Job.forJob(Collections.singletonList("A\nB\nC"), 1, "half", 0, "PO-01", 1000).get(0)).contains(g("font", "1.3/Standard")));
    }

    @Test public void splitKeepsBatchesUnderBudget() {
        List<T1000Job.Marker> m = new ArrayList<>();
        for (int i = 0; i < 10; i++) m.add(new T1000Job.Marker("ABCDEFG", 1)); // 10 units each
        List<List<T1000Job.Marker>> parts = T1000Job.split(m, 35);
        assertEquals(4, parts.size());
        assertEquals(3, parts.get(0).size());
        assertEquals(1, parts.get(3).size());
        assertEquals(1, T1000Job.split(m, 1000).size());
    }
}
