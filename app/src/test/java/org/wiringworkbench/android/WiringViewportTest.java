package org.wiringworkbench.android;

import static org.junit.Assert.*;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.LinearLayout;
import org.robolectric.util.ReflectionHelpers;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class WiringViewportTest {
    private static void checkHints(View view, String tag, List<String> problems) {
        if (!view.isShown()) return;
        if (view instanceof android.widget.EditText) {
            android.widget.EditText field = (android.widget.EditText) view;
            CharSequence hint = field.getHint();
            int room = field.getWidth() - field.getCompoundPaddingLeft() - field.getCompoundPaddingRight();
            if (hint != null && field.getText().length() == 0 && field.getPaint().measureText(hint.toString()) > room + 2)
                problems.add(tag + " cut search hint " + hint);
        }
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i=0; i<group.getChildCount(); i++) checkHints(group.getChildAt(i), tag, problems);
        }
    }

    private static void check(MainActivity a, String tag, List<String> problems) throws Exception {
        ShadowLooper.idleMainLooper();
        View root=a.getWindow().getDecorView();
        if (Boolean.getBoolean("wiring.snapshots") || "1".equals(System.getenv("WIRING_SNAPSHOTS"))) {
            File dir=new File("build/screens");
            dir.mkdirs();
            Bitmap b=Bitmap.createBitmap(root.getWidth(),root.getHeight(),Bitmap.Config.ARGB_8888);
            root.draw(new Canvas(b));
            try(FileOutputStream file=new FileOutputStream(new File(dir,tag+".png"))){
                b.compress(Bitmap.CompressFormat.PNG,100,file);
            } finally {b.recycle();}
        }
        float density=a.getResources().getDisplayMetrics().density;
        int height=Math.round(a.root.getHeight()/density);
        int width=Math.round(a.root.getWidth()/density);
        checkHints(root,tag,problems);
        int minimum=Math.min(210,Math.round(root.getHeight()/density*(root.getHeight()/density<400 ? .50f : .39f)));
        if(height<minimum || width<270)problems.add(tag+" viewport="+width+"x"+height+" min height="+minimum);
        for(String bad:cut(a)) problems.add(tag+" "+bad);
    }

    private static void collect(View v, List<TextView> out) {
        if (v.getVisibility() != View.VISIBLE) return;
        if (v instanceof TextView) out.add((TextView) v);
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) collect(((ViewGroup) v).getChildAt(i), out);
    }

    /** Text that does not fit its view: lines below the bottom edge or a line wider than the view. */
    static List<String> cut(MainActivity a) {
        View root = a.getWindow().getDecorView();
        ShadowLooper.idleMainLooper();
        List<TextView> views = new ArrayList<>(); collect(root, views);
        List<String> out = new ArrayList<>();
        for (TextView t : views) {
            android.text.Layout l = t.getLayout();
            if (t.getText().length() == 0) continue;
            if (l == null || t.getWidth() <= 0) {out.add("no space for "+t.getText());continue;}
            int lines = l.getLineCount(), need = l.getLineTop(lines) + t.getCompoundPaddingTop() + t.getCompoundPaddingBottom();
            int room = t.getWidth() - t.getCompoundPaddingLeft() - t.getCompoundPaddingRight();
            float widest = 0; for (int i = 0; i < lines; i++) widest = Math.max(widest, l.getLineWidth(i));
            if (need > t.getHeight() + 2) out.add("«" + t.getText() + "» needs " + need + "px, has " + t.getHeight());
            // up to 6px is the side bearing / letter spacing after the last glyph in the native measure, not a cut letter
            else if (widest > room + 6) out.add("«" + t.getText() + "» is " + Math.round(widest) + "px wide in " + room);
            else if (l.getEllipsisCount(lines - 1) > 0) out.add("«" + t.getText() + "» ends in «…»");
            // a text shrunk to fit its box must stay readable: not below 11sp
            else if (t.getAutoSizeTextType() != TextView.AUTO_SIZE_TEXT_TYPE_NONE && t.getTextSize() / t.getResources().getDisplayMetrics().scaledDensity < 10.5f)
                out.add("«" + t.getText() + "» shrunk to " + Math.round(t.getTextSize() / t.getResources().getDisplayMetrics().scaledDensity) + "sp");
        }
        return out;
    }

    // Exercise the real renderers using fictional data.
    @Test public void notesOnTheContactPageRespectTheOperatorsTextSize() {
        RuntimeEnvironment.setFontScale(1.7f);
        try (var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=controller.get();
            var label=a.item(a.col(),"Требует внимания","Проверить место",()->{});
            android.text.Spanned content=(android.text.Spanned)label.getText();
            android.text.TextPaint paint=new android.text.TextPaint(label.getPaint());
            paint.density=a.getResources().getDisplayMetrics().density;
            for (var span:content.getSpans(content.length()-2,content.length(),
                    android.text.style.MetricAffectingSpan.class)) span.updateMeasureState(paint);
            TextView baseline=a.text("Проверить место",13,Theme.INK,false);
            assertEquals("Замечание не должно становиться мелким рядом с адресом",baseline.getTextSize(),paint.getTextSize(),1f);
        } finally { RuntimeEnvironment.setFontScale(1f); }
    }

    private void largeHeader(boolean rail) {
        try (var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=controller.get();
            long id=ConnectionTable.read("core;from_device;to_device\nA;X1;K1".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    "Training panel · Revision B").install(a.db);
            a.select(id);
            a.openConnections("X1");
            ShadowLooper.idleMainLooper();
            List<TextView> all=new ArrayList<>();
            collect(a.getWindow().getDecorView(),all);
            int tabs=0;
            for (TextView t:all) {
                if (t.getContentDescription()!=null && (t.getContentDescription().toString().startsWith("Wiring:") ||
                        t.getContentDescription().toString().startsWith("Labeling:"))) {
                    tabs++;
                    assertEquals("Do not split navigation words",1,t.getLineCount());
                }
            }
            assertEquals(2,tabs);
            assertEquals(rail,a.rail());
        }
    }

    @Test @Config(qualifiers="sw320dp-w320dp-h640dp-port-mdpi",fontScale=1.6f,
            instrumentedPackages="org.wiringworkbench.android")
    public void narrowHeaderKeepsFullTableIdentity() { largeHeader(false); }
    @Test @Config(qualifiers="sw800dp-w1280dp-h800dp-land-mdpi",fontScale=2f,
            instrumentedPackages="org.wiringworkbench.android")
    public void largeTabletTabsDoNotBreakInsideAWord() { largeHeader(true); }
    @Test @Config(qualifiers="sw320dp-w640dp-h320dp-land-mdpi",fontScale=2f,
            instrumentedPackages="org.wiringworkbench.android")
    public void shortPhoneUsesTheSideForNavigationAndKeepsBothLabelsVisible() { largeHeader(true); }

    private void run(String tag,boolean large) throws Exception {
        Theme.prefs(RuntimeEnvironment.getApplication()).edit().putBoolean("large",large).commit();
        try (var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=controller.get();
            List<String> problems=new ArrayList<>();
            check(a,tag+"-start",problems);
            String csv="core;from_device;from_pin;to_device;to_pin;cable_mark;section;termin_a;termin_b\n"
                    +"ТЕСТ-001;UD.X083;01;JG.K01;T1;Demo cable, flexible;0.75;НШВИ;КГ\n"
                    +"ТЕСТ-002;UD.X083;02;UD.X083;03;Demo cable;2;A;B";
            long panel=ConnectionTable.read(csv.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    "Training panel · Revision B · Work order 105").install(a.db);
            a.select(panel);
            check(a,tag+"-places",problems);
            a.openConnections("UD.X083");
            check(a,tag+"-contact",problems);
            a.onlyNotes=true;
            a.db.set("wires",Db.id(a.db.wires(a.cabinet).get(0)),"field_note","Check the labeling on the next shift");
            a.wireRecordSaved();
            a.render();
            check(a,tag+"-attention",problems);
            a.openConnections("");
            check(a,tag+"-search",problems);
            a.openTab("print");
            check(a,tag+"-print",problems);
            a.printJob=ManualMarkers.create(a.db,a.cabinet,"A1\nA2");
            a.push("printJob");
            check(a,tag+"-markers",problems);
            a.openTab("printSelect");
            check(a,tag+"-select",problems);
            View scroll=a.root.getChildAt(0);
            if(scroll.getHeight()<a.dp(145)) problems.add(tag+" selection list too short");
            assertTrue(String.join("\n",problems),problems.isEmpty());
        }
    }
    @Test @Config(qualifiers="sw320dp-w320dp-h568dp-port-mdpi",fontScale=1.3f)
    public void compactPhoneGloves() throws Exception {run("small",true);}
    @Test @Config(qualifiers="sw320dp-w640dp-h320dp-land-mdpi",fontScale=1.3f)
    public void compactLandscape() throws Exception {run("low",false);}
    @Test @Config(qualifiers="sw360dp-w360dp-h740dp-port-mdpi",fontScale=2f)
    public void largeTextPhone() throws Exception {run("large",false);}
    @Test @Config(qualifiers="sw360dp-w360dp-h640dp-port-mdpi")
    public void phonePortrait() throws Exception {run("phone",false);}
    @Test @Config(qualifiers="sw360dp-w740dp-h360dp-land-mdpi",fontScale=2f)
    public void landscapeLargeText() throws Exception {run("land-large",false);}
    @Test @Config(qualifiers="sw412dp-w412dp-h915dp-port-xhdpi",fontScale=1.3f)
    public void glovesWithDensityOverride() throws Exception {run("gloves",true);}
    @Test @Config(qualifiers="sw600dp-w600dp-h960dp-port-mdpi",fontScale=1.5f)
    public void tabletPortrait() throws Exception {run("portrait",false);}
    @Test @Config(qualifiers="sw800dp-w1280dp-h800dp-land-mdpi",fontScale=1.3f)
    public void tabletLandscape() throws Exception {run("wide",false);}
}
