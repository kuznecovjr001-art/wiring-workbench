package org.wiringworkbench.android;

import static org.junit.Assert.*;
import android.content.ContentValues;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class) @Config(sdk=34)
public class FieldWorkflowTest {
    private Db db;
    @Before public void open() { db=new Db(RuntimeEnvironment.getApplication()); }
    @After public void close() { db.close(); }
    private ConnectionTable read(String text) {
        return ConnectionTable.read(text.getBytes(StandardCharsets.UTF_8),"Стенд");
    }

    @Test public void htmlAndReportBothUseTheSameReadEvenIfWorkContinuesBeforeSaving() {
        long id=read("core;from_device;to_device;done_a\nA;X1;K1;1").install(db);
        long wire=Db.id(db.wires(id).get(0));
        db.setPointNote(id,"X1","До передачи");
        db.set("wires",wire,"field_note","Принято");
        var snapshot=TableSnapshot.read(db,id);
        assertFalse(db.getReadableDatabase().inTransaction());
        db.setPointNote(id,"X1","После передачи");
        db.set("wires",wire,"field_note","Другое");
        db.set("wires",wire,"done_a",0);
        String report=snapshot.report(db);
        assertTrue(report.contains("До передачи"));
        assertTrue(report.contains("Принято"));
        assertFalse(report.contains("После передачи"));
        assertFalse(report.contains("Другое"));
        long restored=read(snapshot.html(true)).install(db);
        assertTrue(Db.b(db.wires(restored).get(0),"done_a"));
        assertEquals("До передачи",db.pointNotes(restored).get("X1"));
        assertFalse(snapshot.html(false).contains("До передачи"));
        assertFalse(snapshot.html(false).contains("Принято"));
        String malformed=snapshot.html(true).replaceFirst("data-source-sha='[a-fA-F0-9]{64}'","data-source-sha='x'");
        assertThrows(IllegalArgumentException.class,()->read(malformed));
    }

    @Test public void concurrentNotesAreNotLostAndIndependentMeasurementsCanMerge() {
        long id=read("core;from_device;to_device\nA;X1;X2").install(db);
        ContentValues one=db.wires(id).get(0);
        ContentValues two=db.wires(id).get(0);
        ContentValues three=db.wires(id).get(0);
        assertTrue(FieldRecords.saveWire(db,id,one,"","Запись мастера"));
        assertTrue(FieldRecords.saveWire(db,id,two,"2,5",""));
        assertEquals("Запись мастера",Db.s(db.one("wires",Db.id(one)),"field_note"));
        assertFalse(FieldRecords.saveWire(db,id,three,"2,5","Другое"));
        assertEquals("Запись мастера",Db.s(db.one("wires",Db.id(one)),"field_note"));
        assertEquals("2,5",Db.s(db.one("wires",Db.id(one)),"measured_m"));
    }

    @Test public void aDraftCannotApplyToAReassignedWireId() {
        long id=read("core;from_device;to_device\nA;X1;X2").install(db);
        ContentValues row=db.wires(id).get(0);
        db.set("wires",Db.id(row),"to_point","X3");
        assertFalse(FieldRecords.saveWire(db,id,row,"4,75","Проверить"));
        assertFalse(FieldRecords.hasRecord(db.one("wires",Db.id(row))));
    }

    @Test public void distinctFilesWithTheSameNameRemainDistinguishableInTheTablePicker() {
        try (var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=controller.get();
            var first=read("core;from_device;to_device\nA;X1;K1");
            var second=read("core;from_device;to_device\nA;X1;K2");
            first.install(a.db);second.install(a.db);
            org.robolectric.util.ReflectionHelpers.callInstanceMethod(a,"tables");
            var dialog=org.robolectric.Shadows.shadowOf(org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog());
            String items=Arrays.toString(dialog.getItems());
            assertTrue(items,items.contains(first.fileHash.substring(0,8)));
            assertTrue(items,items.contains(second.fileHash.substring(0,8)));
        }
    }

    @Test public void russianHeadersKeepBothContactsIncludingLeadingZeroes() {
        ContentValues row=read("Жгут;Жила;Откуда;Вывод откуда;Место откуда;Позиция  куда;Куда вывод;Куда место;done_a\n"
                +"Ж1;A;X1;001;+101;X2;02;+201;1").rows.get(0);
        assertEquals("001",Db.s(row,"from_pin"));
        assertEquals("02",Db.s(row,"to_pin"));
        assertEquals("+101",Db.s(row,"from_place"));
        assertEquals("+201",Db.s(row,"to_place"));
        assertEquals("X2",Db.s(row,"to_point"));
        assertFalse(MainActivity.state(row).complete());
        assertThrows(IllegalArgumentException.class,
                ()->read("Жила;Откуда;Куда;Позиция куда\nA;X1;X2;X3"));
    }

    @Test public void picksTheDesignatedTableEvenAfterAnUnrelatedHtmlTable() {
        String table=ConnectionTable.html("Стенд",read("core;from_device;to_device\nA;X1;X2").rows);
        String other="<table><tr><th>Жила</th><th>Откуда</th></tr><tr><td>Б</td><td>ZZ</td></tr></table>";
        ContentValues row=read(table.replaceFirst("<table",other+"<table")).rows.get(0);
        assertEquals("A",Db.s(row,"core"));
        assertEquals("X2",Db.s(row,"to_point"));
    }

    @Test public void reserveAndOpenRemainVisibleUntilTheirLastOperation() {
        for (String kind:List.of("Резерв","откр.","open","reserve")) {
            long id=read("core;from_device;Тип операции;done_a\nA;X1;"+kind+";1").install(db);
            ContentValues row=db.wires(id).get(0);
            assertFalse(kind,MainActivity.state(row).complete());
            var entries=EndpointIndex.build(db.endpointRows(id));
            var x=entries.get("X1");
            assertEquals(1,x.connected);
            assertEquals(1,x.contacts);
            assertFalse(kind,x.complete());
            EndpointIndex.updateMark(entries,row,"sleeve_done",true);
            assertTrue(kind,x.complete());
            EndpointIndex.updateMark(entries,row,"sleeve_done",false);
            assertFalse(kind,x.complete());
        }
    }

    @Test public void legacyRussianKindIsRecognizedWithoutRewritingTheTable() {
        long id=read("core;from_device;done_a\nA;X1;1").install(db);
        long wire=Db.id(db.wires(id).get(0));
        db.set("wires",wire,"kind","Резерв");
        assertFalse(MainActivity.state(db.wires(id).get(0)).complete());
        assertFalse(EndpointIndex.build(db.endpointRows(id)).get("X1").complete());
        try (var c=db.getReadableDatabase().rawQuery("SELECT kind FROM wires WHERE id=?",new String[]{""+wire})) {
            assertTrue(c.moveToFirst());
            assertEquals("Резерв",c.getString(0));
        }
    }

    @Test public void unknownOperationDoesNotSilentlyTurnIntoACompletedWire() {
        assertThrows(IllegalArgumentException.class,()->read("core;from_device;kind;done_a\nA;X1;???;1"));
    }

    @Test public void anOldNonstandardTypeSurvivesLocalBackupButCannotCountAsFinished() {
        long id=read("core;from_device;to_device;done_a;done_b\nA;X1;K1;1;1").install(db);
        long wire=Db.id(db.wires(id).get(0));
        db.set("wires",wire,"kind","Нестандартный");
        db.set("wires",wire,"measured_m","1,875");
        db.set("wires",wire,"field_note","Согласовать");
        String html=ConnectionTable.backup("Старое задание",db.wires(id),Map.of("X1","Осмотр"));
        long restored=read(html).install(db);
        ContentValues row=db.wires(restored).get(0);
        assertEquals("Нестандартный",Db.s(row,"kind"));
        assertTrue(Db.b(row,"done_a") && Db.b(row,"done_b"));
        assertEquals("1,875",Db.s(row,"measured_m"));
        assertEquals("Согласовать",Db.s(row,"field_note"));
        assertEquals("Осмотр",db.pointNotes(restored).get("X1"));
        assertFalse(MainActivity.state(row).complete());
        assertFalse(EndpointIndex.build(db.endpointRows(restored)).get("X1").complete());
        assertThrows(IllegalArgumentException.class,()->read(ConnectionTable.html("Обмен",db.wires(id))));
    }

    @Test public void pendingFinishIsCountedOncePerLocationEvenForADeviceLoop() {
        long id=read("core;from_device;to_device;kind;done_a;done_b\nA;X1;X1;open;1;1\nB;X1;X2;reserve;1;1").install(db);
        var rows=db.wires(id);
        var points=EndpointIndex.build(db.endpointRows(id));
        assertEquals(3,points.get("X1").contacts);
        assertFalse(points.get("X1").complete());
        assertFalse(points.get("X2").complete());
        EndpointIndex.updateMark(points,rows.get(1),"sleeve_done",true);
        assertFalse(points.get("X1").complete());
        assertTrue(points.get("X2").complete());
        EndpointIndex.updateMark(points,rows.get(0),"sleeve_done",true);
        assertTrue(points.get("X1").complete());
    }

    @Test public void placesDistinguishRoutesInSearchOnScreenAndInMeasurements() {
        long id=read("core;from_device;from_place;from_pin;to_device;to_place;to_pin;field_note\n"
                +"J;X1;+101;01;X2;+201;02;Отметка\nJ;X1;+102;01;X2;+202;02;Другая").install(db);
        List<ContentValues> wires=db.wires(id);
        assertTrue(WiresScreen.searchMatches(wires.get(0),"+101 X2:02"));
        assertFalse(WiresScreen.searchMatches(wires.get(1),"+101 X2:02"));
        assertTrue(WiresScreen.endText(wires.get(0),true).contains("+101"));
        assertTrue(WiresScreen.endText(wires.get(0),false).contains("+201"));
        var report=Csv.parse(FieldRecords.csv(db,id,Collections.emptyMap()));
        assertTrue(report.get(1).get(3).contains("+101"));
        assertTrue(report.get(1).get(4).contains("+201"));
        assertTrue(report.get(2).get(3).contains("+102"));
        assertTrue(report.get(2).get(4).contains("+202"));
    }

    private android.widget.TextView find(android.view.View view,String text) {
        if (view.getVisibility()!=android.view.View.VISIBLE) return null;
        if (view instanceof android.widget.TextView widget && widget.getText().toString().contains(text)) return widget;
        if (view instanceof android.view.ViewGroup group) for(int i=0;i<group.getChildCount();i++) {
            var match=find(group.getChildAt(i),text);
            if(match!=null)return match;
        }
        return null;
    }

    @Test public void notesFilterFindsCompletedContactsAcrossGroupsAndRestoresAfterRotation() {
        try(var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=controller.get();
            a.cabinet=read("core;from_device;from_pin;to_device;to_pin;done_a;done_b\n"
                    +"A;UD.X100;01;X5;10;1;1\nB;UD.X100;02;X6;12;0;0\nC;XT7;03;X8;15;1;1").install(a.db);
            long selected=a.cabinet;
            a.select(selected);
            long wire=Db.id(a.db.wires(a.cabinet).get(0));
            a.db.set("wires",wire,"field_note","Ждём сверку");
            a.db.setPointNote(a.cabinet,"XT7","Уточнить место");
            a.content.removeAllViews();
            EndpointScreen.show(a);
            var notes=find(a.content,"Notes");
            assertNotNull(notes);
            notes.performClick();
            assertNotNull(find(a.content,"UD.X100"));
            assertNotNull(find(a.content,"X5"));
            assertNotNull(find(a.content,"XT7"));
            assertNull(find(a.content,"X6"));
            // The launcher remembers a different table, selected in a second window.
            Theme.prefs(a).edit().putLong("table",1).apply();
            controller.recreate();
            a=controller.get();
            assertEquals(selected,a.cabinet);
            a.content.removeAllViews();
            EndpointScreen.show(a);
            assertNotNull(find(a.content,"XT7"));
            assertNull(find(a.content,"X6"));
            a.openConnections("UD.X100");
            a.content.removeAllViews();
            org.robolectric.util.ReflectionHelpers.callInstanceMethod(a,"wires");
            assertNotNull(find(a.content,"Ждём сверку"));
            assertNull(find(a.content,"X6"));
            assertTrue(Db.b(a.db.one("wires",wire),"done_a"));
            a.openConnections("XT7");
            a.content.removeAllViews();
            org.robolectric.util.ReflectionHelpers.callInstanceMethod(a,"wires");
            assertNotNull(find(a.content,"Уточнить место"));
            assertNotNull(find(a.content,"X8"));
        }
    }

    @Test public void wireSearchIncludesTheLatestNoteEvenAfterACachedSearch() {
        long id=read("core;from_device;to_device\nA;X1;X2").install(db);
        var wire=db.wires(id).get(0);
        assertFalse(WiresScreen.searchMatches(wire,"Смена"));
        assertTrue(FieldRecords.saveWire(db,id,wire,"","Смена Б"));
        assertTrue(WiresScreen.searchMatches(wire,"x2 смена"));
        assertTrue(FieldRecords.saveWire(db,id,wire,"",""));
        assertFalse(WiresScreen.searchMatches(wire,"СМЕНА"));
    }
}
