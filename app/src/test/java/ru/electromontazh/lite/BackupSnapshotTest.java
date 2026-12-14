package ru.electromontazh.lite;

import static org.junit.Assert.*;

import android.content.ContentValues;
import android.content.Context;
import android.database.CursorWrapper;
import android.database.sqlite.SQLiteCursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import java.io.*;
import java.nio.file.Files;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipInputStream;
import org.json.JSONObject;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

/** Real SQLite interleavings; no sleeps and no production hooks or factory data. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class BackupSnapshotTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private Context context;
    private Db db;
    private SQLiteDatabase sql;
    private ExecutorService writer;
    private Future<?> pending;
    private AtomicBoolean reached;
    private long cabinet, wire;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        db = new Db(context, new File(temp.getRoot(), "source.db").getAbsolutePath());
        sql = db.getWritableDatabase();
        writer = Executors.newSingleThreadExecutor();
        cabinet = db.createGenericCabinet("Synthetic", "1", "TEST", "r1");
        wire = addWire(cabinet);
    }

    @After public void tearDown() throws Exception {
        ReflectionHelpers.setField(sql, "mCursorFactory", null);
        writer.shutdownNow();
        assertTrue("writer stopped", writer.awaitTermination(10, TimeUnit.SECONDS));
        db.close();
    }

    private long addWire(long cab) {
        ContentValues v = new ContentValues();
        v.put("cabinet_id", cab); v.put("core", "TEST-1");
        v.put("from_point", "TEST.X1"); v.put("from_pin", "1");
        v.put("to_point", "TEST.X2"); v.put("to_pin", "2");
        v.put("source_ref", "synthetic:1");
        return sql.insertOrThrow("wires", null, v);
    }

    private void transaction(Runnable change) {
        sql.beginTransaction();
        try { change.run(); sql.setTransactionSuccessful(); }
        finally { sql.endTransaction(); }
    }

    private static void await(CountDownLatch latch) {
        try { assertTrue("writer reached barrier", latch.await(10, TimeUnit.SECONDS)); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AssertionError(e); }
    }

    private static void join(Future<?> task) {
        try { task.get(10, TimeUnit.SECONDS); }
        catch (Exception e) { throw new AssertionError("writer did not complete", e); }
    }

    /** The table has been materialized and its cursor released; the next table is not read yet. */
    private void afterTable(String table, Runnable action) {
        Thread reader = Thread.currentThread();
        reached = new AtomicBoolean();
        SQLiteDatabase.CursorFactory factory = (database, driver, editTable, query) ->
                new CursorWrapper(new SQLiteCursor(driver, editTable, query)) {
                    @Override public void close() {
                        super.close();
                        if (Thread.currentThread() == reader && query.toString().contains(" FROM " + table + " ")
                                && reached.compareAndSet(false, true)) action.run();
                    }
                };
        ReflectionHelpers.setField(sql, "mCursorFactory", factory);
    }

    private void interleaveAfter(String table, Runnable change) {
        afterTable(table, () -> {
            CountDownLatch started = new CountDownLatch(1);
            pending = writer.submit(() -> { started.countDown(); transaction(change); });
            await(started);
            // Without a snapshot, force the commit into the gap. With a transaction the writer may be locked out:
            // waiting for its commit here would deadlock. The oracle below checks data, not transaction flags.
            if (!sql.inTransaction()) join(pending);
        });
    }

    private JSONObject snapshot() throws Exception {
        JSONObject root = new JSONObject(db.backupJson());
        assertTrue("interleaving actually exercised", reached.get());
        join(pending);
        try (Db restored = new Db(context, null)) {
            restored.restoreJson(root.toString()); // includes FK and ownership validation
            assertEquals(root.getJSONArray("wires").length(), restored.rows("wires", null, null, null, null).size());
        }
        return root;
    }

    @Test public void creationCannotLeaveChildrenWithoutTheirCabinetInTheCopy() throws Exception {
        interleaveAfter("cabinets", () -> addWire(db.createGenericCabinet("Synthetic", "2", "TEST", "r1")));
        JSONObject root = snapshot();
        assertEquals(1, root.getJSONArray("cabinets").length());
        assertEquals(1, root.getJSONArray("wires").length());
        assertEquals(2, db.cabinets().size());
    }

    @Test public void deletionCannotStripChildrenFromTheCapturedCabinet() throws Exception {
        interleaveAfter("cabinets", () -> db.deleteCabinet(cabinet));
        JSONObject root = snapshot();
        assertEquals(1, root.getJSONArray("cabinets").length());
        assertEquals(1, root.getJSONArray("wires").length());
        assertTrue(db.cabinets().isEmpty());
    }

    @Test public void marksAndTheirJournalAreFromTheSameState() throws Exception {
        db.markWire(cabinet, wire, "done_a", true);
        interleaveAfter("wires", () -> {
            db.markWire(cabinet, wire, "done_a", false);
            db.markWire(cabinet, wire, "done_b", true);
        });
        JSONObject root = snapshot();
        JSONObject w = root.getJSONArray("wires").getJSONObject(0);
        assertEquals(1, w.getInt("done_a")); assertEquals(0, w.getInt("done_b"));
        assertEquals("mark and journal cannot be from opposite sides of the commit", 1, root.getJSONArray("mark_log").length());
        assertFalse(Db.b(db.one("wires", wire), "done_a"));
        assertTrue(Db.b(db.one("wires", wire), "done_b"));
        assertEquals(3, db.markLog(cabinet, 0).size());
    }

    @Test public void zipPhotosComeFromCapturedRowsEvenIfLiveReferencesChange() throws Exception {
        File photos = temp.newFolder("photos");
        byte[] png = java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==");
        File old = new File(photos, "old.png"), newer = new File(photos, "new.png");
        Files.write(old.toPath(), png); Files.write(newer.toPath(), png);
        long note = db.addNote(cabinet, "TEST.X1", old.getAbsolutePath());
        interleaveAfter(Db.TABLES[Db.TABLES.length - 1], () -> db.set("object_notes", note, "photo", newer.getAbsolutePath()));
        ByteArrayOutputStream out = new ByteArrayOutputStream() {
            @Override public synchronized void write(byte[] b, int off, int len) {
                assertFalse("ZIP I/O is outside the database snapshot", sql.inTransaction());
                super.write(b, off, len);
            }
        };
        Db.BackupResult result = db.writeBackup(out, photos);
        assertTrue(reached.get()); join(pending);
        assertEquals(1, result.photos); assertTrue(result.missing.isEmpty());
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            JSONObject root = new JSONObject(Db.zipRows(zip));
            assertEquals(old.getAbsolutePath(), root.getJSONArray("object_notes").getJSONObject(0).getString("photo"));
            assertEquals("old.png", root.getJSONArray("photo_files").getJSONObject(0).getString("name"));
            assertEquals("photos/old.png", zip.getNextEntry().getName());
            assertArrayEquals(png, zip.readAllBytes());
            assertNull(zip.getNextEntry());
        }
        // Force restore to use the archived bytes, not an existing file at the recorded source path.
        assertTrue(old.delete());
        try (Db restored = new Db(context, null)) {
            File restoredPhotos = temp.newFolder("restored");
            assertTrue(restored.restoreZip(new ByteArrayInputStream(out.toByteArray()), restoredPhotos).isEmpty());
            assertArrayEquals(png, Files.readAllBytes(new File(restored.notes(cabinet, "TEST.X1").get(0).getAsString("photo")).toPath()));
        }
    }

    @Test public void missingCapturedPhotoIsReportedWithoutLosingItsReference() throws Exception {
        File photos = temp.newFolder("missing-photos");
        File missing = new File(photos, "missing.png");
        db.addNote(cabinet, "TEST.X1", missing.getAbsolutePath());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Db.BackupResult result = db.writeBackup(out, photos);
        assertEquals(0, result.photos); assertTrue(result.missing.containsKey("missing.png"));
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            JSONObject root = new JSONObject(Db.zipRows(zip));
            assertEquals(missing.getAbsolutePath(), root.getJSONArray("object_notes").getJSONObject(0).getString("photo"));
            assertEquals("missing.png", root.getJSONArray("photo_missing").getJSONObject(0).getString("name"));
            assertEquals(0, root.getJSONArray("photo_files").length());
        }
    }

    @Test public void anotherHelperCanOpenAndReadWhileTheSnapshotIsCaptured() throws Exception {
        afterTable("cabinets", () -> join(writer.submit(() -> {
            try (Db reader = new Db(context, sql.getPath())) {
                assertEquals(1, reader.cabinets().size());
                assertEquals(1, reader.wires(cabinet).size());
            }
        })));
        JSONObject root = new JSONObject(db.backupJson());
        assertTrue(reached.get());
        assertEquals(1, root.getJSONArray("wires").length());
    }

    @Test public void failedReadReleasesTheSnapshotAndAllowsAnotherWriter() throws Exception {
        afterTable("wires", () -> { throw new SQLiteException("injected read failure"); });
        try { db.backupJson(); fail("read must fail"); }
        catch (SQLiteException expected) { assertTrue(expected.getMessage().contains("injected")); }
        assertTrue(reached.get()); assertFalse(sql.inTransaction());
        ReflectionHelpers.setField(sql, "mCursorFactory", null);
        join(writer.submit(() -> transaction(() -> db.set("cabinets", cabinet, "name", "after failure"))));
        assertEquals("after failure", new JSONObject(db.backupJson()).getJSONArray("cabinets").getJSONObject(0).getString("name"));
    }

    @Test public void failedOutputDoesNotHoldTheDatabaseTransaction() throws Exception {
        try {
            db.writeBackup(new OutputStream() {
                @Override public void write(int b) throws IOException {
                    assertFalse(sql.inTransaction());
                    throw new IOException("injected output failure");
                }
            }, temp.newFolder("empty-photos"));
            fail("output must fail");
        } catch (IOException expected) { assertTrue(expected.getMessage().contains("injected")); }
        join(writer.submit(() -> transaction(() -> db.set("cabinets", cabinet, "name", "still writable"))));
        assertEquals("still writable", Db.s(db.one("cabinets", cabinet), "name"));
    }
}
