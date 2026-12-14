package ru.electromontazh.lite;

import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Drawn schemes: one View per screen instead of hundreds of widgets, so long pinouts scroll smoothly.
 * Colors come from {@link Theme}; every state is also shown by a symbol, not by color alone.
 */
final class SchemeViews {
    private SchemeViews() {}

    /** One line of a terminal strip: own pin → wire mark → counterpart contact. */
    static final class StripRow {
        String header, pin = "", core = "", other = "", pinPosition = "";
        boolean doneHere, doneOther, otherReal, special, pe;
        ContentValues wire;
        String field = "";
        static StripRow header(String text) { StripRow r = new StripRow(); r.header = text; return r; }
    }

    interface StripListener { void onPin(StripRow row); void onRow(StripRow row); }

    /** Linear terminal strip ("колодка"): pins in natural order with a line to each counterpart. */
    static final class TerminalStripView extends View {
        private final List<StripRow> rows;
        private final StripListener listener;
        private final float density, rowH, pinW, pad;
        private final android.graphics.DashPathEffect screenDash;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG), small = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final GestureDetector taps;
        private final RectF r = new RectF();

        TerminalStripView(Context c, List<StripRow> rows, StripListener listener) {
            super(c);
            this.rows = rows; this.listener = listener;
            density = getResources().getDisplayMetrics().density;
            screenDash = new android.graphics.DashPathEffect(new float[]{6 * density, 4 * density}, 0);
            float sp = getResources().getDisplayMetrics().scaledDensity;
            rowH = 54 * density; pinW = 76 * density; pad = 4 * density;
            text.setTextSize(15 * sp); text.setFakeBoldText(true);
            small.setTextSize(12 * sp);
            stroke.setStyle(Paint.Style.STROKE); stroke.setStrokeWidth(Math.max(1, density));
            taps = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { return true; }
                @Override public boolean onSingleTapUp(MotionEvent e) {
                    int i = (int) (e.getY() / rowH);
                    if (i < 0 || i >= rows.size() || rows.get(i).header != null) return false;
                    if (e.getX() <= pad + pinW + 8 * density) listener.onPin(rows.get(i)); else listener.onRow(rows.get(i));
                    return true;
                }
            });
            int done = 0, total = 0;
            for (StripRow row : rows) if (row.header == null) { total++; if (row.doneHere) done++; }
            setContentDescription("The body: conclusions " + total + ", note " + done + ". The output on the left marks the end, the line touches shows the parameters of the wire.");
        }

        @Override protected void onMeasure(int w, int h) {
            setMeasuredDimension(MeasureSpec.getSize(w), (int) (rows.size() * rowH + pad * 2));
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            boolean handled = taps.onTouchEvent(e);
            if (e.getAction() == MotionEvent.ACTION_UP && handled) performClick();
            return handled || super.onTouchEvent(e);
        }

        @Override public boolean performClick() { return super.performClick(); }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), otherW = Math.max(120 * density, w * 0.42f);
            for (int i = 0; i < rows.size(); i++) {
                StripRow row = rows.get(i);
                float top = i * rowH + pad, mid = top + rowH / 2;
                if (row.header != null) {
                    small.setColor(Theme.SUB); small.setFakeBoldText(true);
                    canvas.drawText(ellipsize(row.header.toUpperCase(java.util.Locale.ROOT), small, w - pad * 2), pad, mid + small.getTextSize() / 2, small);
                    small.setFakeBoldText(false);
                    continue;
                }
                boolean complete = row.doneHere && (row.doneOther || !row.otherReal);
                // Own pin: filled when this end is mounted.
                r.set(pad, top + 6 * density, pad + pinW, top + rowH - 6 * density);
                fill.setColor(row.doneHere ? Theme.OK_BG : Theme.ELEVATED); canvas.drawRoundRect(r, 8 * density, 8 * density, fill);
                stroke.setColor(row.doneHere ? Theme.OK : Theme.LINE); stroke.setStrokeWidth(Math.max(1, density * (row.doneHere ? 2 : 1)));
                canvas.drawRoundRect(r, 8 * density, 8 * density, stroke);
                text.setColor(row.doneHere ? Theme.OK : Theme.INK);
                String pin = (row.doneHere ? "✓ " : "○ ") + row.pin;
                canvas.drawText(ellipsize(pin, text, pinW - 8 * density), r.centerX() - Math.min(text.measureText(pin), pinW - 8 * density) / 2, mid + text.getTextSize() / 3, text);
                // Counterpart box on the right.
                float ox = w - pad - otherW;
                r.set(ox, top + 8 * density, w - pad, top + rowH - 8 * density);
                fill.setColor(Theme.SURFACE); canvas.drawRoundRect(r, 8 * density, 8 * density, fill);
                stroke.setStrokeWidth(Math.max(1, density)); stroke.setColor(row.otherReal && row.doneOther ? Theme.OK : Theme.TRACK);
                canvas.drawRoundRect(r, 8 * density, 8 * density, stroke);
                small.setColor(Theme.INK);
                String other = (row.otherReal ? (row.doneOther ? "✓ " : "○ ") : "") + row.other;
                canvas.drawText(ellipsize(other, small, otherW - 12 * density), ox + 6 * density, mid + small.getTextSize() / 3, small);
                // Wire between them, labelled with its mark.
                float x1 = pad + pinW, x2 = ox;
                stroke.setColor(complete ? Theme.OK : row.doneHere ? Theme.STEEL : Theme.LINE);
                stroke.setStrokeWidth(2 * density);
                if (row.special) stroke.setPathEffect(screenDash);
                canvas.drawLine(x1, mid, x2, mid, stroke);
                stroke.setPathEffect(null);
                small.setColor(row.pe ? Theme.OK : Theme.SUB);
                String core = (row.pe ? "PE · " : "") + row.core;
                String fit = ellipsize(core, small, Math.max(10, x2 - x1 - 8 * density));
                float cx = (x1 + x2) / 2 - small.measureText(fit) / 2;
                canvas.drawText(fit, cx, mid - 6 * density, small);
            }
        }

        private static String ellipsize(String s, TextPaint p, float width) {
            return TextUtils.ellipsize(s, p, Math.max(1, width), TextUtils.TruncateAt.END).toString();
        }
    }

    interface MapListener {
        void onSelect(String device);
        /** Edit mode: a device was dropped at world point (cx, cy) on a panel. */
        void onMove(String device, Layout.Panel panel, float cx, float cy, float w, float h);
        void onEdge(Equipment.Edge edge);
        void onRefuse(String message);
    }

    /**
     * Whole-cabinet link map on the owner's layout: panels as frames, devices as boxes, one line per bundle of
     * wires between two devices. View mode: one finger pans, two fingers zoom, double tap fits, tap selects.
     * Edit mode adds long-press + drag of a device; pinch/pan keep working when no device is held.
     */
    static final class CabinetMapView extends View {
        private final Equipment.Model model;
        private final Layout.Result layout;
        private final MapListener listener;
        /** Pan/zoom shared with the activity so a re-render after an edit keeps the operator's view. */
        private final float[] memory;
        private final Matrix matrix = new Matrix(), inverse = new Matrix();
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG), dashed = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint picture = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final ScaleGestureDetector scaler;
        private final GestureDetector gestures;
        private final float[] point = new float[2], values = new float[9];
        private final RectF dragBox = new RectF(), screen = new RectF(), spot = new RectF();
        private final Map<String, Equipment.Edge> linked = new HashMap<>();
        /** Labels and titles are drawn in screen pixels after the panels (never scaled away, never on top of each other). */
        private final List<RectF> taken = new ArrayList<>();
        /** Routes drawn this frame: {edge, trace, its screen-independent world polyline after the side shift}. */
        private final List<Object[]> drawn = new ArrayList<>();
        /** Bundle tapped on the map ("a|b"): drawn on top with the marks of its cores; null — none. */
        String edgeOn;
        /** When the selected device started to pulse: three beats, then a still ring (a map redrawn 60 times a second for as
         *  long as a device stays selected kept the render thread busy and starved rotation on tablets). */
        private long pulseFrom;
        static final long PULSE_MS = 1400, PULSE_BEATS = 3;

        /** Phase 0…1 of the selection ring at the given time, or -1 once it has stopped. */
        static float pulse(long from, long now) {
            long t = now - from;
            return t < 0 || t >= PULSE_MS * PULSE_BEATS ? -1 : (t % PULSE_MS) / (float) PULSE_MS;
        }
        private final List<Layout.Placed> order = new ArrayList<>();
        private final float dp, labelPx, titlePx;
        /** Colours of what lies on the panels: the drawings are always light paper, so the light palette in either theme. */
        private final int ink, ok, accent, warn, sub;
        /** Panel drawings, decoded once per process (RGB_565: about 3 MB for six panel views). */
        private static final Map<String, Bitmap> UNDERLAYS = new HashMap<>();
        private boolean fitted;
        private String dragging;
        String selected, focusPanel;
        /** Wire card mini-map: only the bundle between {@link #selected} and this device is lit ("" — none). */
        String pair;
        boolean edit, showAll;
        /** "all", "open" (not finished), "check" (rows needing verification), "pe" (PE and screens). */
        String filter = "all";

        CabinetMapView(Context c, Equipment.Model model, Layout.Result layout, float[] memory, MapListener listener) {
            super(c);
            this.model = model; this.layout = layout; this.memory = memory; this.listener = listener;
            android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
            dp = dm.density;
            boolean paper = layout.model;
            ink = paper ? 0xFF2B323A : Theme.STEEL; ok = paper ? 0xFF1D6644 : Theme.OK; accent = paper ? 0xFFC41E2A : Theme.ACCENT;
            warn = paper ? 0xFF6E5210 : Theme.WARN; sub = paper ? 0xFF4B545E : Theme.SUB;
            labelPx = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 12, dm);
            titlePx = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 13, dm);
            stroke.setStyle(Paint.Style.STROKE);
            dashed.setStyle(Paint.Style.STROKE);
            text.setFakeBoldText(true);
            // labels are placed by priority: the bigger box first, so a small one never hides a big one's name
            for (Layout.Placed p : layout.placed.values()) if (!p.box.isEmpty()) order.add(p);
            order.sort((a, b) -> Float.compare(b.box.width() * b.box.height(), a.box.width() * a.box.height()));
            scaler = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector d) {
                    if (dragging != null) return false;
                    // kept between a quarter of the whole cabinet and 40 px per mm: beyond that the drawing is only blur or nothing
                    float s = scale(), whole = Math.min(getWidth(), getHeight()) / Math.max(layout.worldW, layout.worldH);
                    float f = Math.max(whole / 4 / s, Math.min(40 * dp / s, d.getScaleFactor()));
                    matrix.postScale(f, f, d.getFocusX(), d.getFocusY()); remember(); invalidate(); return true;
                }
            });
            gestures = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { return true; }
                @Override public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                    if (dragging != null) return false;
                    matrix.postTranslate(-dx, -dy); remember(); invalidate(); return true;
                }
                @Override public boolean onDoubleTap(MotionEvent e) { fit(); invalidate(); return true; }
                @Override public void onLongPress(MotionEvent e) {
                    if (!edit || scaler.isInProgress()) return;
                    String hit = hit(e.getX(), e.getY());
                    if (hit == null) return;
                    Layout.Placed p = layout.placed.get(hit);
                    if (p.locked) { listener.onRefuse(hit + " locked on the panel, unlock it in the card to move."); return; }
                    dragging = hit; dragBox.set(p.box); select(hit);
                    performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                    invalidate();
                }
                @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                    String hit = hit(e.getX(), e.getY());
                    if (hit == null) {
                        Equipment.Edge edge = edgeAt(e.getX(), e.getY());
                        if (edge != null) { edgeOn = edge.a + "|" + edge.b; invalidate(); listener.onEdge(edge); return true; }
                    }
                    edgeOn = null; select(hit); invalidate(); listener.onSelect(hit);
                    return true;
                }
            });
            setContentDescription("Cabinet connection map: panel instruments " + order.size() + ", not on the map " + (layout.placed.size() - order.size())
                    + ", a bunch of connections " + model.edges.size() + ". Off-map Lists and Instrument Cards — Near the Map.");
        }

        /** Selected device's bundles keyed by the other device; computed on selection, not on every frame. */
        void select(String device) {
            if (device != null && !device.equals(selected)) pulseFrom = android.os.SystemClock.uptimeMillis();
            selected = device; linked.clear();
            if (device != null) for (Equipment.Edge e : model.edges.values()) {
                if (!passes(e)) continue;
                String other = device.equals(e.a) ? e.b : device.equals(e.b) ? e.a : null;
                if (other != null && (pair == null || pair.equals(other))) linked.put(other, e);
            }
        }

        private boolean passes(Equipment.Edge e) {
            switch (filter) {
                case "open": return e.done < e.wires;
                case "check": return e.check > 0;
                case "pe": return e.pe + e.screen > 0;
                default: return true;
            }
        }

        private void toWorld(float x, float y) {
            point[0] = x; point[1] = y; matrix.invert(inverse); inverse.mapPoints(point);
        }

        private float scale() { matrix.getValues(values); return Math.max(0.01f, values[Matrix.MSCALE_X]); }

        /** The smallest box under the finger within a 10 dp glove margin: a connector on top of its block wins over the block. */
        private String hit(float x, float y) {
            toWorld(x, y);
            float slop = 10 * dp / scale();
            String best = null; float bestArea = Float.MAX_VALUE;
            for (Layout.Placed p : layout.placed.values()) {
                RectF b = p.box;
                if (b.isEmpty() || point[0] < b.left - slop || point[0] > b.right + slop || point[1] < b.top - slop || point[1] > b.bottom + slop) continue;
                float area = (b.width() + slop) * (b.height() + slop);
                if (area < bestArea) { bestArea = area; best = p.device; }
            }
            return best;
        }

        /** Nearest visible bundle line within 14 dp: along its traces where the map has them, else the straight line. */
        private Equipment.Edge edgeAt(float x, float y) {
            toWorld(x, y);
            float best = 14 * dp / scale();
            Equipment.Edge hit = null;
            for (Equipment.Edge e : model.edges.values()) {
                if (!visible(e)) continue;
                List<Layout.Trace> ts = layout.traces.get(e.a + "|" + e.b);
                if (ts == null) {
                    RectF a = layout.placed.get(e.a).box, b = layout.placed.get(e.b).box;
                    float d = segment(point[0], point[1], a.centerX(), a.centerY(), b.centerX(), b.centerY());
                    if (d < best) { best = d; hit = e; }
                } else for (Layout.Trace t : ts)
                    for (int i = 0; i + 1 < t.points.size(); i++) {
                        android.graphics.PointF a = t.points.get(i), b = t.points.get(i + 1);
                        float d = segment(point[0], point[1], a.x, a.y, b.x, b.y);
                        if (d < best) { best = d; hit = e; }
                    }
            }
            return hit;
        }

        /** The polyline moved sideways by off (world units): parallel wires of one channel drawn side by side, not on top of each other. */
        static float[] shifted(List<android.graphics.PointF> pts, float off) {
            int n = pts.size();
            float[] out = new float[n * 2];
            for (int i = 0; i < n; i++) {
                float nx = 0, ny = 0;
                for (int j = Math.max(0, i - 1); j < Math.min(n - 1, i + 1); j++) { // normals of the segments meeting at point i
                    float dx = pts.get(j + 1).x - pts.get(j).x, dy = pts.get(j + 1).y - pts.get(j).y, len = (float) Math.hypot(dx, dy);
                    if (len > 0) { nx -= dy / len; ny += dx / len; }
                }
                float len = (float) Math.hypot(nx, ny);
                out[2 * i] = pts.get(i).x + (len > 0 ? nx / len * off : 0);
                out[2 * i + 1] = pts.get(i).y + (len > 0 ? ny / len * off : 0);
            }
            return out;
        }

        static float segment(float px, float py, float ax, float ay, float bx, float by) {
            float dx = bx - ax, dy = by - ay, len = dx * dx + dy * dy;
            float t = len == 0 ? 0 : Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / len));
            return (float) Math.hypot(px - ax - t * dx, py - ay - t * dy);
        }

        /** Lines only between two devices drawn on the map: the selected one's bundles, or every bundle in the overview. */
        private boolean visible(Equipment.Edge e) {
            Layout.Placed a = layout.placed.get(e.a), b = layout.placed.get(e.b);
            if (a == null || b == null || a.box.isEmpty() || b.box.isEmpty() || !passes(e)) return false;
            boolean mine = selected != null && (selected.equals(e.a) || selected.equals(e.b)) && (pair == null || pair.equals(e.a) || pair.equals(e.b));
            return mine || showAll && selected == null;
        }

        void fit() {
            RectF area = new RectF(0, 0, layout.worldW, layout.worldH);
            Layout.Panel p = focusPanel == null ? null : layout.panels.get(focusPanel);
            if (p != null && p.drawn()) { area.set(p.frame); area.top -= p.frame.height() * 0.1f; } // room for its title
            float s = Math.min(getWidth() / (area.width() + 24), getHeight() / (area.height() + 34));
            matrix.reset(); matrix.postScale(s, s);
            matrix.postTranslate((getWidth() - area.width() * s) / 2 - area.left * s, (getHeight() - area.height() * s) / 2 - area.top * s);
            remember();
        }

        /** memory[8] (the matrix's perspective term, always 1 here) doubles as "a view was saved" flag. */
        private void remember() { if (memory != null) matrix.getValues(memory); }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) getParent().requestDisallowInterceptTouchEvent(true);
            if (dragging != null) {
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_MOVE) { toWorld(e.getX(), e.getY()); dragBox.offsetTo(point[0] - dragBox.width() / 2, point[1] - dragBox.height() / 2); invalidate(); }
                else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                    String device = dragging; dragging = null;
                    Layout.Panel target = a == MotionEvent.ACTION_UP ? layout.panelAt(dragBox.centerX(), dragBox.centerY()) : null;
                    if (target == null) { invalidate(); listener.onRefuse("Off-bar - Not changed."); }
                    else listener.onMove(device, target, dragBox.centerX(), dragBox.centerY(), dragBox.width(), dragBox.height());
                }
                return true;
            }
            scaler.onTouchEvent(e);
            boolean handled = gestures.onTouchEvent(e);
            if (e.getActionMasked() == MotionEvent.ACTION_UP) performClick();
            return handled || super.onTouchEvent(e);
        }

        @Override public boolean performClick() { return super.performClick(); }

        /** The panel's drawing from the type package, decoded once per path. */
        private Bitmap underlay(Layout.Panel p) {
            if (p.underlay == null || p.drawing == null) return null;
            if (!UNDERLAYS.containsKey(p.underlay)) {
                Bitmap b = null;
                try {
                    BitmapFactory.Options o = new BitmapFactory.Options(); o.inPreferredConfig = Bitmap.Config.RGB_565;
                    b = BitmapFactory.decodeByteArray(p.drawing, 0, p.drawing.length, o);
                } catch (OutOfMemoryError ignored) { } // no memory after the 3D model: a plain frame
                UNDERLAYS.put(p.underlay, b);
            }
            return UNDERLAYS.get(p.underlay);
        }

        @Override protected void onDraw(Canvas canvas) {
            if (!fitted && getWidth() > 0) {
                if (memory != null && memory[8] == 1) matrix.setValues(memory); else fit();
                fitted = true;
            }
            float s = scale();
            canvas.save();
            canvas.concat(matrix);
            for (Layout.Panel p : layout.panels.values()) {
                if (!p.drawn()) continue;
                boolean tray = Layout.UNPLACED.equals(p.key), focus = p.key.equals(focusPanel);
                Bitmap b = underlay(p);
                fill.setColor(b != null ? Color.WHITE : Theme.SURFACE); canvas.drawRect(p.frame, fill);
                if (b != null) canvas.drawBitmap(b, null, p.inner, picture);
                if (tray) { dashed.setColor(Theme.WARN); dashed.setStrokeWidth(2 / s); dashed.setPathEffect(dash(s)); canvas.drawRect(p.frame, dashed); }
                else { stroke.setColor(edit || focus ? Theme.STEEL : Theme.TRACK); stroke.setStrokeWidth((edit ? 2f : 1.5f) / s); canvas.drawRect(p.frame, stroke); }
            }
            // Progressive disclosure: lines only for the chosen device (or every bundle in the overview), never a web.
            drawn.clear();
            for (Equipment.Edge e : model.edges.values()) {
                if (!visible(e)) continue;
                List<Layout.Trace> ts = layout.traces.get(e.a + "|" + e.b);
                boolean moving = dragging != null && (e.a.equals(dragging) || e.b.equals(dragging));
                if (ts == null || moving) {
                    RectF a = boxOf(e.a), b = boxOf(e.b);
                    boolean mine = selected != null;
                    stroke.setColor(e.done == e.wires ? ok : mine ? ink : Theme.LINE);
                    stroke.setAlpha(mine ? 220 : 70);
                    stroke.setStrokeWidth((mine ? (float) Math.min(5, 1.2 + Math.log(1 + e.wires)) : 1f) / s);
                    canvas.drawLine(a.centerX(), a.centerY(), b.centerX(), b.centerY(), stroke);
                    stroke.setAlpha(255);
                } else for (Layout.Trace t : ts) if (t.points.size() >= 2) drawn.add(new Object[]{e, t, (float) drawn.size()});
            }
            // the tapped bundle last, so it lies on top of the others
            drawn.sort((x, y) -> Boolean.compare(on((Equipment.Edge) x[0]), on((Equipment.Edge) y[0])));
            for (Object[] d : drawn) {
                Equipment.Edge e = (Equipment.Edge) d[0]; Layout.Trace t = (Layout.Trace) d[1];
                float off = ((Float) d[2] - (drawn.size() - 1) / 2f) * 4 * dp / s;
                d[2] = shifted(t.points, off);
                drawTrace(canvas, e, t, (float[]) d[2], s);
            }
            for (Layout.Placed p : order) if (!p.device.equals(dragging)) drawBox(canvas, p, p.box, s);
            Layout.Placed chosen = selected == null ? null : layout.placed.get(selected);
            if (chosen != null && !chosen.ghosts.isEmpty()) { // «одно из этих мест»: candidates of an ambiguous device
                dashed.setColor(warn); dashed.setStrokeWidth(2.5f * dp / s); dashed.setPathEffect(dash(s));
                for (RectF g : chosen.ghosts) canvas.drawRect(g, dashed);
            }
            if (dragging != null) drawBox(canvas, layout.placed.get(dragging), dragBox, s);
            float phase = chosen == null || chosen.box.isEmpty() || dragging != null ? -2 : pulse(pulseFrom, android.os.SystemClock.uptimeMillis());
            if (phase > -2) { // the selected device breathes: a ring grows out of its box and fades, then stays still
                float t = phase < 0 ? 0.15f : phase, out = (3 + 18 * t) * dp / s;
                spot.set(chosen.box); spot.inset(-out, -out);
                stroke.setColor(accent); stroke.setAlpha((int) (220 * (1 - t))); stroke.setStrokeWidth(2.5f * dp / s);
                canvas.drawRoundRect(spot, out, out, stroke);
                stroke.setAlpha(255);
            }
            boolean pulse = phase >= 0;
            canvas.restore();
            taken.clear();
            titles(canvas);
            labels(canvas);
            if (pulse) postInvalidateOnAnimation();
        }

        private android.graphics.DashPathEffect dash(float s) { return new android.graphics.DashPathEffect(new float[]{8 * dp / s, 6 * dp / s}, 0); }

        private boolean on(Equipment.Edge e) { return (e.a + "|" + e.b).equals(edgeOn); }

        /** One route: solid along the harness, dashed where it jumps between panels or where the model has no route. */
        private void drawTrace(Canvas canvas, Equipment.Edge e, Layout.Trace t, float[] xy, float s) {
            boolean on = on(e), dim = edgeOn != null && !on;
            int color = on ? accent : t.done == t.wires ? ok : t.known ? ink : sub;
            float width = (on ? 4f : t.known ? 2.2f : 1.6f) * dp / s;
            stroke.setColor(color); stroke.setStrokeWidth(width); stroke.setStrokeJoin(Paint.Join.ROUND); stroke.setAlpha(dim ? 60 : 225);
            dashed.setColor(color); dashed.setStrokeWidth(Math.max(1.4f * dp / s, width * 0.6f)); dashed.setPathEffect(dash(s)); dashed.setAlpha(dim ? 60 : 225);
            for (int i = 0; i + 1 < xy.length / 2; i++)
                canvas.drawLine(xy[2 * i], xy[2 * i + 1], xy[2 * i + 2], xy[2 * i + 3], t.known && !t.jumps.contains(i) ? stroke : dashed);
            stroke.setAlpha(255); dashed.setAlpha(255); stroke.setStrokeJoin(Paint.Join.MITER);
        }

        private RectF boxOf(String device) { return device.equals(dragging) ? dragBox : layout.placed.get(device).box; }

        private void drawBox(Canvas canvas, Layout.Placed p, RectF box, float s) {
            int[] c = model.ends.get(p.device);
            boolean complete = c != null && c[1] > 0 && c[0] == c[1], on = p.device.equals(selected), held = p.device.equals(dragging);
            boolean link = linked.containsKey(p.device), dim = selected != null && !on && !link;
            // translucent, so the drawing of the device under it stays readable
            fill.setColor(on || held ? accent : complete ? ok : ink);
            fill.setAlpha(on || held ? 45 : link ? 40 : dim ? 10 : complete ? 45 : 28);
            canvas.drawRect(box, fill);
            stroke.setColor(on || held ? accent : complete ? ok : ink);
            stroke.setAlpha(dim ? 70 : 255);
            stroke.setStrokeWidth((held ? 3f : on ? 2.5f : link ? 2f : 1.2f) * dp / s);
            if (p.check.isEmpty() || on || held) canvas.drawRect(box, stroke);
            else { // a group place (one of the relays of a row, a terminal strip): dashed, the card says why
                dashed.setColor(warn); dashed.setStrokeWidth(stroke.getStrokeWidth() * 1.4f); dashed.setPathEffect(dash(s)); dashed.setAlpha(dim ? 90 : 255);
                canvas.drawRect(box, dashed);
                dashed.setAlpha(255);
            }
            fill.setAlpha(255); stroke.setAlpha(255);
            if (c != null && c[1] > 0) { // marked ends of the device: a bar along its bottom edge
                fill.setColor(ok); fill.setAlpha(dim ? 90 : 255);
                float bar = 3 * dp / s;
                canvas.drawRect(box.left, box.bottom - bar, box.left + box.width() * c[0] / c[1], box.bottom, fill);
                fill.setAlpha(255);
            }
        }

        /** Panel titles above their frames (inside the frame for the generic layout, whose frames keep a title band). */
        private void titles(Canvas canvas) {
            text.setTextSize(titlePx);
            for (Layout.Panel p : layout.panels.values()) {
                if (!p.drawn()) continue;
                matrix.mapRect(screen, p.frame);
                boolean above = p.inner.top == p.frame.top, tray = Layout.UNPLACED.equals(p.key);
                String t = (tray ? "⚠ " + p.title + " · " + layout.unplaced.size() : p.title) + (p.hint.isEmpty() ? "" : " · " + p.hint);
                t = TextUtils.ellipsize(t, text, Math.max(dp * 40, screen.width()), TextUtils.TruncateAt.END).toString();
                float y = above ? screen.top - 6 * dp : screen.top + titlePx + 4 * dp;
                text.setColor(tray ? Theme.WARN : Theme.SUB);
                canvas.drawText(t, screen.left + (above ? 0 : 8 * dp), y, text);
                taken.add(new RectF(screen.left, y - titlePx, screen.left + text.measureText(t), y + 4 * dp));
            }
        }

        /** Device names in screen pixels: selected and linked first, then by box size. Every device on the map gets its name:
         *  next to the box when there is room, farther away with a leader line when not; then the marks of the tapped route. */
        private void labels(Canvas canvas) {
            text.setTextSize(labelPx);
            java.util.Set<Layout.Placed> queue = new java.util.LinkedHashSet<>();
            Layout.Placed me = selected == null ? null : layout.placed.get(selected);
            if (me != null && !me.box.isEmpty()) queue.add(me);
            for (Layout.Placed p : order) if (linked.containsKey(p.device)) queue.add(p);
            queue.addAll(order);
            for (Layout.Placed p : queue) {
                matrix.mapRect(screen, p.device.equals(dragging) ? dragBox : p.box);
                Equipment.Edge link = linked.get(p.device);
                boolean on = p == me, dim = selected != null && !on && link == null;
                String t = (p.locked ? "🔒 " : "") + p.label + (link == null ? "" : "  " + link.done + "/" + link.wires);
                put(canvas, t, screen, true, on ? Theme.ACCENT : link != null ? (link.done == link.wires ? Theme.OK : Theme.INFO_BG) : Theme.SURFACE,
                        on ? Theme.ACCENT_INK : link != null && link.done == link.wires ? Theme.OK_BG : Theme.INK, dim);
            }
            for (Object[] d : drawn) { // what runs in the route: the tapped one's core marks; a route the model lacks says so
                Equipment.Edge e = (Equipment.Edge) d[0]; Layout.Trace t = (Layout.Trace) d[1];
                String what = !t.known ? "no track defined" : on(e) ? marks(t) : null;
                if (what == null) continue;
                float[] xy = (float[]) d[2], mid = middle(xy), seen = xy.clone();
                matrix.mapPoints(mid);
                matrix.mapPoints(seen);
                boolean off = mid[0] < 0 || mid[0] > getWidth() || mid[1] < 0 || mid[1] > getHeight();
                float best = Float.MAX_VALUE; // a zoomed-in route: on the part that is on screen, nearest its centre
                for (int i = 0; off && i + 1 < seen.length; i += 2) {
                    if (seen[i] < 0 || seen[i] > getWidth() || seen[i + 1] < 0 || seen[i + 1] > getHeight()) continue;
                    float dd = (float) Math.hypot(seen[i] - getWidth() / 2f, seen[i + 1] - getHeight() / 2f);
                    if (dd < best) { best = dd; mid[0] = seen[i]; mid[1] = seen[i + 1]; }
                }
                spot.set(mid[0] - 1, mid[1] - 1, mid[0] + 1, mid[1] + 1);
                put(canvas, what, spot, on(e), t.known ? Theme.ACCENT : Theme.SURFACE, t.known ? Theme.ACCENT_INK : Theme.SUB, false);
            }
        }

        /** Marks of the route's cores, at most four, then how many more. */
        static String marks(Layout.Trace t) {
            List<String> m = t.cores.subList(0, Math.min(4, t.cores.size()));
            int bare = t.wires - t.cores.size(); // wires without a mark are counted, not hidden
            return t.wires + " wires: " + android.text.TextUtils.join(", ", m) + (t.cores.size() > m.size() ? " +" + (t.cores.size() - m.size()) : "")
                    + (bare > 0 ? (m.isEmpty() ? "" : " ") + "+" + bare + " without marking" : "");
        }

        /** World point halfway along the polyline. */
        static float[] middle(float[] xy) {
            float total = 0;
            for (int i = 0; i + 3 < xy.length; i += 2) total += (float) Math.hypot(xy[i + 2] - xy[i], xy[i + 3] - xy[i + 1]);
            float left = total / 2;
            for (int i = 0; i + 3 < xy.length; i += 2) {
                float len = (float) Math.hypot(xy[i + 2] - xy[i], xy[i + 3] - xy[i + 1]);
                if (len >= left && len > 0) return new float[]{xy[i] + (xy[i + 2] - xy[i]) * left / len, xy[i + 1] + (xy[i + 3] - xy[i + 1]) * left / len};
                left -= len;
            }
            return new float[]{xy[0], xy[1]};
        }

        /** A label for the anchor (screen box): inside it if it fits, else around it, else farther out with a leader line;
         *  must — drawn even when every place is taken (below the anchor). */
        private void put(Canvas canvas, String t, RectF a, boolean must, int bg, int fg, boolean dim) {
            float pad = 3 * dp, h = labelPx + 2 * pad, w = text.measureText(t) + 2 * pad, cx = a.centerX(), cy = a.centerY();
            RectF at = null;
            boolean lead = false;
            if (w <= a.width() && h <= a.height()) at = free(new RectF(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2));
            for (int ring = 0; ring < 6 && at == null; ring++) {
                float g = 2 + ring * (h + 2);
                RectF[] around = {new RectF(cx - w / 2, a.bottom + g, cx + w / 2, a.bottom + g + h), new RectF(cx - w / 2, a.top - g - h, cx + w / 2, a.top - g),
                        new RectF(a.right + g, cy - h / 2, a.right + g + w, cy + h / 2), new RectF(a.left - g - w, cy - h / 2, a.left - g, cy + h / 2)};
                for (RectF r : around) if (at == null) at = free(r);
                lead = ring > 0;
            }
            if (at == null) { if (!must) return; at = new RectF(cx - w / 2, a.bottom + 2, cx + w / 2, a.bottom + 2 + h); lead = false; }
            taken.add(at);
            if (lead) {
                stroke.setColor(Theme.SUB); stroke.setStrokeWidth(dp); stroke.setAlpha(dim ? 90 : 200);
                canvas.drawLine(at.centerX(), at.centerY(), Math.max(a.left, Math.min(a.right, at.centerX())), Math.max(a.top, Math.min(a.bottom, at.centerY())), stroke);
                stroke.setAlpha(255);
            }
            fill.setColor(bg); fill.setAlpha(dim ? 150 : 235);
            canvas.drawRoundRect(at, 4 * dp, 4 * dp, fill);
            fill.setAlpha(255);
            text.setColor(fg); text.setAlpha(dim ? 120 : 255);
            canvas.drawText(t, at.left + pad, at.bottom - pad - text.descent() / 2, text);
            text.setAlpha(255);
        }

        private RectF free(RectF r) {
            for (RectF o : taken) if (RectF.intersects(o, r)) return null;
            return r;
        }

        int boxCount() { return order.size(); }
        float aspect() { return (layout.worldH + 10) / layout.worldW; }
    }

    /** Rows of one printed scheme sheet: keeps the text legible at the A5 card width. */
    static final int PRINT_ROWS = 14;

    /**
     * Printed linear scheme of one device (ГОСТ 2.702, address method), black on white: the device box with its
     * terminals on the left, one line per wire with its designation and section, the far-end address on the right.
     * One picture per {@link #PRINT_ROWS} wires; empty when the device has no ends.
     */
    static List<UdxModelRepository.Render> linearPrint(SchemeEngine.Block b, android.graphics.Typeface font) {
        List<SchemeEngine.Conn> conns = new ArrayList<>(); List<String> pins = new ArrayList<>();
        for (SchemeEngine.Pin p : b.sortedPins()) for (SchemeEngine.Conn c : p.conns) { conns.add(c); pins.add(p.name); }
        List<UdxModelRepository.Render> out = new ArrayList<>();
        final int w = 1200, rowH = 50, top = 80, boxL = 20, pinL = 200, boxR = 340, wireR = 700; // pin column holds «X3.2:12»
        Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG); ink.setColor(Color.BLACK); ink.setStyle(Paint.Style.STROKE); ink.setStrokeWidth(2);
        TextPaint t = new TextPaint(Paint.ANTI_ALIAS_FLAG); t.setColor(Color.BLACK); t.setTextSize(28); if (font != null) t.setTypeface(font); // about 8.5 pt at the A5 card width (Codex: 22 px read small)
        TextPaint big = new TextPaint(t); big.setTextSize(34); big.setFakeBoldText(true);
        for (int from = 0; from < conns.size(); from += PRINT_ROWS) {
            int n = Math.min(PRINT_ROWS, conns.size() - from), h = top + n * rowH + 20;
            Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bm); c.drawColor(Color.WHITE);
            c.drawRect(boxL, top - 66, boxR, top + n * rowH, ink);
            c.drawText(b.code, boxL + 10, top - 20, big);
            c.drawLine(pinL, top, pinL, top + n * rowH, ink);
            c.drawLine(boxL, top, boxR, top, ink);
            String name = TextUtils.ellipsize(b.name, t, pinL - boxL - 20, TextUtils.TruncateAt.END).toString();
            c.drawText(name, boxL + 10, top + 36, t);
            for (int i = 0; i < n; i++) {
                SchemeEngine.Conn cn = conns.get(from + i);
                float y = top + i * rowH, mid = y + rowH / 2f;
                c.drawLine(pinL, y + rowH, boxR, y + rowH, ink);
                c.drawText(TextUtils.ellipsize(pins.get(from + i), t, boxR - pinL - 12, TextUtils.TruncateAt.END).toString(), pinL + 8, mid + 10, t);
                ink.setPathEffect(Wiring.SCREEN.equals(cn.kind) ? new android.graphics.DashPathEffect(new float[]{12, 8}, 0) : null);
                ink.setStrokeWidth(Wiring.PE.equals(cn.kind) ? 4 : 2);
                c.drawLine(boxR, mid, wireR, mid, ink);
                ink.setPathEffect(null); ink.setStrokeWidth(2);
                String mark = cn.text + (cn.section.isEmpty() ? "" : " · " + cn.section);
                c.drawText(TextUtils.ellipsize(mark, t, wireR - boxR - 20, TextUtils.TruncateAt.END).toString(), boxR + 12, mid - 8, t);
                c.drawText(TextUtils.ellipsize(cn.address(), t, w - wireR - 20, TextUtils.TruncateAt.END).toString(), wireR + 10, mid + 10, t);
            }
            java.io.ByteArrayOutputStream jpeg = new java.io.ByteArrayOutputStream();
            bm.compress(Bitmap.CompressFormat.JPEG, 95, jpeg); bm.recycle(); // JPEG: DOCX embeds every picture as image/jpeg
            byte[] bytes = jpeg.toByteArray();
            out.add(new UdxModelRepository.Render(b.code, "scheme", "", UdxModelRepository.sha256(bytes), "app", bytes, w, h));
        }
        return out;
    }
}
