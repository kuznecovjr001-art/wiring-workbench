package org.wiringworkbench.android;

import static org.junit.Assert.*;
import android.app.AlertDialog;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,instrumentedPackages="org.wiringworkbench.android")
public class MarkerEditorTest {
    private ActivityController<MainActivity> controller;
    private MainActivity a;
    private long item;
    private AlertDialog editor;

    private static TextView find(View v,boolean input) {
        if (input && v instanceof EditText) return (TextView)v;
        if (!input && v instanceof TextView && ((TextView)v).getText().toString().startsWith("Edit marker"))
            return (TextView)v;
        if (v instanceof ViewGroup g) for (int i=0;i<g.getChildCount();i++) {
            TextView found=find(g.getChildAt(i),input);
            if (found!=null) return found;
        }
        return null;
    }
    private EditText input() { return (EditText)find(editor.getWindow().getDecorView(),true); }
    private String stored() { return Db.s(a.db.one("print_items",item),"text"); }
    private void save() { editor.getButton(AlertDialog.BUTTON_POSITIVE).performClick(); Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); }

    @Before public void open() {
        controller=Robolectric.buildActivity(MainActivity.class).setup();
        a=controller.get();
        a.printJob=ManualMarkers.create(a.db,a.cabinet,"TEST1\nTEST2");
        item=Db.id(Printing.items(a.db,a.printJob).get(0));
        a.page="printJob";
        a.render();
        ((EditText)a.findViewById(R.id.print_copies)).setText("3");
        assertTrue(find(a.content,false).performClick());
        editor=ShadowAlertDialog.getLatestAlertDialog();
        assertEquals("TEST1\nTEST2",input().getText().toString());
    }
    @After public void close() { controller.close(); }

    @Test public void rotationRetainsBothLinesAndTheEditCursorWithoutCommitting() {
        input().setText("LAB.2.M\nLAB.10");
        input().setSelection(5);
        AlertDialog old=editor;
        controller.recreate();
        a=controller.get();
        editor=ShadowAlertDialog.getLatestAlertDialog();
        assertFalse(old.isShowing());
        assertNotSame(old,editor);
        assertTrue(editor.isShowing());
        assertEquals("LAB.2.M\nLAB.10",input().getText().toString());
        assertEquals(5,input().getSelectionStart());
        assertEquals("TEST1\nTEST2",stored());
    }

    @Test public void invalidTextRemainsEditableAndAnotherFieldIsNotResetBySaving() {
        input().setText("a\nb\nc\nd");
        save();
        assertTrue(editor.isShowing());
        assertNotNull(input().getError());
        assertEquals("TEST1\nTEST2",stored());
        input().setText("LAB\n123");
        save();
        assertEquals("LAB\n123",stored());
        assertFalse(editor.isShowing());
        assertEquals("3",((EditText)a.findViewById(R.id.print_copies)).getText().toString());
        assertEquals("1",Db.s(a.db.one("print_jobs",a.printJob),"copies"));
    }

    private static TextView label(View v,String match) {
        if (v instanceof TextView text && text.getText().toString().startsWith(match)) return text;
        if (v instanceof ViewGroup g) for(int i=0;i<g.getChildCount();i++) {
            TextView found=label(g.getChildAt(i),match);
            if (found!=null) return found;
        }
        return null;
    }

    private void saveCopiesElsewhere(int n) {
        android.content.ContentValues copy=new android.content.ContentValues();
        copy.put("copies",n);
        Printing.updateJob(a.db,a.printJob,copy);
    }

    @Test public void markerEditCannotBringStaleCopiesToTheQueue() {
        saveCopiesElsewhere(1);
        input().setText("LAB");
        save();
        // An older window may be blocked or reload the latest settings. Either way it cannot submit old copies.
        if (editor.isShowing()) editor.dismiss();
        assertTrue(label(a.content,"Check and queue").performClick());
        assertEquals("1",Db.s(a.db.one("print_jobs",a.printJob),"copies"));
    }

    @Test public void rotationDoesNotOverlayOldQuantitiesOnANewerJob() {
        editor.dismiss();
        saveCopiesElsewhere(8);
        controller.recreate();
        a=controller.get();
        assertEquals("8",((EditText)a.findViewById(R.id.print_copies)).getText().toString());
    }

    @Test public void oldCancellationCannotCancelEditedContentsEvenWhenTheClockMovesBack() throws Exception {
        editor.dismiss();
        a.db.set("print_jobs",a.printJob,"updated_at",System.currentTimeMillis()+9000000L);
        android.content.ContentValues shown=a.db.one("print_jobs",a.printJob);
        Printing.editMarker(a.db,a.printJob,item,"Исправлено");
        PrintGuard.transition(a,shown,Printing.CANCELLED);
        assertEquals(Printing.DRAFT,Db.s(a.db.one("print_jobs",a.printJob),"status"));
        assertTrue(a.db.one("print_jobs",a.printJob).getAsLong("updated_at")>shown.getAsLong("updated_at"));
    }

    private void readyForOutput(double length) {
        editor.dismiss();
        android.content.ContentValues params=new android.content.ContentValues();
        params.put("material",Printing.MATERIALS[0]);
        params.put("diameter",3.2);
        params.put("label_length",length);
        Printing.updateJob(a.db,a.printJob,params);
        assertTrue(Printing.queue(a.db,a.printJob).ok());
        a.render();
    }

    private String jobLabel() { return label(a.content,"Markers:").getText().toString(); }

    @Test public void queueDoesNotReportZeroLengthOrAnOutputThatWasNotChosen() {
        readyForOutput(0);
        String material=label(a.content,Printing.MATERIALS[0]).getText().toString();
        assertTrue(material,material.contains("length from text"));
        assertFalse(jobLabel(),jobLabel().contains("CSV"));
        Printing.move(a.db,a.printJob,Printing.SENT);
        a.render();
        assertFalse("У старых заданий канал передачи неизвестен",jobLabel().contains("CSV"));
        assertTrue(jobLabel().contains("transfer method unavailable"));
    }

    @Test public void usbClaimHasItsOwnOutputAndIsNotInheritedByTheNextDraft() {
        readyForOutput(25);
        assertTrue(label(a.content,Printing.MATERIALS[0]).getText().toString().contains("length 25 mm"));
        assertTrue(PrintGuard.claim(a,a.db.one("print_jobs",a.printJob),java.util.List.of(stored())));
        a.render();
        assertEquals(Printing.USB_T1000,Db.s(a.db.one("print_jobs",a.printJob),"transport"));
        assertTrue(jobLabel(),jobLabel().contains("USB") && jobLabel().contains("T-1000") && !jobLabel().contains("CSV"));
        Printing.move(a.db,a.printJob,Printing.CONFIRMED);
        a.printJob=Printing.reprint(a.db,a.printJob,java.util.List.of(item)).job;
        a.render();
        assertFalse(jobLabel().contains("USB"));
        assertNotEquals(Printing.USB_T1000,Db.s(a.db.one("print_jobs",a.printJob),"transport"));
    }

    @Test public void csvIsRememberedEvenAfterRestartingTheJobScreen() throws Exception {
        readyForOutput(0);
        android.net.Uri uri=android.net.Uri.parse("content://test/output.csv");
        var target=new java.io.ByteArrayOutputStream();
        Shadows.shadowOf(a.getContentResolver()).registerOutputStream(uri,target);
        assertTrue(PrintGuard.export(a,uri,a.db.one("print_jobs",a.printJob),PrintGuard.digest(a.db,a.printJob)));
        assertTrue(target.size()>0);
        controller.recreate();
        a=controller.get();
        assertTrue(jobLabel(),jobLabel().contains("CSV file"));
        assertFalse(jobLabel().contains("USB"));
    }

    @Test public void aFailedOutputRecordPreventsTheHandoff() {
        readyForOutput(0);
        a.db.getWritableDatabase().execSQL("CREATE TRIGGER reject_handoff BEFORE UPDATE OF transport ON print_jobs BEGIN SELECT RAISE(ABORT,'storage'); END;");
        assertFalse(PrintGuard.claim(a,a.db.one("print_jobs",a.printJob),java.util.List.of(stored())));
        assertEquals(Printing.QUEUED,Db.s(a.db.one("print_jobs",a.printJob),"status"));
        assertEquals("pending",Db.s(a.db.one("print_items",item),"status"));
    }

    private boolean visible(String prefix) {
        TextView view=label(a.content,prefix);
        return view!=null && view.isShown();
    }

    @Test public void editingParametersReplacesOutdatedErrorsUntilTheNextCheck() {
        editor.dismiss();
        ((EditText)a.findViewById(R.id.print_copies)).setText("1");
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        assertTrue("До ввода есть ошибка",visible("Changes needed"));
        ((android.widget.Spinner)a.findViewById(R.id.print_material)).setSelection(1);
        ((EditText)a.findViewById(R.id.print_diameter)).setText("3.2");
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        assertFalse("Старое сообщение о пустом поле",visible("Changes needed"));
        assertTrue(visible("Parameters changed"));
        assertTrue(Db.s(a.db.one("print_jobs",a.printJob),"material").isEmpty());
        controller.recreate();
        a=controller.get();
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        assertFalse(visible("Changes needed"));
        assertTrue(visible("Parameters changed"));
        assertTrue(label(a.content,"Save parameters").performClick());
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        assertFalse(visible("Parameters changed"));
        assertTrue(visible("Checks passed"));
        ((EditText)a.findViewById(R.id.print_copies)).setText("88");
        assertFalse("Изменения требуют новой проверки",visible("Checks passed"));
        assertTrue(visible("Parameters changed"));
        assertTrue(label(a.content,"Check and queue").performClick());
        assertEquals(Printing.DRAFT,Db.s(a.db.one("print_jobs",a.printJob),"status"));
        assertTrue(visible("Changes needed"));
    }

    @Test public void manualJobDoesNotReplaceTheCabinetSchemeOrRequireAnAddressTemplate() {
        editor.dismiss();
        String other=Printing.T_CORE.equals(Db.s(a.db.one("print_jobs",a.printJob),"template"))
                ? Printing.T_FULL : Printing.T_CORE;
        Printing.setScheme(a,a.cabinet,other);
        assertTrue(label(a.content,"Save parameters").performClick());
        assertEquals(other,Printing.scheme(a,a.cabinet));
        assertNull(a.findViewById(R.id.print_template));
        assertNotNull(label(a.content,"№1 · Manual"));
        assertEquals("TEST1\nTEST2",stored());
    }

    @Test public void manualJobDoesNotInventAnEndForEitherOriginalOrRepeat() {
        editor.dismiss();
        java.util.List<String> cells=Csv.parse(Printing.csv(a.db,a.printJob)).get(1);
        assertEquals("TEST1\nTEST2",cells.get(1));
        assertEquals("",cells.get(3));
        a.db.set("print_jobs",a.printJob,"status",Printing.CONFIRMED);
        long again=Printing.reprint(a.db,a.printJob,java.util.List.of(item)).job;
        assertEquals("",Csv.parse(Printing.csv(a.db,again)).get(1).get(3));
    }

    @Test public void aDifferentDiameterOrMaterialMustNotKeepAnOldConfirmation() {
        editor.dismiss();
        android.widget.CheckBox checked=a.findViewById(R.id.print_checked);
        EditText diameter=a.findViewById(R.id.print_diameter);
        android.widget.Spinner kind=a.findViewById(R.id.print_material);
        diameter.setText("3.2");
        checked.setChecked(true);
        diameter.setText("4.1");
        assertFalse("Диаметр изменён",checked.isChecked());
        checked.setChecked(true);
        ((EditText)a.findViewById(R.id.print_copies)).setText("4");
        assertTrue("Менялось только количество",checked.isChecked());
        kind.setSelection(1);
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        assertFalse("Расходник изменён",checked.isChecked());
        checked.setChecked(true);
        controller.recreate();
        a=controller.get();
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        assertTrue("Без изменений",((android.widget.CheckBox)a.findViewById(R.id.print_checked)).isChecked());
    }

    @Test public void partialJobChangesInvalidateOnlyAnObsoleteConfirmation() {
        editor.dismiss();
        android.content.ContentValues saved=new android.content.ContentValues();
        saved.put("diameter",3.2);
        saved.put("diameter_checked",1);
        Printing.updateJob(a.db,a.printJob,saved);
        saveCopiesElsewhere(4);
        assertTrue(Db.b(a.db.one("print_jobs",a.printJob),"diameter_checked"));
        android.content.ContentValues update=new android.content.ContentValues();
        update.put("diameter",4.1);
        Printing.updateJob(a.db,a.printJob,update);
        assertFalse(Db.b(a.db.one("print_jobs",a.printJob),"diameter_checked"));
    }

    @Test public void manualMarkerBeyondTheFirstSixtyCanBeCorrectedAndRechecked() {
        editor.dismiss();
        a.printJob=ManualMarkers.create(a.db,a.cabinet,"ABC\n\n".repeat(60)+"XА1");
        a.render();
        assertNotNull(label(a.content,"• Marker no. 61"));
        TextView next=label(a.content,"Show marker no. 61");
        assertNotNull(next);
        next.performClick();
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        assertNull(label(a.content,"Edit marker no. 1"));
        assertNotNull(label(a.content,"Marker 61 of 61"));
        assertTrue(label(a.content,"Edit marker no. 61").performClick());
        editor=ShadowAlertDialog.getLatestAlertDialog();
        input().setText("XA1");
        save();
        controller.recreate();
        a=controller.get();
        assertNotNull(label(a.content,"Edit marker no. 61"));
        assertNull(label(a.content,"• Marker no. 61"));
        assertEquals("XA1",Db.s(Printing.items(a.db,a.printJob).get(60),"text"));
        assertTrue(label(a.content,"Show markers no. 1").performClick());
        assertNotNull(label(a.content,"Edit marker no. 1"));
    }

    @Test public void aMoreRecentEditCannotBeOverwrittenByAnOldWindow() throws Exception {
        input().setText("Моё");
        Printing.editMarker(a.db,a.printJob,item,"Новое");
        save();
        assertEquals("Новое",stored());
        assertTrue(editor.isShowing());
        assertEquals("Моё",input().getText().toString());
    }
}
