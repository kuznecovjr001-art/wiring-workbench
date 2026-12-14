package ru.electromontazh.lite;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

import static org.junit.Assert.*;

/** English UI and metric comparisons use the same domain rules, independent of the OS locale. */
public class EnglishFieldTest {
    @Test public void acceptsMetricUnitsAndRequiresAnExactWholeMillimetre() {
        for (String value : Arrays.asList("500", "500 mm", "50 cm", "0.5 m", "0,5 m", "50\u00a0cm",
                "500 ММ", "50 см", "0,5 м"))
            assertEquals(value, Long.valueOf(500), FieldCheck.parseLengthMm(value, "mm"));
        assertEquals(Long.valueOf(500), FieldCheck.parseLengthMm("0.5", "m"));
        assertEquals(Long.valueOf(500), FieldCheck.parseLengthMm("50 cm", ""));
        for (String value : Arrays.asList("", "0.0005 m", "-2", "1 2 mm", "500 see", "5ft", "1.2.3",
                "9223372036854775808mm"))
            assertNull(value, FieldCheck.parseLengthMm(value, "mm"));
        assertNull(FieldCheck.parseLengthMm("0.5", ""));
    }

    @Test public void matchesRequireAComparableCutLengthAndAnExactValue() {
        FieldCheck.Fact fact = new FieldCheck.Fact();
        fact.inspector = "Reviewer";
        fact.method = "Tape measure";
        fact.actual = "50 cm";
        fact.lengthKind = "cut_blank";
        FieldCheck.Field field = FieldCheck.field(FieldCheck.LENGTH);
        List<FieldCheck.Variant> values = Collections.singletonList(new FieldCheck.Variant("0.5", "Training"));
        assertNull(FieldCheck.matchBlocked(field, values, null, Collections.emptyList(), fact));
        fact.lengthKind = "installed_route";
        assertNotNull(FieldCheck.matchBlocked(field, values, null, Collections.emptyList(), fact));
        fact.lengthKind = "cut_blank";
        fact.actual = "501 mm";
        assertNotNull(FieldCheck.matchBlocked(field, values, null, Collections.emptyList(), fact));
        fact.actual = "500 mm";
        assertNotNull(FieldCheck.matchBlocked(field, values, null, Collections.singletonList("review"), fact));
        assertEquals("Cut length", field.label);
        assertEquals("MATCH", FieldCheck.label(FieldCheck.MATCH));
        assertEquals("MISMATCH", FieldCheck.label(FieldCheck.MISMATCH));
        assertEquals("NOT CHECKED", FieldCheck.label(FieldCheck.UNCHECKED));
    }

    @Test public void progressDistinguishesUnstartedAndCompletedWork() {
        CabinetWork.Progress progress = new CabinetWork.Progress();
        assertFalse(progress.complete());
        assertEquals("No operations listed", progress.label());
        progress.ends = 2;
        progress.endsDone = 1;
        progress.special = 1;
        assertEquals("Wire ends left: 1 · Sleeves and end finishing left: 1", progress.label());
        progress.endsDone++;
        progress.specialDone++;
        assertTrue(progress.complete());
        assertEquals("All listed operations complete", progress.label());
    }
}
