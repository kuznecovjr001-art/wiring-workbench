package ru.electromontazh.lite;

import android.app.AlertDialog;
import android.content.ContentValues;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "en")
public class MarkerEditorTest {
    private ActivityController<MainActivity> controller;
    private MainActivity app;
    private long job;
    private String cabinetKey;

    @Before public void setUp() throws Exception {
        controller = Robolectric.buildActivity(MainActivity.class).setup();
        app = controller.get();
        Catalog.Type type = Catalog.type(app, "TRAIN-D1");
        long cabinet = Catalog.instantiate(app.db, app, type, type.defaultRevision(), "Demo", "EDIT-01");
        app.resetForCabinet(cabinet);
        cabinetKey = DisplayedMark.cabinetId(app.db.one("cabinets", cabinet));
        ContentValues wire = app.db.wires(cabinet).stream()
                .filter(row -> Printing.hasEnd(row, Printing.SIDE_A) && Printing.hasEnd(row, Printing.SIDE_B))
                .findFirst().orElseThrow();
        job = Printing.createJob(app.db, cabinet, Arrays.asList(
                new Printing.Selection(Db.id(wire), Printing.SIDE_A),
                new Printing.Selection(Db.id(wire), Printing.SIDE_B)), Printing.T_CORE).job;
        ContentValues settings = new ContentValues();
        settings.put("material", Printing.MATERIALS[0]);
        settings.put("diameter", 3.2);
        settings.put("copies", 1);
        settings.put("diameter_checked", 1);
        Printing.updateJob(app.db, job, settings);
        app.printJob = job;
        app.page = "printJob";
        app.render();
    }

    @After public void close() { controller.close(); }

    private ContentValues job() { return app.db.one("print_jobs", job); }
    private ContentValues marker() { return Printing.items(app.db, job).get(0); }

    @Test public void overrideIsScopedToOneEndAndSurvivesTemplateChangesAndCsv() throws Exception {
        ContentValues before = marker(), sister = Printing.items(app.db, job).get(1);
        ContentValues wire = app.db.one("wires", before.getAsLong("wire_id"));
        ContentValues version = job();
        Printing.editMarker(app.db, version, before, cabinetKey, Db.s(before, "text"));
        assertEquals("No-op saves must not freeze generated labels", before, marker());
        assertEquals(version, job());
        ContentValues changed = Printing.editMarker(app.db, version, before, cabinetKey, "L1\r\nQ2\rP3");
        assertTrue(changed.getAsLong("updated_at") > version.getAsLong("updated_at"));
        assertEquals(changed, job());
        assertEquals(sister, Printing.items(app.db, job).get(1));
        assertEquals(wire, app.db.one("wires", Db.id(wire)));
        assertTrue(new JSONObject(Db.s(marker(), "snapshot_json")).getBoolean("text_override"));
        ContentValues settings = new ContentValues();
        settings.put("template", Printing.T_ADDRESS);
        Printing.updateJob(app.db, job, settings);
        assertEquals("L1\nQ2\nP3", Db.s(marker(), "text"));
        assertEquals(Printing.labelText(wire, Printing.SIDE_B, Printing.T_ADDRESS),
                Db.s(Printing.items(app.db, job).get(1), "text"));
        assertEquals("L1\nQ2\nP3", Csv.parse(Printing.csv(app.db, job)).get(1).get(1));
        assertEquals(Printing.DRAFT, Db.s(job(), "status"));
        assertEquals(0, app.db.summary(app.cabinet).endsDone);
    }

    @Test public void rejectsStaleJobStaleItemWrongCabinetAndInvalidInput() {
        ContentValues shown = job(), row = marker();
        for (String invalid : new String[]{"  ", "x".repeat(257), "a\nb\nc\nd", "a\tb"}) {
            assertThrows(IllegalArgumentException.class, () -> Printing.editMarker(app.db, shown, row, cabinetKey, invalid));
        }
        assertThrows(IllegalStateException.class, () -> Printing.editMarker(app.db, shown, row, "another cabinet", "test"));
        assertEquals(shown, job());
        assertEquals(row, marker());
        Printing.updateJob(app.db, job, new ContentValues());
        assertThrows(IllegalStateException.class, () -> Printing.editMarker(app.db, shown, row, cabinetKey, "lost update"));
        app.db.set("print_items", Db.id(row), "text", "new value");
        assertThrows(IllegalStateException.class, () -> Printing.editMarker(app.db, job(), row, cabinetKey, "lost update"));
        assertEquals("new value", Db.s(marker(), "text"));
        app.db.set("print_items", Db.id(row), "status", "sent");
        assertThrows(IllegalStateException.class, () -> Printing.editMarker(app.db, job(), marker(), cabinetKey, "wrong status"));
    }

    @Test public void queuedAndTransferredJobsStayFrozenEvenWhenEditingARepeat() {
        Printing.move(app.db, job, Printing.VALIDATED);
        assertFrozen();
        assertTrue(Printing.queue(app.db, job).ok());
        assertFrozen();
        Printing.handoff(app.db, job, true);
        assertFrozen();
        Printing.move(app.db, job, Printing.CONFIRMED);
        assertFrozen();
        ContentValues confirmed = job(), original = marker();
        long repeat = Printing.reprint(app.db, job, Collections.singletonList(Db.id(original))).job;
        ContentValues copy = app.db.one("print_jobs", repeat);
        assertThrows(IllegalStateException.class, () -> Printing.editMarker(app.db, copy, original, cabinetKey, "wrong job"));
        Printing.editMarker(app.db, copy, Printing.items(app.db, repeat).get(0), cabinetKey, "repeat only");
        assertEquals("repeat only", Db.s(Printing.items(app.db, repeat).get(0), "text"));
        assertEquals(confirmed, job());
        assertEquals(original, marker());
    }

    private void assertFrozen() {
        app.render();
        assertNull(button("Edit marker 1"));
        ContentValues current = job(), row = marker();
        assertThrows(IllegalStateException.class, () -> Printing.editMarker(app.db, current, row, cabinetKey, "blocked"));
        assertEquals(current, job());
        assertEquals(row, marker());
    }

    @Test public void rotationAndSavingOneMarkerDoNotCommitOrLoseUnsavedCopies() {
        copies().setText("4");
        assertTrue(button("Edit marker 1").performClick());
        EditText field = editorInput();
        field.setText("L1\nPIN 7");
        field.setSelection(4);
        controller.recreate();
        app = controller.get();
        assertEquals("L1\nPIN 7", editorInput().getText().toString());
        assertEquals(4, editorInput().getSelectionStart());
        assertTrue(ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick());
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("L1\nPIN 7", Db.s(marker(), "text"));
        assertEquals("4", copies().getText().toString());
        assertEquals("1", Db.s(job(), "copies"));
        assertEquals(Printing.DRAFT, Db.s(job(), "status"));
        assertTrue(button("Check and queue").performClick());
        assertEquals("4", Db.s(job(), "copies"));
        assertEquals(Printing.QUEUED, Db.s(job(), "status"));
        assertEquals("L1\nPIN 7", Db.s(marker(), "text"));
        assertNotNull(button("Create print CSV"));
        assertNull(button("Edit marker 1"));
    }

    @Test public void previousOutputApprovalsAreInvalidAfterEditingAndRequeueing() throws Exception {
        assertTrue(Printing.queue(app.db, job).ok());
        ContentValues previous = job();
        byte[] previousCsv = PrintGuard.digest(app.db, job);
        List<String> oldTexts = new ArrayList<>();
        for (ContentValues row : Printing.items(app.db, job)) oldTexts.add(Db.s(row, "text"));
        Printing.move(app.db, job, Printing.DRAFT);
        Printing.editMarker(app.db, job(), marker(), cabinetKey, "changed");
        assertTrue(Printing.queue(app.db, job).ok());
        assertFalse(PrintGuard.claim(app, previous, oldTexts));
        assertFalse(PrintGuard.claim(app, job(), oldTexts));
        assertFalse(PrintGuard.export(app, android.net.Uri.EMPTY, job(), previousCsv));
        assertEquals(Printing.QUEUED, Db.s(job(), "status"));
        assertEquals("pending", Db.s(marker(), "status"));
    }

    @Test public void staleOpenDialogCannotOverwriteAnAlreadyTransferredJob() {
        assertTrue(button("Edit marker 1").performClick());
        EditText field = editorInput();
        field.setText("new text");
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertTrue(Printing.queue(app.db, job).ok());
        Printing.handoff(app.db, job, false);
        ContentValues sent = job(), row = marker();
        assertTrue(dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick());
        assertTrue(dialog.isShowing());
        assertNotNull(field.getError());
        assertEquals(sent, job());
        assertEquals(row, marker());
    }

    private EditText copies() {
        List<EditText> fields = views(app.content, EditText.class);
        assertEquals(3, fields.size());
        return fields.get(2);
    }

    private EditText editorInput() {
        AlertDialog editor = ShadowAlertDialog.getLatestAlertDialog();
        assertTrue(editor.isShowing());
        return views(editor.getWindow().getDecorView(), EditText.class).get(0);
    }

    private Button button(String text) {
        return views(app.content, Button.class).stream().filter(b -> text.contentEquals(b.getText())).findFirst().orElse(null);
    }

    private static <T extends TextView> List<T> views(View root, Class<T> type) {
        List<T> result = new ArrayList<>();
        if (type.isInstance(root)) result.add(type.cast(root));
        if (root instanceof ViewGroup parent)
            for (int i = 0; i < parent.getChildCount(); i++) result.addAll(views(parent.getChildAt(i), type));
        return result;
    }
}
