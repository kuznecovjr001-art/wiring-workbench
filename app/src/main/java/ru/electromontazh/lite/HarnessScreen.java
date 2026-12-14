package ru.electromontazh.lite;

import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.LinearLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Map;
import java.util.TreeMap;

import static ru.electromontazh.lite.MainActivity.*;

/**
 * «Чертежи жгутов»: one drawing per harness, made by WireViz from the connection table
 * (tools/harness/wireviz_harnesses.py → harness/ of the revision's package). Pinch to zoom, drag to pan; from a
 * drawing the operator goes straight to wire-by-wire along that harness.
 */
final class HarnessScreen {
    static final String PAGE = "harness", DIR = "harness/";

    private HarnessScreen() { }

    /** Drawings of the open cabinet's package (harness/index.json), empty when its revision has none. */
    static JSONArray index(Context c) { JSONArray x = TypeStore.doc(c, "harness").optJSONArray("harnesses"); return x == null ? new JSONArray() : x; }

    /** A drawing file of the open cabinet's package, null without one. */
    private static byte[] drawing(MainActivity a, String file) {
        CabinetProfile r = a.cabinet < 0 ? null : CabinetWork.route(a.db, a.cabinet);
        return r == null || r.pkg == null ? null : r.pkg.files.get(DIR + file);
    }

    static void open(MainActivity a, String harness) { a.harnessName = harness == null ? "" : harness; a.push(PAGE); }

    static void render(MainActivity a) {
        if (a.harnessName.isEmpty()) { list(a); return; }
        a.title(a.content, "Harness " + a.harnessName);
        a.label(a.content, "The drawing is built by the TreveViz table of connections: break with conclusions, beams with number of wires and sections, wire numbers with addresses of both ends. Information is as in the table; the harness pattern is in the CD-in-chief.");
        LinearLayout r = a.row();
        a.rowButton(r, "Connecting conductors to the harness wire ›", () -> WireByWireScreen.open(a, "harness:" + a.harnessName), true);
        a.rowButton(r, "All the harnesses.", () -> { a.harnessName = ""; a.render(); }, false);
        a.content.addView(r); a.space(a.content, 8);
        // rows of this harness the drawing cannot show (reserve, an end without a device): listed, never silently lost
        try {
            JSONArray dropped = TypeStore.doc(a, "harness").optJSONArray("dropped");
            for (int i = 0; dropped != null && i < dropped.length(); i++) {
                JSONObject d = dropped.getJSONObject(i);
                if (a.harnessName.equals(d.optString("harness")))
                    a.content.addView(a.text("Not in the drawing: " + d.optString("row") + " · " + d.optString("core") + " — " + d.optString("why"), 13, WARN, false));
            }
        } catch (Exception ignored) { }
        Bitmap bmp = null;
        // a big drawing is decoded at most 4096 px on its long side: a phone's bitmap limit, and memory on the tablet
        BitmapFactory.Options o = new BitmapFactory.Options(); o.inJustDecodeBounds = true;
        byte[] png = drawing(a, file(a, a.harnessName));
        if (png != null) BitmapFactory.decodeByteArray(png, 0, png.length, o);
        BitmapFactory.Options d = new BitmapFactory.Options(); d.inSampleSize = 1;
        while (Math.max(o.outWidth, o.outHeight) / (d.inSampleSize * 2f) >= 4096) d.inSampleSize *= 2;
        try { if (png != null) bmp = BitmapFactory.decodeByteArray(png, 0, png.length, d); } catch (OutOfMemoryError ignored) { }
        if (bmp == null) { a.label(a.content, "The drawing of this harness is not in a package of type; the engineer builds it in the form of the (1)/hares/Worldvis_Hares."); return; }
        DrawingView v = new DrawingView(a, bmp);
        v.setContentDescription("Damn the harness " + a.harnessName + ": two fingers — scale, one — shift");
        a.content.addView(v, new LinearLayout.LayoutParams(-1, (int) (a.getResources().getDisplayMetrics().heightPixels * 0.62f)));
    }

    private static String file(MainActivity a, String harness) {
        JSONArray idx = index(a);
        for (int i = 0; i < idx.length(); i++) if (harness.equals(idx.optJSONObject(i).optString("harness"))) return idx.optJSONObject(i).optString("file");
        return harness + ".webp";
    }

    private static void list(MainActivity a) {
        a.title(a.content, "Drawings of harnesses");
        Map<String, Integer> wires = new TreeMap<>(Wiring::natCompare);
        for (ContentValues w : a.db.wires(a.cabinet)) if (!Db.s(w, "harness").isEmpty()) wires.merge(Db.s(w, "harness"), 1, Integer::sum);
        JSONArray idx = index(a);
        if (idx.length() == 0) { a.label(a.content, "The version of this cabinet doesn't have any tourniquet drawings."); return; }
        a.label(a.content, "Tights: " + idx.length() + ". The touch opens the drawing.");
        for (int i = 0; i < idx.length(); i++) {
            String h = idx.optJSONObject(i).optString("harness");
            Integer n = wires.get(h);
            a.item(a.content, "Harness " + h, n == null ? "" : "wires " + n, () -> { a.harnessName = h; a.render(); });
        }
    }

    /** A large drawing in a fixed frame: fit on open, pinch zoom 0.5×…6× of the fit, drag to pan. */
    static final class DrawingView extends View {
        private final Bitmap bmp;
        private final Matrix m = new Matrix();
        private final ScaleGestureDetector pinch;
        private final GestureDetector pan;
        private float fit = 0, scale = 1;

        DrawingView(Context c, Bitmap bmp) {
            super(c);
            this.bmp = bmp;
            setBackgroundColor(0xFFFFFFFF); // the drawing is black on white in both themes, like paper
            pinch = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector d) {
                    float k = Math.max(0.5f, Math.min(6f, scale * d.getScaleFactor())) / scale;
                    scale *= k; m.postScale(k, k, d.getFocusX(), d.getFocusY()); invalidate(); return true;
                }
            });
            pan = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { return true; }
                @Override public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) { m.postTranslate(-dx, -dy); invalidate(); return true; }
                @Override public boolean onDoubleTap(MotionEvent e) { fit = 0; invalidate(); return true; }
            });
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            getParent().requestDisallowInterceptTouchEvent(true); // the page scroll must not steal the pan
            pinch.onTouchEvent(e); pan.onTouchEvent(e); return true;
        }

        @Override protected void onDraw(Canvas c) {
            if (fit == 0 && getWidth() > 0) {
                fit = Math.min(getWidth() / (float) bmp.getWidth(), getHeight() / (float) bmp.getHeight());
                scale = 1; m.reset(); m.postScale(fit, fit); m.postTranslate((getWidth() - bmp.getWidth() * fit) / 2, (getHeight() - bmp.getHeight() * fit) / 2);
            }
            c.drawBitmap(bmp, m, null);
        }
    }
}
