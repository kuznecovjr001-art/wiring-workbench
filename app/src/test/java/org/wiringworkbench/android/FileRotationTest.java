package org.wiringworkbench.android;

import static org.junit.Assert.*;
import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import java.io.ByteArrayInputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class) @Config(sdk=34)
public class FileRotationTest {

    private static void finishFiles() throws InterruptedException {
        ShadowLooper.idleMainLooper();
        for(Thread t:Thread.getAllStackTraces().keySet()) if("wiring-files".equals(t.getName()))t.join(5000);
        ShadowLooper.idleMainLooper();
    }

    private static byte[] export(MainActivity a,long cabinet,int request) throws Exception {
        Uri target=Uri.parse("content://test/save-"+cabinet+"-"+request);
        java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
        Shadows.shadowOf(a.getContentResolver()).registerOutputStream(target,bytes);
        a.exports.start(request,cabinet,-1);
        a.onActivityResult(request,Activity.RESULT_OK,new Intent().setData(target));
        finishFiles();
        assertTrue(bytes.size()>0);
        return bytes.toByteArray();
    }

    private static ConnectionTable input(String revision) {
        return ConnectionTable.read(("core;from_device;to_device;revision\nA;X1;K1;"+revision)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8),"Одинаковое имя");
    }

    @Test @Config(instrumentedPackages="org.wiringworkbench.android")
    public void equalLookingRevisionsStaySeparateAcrossSharingAndLocalBackups() throws Exception {
        try(var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=controller.get();
            ConnectionTable first=input("A"),second=input("B");
            long aa=first.install(a.db),bb=second.install(a.db);
            a.select(aa);
            byte[] copy1=export(a,aa,MainActivity.EXPORT_HTML);
            byte[] copy2=export(a,bb,MainActivity.EXPORT_HTML);
            long previous=ConnectionTable.openOrRead(a.db,copy1,"Снимок").install(a.db);
            long original=Db.id(a.db.wires(previous).get(0));
            a.db.set("wires",original,"done_a",1);
            long newer=ConnectionTable.openOrRead(a.db,copy2,"Снимок").install(a.db);
            assertNotEquals(previous,newer);
            assertFalse(Db.b(a.db.wires(newer).get(0),"done_a"));
            assertEquals(first.fileHash,Db.s(a.db.one("cabinets",previous),"source_sha"));
            assertEquals(BundledAssets.sha256(copy1),Db.s(a.db.one("cabinets",previous),"digest"));
            assertArrayEquals(copy2,export(a,newer,MainActivity.EXPORT_HTML));
            a.db.setPointNote(aa,"X1","Закрытая запись");
            a.db.set("wires",Db.id(a.db.wires(aa).get(0)),"measured_m","1,02");
            String one=org.robolectric.util.ReflectionHelpers.callInstanceMethod(a,"html",
                    org.robolectric.util.ReflectionHelpers.ClassParameter.from(long.class,aa));
            String two=org.robolectric.util.ReflectionHelpers.callInstanceMethod(a,"html",
                    org.robolectric.util.ReflectionHelpers.ClassParameter.from(long.class,bb));
            assertNotEquals(one,two);
            assertFalse(one.contains("Закрытая запись"));
            assertFalse(one.contains("1,02"));
        }
    }

    @Test @Config(instrumentedPackages="org.wiringworkbench.android")
    public void returningToASecondWindowRefreshesMarksAndRemarksWithoutDoubleCounting() {
        try(var controller=Robolectric.buildActivity(MainActivity.class).setup();
            Db other=new Db(RuntimeEnvironment.getApplication())) {
            MainActivity a=controller.get();
            long id=input("A").install(a.db),wire=Db.id(a.db.wires(id).get(0));
            a.db.set("wires",wire,"done_a",1);
            a.select(id);
            assertEquals(1,EndpointScreen.index(a).get("X1").connected);
            controller.pause();
            other.set("wires",wire,"done_a",0);
            other.set("wires",wire,"field_note","Изменено в другом окне");
            controller.resume();
            var point=EndpointScreen.index(a).get("X1");
            assertEquals(0,point.connected);
            assertTrue(point.hasWireNote);
            var row=a.db.wires(id).get(0);
            EndpointIndex.updateMark(EndpointScreen.index(a),row,"done_a",true);
            assertEquals(1,point.connected);
        }
    }

    // Test double for the activity lifecycle only. No signing material, device or issued code is required.
    @Test @Config(instrumentedPackages="org.wiringworkbench.android")
    public void exactBytesOfALegacyTableReopenItsMarksEvenIfCurrentValidationIsStricter() throws Exception {
        try(var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=controller.get();
            Uri uri=Uri.parse("content://test/legacy.csv");
            byte[] old="core;from_device;kind\nA;X1;нестандартный".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            assertThrows(IllegalArgumentException.class,()->ConnectionTable.read(old,"Стенд"));
            android.content.ContentValues row=new android.content.ContentValues();
            row.put("core","A");row.put("from_point","X1");row.put("kind","нестандартный");
            row.put("field_note","Прежняя отметка");row.put("done_a",1);
            long previous=new ConnectionTable("Стенд",BundledAssets.sha256(old),java.util.List.of(row)).install(a.db);
            long fresh=ConnectionTable.read("core;from_device\nB;X2".getBytes(java.nio.charset.StandardCharsets.UTF_8),"Другой").install(a.db);
            a.select(fresh);
            Shadows.shadowOf(a.getContentResolver()).registerInputStreamSupplier(uri,()->new ByteArrayInputStream(old));
            a.onActivityResult(MainActivity.IMPORT_TABLE,Activity.RESULT_OK,new Intent().setData(uri));
            finishFiles();
            controller.recreate();
            finishFiles();
            android.app.AlertDialog confirm=ShadowAlertDialog.getLatestAlertDialog();
            assertNotNull(confirm);
            assertTrue(confirm.isShowing());
            assertEquals("Open the saved table?",Shadows.shadowOf(confirm).getTitle().toString());
            confirm.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();
            finishFiles();
            MainActivity after=controller.get();
            assertEquals(previous,after.cabinet);
            assertEquals(1,after.db.wires(previous).size());
            var restored=after.db.wires(previous).get(0);
            assertTrue(Db.b(restored,"done_a"));
            assertEquals("Прежняя отметка",Db.s(restored,"field_note"));
            assertTrue(ConnectionTable.unknown(restored));
            assertFalse(MainActivity.state(restored).complete());
        }
    }

    @Test @Config(instrumentedPackages="org.wiringworkbench.android")
    public void tableConfirmationSurvivesRotationAndIsConsumedExactlyOnce() throws Exception {
        try(var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=controller.get();
            assertTrue(a.mayOperate());
            Uri uri=Uri.parse("content://test/table.csv");
            Shadows.shadowOf(a.getContentResolver()).registerInputStreamSupplier(uri,()->new ByteArrayInputStream(
                    "core;from_device;to_device\nA;X1;K1".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            a.onActivityResult(MainActivity.IMPORT_TABLE,Activity.RESULT_OK,new Intent().setData(uri));
            finishFiles();
            var original=ShadowAlertDialog.getLatestAlertDialog();
            assertEquals("Import this table?",Shadows.shadowOf(original).getTitle().toString());
            controller.recreate();
            var next=ShadowAlertDialog.getLatestAlertDialog();
            assertNotSame(original,next);
            assertTrue(next.isShowing());
            assertEquals("Import this table?",Shadows.shadowOf(next).getTitle().toString());
            next.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();
            finishFiles();
            controller.recreate();
            finishFiles();
            MainActivity after=controller.get();
            assertEquals(1,after.db.wires(after.cabinet).size());
            assertEquals("K1",Db.s(after.db.wires(after.cabinet).get(0),"to_point"));
            var dialog=ShadowAlertDialog.getLatestAlertDialog();
            assertTrue(dialog==null || !dialog.isShowing());
        }
    }
}
