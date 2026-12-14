package ru.electromontazh.lite;

import android.app.AlertDialog;
import android.view.Menu;
import android.view.View;
import android.view.ViewGroup;
import android.widget.PopupMenu;
import android.widget.TextView;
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
import org.robolectric.shadows.ShadowPopupMenu;

import static org.junit.Assert.*;

/** These tests use fictional records only. Previews never commit imports or restores. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "en")
public class EnglishWorkflowTest {
    private ActivityController<MainActivity> controller;
    private MainActivity app;

    @Before public void start() {
        controller = Robolectric.buildActivity(MainActivity.class).setup();
        app = controller.get();
        AlertDialog notice = ShadowAlertDialog.getLatestAlertDialog();
        if (notice != null && notice.isShowing()) notice.dismiss();
        long cabinet = app.db.createGenericCabinet("Practice", "Q-1", Catalog.TYPE_CUSTOM, "");
        app.resetForCabinet(cabinet);
        app.render();
    }

    @After public void close() {
        controller.close();
    }

    @Test public void menuShortcutRequiresEngineeringMode() {
        Theme.prefs(app).edit().putBoolean("engineering", false).commit();
        assertFalse(hasMoreOption());
        Theme.prefs(app).edit().putBoolean("engineering", true).commit();
        assertTrue(hasMoreOption());
        app.openTab("more");
        String text = labels(app.content);
        assertTrue(text, text.contains("Data imports"));
        assertTrue(text, text.contains("Backups"));
        assertTrue(text, text.contains("Connector 3D models"));
        assertTrue(text, text.contains("compatible offline ZIP"));
        assertFalse(text, text.contains("C1 factory"));
    }

    @Test public void mixedStatusImportDoesNotTreatTheFirstRowAsTheWholeFile() {
        String table = "core;from_device;to_device;verify\n"
                + "W01;X1;X2;ok\nW02;X2;X3;check\nW03;X3;X4;nosrc\nW04;X4;X5;check\n";
        MoreScreen.previewImport(app, MainActivity.REQ_WIRES, "training.csv", table);
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        String text = labels(dialog.getWindow().getDecorView());
        assertTrue(text, text.contains("marked verified: 1"));
        assertTrue(text, text.contains("to verify: 2"));
        assertTrue(text, text.contains("no source: 1"));
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        assertTrue(app.db.wires(app.cabinet).isEmpty());
    }

    @Test public void restoreReviewWarnsThatMissingCabinetsAreReplaced() throws Exception {
        JSONObject old = new JSONObject(app.db.backupJson());
        app.db.createGenericCabinet("Another cabinet", "", Catalog.TYPE_CUSTOM, "");
        String review = RestoreReview.message(app.db, old);
        assertTrue(review, review.contains("Another cabinet — not in this backup; will be removed"));
        assertTrue(review, review.contains("Restoring replaces all local cabinet records."));
        assertEquals(2, app.db.cabinets().size());
    }

    @Test public void emptyCabinetDoesNotOfferSignOff() {
        Acceptance.open(app);
        String text = labels(app.content);
        assertTrue(text, text.contains("Acceptance blocked"));
        assertTrue(text, text.contains("No assembly tasks defined"));
        assertFalse(text, text.contains("Accept cabinet"));
    }

    private boolean hasMoreOption() {
        MoreScreen.options(app, app.content);
        PopupMenu popup = ShadowPopupMenu.getLatestPopupMenu();
        try {
            Menu menu = popup.getMenu();
            for (int i = 0; i < menu.size(); i++)
                if ("More".contentEquals(menu.getItem(i).getTitle())) return true;
            return false;
        } finally {
            popup.dismiss();
        }
    }

    private static String labels(View v) {
        StringBuilder text = new StringBuilder();
        if (v instanceof TextView label) text.append(label.getText()).append('\n');
        if (v instanceof ViewGroup group)
            for (int i = 0; i < group.getChildCount(); i++) text.append(labels(group.getChildAt(i)));
        return text.toString();
    }
}
