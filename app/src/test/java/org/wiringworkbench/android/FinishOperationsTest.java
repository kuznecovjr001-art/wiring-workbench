package org.wiringworkbench.android;

import static org.junit.Assert.*;
import android.content.ContentValues;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class) @Config(sdk=34)
public class FinishOperationsTest {
    private final Context app=RuntimeEnvironment.getApplication();
    private ConnectionTable read(String input) {
        return ConnectionTable.read(input.getBytes(StandardCharsets.UTF_8),"Стенд");
    }

    @Test public void upgradingV3KeepsRawAndRecordedFieldsWithoutInventingASecondMark() {
        try (var legacy=app.openOrCreateDatabase("wiring.db",Context.MODE_PRIVATE,null)) {
            legacy.execSQL("CREATE TABLE cabinets (id INTEGER PRIMARY KEY)");
            legacy.execSQL("CREATE TABLE wires (id INTEGER PRIMARY KEY, cabinet_id INTEGER, kind TEXT, done_a INTEGER, done_b INTEGER, sleeve_done INTEGER, length TEXT, previous_length TEXT, measured_m TEXT, field_note TEXT, source_ref TEXT, source_key TEXT)");
            legacy.execSQL("INSERT INTO cabinets VALUES (1)");
            legacy.execSQL("INSERT INTO wires VALUES (4,1,'reserve',1,0,1,'0','2','1,875','Сверить','стенд','исх-04')");
            legacy.setVersion(3);
        }
        try (Db db=new Db(app)) {
            ContentValues row=db.one("wires",4);
            assertTrue(row.containsKey("sleeve_b_done"));
            assertFalse(Db.b(row,"sleeve_b_done"));
            assertTrue(Db.b(row,"sleeve_done"));
            assertTrue(Db.b(row,"done_a"));
            assertFalse(Db.b(row,"done_b"));
            for(String[] pair:new String[][]{{"length","0"},{"previous_length","2"},{"measured_m","1,875"},
                    {"field_note","Сверить"},{"source_ref","стенд"},{"source_key","исх-04"}})
                assertEquals(pair[1],Db.s(row,pair[0]));
            assertFalse(MainActivity.state(row).complete());
            assertEquals(1,MainActivity.state(row).done());
        }
    }

    @Test public void eachFreeEndHasItsOwnOperationInCsvAndHtml() {
        for (String kind:List.of("reserve","open")) {
            for (int a:new int[]{0,1}) for(int b:new int[]{0,1}) {
                ContentValues row=read("core;kind;from_device;to_device;sleeve_done;sleeve_b_done;source_key\n"+
                        "A;"+kind+";;;"+a+";"+b+";L1").rows.get(0);
                assertEquals(2,MainActivity.state(row).required());
                assertEquals(a+b,MainActivity.state(row).done());
                assertEquals(a+b==2,MainActivity.state(row).complete());
                for(String html:List.of(ConnectionTable.backup("Стенд",List.of(row),Map.of()),ConnectionTable.html("Стенд",List.of(row)))) {
                    ContentValues restored=read(html).rows.get(0);
                    assertEquals(a==1,Db.b(restored,"sleeve_done"));
                    assertEquals(b==1,Db.b(restored,"sleeve_b_done"));
                    assertEquals("L1",Db.s(restored,"source_key"));
                }
            }
        }
        assertThrows(IllegalArgumentException.class,()->read("core;from_device;kind;sleeve_b_done\nA;;reserve;maybe"));
    }

    @Test public void aScreenRequiresAnExplicitOpenPinOnTheOppositeSide() {
        try(Db db=new Db(app)) {
            for(String ends:List.of("X1;01;;Откр.",";Откр.;X1;01")) {
                long cabinet=read("core;kind;from_device;from_pin;to_device;to_pin;done_a;done_b\nA;screen;"+ends+";1;1").install(db);
                ContentValues row=db.wires(cabinet).get(0);
                assertEquals(2,MainActivity.state(row).required());
                assertFalse(MainActivity.state(row).complete());
                var points=EndpointIndex.build(db.endpointRows(cabinet));
                assertFalse(points.get("X1").complete());
                row.put("sleeve_done",1);
                EndpointIndex.updateMark(points,row,"sleeve_done",true);
                assertTrue(points.get("X1").complete());
                assertTrue(MainActivity.state(row).complete());
                EndpointIndex.updateMark(points,row,"sleeve_done",false);
                assertFalse(points.get("X1").complete());
            }
            for(String ends:List.of("X1;01;;",";—;X1;01","X1;Откр.;;","X1;01;X2;Откр.")) {
                ContentValues row=read("core;kind;from_device;from_pin;to_device;to_pin;done_a;done_b\nA;screen;"+ends+";1;1").rows.get(0);
                assertTrue(ends,MainActivity.state(row).complete());
            }
        }
    }

    @Test public void factoryContactSearchBindsThePlaceToItsOwnEndOnly() {
        ContentValues row=read("core;kind;from_device;from_pin;from_place;to_device;to_pin;to_place\nA;normal;X1;01;+10;K1;02;+30").rows.get(0);
        assertFalse(WiresScreen.searchMatches(row,"X1:01 +30"));
        assertFalse(WiresScreen.searchMatches(row,"K1:02 +10"));
        assertTrue(WiresScreen.searchMatches(row,"+10 K1:02")); // search from the local place to a remote contact
        assertTrue(WiresScreen.searchMatches(row,"-X1:01 +10"));
        assertTrue(WiresScreen.searchMatches(row,"+30 K1:02"));
        assertTrue(WiresScreen.searchMatches(row,"X1 K1"));
        assertTrue(WiresScreen.searchMatches(row,"X1:01 K1:02"));
        assertTrue(WiresScreen.searchMatches(row,"X1:01 +10 K1:02 +30"));
    }

    @Test @Config(instrumentedPackages="org.wiringworkbench.android")
    public void explicitPinsAndDistinctSourcesOfUnassignedRowsAreVisibleBeforeMarking() {
        try(var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=controller.get();
            long id=read("core;kind;from_device;from_pin;to_device;to_pin;harness;source_ref\n"+
                    "S20;screen;T2;03;;Откр.;A;stand-30\nРезерв;reserve;;Откр.;;Откр.;B;stand-42\n"+
                    "Резерв;reserve;;Откр.;;Откр.;B;stand-44").install(a.db);
            a.select(id);
            a.openConnections("");
            assertNotNull(text(a.content,"T2 : 03 → Откр."));
            assertNotNull(text(a.content,"stand-42"));
            assertNotNull(text(a.content,"stand-44"));
            assertNotNull(text(a.content,"Harness B"));
        }
    }

    static TextView text(View v,String word) {
        if (v instanceof TextView && ((TextView)v).getText().toString().contains(word)) return (TextView)v;
        if (v instanceof ViewGroup) for(int i=0;i<((ViewGroup)v).getChildCount();i++) {
            TextView found=text(((ViewGroup)v).getChildAt(i),word);
            if (found!=null) return found;
        }
        return null;
    }

    @Test @Config(instrumentedPackages="org.wiringworkbench.android")
    public void anUnassignedRowIsReachableAndTheLastMarkHasClearFeedback() {
        try(var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=controller.get();
            long id=read("core;kind;from_device;to_device\nA;reserve;;\nB;normal;X1;X2").install(a.db);
            a.select(id);
            TextView entry=text(a.content,"Unassigned");
            assertNotNull(entry);
            assertTrue(entry.performClick());
            assertNotNull(text(a.content,"Sleeve · origin"));
            assertNull(text(a.content,"X1 :"));
            assertTrue(text(a.content,"Sleeve · origin").performClick());
            controller.recreate();
            a=controller.get();
            assertTrue(Db.b(a.db.wires(id).get(0),"sleeve_done"));
            assertFalse(Db.b(a.db.wires(id).get(0),"sleeve_b_done"));
            assertTrue(text(a.content,"Remaining").performClick());
            assertTrue(text(a.content,"Sleeve · destination").performClick());
            assertNotNull(text(a.content,"All operations in this filter are marked complete"));
            assertTrue(MainActivity.state(a.db.wires(id).get(0)).complete());
        }
    }
}
