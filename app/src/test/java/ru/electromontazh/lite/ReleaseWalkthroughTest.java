package ru.electromontazh.lite;

import android.app.AlertDialog;
import android.content.ContentValues;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

/** The published training workflow should start from a fresh cabinet via the application's own dialog. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "en")
public final class ReleaseWalkthroughTest {
    @Test public void buildsTrainingCabinetFromUiThenExposesWiringLabelingAndAcceptance() {
        try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity app = controller.get();
            assertTrue(app.db.cabinets().isEmpty());
            assertVisible(app, "New cabinet");
            HomeScreen.addCabinet(app);
            shadowOf(Looper.getMainLooper()).idle();
            AlertDialog wizard = ShadowAlertDialog.getLatestAlertDialog();
            assertNotNull(wizard);
            List<EditText> fields = new ArrayList<>();
            editFields(wizard.getWindow().getDecorView(), fields);
            assertEquals(2, fields.size());
            fields.get(0).setText("Review Cabinet");
            fields.get(1).setText("REVIEW-001");
            assertTrue(wizard.getButton(AlertDialog.BUTTON_POSITIVE).performClick());
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(1, app.db.cabinets().size());
            long cabinet = app.cabinet;
            assertTrue(cabinet >= 0);
            assertVisible(app, "Review Cabinet");
            ContentValues link = app.db.wires(cabinet).stream()
                    .filter(row -> "W109".equals(Db.s(row, "core"))).findFirst().orElseThrow();
            assertEquals(13, app.db.wires(cabinet).size());
            WiresScreen.openDevice(app, "UD.X071");
            assertVisible(app, "W109");
            assertTrue(Printing.labelText(link, Printing.SIDE_B, Printing.T_ADDRESS).contains("UD.X071"));
            app.openTab("print");
            assertVisible(app, "Wire labeling");
            assertVisible(app, "Printer diagnostics");
            Acceptance.open(app);
            assertVisible(app, "Cabinet acceptance");
            assertFalse(Acceptance.reasons(app.db, app, cabinet).isEmpty());
            assertFalse(app.db.accepted(cabinet));
        }
    }

    private static void editFields(View view, List<EditText> list) {
        if (view instanceof EditText edit) list.add(edit);
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) editFields(group.getChildAt(i), list);
        }
    }

    private static void assertVisible(MainActivity app, String text) {
        assertTrue("Expected English UI text: " + text, containsLabel(app.getWindow().getDecorView(), text));
    }

    private static boolean containsLabel(View view, String text) {
        if (view instanceof TextView label && label.getText().toString().contains(text)) return true;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) if (containsLabel(group.getChildAt(i), text)) return true;
        }
        return false;
    }
}
