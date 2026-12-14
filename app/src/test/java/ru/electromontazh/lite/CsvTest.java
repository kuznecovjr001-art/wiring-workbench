package ru.electromontazh.lite;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class CsvTest {
    @Test public void semicolonWithQuotesAndNewlines() {
        List<List<String>> rows = Csv.parse("a;b;c\r\n\"x;1\";\"line\nbreak\";\"say \"\"hi\"\"\"\r\n");
        assertEquals(2, rows.size());
        assertEquals(Arrays.asList("x;1", "line\nbreak", "say \"hi\""), rows.get(1));
    }

    @Test public void commaAndTabSeparators() {
        assertEquals(Arrays.asList("1", "2"), Csv.parse("a,b\n1,2").get(1));
        assertEquals(Arrays.asList("1", "2"), Csv.parse("a\tb\n1\t2").get(1));
    }

    @Test public void bomAndBlankLinesIgnored() {
        List<List<String>> rows = Csv.parse("﻿a;b\n\n;\n1;2\n");
        assertEquals(2, rows.size());
        assertEquals("a", rows.get(0).get(0));
    }

    @Test public void unclosedQuoteIsAnError() {
        try { Csv.parse("a;b\n\"x;1\n"); fail(); } catch (IllegalArgumentException expected) { /* ok */ }
    }

    @Test public void decodesUtf8AndWindows1251() {
        String text = "наименование;кол-во\nКлемма;2";
        assertEquals(text, Csv.decode(text.getBytes(StandardCharsets.UTF_8)));
        assertEquals(text, Csv.decode(text.getBytes(Charset.forName("windows-1251"))));
        // the import preview warns when the file was read as windows-1251 (audit 07.11.2026, С8)
        assertFalse(Csv.legacy(text.getBytes(StandardCharsets.UTF_8)));
        assertTrue(Csv.legacy(text.getBytes(Charset.forName("windows-1251"))));
    }

    @Test public void rowEscapesSeparators() {
        assertEquals("a;\"b;c\";\"d\"\"e\"\r\n", Csv.row("a", "b;c", "d\"e"));
    }
}
