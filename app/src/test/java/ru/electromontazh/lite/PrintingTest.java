package ru.electromontazh.lite;

import static org.junit.Assert.*;

import android.content.ContentValues;
import android.content.Context;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** Print jobs: exact selection, stable order, dedup, lifecycle, no replay, printing ≠ montage. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class PrintingTest {
    private final Context context = RuntimeEnvironment.getApplication();
    private Db db;
    private long cabinet;

    @Before public void setUp() {
        db = new Db(context, null);
        cabinet = db.createGenericCabinet("Training Cabinet", "1", Catalog.TYPE_CUSTOM, "");
        StringBuilder csv = new StringBuilder("core;from_device;from_pin;to_device;to_pin;section;kind\n");
        for (int i = 1; i <= 80; i++) csv.append("W").append(i).append(";UD.X077;a").append(i).append(";LA.A01.X10;A").append(i).append(";1,5;normal\n");
        csv.append("Резерв (W.R1);UD.X077;b1;Резерв;;;reserve\n");
        ImportModel.Parsed parsed = ImportModel.parseWires(csv.toString());
        assertTrue(parsed.errors.toString(), parsed.ok());
        db.applyImport(cabinet, ImportModel.plan(parsed, db.existing(cabinet, ImportModel.WIRES)), false, "p.csv");
    }

    @After public void tearDown() { db.close(); }

    private List<Printing.Selection> ends(int count, String side) {
        List<Printing.Selection> out = new ArrayList<>();
        for (ContentValues w : db.wires(cabinet)) if (out.size() < count && Printing.hasEnd(w, side)) out.add(new Printing.Selection(Db.id(w), side));
        return out;
    }

    private long readyJob(List<Printing.Selection> selection) throws Exception {
        long job = Printing.createJob(db, cabinet, selection, Printing.T_CORE).job;
        ContentValues cv = new ContentValues();
        cv.put("material", Printing.MATERIALS[0]); cv.put("diameter", 3.2); cv.put("label_length", 25.0); cv.put("copies", 1);
        Printing.updateJob(db, job, cv);
        return job;
    }

    @Test public void oneSelectedEndGivesExactlyOneMarker() throws Exception {
        Printing.Created c = Printing.createJob(db, cabinet, ends(1, Printing.SIDE_B), Printing.T_CORE);
        List<ContentValues> items = Printing.items(db, c.job);
        assertEquals(1, items.size());
        assertEquals("W1", Db.s(items.get(0), "text"));
        assertEquals("B", Db.s(items.get(0), "side"));
    }

    @Test public void twentyOfEightyAreOrderedNaturallyAndTextsComeFromSource() throws Exception {
        List<Printing.Selection> twenty = ends(20, Printing.SIDE_A);
        Collections.reverse(twenty);
        Printing.Created c = Printing.createJob(db, cabinet, twenty, Printing.T_CORE_OTHER);
        List<ContentValues> items = Printing.items(db, c.job);
        assertEquals(20, items.size());
        assertEquals("W1 → LA.A01.X10:A1", Db.s(items.get(0), "text"));
        assertEquals("W2 → LA.A01.X10:A2", Db.s(items.get(1), "text"));
        assertEquals("W20 → LA.A01.X10:A20", Db.s(items.get(19), "text"));
    }

    @Test public void reserveWithoutContactGetsNoMarkerEnd() {
        for (ContentValues w : db.wires(cabinet)) if ("reserve".equals(Db.s(w, "kind"))) {
            assertTrue(Printing.hasEnd(w, Printing.SIDE_A));
            assertFalse("Резерв is not a contact", Printing.hasEnd(w, Printing.SIDE_B));
            try { Printing.createJob(db, cabinet, Collections.singletonList(new Printing.Selection(Db.id(w), Printing.SIDE_B)), Printing.T_CORE); fail(); }
            catch (Exception expected) { }
        }
    }

    @Test public void sameEndIsNotAddedToTwoActiveJobsButIsFreedByCancel() throws Exception {
        long first = Printing.createJob(db, cabinet, ends(5, Printing.SIDE_A), Printing.T_CORE).job;
        Printing.Created second = Printing.createJob(db, cabinet, ends(6, Printing.SIDE_A), Printing.T_CORE);
        assertEquals(5, second.skipped);
        assertEquals(1, second.added);
        Printing.move(db, first, Printing.CANCELLED);
        assertEquals(5, Printing.createJob(db, cabinet, ends(5, Printing.SIDE_A), Printing.T_CORE).added);
    }

    @Test public void lifecycleBlocksReplayAndUnknownNeverRetriesItself() throws Exception {
        long job = readyJob(ends(3, Printing.SIDE_A));
        assertTrue(Printing.queue(db, job).ok());
        assertEquals(Printing.QUEUED, Db.s(db.one("print_jobs", job), "status"));
        Printing.move(db, job, Printing.SENT);
        try { Printing.move(db, job, Printing.SENT); fail("a sent job cannot be sent again"); } catch (IllegalStateException expected) { }
        assertEquals("ends of a sent job are not silently re-queued", 3, Printing.createJob(db, cabinet, ends(3, Printing.SIDE_A), Printing.T_CORE).skipped);
        try { Printing.updateJob(db, job, new ContentValues()); fail("sent job is frozen"); } catch (IllegalStateException expected) { }
        Printing.move(db, job, Printing.UNKNOWN);
        assertFalse(Printing.canMove(Printing.UNKNOWN, Printing.SENT));
        assertFalse(Printing.canMove(Printing.UNKNOWN, Printing.QUEUED));
        for (ContentValues item : Printing.items(db, job)) assertEquals("unknown", Db.s(item, "status"));
        Printing.move(db, job, Printing.FAILED);
        Printing.Created again = Printing.reprint(db, job, Collections.singletonList(Db.id(Printing.items(db, job).get(1))));
        assertEquals(1, again.added);
        assertEquals(Printing.DRAFT, Db.s(db.one("print_jobs", again.job), "status"));
        assertEquals(Db.s(Printing.items(db, job).get(1), "text"), Db.s(Printing.items(db, again.job).get(0), "text"));
    }

    @Test public void printingNeverMarksMontage() throws Exception {
        long job = readyJob(ends(80, Printing.SIDE_A));
        Printing.queue(db, job);
        Printing.move(db, job, Printing.SENT);
        Printing.move(db, job, Printing.CONFIRMED);
        assertEquals(0, db.summary(cabinet).endsDone);
        assertEquals(0, CabinetWork.cabinetProgress(db, cabinet).done());
    }

    @Test public void diameterEqualToWireSectionNeedsExplicitConfirmation() throws Exception {
        long job = readyJob(ends(2, Printing.SIDE_A));
        ContentValues cv = new ContentValues(); cv.put("diameter", 1.5);
        Printing.updateJob(db, job, cv);
        Printing.Check check = Printing.validate(db, job);
        assertFalse(check.ok());
        assertTrue(check.errors.get(0).contains("matches the wire cross-section"));
        cv = new ContentValues(); cv.put("diameter_checked", 1);
        Printing.updateJob(db, job, cv);
        assertTrue(Printing.validate(db, job).ok());
    }

    @Test public void missingMaterialAndSizesAreRejected() throws Exception {
        long job = Printing.createJob(db, cabinet, ends(1, Printing.SIDE_A), Printing.T_CORE).job;
        Printing.Check check = Printing.queue(db, job);
        assertFalse(check.ok());
        assertEquals(Printing.DRAFT, Db.s(db.one("print_jobs", job), "status"));
        assertTrue(check.errors.contains("Choose the stock actually loaded."));
        assertTrue(check.errors.contains("Enter the diameter printed on the stock, in mm."));
        assertFalse("length 0 means automatic", String.join(" ", check.errors).contains("Marker length"));
    }

    @Test public void csvCarriesSnapshotMaterialAndUsbNeedsHost() throws Exception {
        long job = readyJob(ends(2, Printing.SIDE_B));
        String csv = Printing.csv(db, job);
        assertTrue(csv.contains("LA.A01.X10:A1"));
        assertTrue(csv.contains("UD.X077:a1"));
        assertTrue(csv.contains(Printing.MATERIALS[0]));
        assertTrue(Printing.transportState(Printing.CSV, false).isEmpty());
        assertTrue(Printing.transportState(Printing.USB_T1000, true).isEmpty());
        assertTrue(Printing.transportState(Printing.USB_T1000, false).contains("USB Host"));
    }

    @Test public void templateChangeRewritesDraftTextsAndDeletingCabinetRemovesJobs() throws Exception {
        long job = readyJob(ends(1, Printing.SIDE_A));
        ContentValues cv = new ContentValues(); cv.put("template", Printing.T_CORE_HERE);
        Printing.updateJob(db, job, cv);
        assertEquals("W1 UD.X077:a1", Db.s(Printing.items(db, job).get(0), "text"));
        db.deleteCabinet(cabinet);
        assertTrue(db.rows("print_items", null, null, null, null).isEmpty());
    }

    @Test public void foreignCabinetWireIsRejected() {
        long other = db.createGenericCabinet("Other cabinet", "2", Catalog.TYPE_CUSTOM, "");
        long wire = Db.id(db.wires(cabinet).get(0));
        try { Printing.createJob(db, other, Collections.singletonList(new Printing.Selection(wire, Printing.SIDE_A)), Printing.T_CORE); fail(); }
        catch (Exception expected) { assertTrue(expected.getMessage().contains("another panel")); }
    }
}
