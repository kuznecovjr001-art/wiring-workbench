package org.wiringworkbench.android;

import static org.junit.Assert.*;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34)
public class PublicEditionTest {
    @Test public void opensWithoutActivationAndLoadsAnEnglishSampleTable() throws Exception {
        try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity activity = controller.get();
            assertTrue(activity.mayOperate());
            JSONObject sample = FactoryTables.types(RuntimeEnvironment.getApplication()).getJSONObject(0);
            JSONObject revision = sample.getJSONArray("revisions").getJSONObject(0);
            ConnectionTable table = ConnectionTable.read(FactoryTables.bytes(activity, revision), revision.getString("title"));
            assertEquals("Pump panel, revision A", table.name);
            assertTrue(table.rows.size() >= 4);
            assertEquals(0, table.unknownOperations);
            assertEquals("W-101", Db.s(table.rows.get(0),"core"));
        }
    }

    @Test public void acceptsEnglishAndLegacyHeadingsAndRejectsMeasurementReports() {
        var utf8 = java.nio.charset.StandardCharsets.UTF_8;
        var english = ConnectionTable.read("Conductor,From,Contact A,To\nX,J1,3,TB1".getBytes(utf8), "English.csv");
        var legacy = ConnectionTable.read("Жила;Откуда;Контакт А;Куда\nX;J1;3;TB1".getBytes(utf8), "Legacy.csv");
        assertEquals(english.rows.get(0), legacy.rows.get(0));
        assertThrows(IllegalArgumentException.class, () -> ConnectionTable.read(
                "Conductor;From;Measured length, m;Row key\nX;J1;1.25;source-1".getBytes(utf8), "Report.csv"));
    }
}
