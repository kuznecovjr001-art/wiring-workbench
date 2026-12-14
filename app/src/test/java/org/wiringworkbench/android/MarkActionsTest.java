package org.wiringworkbench.android;

import static org.junit.Assert.*;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.os.SystemClock;
import android.view.*;
import android.widget.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,instrumentedPackages="org.wiringworkbench.android")
public class MarkActionsTest {
    private ActivityController<MainActivity> controller;
    private MainActivity a;
    private long cabinet,first,second;

    private static long install(Db db,String core) {
        String table="core;from_device;from_pin;to_device;to_pin\n"+core+";X1;01;X2;02\nB;X1;02;X3;22";
        return ConnectionTable.read(table.getBytes(StandardCharsets.UTF_8),"Проверка").install(db);
    }

    @Before public void open() {
        controller=Robolectric.buildActivity(MainActivity.class).setup();
        a=controller.get();
        cabinet=install(a.db,"A");
        List<ContentValues> wires=a.db.wires(cabinet);
        first=Db.id(wires.get(0));
        second=Db.id(wires.get(1));
        a.select(cabinet);
        a.openConnections("X1");
    }
    @After public void close() { controller.close(); }

    private static Button find(View v,String title) {
        if (v instanceof Button b && b.getText().toString().endsWith(title)) return b;
        if (v instanceof ViewGroup g) for(int i=0;i<g.getChildCount();i++){
            Button b=find(g.getChildAt(i),title);
            if(b!=null)return b;
        }
        return null;
    }
    private Button action(String title) {
        Button b=find(a.root,title);
        assertNotNull(title,b);
        return b;
    }
    private boolean done(long wire) { return Db.b(a.db.one("wires",wire),"done_a"); }
    private void touch(float x,float y) {
        long t=SystemClock.uptimeMillis();
        MotionEvent e=MotionEvent.obtain(t,t,MotionEvent.ACTION_UP,x,y,0);
        try { a.dispatchTouchEvent(e); } finally { e.recycle(); }
    }

    // About 270 dp remain inside the system bars on the 640 x 320 dp test device.
    @Test @Config(qualifiers="sw320dp-w605dp-h270dp-land-mdpi",fontScale=1.6f)
    public void shortLandscapeLeavesRoomForTheNextContactAndUndoTogether() {
        a.onlyOpen=true;
        a.render();
        action("Connect").performClick();
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
        Button undo=action("Undo");
        View area=(View)a.content.getParent();
        android.graphics.Rect visible=new android.graphics.Rect();
        assertTrue(undo.getGlobalVisibleRect(visible));
        assertTrue(visible.height()>=a.dp(48));
        assertTrue("Место для адреса и следующей кнопки: "+area.getHeight(),
                area.getHeight()>=a.dp(145));
        assertTrue(area.getWidth()>=a.dp(360));
    }

    @Test public void justMarkedContactCanBeUndoneAfterItLeavesRemainingAndTheScreenRotates() {
        a.onlyOpen=true;
        a.render();
        action("Connect").performClick();
        assertTrue(done(first));
        controller.recreate();
        a=controller.get();
        Button undo=action("Undo");
        assertTrue(undo.getContentDescription().toString().contains("01"));
        undo.performClick();
        assertFalse(done(first));
        assertNull(find(a.root,"Undo"));
        assertNotNull(action("Connect"));
        assertFalse(Db.b(a.db.one("wires",first),"done_b"));
    }

    @Test public void aDoubleTapCannotMarkANewContactUnderTheFinger() {
        a.onlyOpen=true;
        a.render();
        touch(220,500);
        action("Connect").performClick();
        assertTrue(done(first));
        org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofMillis(70));
        touch(223,504);
        action("Connect").performClick();
        assertFalse(done(second));
        org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofMillis(500));
        touch(221,502);
        action("Connect").performClick();
        assertTrue(done(second));
        action("Undo").performClick();
        assertFalse(done(second));
        assertTrue(done(first));
    }

    @Test public void removingAnExistingMarkNeedsConfirmationAndCancelDoesNotWrite() {
        action("Connect").performClick();
        action("Connected").performClick();
        assertTrue(done(first));
        AlertDialog confirm=ShadowAlertDialog.getLatestAlertDialog();
        confirm.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        assertTrue(done(first));
        action("Connected").performClick();
        ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        assertFalse(done(first));
        action("Undo").performClick();
        assertTrue(done(first));
    }

    @Test public void aStaleUndoCanNeitherRevertANewerChoiceNorChangeAnotherCabinet() {
        action("Connect").performClick();
        Button firstUndo=action("Undo");
        action("Connect").performClick();
        firstUndo.performClick();
        assertTrue(done(first));
        assertTrue(done(second));
        Button latest=action("Undo");
        a.db.set("wires",second,"done_a",0);
        a.db.set("wires",second,"done_a",1);
        latest.performClick();
        assertTrue(done(second));
        a.select(install(a.db,"Other"));
        latest.performClick();
        assertTrue(done(second));
        assertFalse(Db.b(a.db.wires(a.cabinet).get(0),"done_a"));
    }

    @Test public void aRejectedWriteLeavesNoFalseCompletionOrUndo() {
        a.db.getWritableDatabase().execSQL("CREATE TRIGGER reject_mark BEFORE UPDATE ON wires BEGIN SELECT RAISE(ABORT,'test'); END");
        action("Connect").performClick();
        assertFalse(done(first));
        assertNull(find(a.root,"Undo"));
        assertNotNull(action("Connect"));
    }
}
