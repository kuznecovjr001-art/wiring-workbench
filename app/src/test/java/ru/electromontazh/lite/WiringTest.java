package ru.electromontazh.lite;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

public class WiringTest {
    @Test public void numberedCoresBelongToOneCable() {
        assertEquals("W.JH012", Wiring.cableOf("", "1-W.JH012"));
        assertEquals("W.JH012", Wiring.cableOf("", "2-W.JH012"));
        assertEquals("1", Wiring.coreLabel("", "1-W.JH012"));
    }

    @Test public void colouredCoresBelongToOneCable() {
        for (String core : new String[]{"Бел. (W.JH001)", "Син. (W.JH001)", "Черн. (W.JH001)"})
            assertEquals("W.JH001", Wiring.cableOf("", core));
        assertEquals("Син.", Wiring.coreLabel("", "Син. (W.JH001)"));
    }

    @Test public void standaloneWireIsNotMergedIntoCable() {
        assertEquals("", Wiring.cableOf("", "LA1305.001"));
        assertEquals("", Wiring.cableOf("", "JH0102.006"));
        assertEquals("LA1305.001", Wiring.coreLabel("", "LA1305.001"));
    }

    @Test public void explicitCableWins() {
        assertEquals("W.LA032", Wiring.cableOf("W.LA032", "3"));
    }

    @Test public void specialOperationsAreDetected() {
        assertEquals(Wiring.SCREEN, Wiring.detectKind("", "Экран (W.JH001)", "UD.X077", "LA.A01.X10"));
        assertEquals(Wiring.RESERVE, Wiring.detectKind("", "Резерв", "UD.X077", ""));
        assertEquals(Wiring.RESERVE, Wiring.detectKind("", "4-W.JH012", "UD.X077", "Резерв"));
        assertEquals(Wiring.OPEN, Wiring.detectKind("", "5-W.JH012", "UD.X077", "Откр."));
        assertEquals(Wiring.PE, Wiring.detectKind("", "PE", "UD.XT062", "JH.A03"));
        assertEquals(Wiring.PE, Wiring.detectKind("", "РЕ1", "UD.XT062", "JH.A03"));
        assertEquals(Wiring.NORMAL, Wiring.detectKind("", "1-W.JH012", "UD.X077", "LA.A01.X10"));
        assertEquals(Wiring.SCREEN, Wiring.detectKind("экран", "W.JH001", "UD.X077", "LA.A01.X10"));
    }

    @Test public void openEndIsNotReserve() {
        assertTrue(Wiring.needsSleeve(Wiring.OPEN));
        assertFalse(Wiring.OPEN.equals(Wiring.detectKind("", "1", "UD.X077", "Резерв")));
        assertEquals("Open end finished", Wiring.sleeveLabel(Wiring.OPEN));
        assertEquals("Sleeve fitted", Wiring.sleeveLabel(Wiring.RESERVE));
    }

    @Test public void englishMarkersAreNotEquipmentTagsOrCompletedConnections() {
        for (int i = 0; i < Wiring.KINDS.length; i++)
            assertEquals(Wiring.KINDS[i], Wiring.parseKind(Wiring.KIND_LABELS[i]));
        assertEquals(Wiring.RESERVE, Wiring.detectKind("", "W1", "K1", "Spare"));
        assertEquals(Wiring.OPEN, Wiring.detectKind("", "W2", "Open end", "K1"));
        assertEquals(Wiring.SCREEN, Wiring.detectKind("", "Shield (C1)", "X1", "OPEN"));
        assertTrue(Wiring.isRealPoint("SPARE.RELAY"));
        assertTrue(Wiring.isRealPoint("OPEN1"));
        assertTrue(Wiring.isRealPoint("RESERVE01"));
        assertFalse(Wiring.isRealPoint("SPARE"));
        assertEquals(Wiring.Z_GROUND, Wiring.zone(Wiring.PANEL_GROUND));
    }

    @Test public void shieldWithAnExplicitOpenEndRequiresFinishingOnEitherSide() {
        Wiring.State byPoint = new Wiring.State(Wiring.SCREEN, "X1", "OPEN", true, false, false);
        Wiring.State byPin = new Wiring.State(Wiring.SCREEN, "", "X1", "Open", "5", false, true, false, false);
        for (Wiring.State s : Arrays.asList(byPoint, byPin)) {
            assertEquals(2, s.required());
            assertEquals(1, s.sleeves());
            assertFalse(s.complete());
            assertFalse(s.otherEndUnknown());
        }
        assertTrue(new Wiring.State(Wiring.SCREEN, "X1", "OPEN", true, false, true).complete());
        assertTrue(new Wiring.State(Wiring.SCREEN, "X1", "", true, false, false).otherEndUnknown());
        assertEquals("Free shield end finished", Wiring.sleeveLabel(Wiring.SCREEN));
    }

    @Test public void unknownKindIsRejected() {
        assertEquals(null, Wiring.parseKind("перемычка?"));
        assertEquals("", Wiring.parseKind(""));
    }

    @Test public void positionsAreNormalized() {
        assertEquals("LA.A01.X2", Wiring.normPos("-LA.A01.X2"));
        assertEquals("UD.XT036", Wiring.normPos(" -ud.xt036 "));
        assertFalse(Wiring.isRealPoint("Резерв"));
        assertFalse(Wiring.isRealPoint("Откр."));
        assertFalse(Wiring.isRealPoint(""));
        assertTrue(Wiring.isRealPoint("-UD.X077"));
    }

    @Test public void zones() {
        assertEquals(Wiring.Z_LA, Wiring.zone("-LA.A01.X10"));
        assertEquals(Wiring.Z_TOP, Wiring.zone("UD.X071"));
        assertEquals(Wiring.Z_TOP, Wiring.zone("UD.X079"));
        assertEquals(Wiring.Z_BOTTOM, Wiring.zone("UD.X080"));
        assertEquals(Wiring.Z_BOTTOM, Wiring.zone("UD.X082"));
        assertEquals(Wiring.Z_GROUND, Wiring.zone("UD.XT062"));
        assertEquals(Wiring.Z_INTERNAL, Wiring.zone("UD.XT036"));
        assertEquals(Wiring.Z_INTERNAL, Wiring.zone("-JH.A03.X1"));
        assertEquals(Wiring.Z_INTERNAL, Wiring.zone("UD.X070"));
        assertEquals(Wiring.Z_NONE, Wiring.zone("Резерв"));
    }

    @Test public void prefixMatchingRespectsBoundaries() {
        assertTrue(Wiring.matchesPrefix("-LA.A01.X10", "LA.A01"));
        assertTrue(Wiring.matchesPrefix("UD.X077", "UD.X077"));
        assertFalse(Wiring.matchesPrefix("UD.X0771", "UD.X077"));
        assertTrue(Wiring.matchesPrefix("JH.A03.X1", "JH"));
        assertFalse(Wiring.matchesPrefix("JHX.A03", "JH"));
        assertTrue(Wiring.matchesPrefix("UD.X075", "UD.X07*"));
        assertTrue(Wiring.matchesAny("DC.K01", "UD.XT062,JH,DC,HD"));
    }

    @Test public void coresFromMark() {
        assertEquals(4, Wiring.coresFromMark("КПСЭнг(А)-FRLS 2х2х0,75"));
        assertEquals(4, Wiring.coresFromMark("кабель 4x1.5"));
        assertEquals(3, Wiring.coresFromMark("ПВС 3×2,5"));
        assertEquals(-1, Wiring.coresFromMark("Провод ТРАНСКАБ-МПОЭнг(А)-HF"));
    }

    @Test public void endsAreIndependent() {
        Wiring.State st = new Wiring.State(Wiring.NORMAL, "UD.X077", "LA.A01.X10", true, false, false);
        assertEquals(2, st.required());
        assertEquals(1, st.done());
        assertFalse(st.complete());
        assertTrue(new Wiring.State(Wiring.NORMAL, "UD.X077", "LA.A01.X10", true, true, false).complete());
    }

    @Test public void reserveNeedsSleeveAndRealEnd() {
        Wiring.State st = new Wiring.State(Wiring.RESERVE, "UD.X077", "Резерв", true, false, false);
        assertTrue(st.needA);
        assertFalse(st.needB);
        assertTrue(st.needSleeve);
        assertFalse(st.complete());
        assertTrue(new Wiring.State(Wiring.RESERVE, "UD.X077", "Резерв", true, false, true).complete());
    }

    @Test public void screenIsAConnectionNotAFreeWire() {
        Wiring.State st = new Wiring.State(Wiring.SCREEN, "UD.X077", "UD.XT062", false, false, false);
        assertEquals(2, st.required());
        assertFalse(st.needSleeve);
    }

    @Test public void naturalSort() {
        List<String> pins = new ArrayList<>(Arrays.asList("a10", "a2", "b1", "a1", "12:A", "6:B"));
        Collections.sort(pins, Wiring::natCompare);
        assertEquals(Arrays.asList("6:B", "12:A", "a1", "a2", "a10", "b1"), pins);
    }

    @Test public void splitPositions() {
        assertEquals(Arrays.asList("JH.K01", "JH.K02", "HD.K04"), Wiring.splitPositions("JH.K01, JH.K02; HD.K04"));
        assertEquals(Arrays.asList("JH.A02"), Wiring.splitPositions("JH. A02"));
        assertEquals(Arrays.asList("DC.Q01"), Wiring.splitPositions("-DC.Q01"));
        assertTrue(Wiring.splitPositions("").isEmpty());
    }

    @Test public void marksWithSeveralGroupsAndGroundingPoints() {
        assertEquals(3, Wiring.coresFromMark("Кабель ТРАНСКАБ-Databus SF/UTP нг(А)-HF 1х2х0.90+1х0.90"));
        assertEquals(2, Wiring.coresFromMark("Кабель ТРАНСКАБ-КМПСПЭнг(А)-FRHF 2х0.75 300"));
        assertEquals(Wiring.Z_GROUND, Wiring.zone("Корпус"));
        assertEquals(Wiring.Z_GROUND, Wiring.zone("Шпилька М6"));
        assertEquals(Wiring.Z_GROUND, Wiring.zone("-JH.A05.PE"));
        assertEquals(Wiring.Z_GROUND, Wiring.zone("JH.A02.PE.2"));
        assertEquals(Wiring.Z_INTERNAL, Wiring.zone("JB.BK27"));
    }
}
