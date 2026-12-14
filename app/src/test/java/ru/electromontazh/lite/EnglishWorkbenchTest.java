package ru.electromontazh.lite;

import android.content.ContentValues;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "en")
public class EnglishWorkbenchTest {
    private static ContentValues node(long id, String name) {
        ContentValues row = new ContentValues();
        row.put("id", id);
        row.put("name", name);
        return row;
    }

    @Test public void linksOnlyUniqueConnectorAndPanelAssemblyReferences() {
        ContentValues part = node(1, "Connector X2");
        part.put("assembly_id", 9L);
        part.put("designation", "TEST.SB");
        ContentValues socket = node(2, "A.X2");
        assertSame(socket, TreeScreen.subAssembly(part, Collections.singletonList(socket)));
        assertNull(TreeScreen.subAssembly(part, Arrays.asList(socket, node(3, "B.X2"))));
        part.put("name", "Panel");
        part.put("designation", "TEST.020SB");
        ContentValues panel = node(4, "Panel assembly 2");
        assertSame(panel, TreeScreen.subAssembly(part, Collections.singletonList(panel)));
        assertNull(TreeScreen.subAssembly(part, Arrays.asList(panel, node(5, "Panel assembly #2"))));
    }

    private static ContentValues wire(long id, String length) {
        ContentValues row = node(id, "W" + id);
        row.put("from_point", "K1"); row.put("to_point", "K2");
        row.put("from_pin", "1"); row.put("to_pin", "2");
        row.put("from_place", "LAB"); row.put("to_place", "LAB");
        row.put("length", length);
        return row;
    }

    @Test public void sortsLengthsAcrossUnitsAndDoesNotGuessAnUnspecifiedUnit() {
        ContentValues unknown = wire(4, "0.3");
        unknown.put("source_ref", "Table\nLength unit not specified.");
        ContentValues measured = wire(5, "0.8");
        measured.put("measured_m", "0.125");
        List<InternalConnections.Row> rows = InternalConnections.rows(
                Arrays.asList(wire(1, "0.65 m"), wire(2, "40 cm"), wire(3, "555 mm"), unknown, measured),
                "LAB", ignored -> false, ignored -> "");
        rows.sort(InternalConnections.comparator(InternalConnections.Order.SHORTEST));
        assertEquals(Arrays.asList(125L, 400L, 555L, 650L, null),
                rows.stream().map(r -> r.mm).collect(Collectors.toList()));
        assertEquals("0.125 m · actual", rows.get(0).length);
        assertTrue(rows.get(4).length.contains("unit unspecified"));
    }

    @Test public void exportsAsciiMetresAndKeepsUsbGuidanceInEnglish() throws Exception {
        try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a = controller.get();
            Catalog.Type type = Catalog.type(a, "TRAIN-D1");
            long cabinet = Catalog.instantiate(a.db, a, type, type.defaultRevision(), "Training Cabinet", "TEST");
            a.resetForCabinet(cabinet);
            ContentValues row = a.db.wires(cabinet).get(0);
            row.put("raw_length", "0.45");
            row.put("measured_m", "0.46");
            String csv = FieldRecords.csv(a.db, a.db.one("cabinets", cabinet), Collections.singletonList(row),
                    Collections.emptyMap());
            assertEquals("m", Csv.parse(csv).get(1).get(6));
            row.put("source_ref", "Table\nLength unit not specified.");
            csv = FieldRecords.csv(a.db, a.db.one("cabinets", cabinet), Collections.singletonList(row),
                    Collections.emptyMap());
            assertEquals("", Csv.parse(csv).get(1).get(6));
            a.page = "usb";
            a.render();
            StringBuilder visible = new StringBuilder();
            collect(a.content, visible);
            assertTrue(visible.toString(), visible.toString().contains("USB-C (OTG)"));
            assertFalse(visible.toString(), visible.toString().matches("(?s).*\\p{IsCyrillic}.*"));
        }
    }

    private static void collect(View view, StringBuilder text) {
        if (view instanceof TextView) text.append(((TextView) view).getText()).append('\n');
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collect(group.getChildAt(i), text);
        }
    }
}
