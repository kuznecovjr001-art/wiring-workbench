package ru.electromontazh.lite;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;

import static ru.electromontazh.lite.MainActivity.*;

/**
 * «Схема соединений» of the whole cabinet, drawn from {@link SchemeEngine}: one sheet per zone, a block per device
 * with its terminals; next to each terminal the wire, section and the far end. Tapping an address jumps to the far
 * device (its sheet, its block highlighted); tapping a block header opens the object's card.
 */
final class SchemeScreen {
    static final String PAGE = "scheme";

    private SchemeScreen() { }

    static void open(MainActivity a, String focus) { a.schemeFocus = focus == null ? "" : focus; a.schemeSheet = -1; a.push(PAGE); }

    static void render(MainActivity a) {
        SchemeEngine.Scheme s = SchemeEngine.build(a.db, a.cabinet, code -> {
            String n = WiresScreen.deviceName(a, code);
            return n.isEmpty() ? WiresScreen.equipName(a, code) : n;
        });
        a.title(a.content, "Cabinet wiring diagram");
        a.label(a.content, "Address method (GOST 2.7): each output has a wire, section and address of the intersection. It is built automatically from a table of connections and composition: " + s.ends + ".");
        if (s.sheets.isEmpty()) { a.label(a.content, "The wiring table has no rows to diagram."); return; }
        SchemeEngine.Block focus = s.byCode.get(a.schemeFocus);
        if (a.schemeSheet < 0 || a.schemeSheet >= s.sheets.size()) a.schemeSheet = focus == null ? 0 : focus.sheet;
        String[][] chips = new String[s.sheets.size()][];
        for (int i = 0; i < s.sheets.size(); i++) chips[i] = new String[]{"" + i, "Page " + (i + 1) + " · " + s.sheets.get(i).title};
        a.content.addView(a.chips(chips, "" + a.schemeSheet, k -> { a.schemeSheet = Integer.parseInt(k); a.schemeFocus = ""; a.render(); }));
        a.space(a.content, 6);
        LinearLayout tools = a.row();
        a.rowButton(tools, "Find the device…", () -> find(a, s), false);
        a.content.addView(tools);
        a.space(a.content, 6);
        SchemeEngine.Sheet sheet = s.sheets.get(a.schemeSheet);
        SheetView v = new SheetView(a, sheet, a.schemeFocus, new Listener() {
            @Override public void onBlock(SchemeEngine.Block b) { if (!SchemeEngine.LOOSE.equals(b.code)) MontageScreen.openFromList(a, b.code); }
            @Override public void onConn(SchemeEngine.Conn c) {
                if (c.remoteSheet < 0) { a.toast(c.address() + " — not a cabinet device"); return; }
                a.schemeSheet = c.remoteSheet; a.schemeFocus = c.remote; a.render();
            }
        });
        a.content.addView(v, new LinearLayout.LayoutParams(-1, v.height()));
        int y = v.offsetOf(a.schemeFocus);
        if (y > 0 && a.scroller != null) a.scroller.post(() -> a.scroller.smoothScrollTo(0, Math.max(0, (int) v.getY() + y - a.dp(12))));
    }

    private static void find(MainActivity a, SchemeEngine.Scheme s) {
        List<String> codes = new ArrayList<>(s.byCode.keySet());
        codes.sort(Wiring::natCompare);
        new android.app.AlertDialog.Builder(a).setTitle("The instrument on the diagram").setItems(codes.toArray(new String[0]), (d, i) -> {
            SchemeEngine.Block b = s.byCode.get(codes.get(i));
            a.schemeSheet = b.sheet; a.schemeFocus = b.code; a.render();
        }).setNegativeButton("Close", null).show();
    }

    interface Listener { void onBlock(SchemeEngine.Block b); void onConn(SchemeEngine.Conn c); }

    /** One sheet: blocks one under another, a header row and one row per wire at a terminal. */
    static final class SheetView extends View {
        private final SchemeEngine.Sheet sheet;
        private final String focus;
        private final Listener listener;
        private final float d, row, head, gap, pinW;
        private final android.graphics.DashPathEffect screenDash;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint bold = new TextPaint(Paint.ANTI_ALIAS_FLAG), text = new TextPaint(Paint.ANTI_ALIAS_FLAG), small = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        /** Hit areas in draw order: {top, bottom} and what they are. */
        private final List<float[]> spans = new ArrayList<>();
        private final List<Object> targets = new ArrayList<>();
        private final GestureDetector taps;
        private final RectF r = new RectF();

        SheetView(Context c, SchemeEngine.Sheet sheet, String focus, Listener listener) {
            super(c);
            this.sheet = sheet; this.focus = focus; this.listener = listener;
            d = getResources().getDisplayMetrics().density;
            screenDash = new android.graphics.DashPathEffect(new float[]{6 * d, 4 * d}, 0);
            float sp = getResources().getDisplayMetrics().scaledDensity;
            row = 40 * d; head = 52 * d; gap = 14 * d; pinW = 88 * d; // «X3.2:12» fits
            bold.setTextSize(15 * sp); bold.setFakeBoldText(true); bold.setColor(INK);
            text.setTextSize(13 * sp); text.setColor(INK);
            small.setTextSize(11 * sp); small.setColor(SUB);
            line.setStyle(Paint.Style.STROKE); line.setStrokeWidth(Math.max(1, d));
            float y = 0;
            for (SchemeEngine.Block b : sheet.blocks) {
                spans.add(new float[]{y, y + head}); targets.add(b); y += head;
                for (SchemeEngine.Pin p : b.sortedPins()) for (SchemeEngine.Conn cn : p.conns) { spans.add(new float[]{y, y + row}); targets.add(cn); y += row; }
                if (b.pins.isEmpty()) y += row;
                y += gap;
            }
            taps = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { return true; }
                @Override public boolean onSingleTapUp(MotionEvent e) {
                    for (int i = 0; i < spans.size(); i++) if (e.getY() >= spans.get(i)[0] && e.getY() < spans.get(i)[1]) {
                        Object t = targets.get(i);
                        if (t instanceof SchemeEngine.Block) listener.onBlock((SchemeEngine.Block) t); else listener.onConn((SchemeEngine.Conn) t);
                        return true;
                    }
                    return false;
                }
            });
            setContentDescription("Connection diagram, sheet «" + sheet.title + "»: instruments " + sheet.blocks.size());
        }

        int height() {
            float y = 0;
            for (SchemeEngine.Block b : sheet.blocks) y += head + Math.max(1, b.ends()) * row + gap;
            return (int) Math.ceil(y);
        }

        /** Top of the block with this code, or -1. */
        int offsetOf(String code) {
            for (int i = 0; i < targets.size(); i++) if (targets.get(i) instanceof SchemeEngine.Block && ((SchemeEngine.Block) targets.get(i)).code.equals(code)) return (int) spans.get(i)[0];
            return -1;
        }

        @Override public boolean onTouchEvent(MotionEvent e) { return taps.onTouchEvent(e) || super.onTouchEvent(e); }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), x0 = 4 * d, x1 = w - 4 * d;
            int i = 0;
            while (i < targets.size()) {
                SchemeEngine.Block b = (SchemeEngine.Block) targets.get(i);
                float top = spans.get(i)[0];
                int n = Math.max(1, b.ends());
                float bottom = top + head + n * row;
                boolean hot = b.code.equals(focus);
                fill.setColor(hot ? Theme.INFO_BG : CARD); r.set(x0, top, x1, bottom); c.drawRoundRect(r, 8 * d, 8 * d, fill);
                line.setColor(hot ? ACCENT : Theme.LINE); line.setStrokeWidth(hot ? 2.5f * d : Math.max(1, d)); c.drawRoundRect(r, 8 * d, 8 * d, line);
                c.drawText(b.code, x0 + 12 * d, top + 24 * d, bold);
                String name = TextUtils.ellipsize(b.name, small, x1 - x0 - 24 * d, TextUtils.TruncateAt.END).toString();
                c.drawText(name.isEmpty() ? "name — composition" : name, x0 + 12 * d, top + 42 * d, small);
                line.setStrokeWidth(Math.max(1, d)); line.setColor(Theme.LINE);
                c.drawLine(x0, top + head, x1, top + head, line);
                i++;
                if (b.pins.isEmpty()) c.drawText("no connections in the table", x0 + 12 * d, top + head + 26 * d, small);
                String prevPin = null;
                while (i < targets.size() && targets.get(i) instanceof SchemeEngine.Conn) {
                    SchemeEngine.Conn cn = (SchemeEngine.Conn) targets.get(i);
                    float y = spans.get(i)[0], mid = y + row / 2;
                    String pin = pinOf(b, cn);
                    if (!pin.equals(prevPin)) {
                        r.set(x0 + 8 * d, y + 6 * d, x0 + 8 * d + pinW, y + row - 6 * d);
                        fill.setColor(Theme.ELEVATED); c.drawRect(r, fill); c.drawRect(r, line);
                        c.drawText(TextUtils.ellipsize(pin, text, pinW - 8 * d, TextUtils.TruncateAt.END).toString(), r.left + 6 * d, mid + 5 * d, text);
                        prevPin = pin;
                    }
                    float lx = x0 + 8 * d + pinW;
                    line.setColor(Wiring.SCREEN.equals(cn.kind) ? WARN : Wiring.PE.equals(cn.kind) ? OK : INK);
                    line.setPathEffect(Wiring.SCREEN.equals(cn.kind) ? screenDash : null);
                    c.drawLine(lx, mid, lx + 22 * d, mid, line);
                    line.setPathEffect(null); line.setColor(Theme.LINE);
                    // the address goes first: when the line is too long the wire mark is cut, never where the wire goes
                    String t = (cn.done ? "✓ " : "") + "→ " + cn.address() + (cn.remoteSheet >= 0 && cn.remoteSheet != b.sheet ? " (l. " + (cn.remoteSheet + 1) + ")" : "") + "  · " + cn.text + (cn.section.isEmpty() ? "" : " · " + cn.section);
                    text.setColor(cn.special ? SUB : INK);
                    c.drawText(TextUtils.ellipsize(t, text, x1 - lx - 34 * d, TextUtils.TruncateAt.END).toString(), lx + 28 * d, mid + 5 * d, text);
                    text.setColor(INK);
                    i++;
                }
            }
        }

        private static String pinOf(SchemeEngine.Block b, SchemeEngine.Conn cn) {
            for (SchemeEngine.Pin p : b.pins.values()) if (p.conns.contains(cn)) return p.name;
            return "—";
        }
    }
}
