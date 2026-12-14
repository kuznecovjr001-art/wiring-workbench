package org.wiringworkbench.android;

import static org.junit.Assert.*;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,instrumentedPackages="org.wiringworkbench.android")
public class WorkCopyTest {
    @Before public void start() {
    }

    private static ConnectionTable parse(String csv) {
        return ConnectionTable.read(csv.getBytes(StandardCharsets.UTF_8),"Стол 01");
    }
    private static long original(Db db) {
        long id=parse("core;from_device;from_pin;to_device;to_pin;kind;source_ref;source_key\n"+
                "C1;X1;01;X2;002;normal;Лист 02;S1\n"+
                "C2;;Откр.;;Откр.;reserve;Лист 03;S2").install(db);
        var rows=db.wires(id);
        db.set("wires",Db.id(rows.get(0)),"done_a",1);
        db.set("wires",Db.id(rows.get(0)),"done_b",1);
        db.set("wires",Db.id(rows.get(0)),"field_note","Принято А");
        db.set("wires",Db.id(rows.get(1)),"measured_m","1,302");
        db.set("wires",Db.id(rows.get(1)),"sleeve_done",1);
        db.set("wires",Db.id(rows.get(1)),"sleeve_b_done",1);
        db.setPointNote(id,"X1","Осмотр А");
        return id;
    }

    private static int option(String part) {
        var dialog=Shadows.shadowOf(ShadowAlertDialog.getLatestAlertDialog());
        CharSequence[] items=dialog.getItems();
        for (int i=0;i<items.length;i++) if(items[i].toString().contains(part))return i;
        throw new AssertionError(part+" "+Arrays.toString(items));
    }

    private static EditText input(View view) {
        if (view instanceof EditText) return (EditText)view;
        if (view instanceof ViewGroup group) for(int i=0;i<group.getChildCount();i++) {
            EditText field=input(group.getChildAt(i));
            if(field!=null)return field;
        }
        return null;
    }

    private static void finishFiles() throws Exception {
        ShadowLooper.idleMainLooper();
        for(Thread t:Thread.getAllStackTraces().keySet()) if("wiring-files".equals(t.getName())) {
            t.join(8000);
            assertFalse(t.isAlive());
        }
        ShadowLooper.idleMainLooper();
    }

    @Test public void workingOnTheNextPhysicalCabinetStartsCleanAndNeverResetsTheFirst() throws Exception {
        try(var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=controller.get();
            long id=original(a.db);
            a.select(id);
            ReflectionHelpers.callInstanceMethod(a,"tables");
            int index=option("New panel from this table");
            Shadows.shadowOf(ShadowAlertDialog.getLatestAlertDialog()).clickOnItem(index);
            var prompt=ShadowAlertDialog.getLatestAlertDialog();
            View top=prompt.getWindow().getDecorView();
            EditText number=input(top);
            assertNotNull(number);
            number.setText("   ");
            prompt.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            assertTrue(prompt.isShowing());
            number.setText("008-Б");
            controller.recreate();
            a=controller.get();
            assertFalse(prompt.isShowing());
            var current=ShadowAlertDialog.getLatestAlertDialog();
            assertEquals("008-Б",input(current.getWindow().getDecorView()).getText().toString());
            current.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            finishFiles();
            long next=a.cabinet;
            assertNotEquals(id,next);
            assertEquals("008-Б",Db.s(a.db.one("cabinets",next),"serial"));
            assertTrue(a.printFileStem().contains("008-Б"));
            assertTrue(a.db.pointNotes(next).isEmpty());
            assertEquals("Осмотр А",a.db.pointNotes(id).get("X1"));
            assertTrue(Printing.jobs(a.db,next).isEmpty());
            var rows=a.db.wires(next);
            assertEquals(2,rows.size());
            assertEquals("002",Db.s(rows.get(0),"to_pin"));
            assertEquals("Лист 03",Db.s(rows.get(1),"source_ref"));
            assertEquals("S2",Db.s(rows.get(1),"source_key"));
            for(ContentValues row:rows) {
                for(String mark:List.of("done_a","done_b","sleeve_done","sleeve_b_done"))assertFalse(Db.b(row,mark));
                assertFalse(FieldRecords.hasRecord(row));
            }
            assertTrue(Db.b(a.db.wires(id).get(0),"done_b"));
            assertTrue(Db.b(a.db.wires(id).get(1),"sleeve_b_done"));
            ReflectionHelpers.callInstanceMethod(a,"tables");
            assertTrue(option("008-Б")>=0);
        }
    }

    @Test public void compactCopiesAndHtmlRetainTheNumberAndBothEndsAtTheExactRevision() {
        try (Db db=new Db(RuntimeEnvironment.getApplication())) {
            long id=original(db);
            var source=TableSnapshot.read(db,id);
            long work=source.newCabinet("СМ-001").install(db);
            assertThrows(IllegalStateException.class,()->source.newCabinet("см-001").install(db));
            String digest=Db.s(db.one("cabinets",id),"source_sha");
            assertEquals(digest,Db.s(db.one("cabinets",work),"source_sha"));
            db.setPointNote(work,"X2","Проверить\nтемпературу");
            var row=db.wires(work).get(1);
            db.set("wires",Db.id(row),"sleeve_done",1);
            db.set("wires",Db.id(row),"sleeve_b_done",1);
            db.set("wires",Db.id(row),"field_note","Не терять <метку> и \"символы\"");
            db.set("wires",Db.id(row),"measured_m","1,302");
            var snapshot=TableSnapshot.read(db,work);
            assertTrue(snapshot.report(db).contains("СМ-001"));
            for(String file:List.of(snapshot.copy(),snapshot.html(true))) {
                long loaded=parse(file).install(db);
                assertNotEquals(work,loaded);
                assertEquals(loaded,parse(file).install(db));
                var saved=db.wires(loaded).get(1);
                assertEquals("СМ-001",Db.s(db.one("cabinets",loaded),"serial"));
                assertEquals(digest,Db.s(db.one("cabinets",loaded),"source_sha"));
                assertEquals("Не терять <метку> и \"символы\"",Db.s(saved,"field_note"));
                assertEquals("1,302",Db.s(saved,"measured_m"));
                assertEquals(db.pointNotes(work),db.pointNotes(loaded));
                assertTrue(Db.b(saved,"sleeve_done"));
                assertTrue(Db.b(saved,"sleeve_b_done"));
                assertEquals(snapshot.copy(),TableSnapshot.read(db,loaded).copy());
            }
            String share=snapshot.html(false);
            assertFalse(share.contains("температуру"));
            assertFalse(share.contains("символы"));
            assertEquals("СМ-001",parse(share).serial);
            assertThrows(IllegalArgumentException.class,()->parse(snapshot.copy().replace("СМ-001","СМ-002")));
            assertThrows(IllegalArgumentException.class,()->parse(snapshot.copy().substring(0,100)));
            assertThrows(IllegalArgumentException.class,()->parse("{\"schema\":\"schemes-endpoint-marks-v1\"}"));
        }
    }

    @Test public void compactCopiesRoundTripAnOversizedHtmlWithoutChangingTheEightMiBLimit() {
        ContentValues wire=parse("core;from_device;note\nA;X1;"+"&".repeat(4000)).rows.get(0);
        List<ContentValues> all=Collections.nCopies(450,wire);
        assertThrows(IllegalArgumentException.class,()->ConnectionTable.backup("Стенд",all,Collections.emptyMap()));
        String json=WorkCopy.encode("Стенд","A-03","a".repeat(64),all,Collections.emptyMap(),false);
        var restored=parse(json);
        assertEquals(450,restored.rows.size());
        assertEquals("&".repeat(4000),Db.s(restored.rows.get(449),"note"));
    }

    @Test public void rawZeroAndLengthFromAnotherDocumentStaySeparateInTheNewCabinet() {
        try(Db db=new Db(RuntimeEnvironment.getApplication())) {
            long source=parse("core;from_device;length;previous_length\nA;X1;0;1.25\nB;X2;1.1;").install(db);
            long next=TableSnapshot.read(db,source).newCabinet("A/02").install(db);
            var first=db.wires(next).get(0);
            assertEquals("0",Db.s(db.one("wires",Db.id(first)),"length"));
            assertEquals("1.25",Db.s(first,"previous_length"));
            assertEquals("0",Db.s(first,"raw_length"));
            assertFalse(db.wires(next).get(1).containsKey("raw_length"));
        }
    }

    @Test public void delayedConfirmationCannotUnexpectedlySelectSomeoneElsesEditedCopy() {
        try (Db db=new Db(RuntimeEnvironment.getApplication())) {
            long id=original(db);
            byte[] copy=TableSnapshot.read(db,id).copy().getBytes(StandardCharsets.UTF_8);
            ConnectionTable first=ConnectionTable.openOrRead(db,copy,"Первое окно");
            ConnectionTable second=ConnectionTable.openOrRead(db,copy,"Второе окно");
            assertEquals(-1,second.existingId);
            long loaded=first.install(db);
            db.set("wires",Db.id(db.wires(loaded).get(0)),"done_b",0);
            assertThrows(IllegalStateException.class,()->second.install(db));
            ConnectionTable reopened=ConnectionTable.openOrRead(db,copy,"Повтор");
            assertEquals(loaded,reopened.install(db));
            assertFalse(Db.b(db.wires(loaded).get(0),"done_b"));
        }
    }

    @Test public void differentSpellingOfTheSameShaDoesNotBypassTheDuplicateNumberGuard() {
        try (Db db=new Db(RuntimeEnvironment.getApplication())) {
            long id=original(db);
            long cabinet=TableSnapshot.read(db,id).newCabinet("А-008").install(db);
            String sha=Db.s(db.one("cabinets",cabinet),"source_sha");
            var html=TableSnapshot.read(db,cabinet).html(true).replace(sha,sha.toLowerCase(Locale.ROOT));
            assertTrue(ConnectionTable.hasSerial(db,parse(html).source(),"а-008"));
        }
    }

    @Test public void finishingAnAsynchronousInstallMustLeaveAnOpenDraftOnItsOwnCabinet() throws Exception {
        try(var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=controller.get();
            long id=original(a.db);
            a.select(id);
            java.util.concurrent.CountDownLatch started=new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.CountDownLatch go=new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.Callable<ConnectionTable> source=()->{
                started.countDown();
                if(!go.await(10,java.util.concurrent.TimeUnit.SECONDS))throw new AssertionError();
                return TableSnapshot.read(a.db,id).newCabinet("LAB-NEW");
            };
            ReflectionHelpers.callInstanceMethod(a,"install",
                    ReflectionHelpers.ClassParameter.from(java.util.concurrent.Callable.class,source));
            assertTrue(started.await(5,java.util.concurrent.TimeUnit.SECONDS));
            var wire=a.db.wires(id).get(0);
            FieldRecords.editWire(a,wire,a::render);
            a.fieldDraft.note.setText("Незаконченная запись");
            go.countDown();
            finishFiles();
            assertEquals(3,a.db.rows("cabinets",null,null,null,null).size());
            assertEquals(id,a.cabinet);
            assertTrue(a.fieldDraft.dialog.isShowing());
            a.fieldDraft.dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            assertEquals("Незаконченная запись",Db.s(a.db.one("wires",Db.id(wire)),"field_note"));
        }
    }

    @Test public void sameNameAndNumberKeepAnIdentifiableFileAndHeaderInEachCopy() {
        try(var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=controller.get();
            long id=original(a.db);
            long other=parse(TableSnapshot.read(a.db,id).copy()).install(a.db);
            a.select(id);
            String filename=a.printFileStem();
            a.select(other);
            assertNotEquals(filename,a.printFileStem());
        }
    }

    @Test public void doNotCommitWorkWhichCannotBeReadOrCopiedBack() {
        String tooLong="Д".repeat(1_100_000);
        try(var db=new Db(RuntimeEnvironment.getApplication())) {
            long id=original(db);
            ContentValues row=db.wires(id).get(0);
            assertThrows(IllegalArgumentException.class,
                    ()->FieldRecords.saveWire(db,id,row,"1".repeat(4097),"старая длина"));
            assertThrows(IllegalArgumentException.class,()->FieldRecords.saveWire(db,id,row,"",tooLong));
            assertEquals("Принято А",Db.s(db.one("wires",Db.id(row)),"field_note"));
        }
    }

    @Test public void overlongNotesAndReferencesAreRejectedBeforeOpeningTheTable() {
        String tooLong="Я".repeat(1_100_000);
        for(String field:List.of("source_ref","field_note"))
            assertThrows(IllegalArgumentException.class,()->parse("core;from_device;"+field+"\nC1;X1;"+tooLong));
        var row=parse("core;from_device\nC1;X1").rows;
        String bad=WorkCopy.encode("Стенд","","a".repeat(64),row,Map.of("X1",tooLong),false);
        assertThrows(IllegalArgumentException.class,()->parse(bad));
    }

    @Test public void workNumbersWithDifferentSeparatorsHaveDifferentExportNames() {
        try(var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=controller.get();
            TableSnapshot original=TableSnapshot.read(a.db,original(a.db));
            Set<String> names=new HashSet<>();
            for(String serial:List.of("012/А","012_А","012 А","012-А")) {
                a.select(original.newCabinet(serial).install(a.db));
                String stem=a.printFileStem();
                assertFalse(stem.contains("/"));
                assertTrue(stem,names.add(stem));
            }
        }
    }

    @Test public void menuOffersACompactBackupForRowsThatCannotFitInHtml() {
        try(var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=controller.get();
            a.select(original(a.db));
            a.menu();
            assertTrue(option("Save work")>=0);
        }
    }
}
