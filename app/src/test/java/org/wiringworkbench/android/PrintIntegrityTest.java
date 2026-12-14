package org.wiringworkbench.android;

import static org.junit.Assert.*;
import android.content.ContentValues;
import android.net.Uri;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class) @Config(sdk=34)
public class PrintIntegrityTest {
    private Db db;
    private long cabinet;
    private List<ContentValues> wires;

    @Before public void setup() {
        db=new Db(RuntimeEnvironment.getApplication());
        cabinet=ConnectionTable.read(("core;from_device;from_pin;to_device;to_pin\n"
                +"W1;X1;01;K1;02\nW2;X1;03;K2;04").getBytes(StandardCharsets.UTF_8),"Стенд").install(db);
        wires=db.wires(cabinet);
    }
    @After public void close() { db.close(); }
    private long job(int... indexes) throws Exception {
        List<Printing.Selection> selection=new ArrayList<>();
        for(int i:indexes) selection.add(new Printing.Selection(Db.id(wires.get(i)),Printing.SIDE_A));
        long id=Printing.createJob(db,cabinet,selection,Printing.T_CORE).job;
        prepare(id);
        return id;
    }
    private void prepare(long id) {
        ContentValues settings=new ContentValues();
        settings.put("material",Printing.MATERIALS[0]);settings.put("diameter",3.2);
        Printing.updateJob(db,id,settings);
        assertTrue(Printing.queue(db,id).ok());
    }

    @Test public void changingTemplateRollsBackAllRowsOnTheFirstWriteFailure() throws Exception {
        long id=job(0,1);
        Printing.move(db,id,Printing.DRAFT);
        var items=Printing.items(db,id);
        long second=Db.id(items.get(1));
        db.getWritableDatabase().execSQL("CREATE TRIGGER reject_second BEFORE UPDATE OF text ON print_items "
                +"WHEN NEW.id="+second+" BEGIN SELECT RAISE(ABORT,'test failure'); END");
        ContentValues update=new ContentValues();
        update.put("template",Printing.T_FULL);
        assertThrows(android.database.sqlite.SQLiteException.class,()->Printing.updateJob(db,id,update));
        assertEquals(Printing.T_CORE,Db.s(db.one("print_jobs",id),"template"));
        assertEquals(Db.s(items.get(0),"text"),Db.s(Printing.items(db,id).get(0),"text"));
    }

    @Test public void activeLegacyRepeatRetainsTheOriginOfAManualLine() throws Exception {
        long id=ManualMarkers.create(db,cabinet,"ABC\n\nDEF");
        prepare(id);
        Printing.move(db,id,Printing.SENT);
        Printing.move(db,id,Printing.CONFIRMED);
        List<ContentValues> source=Printing.items(db,id);
        var selected=List.of(Db.id(source.get(0)));
        long repeat=Printing.reprint(db,id,selected).job;
        long repeated=Db.id(Printing.items(db,repeat).get(0));
        String oldSnapshot=Db.s(source.get(0),"snapshot_json");
        db.set("print_items",repeated,"snapshot_json",oldSnapshot);
        assertThrows(IllegalStateException.class,()->Printing.reprint(db,id,selected));
        assertEquals(oldSnapshot,Db.s(db.one("print_items",repeated),"snapshot_json"));
        assertEquals(1,Printing.reprint(db,id,List.of(Db.id(source.get(1)))).added);
        Printing.move(db,repeat,Printing.CANCELLED);
        assertEquals(1,Printing.reprint(db,id,selected).added);
    }

    @Test public void cancelledAndRepeatedManualLinesKeepDistinctStableIdentities() throws Exception {
        long id=ManualMarkers.create(db,cabinet,"ABC\n\nABC");
        prepare(id);
        Printing.move(db,id,Printing.SENT);
        Printing.move(db,id,Printing.CONFIRMED);
        List<ContentValues> rows=Printing.items(db,id);
        var first=List.of(Db.id(rows.get(0)));
        long repeat=Printing.reprint(db,id,first).job;
        assertThrows(IllegalStateException.class,()->Printing.reprint(db,id,first));
        assertEquals(1,Printing.reprint(db,id,List.of(Db.id(rows.get(1)))).added);
        Printing.move(db,repeat,Printing.CANCELLED);
        assertEquals(1,Printing.reprint(db,id,first).added);
    }

    @Test public void repeatedDeletedConductorKeepsTheOriginalSnapshot() throws Exception {
        long id=job(0);
        Printing.move(db,id,Printing.SENT);
        Printing.move(db,id,Printing.CONFIRMED);
        db.delete("wires",Db.id(wires.get(0)));
        var first=List.of(Db.id(Printing.items(db,id).get(0)));
        long repeated=Printing.reprint(db,id,first).job;
        assertEquals("W1",Db.s(Printing.items(db,repeated).get(0),"text"));
        assertThrows(IllegalStateException.class,()->Printing.reprint(db,id,first));
    }

    @Test public void aLateValidationFailureBlocksCsvAndDoesNotAdvanceTheJob() throws Exception {
        long id=job(0);
        db.set("wires",Db.id(wires.get(1)),"core","W1");
        Printing.createJob(db,cabinet,List.of(new Printing.Selection(Db.id(wires.get(1)),"A")),Printing.T_CORE);
        assertFalse(Printing.validate(db,id).ok());
        try(var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=controller.get();
            Uri uri=Uri.parse("content://test/marks.csv");
            ByteArrayOutputStream target=new ByteArrayOutputStream();
            Shadows.shadowOf(a.getContentResolver()).registerOutputStream(uri,target);
            PrintScreen.exported(a,uri,new PendingExports.Target(cabinet,id,PrintGuard.digest(db,id)));
            assertEquals(0,target.size());
            assertEquals(Printing.QUEUED,Db.s(db.one("print_jobs",id),"status"));
        }
    }

    @Test public void failedCloseAfterCsvBytesDoesNotAuthorizeAutomaticResend() throws Exception {
        long id=job(0);
        try(var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=controller.get();
            Uri uri=Uri.parse("content://test/marks.csv");
            ByteArrayOutputStream target=new ByteArrayOutputStream(){
                @Override public void close() throws IOException {throw new IOException("close");}
            };
            Shadows.shadowOf(a.getContentResolver()).registerOutputStream(uri,target);
            assertThrows(IOException.class,()->PrintScreen.exported(a,uri,new PendingExports.Target(cabinet,id,PrintGuard.digest(db,id))));
            assertTrue(target.size()>0);
            assertEquals(Printing.UNKNOWN,Db.s(db.one("print_jobs",id),"status"));
            assertEquals("unknown",Db.s(Printing.items(db,id).get(0),"status"));
            int bytes=target.size();
            PrintScreen.exported(a,uri,new PendingExports.Target(cabinet,id,PrintGuard.digest(db,id)));
            assertEquals(bytes,target.size());
        }
    }

    @Test public void queueTransitionIsAtomicWhenFinalWriteFails() throws Exception {
        long id=job(0);
        Printing.move(db,id,Printing.DRAFT);
        db.getWritableDatabase().execSQL("CREATE TRIGGER reject_queue BEFORE UPDATE ON print_jobs "
                +"WHEN NEW.status='queued' BEGIN SELECT RAISE(ABORT,'test failure'); END");
        assertThrows(android.database.sqlite.SQLiteException.class,()->Printing.queue(db,id));
        assertEquals(Printing.DRAFT,Db.s(db.one("print_jobs",id),"status"));
    }

    @Test public void staleCsvRequestMustNotOpenOrTruncateDestination() throws Exception {
        long id=job(0);
        ContentValues stale=db.one("print_jobs",id);
        Printing.move(db,id,Printing.DRAFT);
        ContentValues update=new ContentValues();
        update.put("copies",3);
        Printing.updateJob(db,id,update);
        assertTrue(Printing.queue(db,id).ok());
        try(var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=controller.get();
            Uri uri=Uri.parse("content://test/stale.csv");
            boolean[] opened={false};
            Shadows.shadowOf(a.getContentResolver()).registerOutputStreamSupplier(uri,()->{
                opened[0]=true;
                return new ByteArrayOutputStream();
            });
            assertFalse(PrintGuard.export(a,uri,stale,PrintGuard.digest(db,id)));
            assertFalse(opened[0]);
            assertEquals(Printing.QUEUED,Db.s(db.one("print_jobs",id),"status"));
        }
    }

    @Test public void permissionCallbackChecksOrderAndGrantsOnlyOneHandoff() throws Exception {
        long id=job(0,1);
        ContentValues expected=db.one("print_jobs",id);
        try(var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=controller.get();
            assertFalse(PrintGuard.claim(a,expected,List.of("W2","W1")));
            assertEquals(Printing.QUEUED,Db.s(db.one("print_jobs",id),"status"));
            assertTrue(PrintGuard.claim(a,expected,List.of("W1","W2")));
            assertFalse(PrintGuard.claim(a,expected,List.of("W1","W2")));
            assertEquals(Printing.SENT,Db.s(db.one("print_jobs",id),"status"));
        }
    }
}
