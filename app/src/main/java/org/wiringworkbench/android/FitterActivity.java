package org.wiringworkbench.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Shared graphite controls for both offline editions. */
abstract class FitterActivity extends Activity {
    String popMark;
    MarkerEditor markerEditor;
    private static java.lang.ref.WeakReference<MainActivity> foreground = new java.lang.ref.WeakReference<>(null);

    static MainActivity activeOwner() {
        MainActivity a=foreground.get();
        return a==null || a.isFinishing() || a.isDestroyed() ? null : a;
    }
    @Override protected void onResume() {
        super.onResume();
        if (this instanceof MainActivity) foreground=new java.lang.ref.WeakReference<>((MainActivity)this);
    }
    @Override protected void onPause() {
        if (foreground.get()==this) foreground.clear();
        super.onPause();
    }

    /** Short names of the current palette, refreshed by {@link #syncColors} when the theme changes. */
    static int BG, CARD, INK, SUB, BAR, ACCENT, ACCENT_BG, LINE, OK, OK_BG, WARN, WARN_BG, BAD, BAD_BG, COPPER;
    static { syncColors(); }
    static void syncColors() {
        BG = Theme.BG; CARD = Theme.SURFACE; INK = Theme.INK; SUB = Theme.SUB; BAR = Theme.BAR;
        ACCENT = Theme.STEEL; ACCENT_BG = Theme.ELEVATED; LINE = Theme.TRACK;
        OK = Theme.OK; OK_BG = Theme.OK_BG; WARN = Theme.WARN; WARN_BG = Theme.WARN_BG; BAD = Theme.BAD; BAD_BG = Theme.BAD_BG;
        COPPER = Theme.ACCENT;
    }
    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
    GradientDrawable shape(int color, int radius) { GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(radius)); return g; }
    /** Ripple pressed-state over any background, bounded by a rounded mask. */
    android.graphics.drawable.Drawable press(android.graphics.drawable.Drawable content, int radius) {
        return new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Theme.dark ? 0x33FFFFFF : 0x22000000), content, shape(0xFFFFFFFF, radius));
    }
    GradientDrawable outlined(int color, int stroke, int radius) { GradientDrawable g = shape(color, radius); g.setStroke(Math.max(1, dp(1)), stroke); return g; }
    /** Fill with a 1dp line on one edge (Gravity.TOP / BOTTOM / END): header, tab bar and side panes. */
    android.graphics.drawable.Drawable edged(int fill, int edge) {
        android.graphics.drawable.LayerDrawable l = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{
                new android.graphics.drawable.ColorDrawable(Theme.LINE), new android.graphics.drawable.ColorDrawable(fill)});
        int one = Math.max(1, dp(1));
        l.setLayerInset(1, 0, edge == Gravity.TOP ? one : 0, edge == Gravity.END ? one : 0, edge == Gravity.BOTTOM ? one : 0);
        return l;
    }
    /** Window background: the plain page tone of the prototype, no bitmaps. */
    static android.graphics.drawable.Drawable backdrop() { return new android.graphics.drawable.ColorDrawable(Theme.BG); }
    TextView text(String v, int size, int color, boolean bold) {
        TextView t = new TextView(this); t.setText(v); t.setTextSize(size); t.setTextColor(color);
        t.setTypeface(bold ? Theme.semibold : Theme.sans);
        // tabular figures: counters, pins and percentages line up in columns
        t.setFontFeatureSettings("tnum"); t.setLineSpacing(0, 1.1f);
        return t;
    }
    /** Codes, pins and counters in Plex Mono (prototype .mono). */
    TextView mono(String v, int size, int color) { TextView t = text(v, size, color, false); t.setTypeface(Theme.monoBold); return t; }
    LinearLayout col() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    LinearLayout row() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.HORIZONTAL); l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    LinearLayout.LayoutParams lp() { return new LinearLayout.LayoutParams(-1, -2); }
    LinearLayout.LayoutParams weight() { return new LinearLayout.LayoutParams(0, -2, 1f); }
    void space(LinearLayout p, int h) { View v = new View(this); p.addView(v, new LinearLayout.LayoutParams(1, dp(h))); }
    LinearLayout card(LinearLayout p) {
        LinearLayout l = col(); l.setPadding(dp(14), dp(14), dp(14), dp(14)); l.setBackground(outlined(CARD, Theme.LINE, 14)); l.setForeground(press(null, 14));
        LinearLayout.LayoutParams prm = lp(); prm.bottomMargin = dp(10); p.addView(l, prm); return l;
    }
    TextView label(LinearLayout p, String s) { TextView t = text(s, 13, SUB, false); p.addView(t); return t; }
    void title(LinearLayout p, String s) {
        TextView t = text(s, 22, INK, true); t.setTypeface(Theme.bold); t.setLetterSpacing(-0.01f); t.setPadding(0, dp(2), 0, dp(8)); p.addView(t);
    }
    /** Section eyebrow (prototype .eyebrow): small spaced capitals above a group. */
    void caption(LinearLayout p, String s) {
        // the caption runs on as a long hairline to the edge, like the body lines of a train
        space(p, 10); TextView t = text(s.toUpperCase(Locale.ROOT), 12, SUB, true); t.setLetterSpacing(0.08f);
        LinearLayout r = row(); r.addView(t); View rule = new View(this); rule.setBackgroundColor(Theme.LINE);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, Math.max(1, dp(1)), 1f); rp.leftMargin = dp(10); r.addView(rule, rp);
        p.addView(r, lp()); space(p, 8);
    }
    TextView badge(String s, int fg, int bg) {
        TextView t = text(s, 11, fg, true); t.setPadding(dp(8), dp(3), dp(8), dp(3)); t.setBackground(shape(bg, 12)); return t;
    }
    void addBadge(LinearLayout r, TextView b) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2); p.leftMargin = dp(5); r.addView(b, p); }
    /** Pressed controls sink a little (prototype :active scale .97); ViewPropertyAnimator follows the system animation scale. */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    static void tactile(View v) {
        v.setOnTouchListener((x, e) -> {
            int act = e.getActionMasked();
            if (act == android.view.MotionEvent.ACTION_DOWN) x.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start();
            else if (act == android.view.MotionEvent.ACTION_UP || act == android.view.MotionEvent.ACTION_CANCEL) x.animate().scaleX(1f).scaleY(1f).setDuration(160).start();
            return false; // the click itself still goes through performClick
        });
    }
    /** A fresh mark settles with a short overshoot (prototype .checkpop, 0.45 s). */
    static void pop(View v) {
        v.setScaleX(0.92f); v.setScaleY(0.92f);
        v.animate().scaleX(1f).scaleY(1f).setInterpolator(new android.view.animation.OvershootInterpolator(4f)).setDuration(450).start();
    }
    /** Primary: copper, 56dp, the one main action of a screen. Secondary: raised graphite, 48dp. Gloves mode scales both (64 / 55dp). */
    Button button(String s, Runnable onClick, boolean primary) {
        Button b = new Button(this); b.setText(s); b.setAllCaps(false); b.setTypeface(Theme.semibold); b.setFontFeatureSettings("tnum");
        b.setTextSize(primary ? 16 : 15); int h = dp(primary ? 56 : 48); b.setMinHeight(h); b.setMinimumHeight(h);
        b.setMinWidth(0); b.setMinimumWidth(0); b.setPadding(dp(14), dp(6), dp(14), dp(6));
        b.setTextColor(primary ? Theme.ACCENT_INK : INK); b.setBackground(primary ? nose() : press(outlined(ACCENT_BG, Theme.LINE, 14), 14));
        b.setStateListAnimator(null); tactile(b);
        b.setOnClickListener(v -> onClick.run()); return b;
    }
    /** Main action background: a plain copper plate, no decoration (ISA-101). */
    android.graphics.drawable.Drawable nose() {
        return new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), shape(COPPER, 14), null);
    }
    /** Done/not-done is told by ✓/○ and the label, color only repeats it. */
    Button toggle(String s, boolean done, Runnable onClick) {
        Button b = button((done ? "✓ " : "○ ") + s, () -> { popMark = s; onClick.run(); }, false);
        // Plex draws ✓ like a root sign; the mark itself comes from the system symbol font
        android.text.SpannableString mark = new android.text.SpannableString(b.getText());
        mark.setSpan(new android.text.style.MetricAffectingSpan() {
            @Override public void updateMeasureState(android.text.TextPaint p) { p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD); }
            @Override public void updateDrawState(android.text.TextPaint p) { p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD); }
        }, 0, 1, 0);
        b.setText(mark);
        b.setTextColor(done ? OK : INK);
        GradientDrawable plate = done ? outlined(OK_BG, Theme.OK_LINE, 14) : outlined(ACCENT_BG, Theme.LINE, 14);
        if (done) plate.setStroke(dp(2), OK); // done reads from across the cabinet: a firm green edge, ✓ and the word
        b.setBackground(press(plate, 14));
        if (done && s.equals(popMark)) pop(b);
        return b;
    }
    void btn(LinearLayout p, String s, Runnable r, boolean primary) { LinearLayout.LayoutParams prm = lp(); prm.topMargin = dp(8); p.addView(button(s, r, primary), prm); }
    // half gaps on both sides keep a row of buttons symmetric to the card edges
    void rowButton(LinearLayout p, Button b) { LinearLayout.LayoutParams prm = new LinearLayout.LayoutParams(0, -1, 1f); prm.leftMargin = dp(4); prm.rightMargin = dp(4); p.addView(b, prm); }
    void rowButton(LinearLayout p, String s, Runnable r, boolean primary) { rowButton(p, button(s, r, primary)); }
    /** List row (prototype .list-item): title, optional grey second line and a chevron; still a Button for TalkBack and tests. */
    Button item(LinearLayout p, String title, String sub, Runnable r) {
        Button b = button(title, r, false);
        if (sub != null && !sub.isEmpty()) {
            android.text.SpannableString t = new android.text.SpannableString(title + "\n" + sub);
            t.setSpan(new android.text.style.ForegroundColorSpan(SUB), title.length(), t.length(), 0);
            t.setSpan(new android.text.style.AbsoluteSizeSpan(Math.round(android.util.TypedValue.applyDimension(
                    android.util.TypedValue.COMPLEX_UNIT_SP,13,getResources().getDisplayMetrics()))), title.length(), t.length(), 0);
            // regular weight under the semibold title (TypefaceSpan(Typeface) needs API 28, minSdk is 26)
            t.setSpan(new android.text.style.MetricAffectingSpan() {
                @Override public void updateMeasureState(android.text.TextPaint paint) { paint.setTypeface(Theme.sans); }
                @Override public void updateDrawState(android.text.TextPaint paint) { paint.setTypeface(Theme.sans); }
            }, title.length(), t.length(), 0);
            b.setText(t);
        }
        b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START); b.setPadding(dp(14), dp(10), dp(10), dp(10));
        android.graphics.drawable.Drawable chevron = getDrawable(R.drawable.ic_chevron).mutate(); chevron.setTint(Theme.HINT);
        b.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, chevron, null);
        b.setBackground(press(outlined(CARD, Theme.LINE, 14), 14));
        LinearLayout.LayoutParams prm = lp(); prm.topMargin = dp(8); p.addView(b, prm); return b;
    }
    EditText field(LinearLayout parent, String caption, String value, boolean numeric, boolean multi) {
        label(parent, caption); space(parent, 4);
        EditText f = new EditText(this); f.setText(value); f.setSingleLine(!multi); f.setTextSize(16); f.setTextColor(INK); f.setHintTextColor(Theme.HINT);
        f.setTypeface(Theme.sans); f.setBackground(outlined(CARD, Theme.LINE, 12)); f.setPadding(dp(12), dp(10), dp(12), dp(10)); f.setMinHeight(dp(48));
        if (numeric) f.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        else if (multi) { f.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE); f.setMinLines(2); }
        else f.setInputType(InputType.TYPE_CLASS_TEXT);
        parent.addView(f, lp()); space(parent, 10); return f;
    }
    LinearLayout form() { LinearLayout l = col(); l.setPadding(dp(20), dp(10), dp(20), dp(4)); return l; }
    ScrollView scroll(View v) { ScrollView s = new ScrollView(this); s.addView(v); return s; }
    static String str(EditText f) { return f.getText().toString().trim(); }
    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
    void alert(String title, String msg) { sheet(new AlertDialog.Builder(this).setTitle(title).setMessage(msg).setPositiveButton("OK", null)); }
    void confirm(String title, String msg, String yes, Runnable action) {
        sheet(new AlertDialog.Builder(this).setTitle(title).setMessage(msg).setNegativeButton("Cancel", null).setPositiveButton(yes, (d, w) -> action.run()));
    }
    /** Secondary actions of one group in a bottom sheet: the screen keeps one row, the sheet keeps every function. */
    void choose(String title, List<String> names, List<Runnable> actions) {
        sheet(new AlertDialog.Builder(this).setTitle(title).setItems(names.toArray(new String[0]), (d, i) -> actions.get(i).run()).setNegativeButton("Close", null));
    }
    /**
     * Shows a dialog as the prototype's bottom sheet: on a phone it slides up from the edge with a grab handle,
     * on a tablet it stays a centred card of at most 520dp. The positive action becomes the copper main button.
     */
    AlertDialog sheet(AlertDialog.Builder builder) {
        AlertDialog d = builder.create();
        android.view.Window w = d.getWindow();
        boolean phone = getResources().getConfiguration().screenWidthDp < 600;
        if (w != null && phone) {
            float r = dp(22);
            GradientDrawable bg = new GradientDrawable(); bg.setColor(CARD); bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
            android.graphics.drawable.LayerDrawable sheet = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{bg, shape(Theme.LINE, 3)});
            sheet.setLayerGravity(1, Gravity.TOP | Gravity.CENTER_HORIZONTAL); sheet.setLayerSize(1, dp(40), dp(5)); sheet.setLayerInsetTop(1, dp(10));
            w.setBackgroundDrawable(sheet); w.setGravity(Gravity.BOTTOM); w.setWindowAnimations(R.style.SheetMotion);
        }
        d.show();
        if (w != null) w.setLayout(phone ? -1 : Math.min(dp(520), getResources().getDisplayMetrics().widthPixels), -2);
        // the sheet title carries the hierarchy: SemiBold 20sp instead of the stock regular weight
        @android.annotation.SuppressLint("DiscouragedApi") int titleId = getResources().getIdentifier("alertTitle", "id", "android");
        TextView heading = titleId == 0 ? null : d.findViewById(titleId);
        if (heading != null) { heading.setTypeface(Theme.semibold); heading.setTextSize(20); }
        Button yes = d.getButton(AlertDialog.BUTTON_POSITIVE);
        if (yes != null && yes.getVisibility() == View.VISIBLE) {
            yes.setTextColor(Theme.ACCENT_INK); yes.setBackground(nose()); yes.setPadding(dp(20), 0, dp(20), 0);
        }
        for (int k : new int[]{AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL}) { Button b = d.getButton(k); if (b != null) b.setTextColor(SUB); }
        return d;
    }

    HorizontalScrollView chips(String[][] options, String active, java.util.function.Consumer<String> onPick) {
        HorizontalScrollView h = new HorizontalScrollView(this); h.setHorizontalScrollBarEnabled(false);
        // Faded edge tells that more chips scroll in, instead of looking clipped (large mode, narrow phones).
        h.setHorizontalFadingEdgeEnabled(true); h.setFadingEdgeLength(dp(28));
        LinearLayout r = row();
        Button[] picked = new Button[1];
        for (String[] o : options) {
            boolean on = o[0].equals(active);
            Button b = button(o[1], () -> onPick.accept(o[0]), false);
            if (on) picked[0] = b;
            b.setTextSize(14); b.setTypeface(on ? Theme.semibold : Theme.medium); b.setPadding(dp(16), 0, dp(16), 0);
            b.setTextColor(on ? Theme.ON_STEEL : SUB); b.setBackground(press(on ? shape(Theme.STEEL, 22) : outlined(CARD, Theme.LINE, 22), 22));
            LinearLayout.LayoutParams prm = new LinearLayout.LayoutParams(-2, dp(48)); prm.rightMargin = dp(8); r.addView(b, prm);
        }
        h.addView(r);
        // the strip is rebuilt on every tab change: keep the chosen chip in sight instead of jumping back to the first (Codex audit, phone)
        if (picked[0] != null) h.post(() -> h.scrollTo(Math.max(0, picked[0].getLeft() - dp(24)), 0));
        return h;
    }
    abstract void render();
    boolean mayOperate() { return true; }
    private String pendingPrinter;
    private java.util.function.Consumer<String> granted;
    private final android.content.BroadcastReceiver usbGrant = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context c, Intent intent) {
            String path = pendingPrinter;
            java.util.function.Consumer<String> action = granted;
            pendingPrinter = null; granted = null;
            if (!mayOperate()) { render(); return; }
            if (path == null || action == null) { render(); return; }
            android.hardware.usb.UsbManager manager = (android.hardware.usb.UsbManager)getSystemService(USB_SERVICE);
            android.hardware.usb.UsbDevice device = manager.getDeviceList().get(path);
            if (device != null && manager.hasPermission(device)) action.accept(path);
            else toast("Printer permission was denied.");
        }
    };
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        android.content.IntentFilter filter = new android.content.IntentFilter(UsbDiagnostics.ACTION_PERMISSION);
        registerReceiver(usbGrant, filter, getPackageName() + ".USB_GRANT", null,
                android.os.Build.VERSION.SDK_INT >= 33 ? RECEIVER_NOT_EXPORTED : 0);
    }
    @Override protected void onDestroy() {
        unregisterReceiver(usbGrant);
        super.onDestroy();
    }
    void withPrinter(java.util.function.Consumer<String> action) {
        android.hardware.usb.UsbManager manager = (android.hardware.usb.UsbManager)getSystemService(USB_SERVICE);
        List<android.hardware.usb.UsbDevice> found = new ArrayList<>();
        if (manager != null) for (android.hardware.usb.UsbDevice d : manager.getDeviceList().values())
            if (T1000Usb.matches(d.getVendorId(), d.getProductId())) found.add(d);
        if (found.isEmpty()) { alert("Printer not found", "Connect a ProMark T-1000 with a USB OTG adapter."); return; }
        if (found.size() == 1) { access(manager,found.get(0),action); return; }
        List<String> paths = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        for (android.hardware.usb.UsbDevice d : found) { paths.add(d.getDeviceName()); actions.add(() -> access(manager,d,action)); }
        choose("Choose a T-1000", paths, actions);
    }
    private void access(android.hardware.usb.UsbManager manager, android.hardware.usb.UsbDevice d, java.util.function.Consumer<String> action) {
        if (manager.hasPermission(d)) { action.accept(d.getDeviceName()); return; }
        pendingPrinter = d.getDeviceName(); granted = action;
        if (!UsbDiagnostics.requestPermission(this,pendingPrinter)) { pendingPrinter = null; granted = null; toast("Printer disconnected"); }
    }
}
