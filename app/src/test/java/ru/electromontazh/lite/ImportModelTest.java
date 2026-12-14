package ru.electromontazh.lite;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.HashMap;
import java.util.Map;
import org.junit.Test;

/** Synthetic examples only: no production documentation is stored in tests. */
public class ImportModelTest {
    static final String WIRES = "harness;cable;core;from_device;from_pin;to_device;to_pin;cable_mark;section;length;kind\n"
            + "Ж1;;;;;;;;;;\n"
            + ";;1-W.JH012;UD.X077;a1;LA.A01.X10;1;КАБЕЛЬ 2х0,75;0,75;1,9;\n"
            + ";;2-W.JH012;UD.X077;a2;LA.A01.X10;2;КАБЕЛЬ 2х0,75;0.75;1.9;\n"
            + ";;Экран (W.JH012);UD.X077;a3;UD.XT062;1;;;;\n"
            + ";;LA1305.001;-LA.A01.X10;3;-JH.A03.X1;2;Провод;1.5;0.6;\n"
            + ";W.JH020;Резерв;UD.X077;b1;;;;;;\n";

    @Test public void parsesWiresWithHarnessGroupsAndKinds() {
        ImportModel.Parsed p = ImportModel.parseWires(WIRES);
        assertTrue(p.errors.toString(), p.ok());
        assertEquals(5, p.rows.size());
        assertEquals("Ж1", p.rows.get(0).get("harness"));
        assertEquals("Ж1", p.rows.get(4).get("harness"));
        assertEquals("0.75", p.rows.get(0).get("section"));
        assertEquals("1.9", p.rows.get(0).get("length"));
        assertEquals(Wiring.SCREEN, p.rows.get(2).get("kind"));
        assertEquals(Wiring.RESERVE, p.rows.get(4).get("kind"));
        assertEquals(ImportModel.V_CHECK, p.rows.get(0).get("verify"));
        assertEquals("W|1-W.JH012", p.rows.get(0).key);
    }

    @Test public void russianHeadersAreAccepted() {
        ImportModel.Parsed p = ImportModel.parseWires("Жгут;Жила;Откуда;Вывод откуда;Куда;Вывод куда;Сечение\n;1-W.X1;UD.X071;1;LA.A01.X1;2;1,5\n");
        assertTrue(p.errors.toString(), p.ok());
        assertEquals("UD.X071", p.rows.get(0).get("from_point"));
        assertEquals("1.5", p.rows.get(0).get("section"));
    }

    @Test public void allErrorsReportedWithLineNumbers() {
        ImportModel.Parsed p = ImportModel.parseWires("core;from_device;to_device;section;kind\n"
                + "1-W.A;UD.X071;LA.A01.X1;abc;\n"
                + ";UD.X071;LA.A01.X1;;\n"
                + "2-W.A;UD.X071;LA.A01.X1;;перемычка\n"
                + "3-W.A;;;;\n"
                + "4-W.A;UD.X071;LA.A01.X1;1;\n");
        assertFalse(p.ok());
        assertEquals(4, p.errorCount);
        assertTrue(p.errors.get(0).startsWith("Line 2:"));
        assertTrue(p.errors.get(1).startsWith("Line 3:"));
        assertTrue(p.errors.get(2).startsWith("Line 4:"));
        assertTrue(p.errors.get(3).startsWith("Line 5:"));
    }

    @Test public void missingRequiredColumnIsAnError() {
        assertFalse(ImportModel.parseWires("from;to\nA;B\n").ok());
        assertFalse(ImportModel.parseParts("assembly;name\nUD.X077;Корпус\n", "").ok());
    }

    @Test public void partsRequireQuantityAndAssembly() {
        ImportModel.Parsed p = ImportModel.parseParts("assembly;position;designation;name;unit;required\n"
                + "UD.X077;1;ABC.1;Корпус;шт.;1\n"
                + ";2;ABC.2;Контакт;шт.;35\n"
                + "UD.X077;3;ABC.3;Кабель;м;\n", "");
        assertFalse(p.ok());
        assertEquals(2, p.errorCount);
        ImportModel.Parsed ok = ImportModel.parseParts("assembly;position;designation;name;unit;required\n;2;ABC.2;Контакт;шт.;35\n;3;;Провод;м;2,5\n", "UD.X077");
        assertTrue(ok.errors.toString(), ok.ok());
        assertEquals("UD.X077", ok.rows.get(0).get("assembly"));
        assertEquals("2.5", ok.rows.get(1).get("required"));
        assertEquals("P|UD.X077|2|ABC.2", ok.rows.get(0).key);
    }

    @Test public void sameDetailInDifferentAssembliesIsSeparate() {
        ImportModel.Parsed p = ImportModel.parseParts("assembly;position;designation;name;required\nUD.X077;5;K-1;Контакт;10\nUD.X078;5;K-1;Контакт;10\n", "");
        assertTrue(p.ok());
        assertFalse(p.rows.get(0).key.equals(p.rows.get(1).key));
    }

    @Test public void duplicatesGetStableOccurrenceKeysAndWarning() {
        ImportModel.Parsed p = ImportModel.parseWires("core;from_device;to_device\nЭкран (W.A);UD.X071;UD.XT062\nЭкран (W.A);LA.A01.X1;UD.XT062\n");
        assertTrue(p.ok());
        assertEquals("W|ЭКРАН (W.A)", p.rows.get(0).key);
        assertEquals("W|ЭКРАН (W.A)#2", p.rows.get(1).key);
        assertEquals(1, p.warningCount);
    }

    @Test public void pinConflictsAreWarningsNotErrors() {
        ImportModel.Parsed p = ImportModel.parseWires("core;from_device;from_pin;to_device;to_pin\nA1;UD.X071;1;LA.A01.X1;1\nA2;UD.X071;1;LA.A01.X1;2\n");
        assertTrue(p.ok());
        assertTrue(p.warnings.get(0).contains("UD.X071 : 1"));
    }

    @Test public void dryRunSeparatesNewChangedUnchanged() {
        ImportModel.Parsed first = ImportModel.parseWires(WIRES);
        Map<String, Map<String, String>> stored = new HashMap<>();
        for (ImportModel.Row r : first.rows) stored.put(r.key, new HashMap<>(r.f));
        stored.put("W|OLD", new HashMap<>());
        String changed = WIRES.replace(";;2-W.JH012;UD.X077;a2;", ";;2-W.JH012;UD.X077;a4;") + ";;3-W.JH012;UD.X077;a5;LA.A01.X10;5;;;;\n";
        ImportModel.Plan plan = ImportModel.plan(ImportModel.parseWires(changed), stored);
        assertEquals(1, plan.added.size());
        assertEquals(1, plan.changed.size());
        assertEquals(4, plan.unchanged.size());
        assertEquals(1, plan.missing.size());
        assertTrue(plan.changed.get(0).changed.contains("from_pin"));
        assertTrue(plan.notes.get(0).contains("start mark to be removed"));
    }

    @Test public void numbersCompareNumerically() {
        assertTrue(ImportModel.sameValue("required", "35", "35.0"));
        assertTrue(ImportModel.sameValue("section", "0.75", "0,75"));
        assertFalse(ImportModel.sameValue("required", "35", "36"));
    }

    @Test public void verifyAbsentColumnIsNotCompared() {
        ImportModel.Parsed p = ImportModel.parseParts("assembly;position;name;required\nUD.X077;1;Корпус;1\n", "");
        assertFalse(p.compare.contains("verify"));
        ImportModel.Parsed q = ImportModel.parseParts("assembly;position;name;required;verify\nUD.X077;1;Корпус;1;ok\n", "");
        assertTrue(q.compare.contains("verify"));
        assertEquals(ImportModel.V_OK, q.rows.get(0).get("verify"));
    }

    @Test public void passportRows() {
        ImportModel.Parsed p = ImportModel.parsePassport("no;designation;name;unit;qty;serial\n1;БЛ-1;Блок;шт;1;1\n2;РЛ-2;Реле;шт;3;\n3;ВЫКЛ;Автомат;шт;2;нет\n");
        assertTrue(p.errors.toString(), p.ok());
        assertEquals("1", p.rows.get(1).get("serial_mode"));
        assertEquals("0", p.rows.get(2).get("serial_mode"));
        assertEquals("3", p.rows.get(1).get("qty"));
    }

    @Test public void decimalHelper() {
        assertEquals("1.5", ImportModel.decimal("1,5", "x"));
        assertEquals("", ImportModel.decimal("—", "x"));
        assertEquals("1000", ImportModel.decimal("1 000", "x"));
        try { ImportModel.decimal("-1", "x"); throw new AssertionError(); } catch (IllegalArgumentException expected) { /* ok */ }
    }

    @Test public void passportPositionsGiveQuantityAndWarnOnMismatch() {
        ImportModel.Parsed p = ImportModel.parsePassport("designation;name;qty;positions\n;Реле;;JH.K01, JH.K02, HD.K04\n;Автомат;3;DC.Q01, HD.Q02\n;Блок;1;JH.A03\n");
        assertTrue(p.errors.toString(), p.ok());
        assertEquals("3", p.rows.get(0).get("qty"));
        assertEquals("JH.K01, JH.K02, HD.K04", p.rows.get(0).get("positions"));
        assertEquals(1, p.warningCount);
        assertTrue(p.warnings.get(0).contains("positions 2"));
    }

    @Test public void passportPositionUsedTwiceIsWarned() {
        ImportModel.Parsed p = ImportModel.parsePassport("name;positions\nРеле;JH.K01\nДругое;JH.K01\n");
        assertTrue(p.ok());
        assertTrue(p.warnings.toString(), p.warnings.get(0).contains("JH.K01"));
    }

    @Test public void absentColumnsAreNotCompared() {
        Map<String, Map<String, String>> stored = new HashMap<>();
        ImportModel.Parsed full = ImportModel.parsePassport("no;designation;name;qty;positions\n1;ТЯИЛ.1;Блок;1;JH.A03\n");
        stored.put(full.rows.get(0).key, new HashMap<>(full.rows.get(0).f));
        ImportModel.Parsed old = ImportModel.parsePassport("no;designation;name;qty\n1;ТЯИЛ.1;Блок;1\n");
        ImportModel.Plan plan = ImportModel.plan(old, stored);
        assertEquals(1, plan.unchanged.size());
        assertFalse(old.compare.contains("positions"));
        ImportModel.Parsed wires = ImportModel.parseWires("core;from_device;to_device\n1-W.A;UD.X071;LA.A01.X1\n");
        assertFalse(wires.compare.contains("harness"));
        assertTrue(wires.compare.contains("kind"));
    }
}
