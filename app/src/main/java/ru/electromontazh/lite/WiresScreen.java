package ru.electromontazh.lite;

import android.app.AlertDialog;
import android.content.ContentValues;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static ru.electromontazh.lite.MainActivity.*;

/** Connections: wire list, cables, device and contact screens, wire card, equipment names. */
final class WiresScreen {
    private WiresScreen() {}

    // ================================================================ wires

    static String designation(ContentValues w) { return Db.designation(w); }
    static String endText(ContentValues w, boolean a) {
        String point=s(w,a?"from_point":"to_point");
        String end=Wiring.isRealPoint(point) ? Db.endText(w,a) : FieldRecords.freeEnd(w,a);
        return Wiring.isPanelGround(s(w,a?"from_point":"to_point")) ? end : FieldRecords.withPlace(w,a,end);
    }

    private static boolean jumper(ContentValues w) {
        return Wiring.isJumper(s(w,"from_point"),s(w,"to_point"))
                && s(w,"from_place").trim().equalsIgnoreCase(s(w,"to_place").trim());
    }
    /** Search text of a row, cached inside the row object for repeated keystrokes. */
    static String haystack(ContentValues w) {
        String cached = w.getAsString("_search");
        if (cached != null) return cached;
        String h = Wiring.upper(s(w, "cable") + " " + s(w, "core") + " " + Wiring.cableOf(s(w, "cable"), s(w, "core")) + " " + s(w, "harness") + " "
                + s(w, "from_point") + " " + s(w, "to_point") + " " + endText(w, true).replace(" : ", ":") + " " + endText(w, false).replace(" : ", ":") + " "
                + endText(w, true) + " " + endText(w, false) + " " + s(w, "cable_mark") + " " + s(w, "termin_a") + " " + s(w, "termin_b") + " " + s(w, "note"));
        w.put("_search", h);
        return h;
    }
    static boolean searchMatches(ContentValues w, String query) {
        String q = Wiring.upper(query);
        if (q.isEmpty()) return true;
        if (FieldRecords.addressEnds(w,q)==0) return false;
        String h=haystack(w)+" "+Wiring.upper(s(w,"field_note"));
        for (String token : q.split("\\s+")) {
            String t = token.startsWith("-") || token.startsWith("+") ? Wiring.normPos(token) : token;
            if (!t.isEmpty() && !h.contains(t)) return false;
        }
        return true;
    }
    static boolean filterMatches(ContentValues w, String filter) {
        String kind = s(w, "kind");
        String za = Wiring.zone(s(w, "from_point")), zb = Wiring.zone(s(w, "to_point"));
        switch (filter) {
            case "left": return !Db.state(w).complete();
            case "top": return Wiring.Z_TOP.equals(za) || Wiring.Z_TOP.equals(zb);
            case "bottom": return Wiring.Z_BOTTOM.equals(za) || Wiring.Z_BOTTOM.equals(zb);
            case "la": return Wiring.Z_LA.equals(za) || Wiring.Z_LA.equals(zb);
            case "inside": return Wiring.Z_INTERNAL.equals(za) || Wiring.Z_INTERNAL.equals(zb);
            // wider than stage 6 «Заземление» (Db.pe, the KD): also the screen ends grounded to the panel — said in its name (audit В5)
            case "pe": return Db.pe(w) || Wiring.Z_GROUND.equals(za) || Wiring.Z_GROUND.equals(zb);
            case "special": return Wiring.SCREEN.equals(kind) || Wiring.RESERVE.equals(kind) || Wiring.OPEN.equals(kind);
            case "verify": return !"ok".equals(s(w, "verify"));
            default: return true;
        }
    }

    static final String[][] WIRE_FILTERS = {{"all", "All"}, {"left", "Remaining"}, {"top", "Upper connectors UD.X071–079"}, {"la", "LA.A01"},
            {"inside", "Inside"}, {"bottom", "Lower connectors UD.X080–082"}, {"pe", "Grounding · PE and shields"}, {"special", "Shield · Spare · Open end"}, {"verify", "Check against the source"}};

    static void renderWires(MainActivity a) {
        List<ContentValues> all = a.db.wires(a.cabinet);
        a.allRowsCheck = !all.isEmpty();
        for (ContentValues w : all) if ("ok".equals(s(w, "verify"))) a.allRowsCheck = false;
        int complete = 0, ends = 0, endsDone = 0;
        for (ContentValues w : all) { Wiring.State st = Db.state(w); if (st.complete()) complete++; ends += st.required(); endsDone += st.done(); }
        LinearLayout sum = a.card(a.content);
        a.stat(sum, "Connections complete", complete, all.size(), "");
        a.stat(sum, "Operations complete", endsDone, ends, "");
        if (a.allRowsCheck) { LinearLayout r = a.row(); r.addView(a.badge("All rows need source review", WARN, WARN_BG)); sum.addView(r); }
        LinearLayout actions = a.row();
        a.rowButton(actions, "+ Connection", () -> editWire(a, null), true);
        a.rowButton(actions, "Import wiring CSV", () -> MoreScreen.openFile(a, REQ_WIRES), false);
        a.content.addView(actions);
        a.btn(a.content, "Wire-by-wire connection", () -> WireByWireScreen.open(a, ""), true);
        a.space(a.content, 8);
        LinearLayout modes = a.row();
        a.rowButton(modes, a.toggle("Cables", a.byCable && !a.deviceList, () -> { a.byCable = !a.byCable; a.deviceList = false; a.wireShow = PAGE; a.render(); }));
        a.rowButton(modes, a.toggle("Equipment", a.deviceList, () -> { a.deviceList = !a.deviceList; a.wireShow = PAGE; a.render(); }));
        a.content.addView(modes); a.space(a.content, 8);
        LinearLayout listBox = a.col();
        EditText search = searchBox(a, "Search cable, wire, device or contact (X1:2)", () -> fillWireList(a, listBox, all));
        a.content.addView(search, a.lp()); a.space(a.content, 8);
        if (!a.deviceList) { a.content.addView(a.chips(WIRE_FILTERS, a.wireFilter, k -> { a.wireFilter = k; a.wireShow = PAGE; a.render(); })); a.space(a.content, 8); }
        a.content.addView(listBox, a.lp());
        fillWireList(a, listBox, all);
    }

    static EditText searchBox(MainActivity a, String hint, Runnable refill) { return searchField(a, hint, a.wireSearch, v -> a.wireSearch = v, refill); }

    /** Debounced search field: typing never re-renders the screen, only the given list. */
    static EditText searchField(MainActivity a, String hint, String value, java.util.function.Consumer<String> onChange, Runnable refill) {
        EditText e = new EditText(a); e.setHint(hint); e.setText(value); e.setSingleLine(true); e.setTextSize(16);
        e.setImeOptions(EditorInfo.IME_ACTION_SEARCH); e.setBackground(a.outlined(CARD, Theme.LINE, 12)); e.setPadding(a.dp(12), a.dp(10), a.dp(12), a.dp(10));
        e.setTextColor(INK); e.setHintTextColor(Theme.HINT); e.setMinHeight(a.dp(48)); e.setTypeface(Theme.medium);
        android.graphics.drawable.Drawable glass = a.getDrawable(R.drawable.ic_search).mutate(); glass.setTint(Theme.SUB);
        e.setCompoundDrawablesRelativeWithIntrinsicBounds(glass, null, null, null); e.setCompoundDrawablePadding(a.dp(8));
        // A single-line hint does not scroll until text is entered. Keep it legible in split windows.
        e.setTooltipText(hint);
        e.setOnEditorActionListener((field,action,event)->{
            if (action!=EditorInfo.IME_ACTION_SEARCH && action!=EditorInfo.IME_ACTION_DONE
                    && (event==null || event.getKeyCode()!=android.view.KeyEvent.KEYCODE_ENTER)) return false;
            if (event!=null && event.getAction()!=android.view.KeyEvent.ACTION_UP) return true;
            android.view.inputmethod.InputMethodManager keyboard=a.getSystemService(android.view.inputmethod.InputMethodManager.class);
            if (keyboard!=null) keyboard.hideSoftInputFromWindow(field.getWindowToken(),0);
            if (a.pendingSearch==refill) {
                a.handler.removeCallbacks(refill);
                a.pendingSearch=null;
                refill.run();
            }
            return true;
        });
        e.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int room = right - left - e.getCompoundPaddingLeft() - e.getCompoundPaddingRight();
            if (room <= 0) return;
            String label = e.getPaint().measureText(hint) <= room ? hint : "Search";
            if (!label.contentEquals(e.getHint())) e.setHint(label);
        });
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                onChange.accept(s.toString()); a.wireShow = PAGE;
                if (a.pendingSearch != null) a.handler.removeCallbacks(a.pendingSearch);
                a.pendingSearch = refill; a.handler.postDelayed(refill, 250);
            }
        });
        return e;
    }

    static void fillWireList(MainActivity a, LinearLayout box, List<ContentValues> all) {
        box.removeAllViews();
        if (all.isEmpty()) { a.label(box, "Import a wiring CSV or add a connection to get started."); return; }
        if (a.deviceList) { EquipmentScreen.fill(a, box, Layout.grouped(a.db, a.cabinet), a.wireSearch); return; }
        List<ContentValues> list = new ArrayList<>();
        for (ContentValues w : all) if (filterMatches(w, a.wireFilter) && searchMatches(w, a.wireSearch)) list.add(w);
        if (a.byCable) { fillCables(a, box, list); return; }
        int shown = 0;
        for (ContentValues w : list) { if (shown >= a.wireShow) break; wireCard(a, box, w, null); shown++; }
        moreFooter(a, box, shown, list.size(), () -> fillWireList(a, box, all));
    }

    static void moreFooter(MainActivity a, LinearLayout box, int shown, int total, Runnable refill) {
        if (total == 0) { a.label(box, "No matches."); return; }
        a.label(box, "Showing " + shown + " of " + total);
        if (shown < total) a.btn(box, "Show another " + Math.min(PAGE, total - shown), () -> { a.wireShow += PAGE; refill.run(); }, false);
    }

    /** Cables with their cores; standalone wires (LA1305.001 etc.) are never merged into a cable. */
    static void fillCables(MainActivity a, LinearLayout box, List<ContentValues> list) {
        Map<String, List<ContentValues>> cables = new TreeMap<>(Wiring::natCompare);
        List<ContentValues> single = new ArrayList<>();
        for (ContentValues w : list) {
            String c = Wiring.cableOf(s(w, "cable"), s(w, "core"));
            if (c.isEmpty()) { single.add(w); continue; }
            List<ContentValues> l = cables.get(c);
            if (l == null) cables.put(c, l = new ArrayList<>());
            l.add(w);
        }
        for (Map.Entry<String, List<ContentValues>> e : cables.entrySet()) {
            String cable = e.getKey(); List<ContentValues> cores = e.getValue();
            int done = 0, req = 0;
            for (ContentValues w : cores) { Wiring.State st = Db.state(w); done += st.done(); req += st.required(); }
            LinearLayout c = a.card(box);
            LinearLayout r = a.row();
            r.addView(a.text(cable, 17, INK, true), a.weight());
            a.addBadge(r, a.badge(done + "/" + req, done == req ? OK : ACCENT, done == req ? OK_BG : ACCENT_BG));
            a.addBadge(r, a.text(a.expanded.contains(cable) ? "▾" : "▸", 20, SUB, true));
            c.addView(r);
            List<String> labels = new ArrayList<>();
            for (ContentValues w : cores) labels.add(Wiring.coreLabel(s(w, "cable"), s(w, "core")));
            a.label(c, "Conductors in the table: " + cores.size() + " (" + TextUtils.join(", ", labels) + ")");
            c.setOnClickListener(v -> { if (!a.expanded.remove(cable)) a.expanded.add(cable); fillWireList(a, box, a.db.wires(a.cabinet)); });
            if (a.expanded.contains(cable)) {
                List<ContentValues> sorted = new ArrayList<>(cores);
                Collections.sort(sorted, (x, y) -> Wiring.natCompare(designation(x), designation(y)));
                for (ContentValues w : sorted) wireCard(a, box, w, null);
            }
        }
        if (!single.isEmpty()) {
            a.caption(box, "Separate wires · " + single.size());
            int shown = 0;
            for (ContentValues w : single) { if (shown >= a.wireShow) break; wireCard(a, box, w, null); shown++; }
            if (shown < single.size()) a.btn(box, "Show more", () -> { a.wireShow += PAGE; fillWireList(a, box, a.db.wires(a.cabinet)); }, false);
        }
        if (cables.isEmpty() && single.isEmpty()) a.label(box, "No matches.");
    }

    static void openContact(MainActivity a, String dev, long wireId) {
        if (CabinetLinks.available(a)) {
            ContentValues w=a.db.one("wires",wireId);
            if (w==null || w.getAsLong("cabinet_id")!=a.cabinet) { a.toast("Connection not found in this cabinet."); return; }
            String target=Wiring.normPos(dev);
            boolean from=target.equals(Wiring.normPos(s(w,"from_point")));
            boolean to=target.equals(Wiring.normPos(s(w,"to_point")));
            if (from && to && !jumper(w)) {
                Integer local=CabinetLinks.CONTACT.equals(a.page) && a.displayedAttachments!=null
                        ? a.displayedAttachments.get(wireId) : null;
                if (local!=null && (local==1 || local==2)) CabinetLinks.openEnd(a,w,local==2);
                else a.sheet(new AlertDialog.Builder(a).setTitle("Which end do you want to open?")
                        .setItems(new String[]{"From · "+endText(w,true),"To · "+endText(w,false)},
                                (d,i)->CabinetLinks.openEnd(a,w,i==0)).setNegativeButton("Cancel",null));
                return;
            }
            if (from || to) { CabinetLinks.openEnd(a,w,from); return; }
        }
        a.remember();
        a.highlightWire = wireId; a.highlightPending = true;
        openDevice(a, dev);
    }

    /** Rows a card builds at first: each row is a dozen views, 82 of them took most of the card's time (render profile 21.10). */
    static final int CARD_PAGE = 30;

    static void openDevice(MainActivity a, String dev) {
        long n = a.db.findNode(a.cabinet, dev);
        if (n >= 0) { a.node = n; a.page = "nodes"; a.section = "wires"; }
        else { a.device = dev; a.page = "device"; a.section = "wires"; }
        a.pinSearch=null; a.otherFilter = ""; a.nodeWireFilter = "all"; a.wireShow = CARD_PAGE; a.render();
    }

    static void renderDevice(MainActivity a) {
        List<String> pre = Collections.singletonList(a.device);
        List<ContentValues> all = a.db.wires(a.cabinet);
        Map<Long, Integer> att = Db.attached(all, pre);
        List<ContentValues> wires = new ArrayList<>();
        for (ContentValues w : all) if (att.containsKey(Db.id(w))) wires.add(w);
        a.title(a.content, a.device);
        MontageScreen.renderInstallation(a, a.device);
        String description = deviceName(a, a.device);
        if (!description.isEmpty()) {
            String model = deviceModel(a, a.device);
            a.label(a.content, description + (model.isEmpty() ? "" : " · " + model));
        }
        String z = Wiring.zoneLabel(Wiring.zone(a.device));
        a.label(a.content, (z.isEmpty() ? "" : z + " · ") + "connection table");
        a.space(a.content, 8);
        renderObjectSerial(a, a.device);
        objectActions(a, a.device, !wires.isEmpty());
        List<ContentValues> parts = a.db.partsForObject(a.cabinet, a.device);
        String[][] tabs = cardTabs(a, a.device, new String[]{"wires", "Connections · " + wires.size()}, new String[]{"parts", "Parts list · " + parts.size()}, new String[]{UdxScreen.SECTION, "3D"});
        a.content.addView(a.chips(tabs, a.section, k -> { a.section = k; a.render(); }));
        a.space(a.content, 8);
        if (cardTab(a, a.device)) return;
        if ("parts".equals(a.section)) MontageScreen.renderNodeParts(a, parts);
        else if (UdxScreen.SECTION.equals(a.section)) CabinetScreen.objectTab(a, a.device, parts, wires, att);
        else {
            renderNodeWires(a, wires, att, pre);
        }
    }

    /** Opens the map zoomed to the device's panel with the device selected; resolved on tap, not on every render. */
    static void showOnPanel(MainActivity a, String device) {
        Layout.Placed p = Layout.resolve(a.db, a.cabinet, Equipment.build(a.db, a.cabinet)).placed.get(device);
        if (p == null) { a.toast(device + " not on the map: it has no connections in the table"); return; }
        if (CabinetLinks.available(a)) {
            a.links.bind(a.db.one("cabinets",a.cabinet));
            a.links.placement=true;
        }
        a.mapSelected = device;
        a.mapPanel = Layout.UNPLACED.equals(p.panel) ? "" : p.panel;
        a.push("map");
    }

    /**
     * Head of every object card: «Подключение по жилам» is the one main action (when the object has wires); printing,
     * other forms, 3D and «где находится» are one «Ещё ⋮» away, so the contacts start right under the heading.
     */
    /** One of the equal buttons of a tools row: a fixed 48dp box, words shrink to fit it. */
    private static void toolButton(MainActivity a, LinearLayout row, Button b) {
        boolean stacked = row.getOrientation() == LinearLayout.VERTICAL;
        LinearLayout.LayoutParams p = stacked ? a.lp() : a.weight();
        if (stacked && row.getChildCount() != 0) p.topMargin = a.dp(4);
        p.leftMargin = a.dp(4); p.rightMargin = a.dp(4);
        b.setPadding(a.dp(8), a.dp(4), a.dp(8), a.dp(4));
        if (!stacked && a.getResources().getConfiguration().fontScale <= 1.1f) {
            p.height = a.dp(48);
            MainActivity.fit(b);
        }
        row.addView(b, p);
    }

    static void objectActions(MainActivity a, String code, boolean wires) {
        if ("wires".equals(a.section) && "notes".equals(a.nodeWireFilter)) wires=false;
        LinearLayout r = a.row();
        boolean stacked = a.narrowText();
        if (stacked) r.setOrientation(LinearLayout.VERTICAL);
        if (wires) {
            Button queue = a.button("Wire-by-wire connection", () -> WireByWireScreen.open(a, "dev:" + code), true);
            if (!stacked && a.getResources().getConfiguration().fontScale <= 1.1f)
                r.addView(MainActivity.fit(queue), new LinearLayout.LayoutParams(0, a.dp(56), 1f));
            else r.addView(queue, stacked ? a.lp() : a.weight());
        }
        Button more = a.button("More ⋮", () -> moreActions(a, code), false);
        more.setContentDescription("More actions: print, open forms or view available models.");
        int menuWidth=Math.max(a.dp(96),Math.round(more.getPaint().measureText(more.getText().toString()))
                +more.getCompoundPaddingLeft()+more.getCompoundPaddingRight()+a.dp(6));
        LinearLayout.LayoutParams mp=wires && !stacked?new LinearLayout.LayoutParams(menuWidth,-1):a.lp();
        if (wires && stacked) mp.topMargin = a.dp(6);
        else if (wires) mp.leftMargin = a.dp(8);
        r.addView(more, mp);
        LinearLayout.LayoutParams p = a.lp(); p.topMargin = a.dp(8); a.content.addView(r, p);
    }

    /** Never promise a location inside a frame-only scene. A separately imported
     * connector can still be opened even when the cabinet has no placement for it. */
    static Runnable modelAction(MainActivity a, String code) {
        if (CabinetModelRepository.installed(a)) {
            try {
                CabinetSceneManifest scene = CabinetModelRepository.scene(a);
                if (!CabinetScreen.cardNodes(a, scene, code).isEmpty())
                    return () -> CabinetScreen.showInModel(a, code);
            } catch (UdxModelRepository.Missing ignored) {
                // A missing cabinet model does not invalidate a standalone connector.
            }
        }
        if (UdxModelRepository.manifest(a, code) != null)
            return () -> CabinetScreen.openObject(a, code, UdxScreen.SECTION);
        return null;
    }

    static void moreActions(MainActivity a, String code) {
        List<String> names = new ArrayList<>(); List<Runnable> actions = new ArrayList<>();
        names.add("Print card"); actions.add(() -> DocsScreen.printObject(a, code));
        names.add("Other forms and reports"); actions.add(() -> DocsScreen.open(a, UdxScreen.has(code) ? "FORM-01" : "FORM-07", code));
        Runnable model = modelAction(a, code);
        if (model != null) { names.add("Show in 3D ›"); actions.add(model); }
        names.add("Show in connection diagram"); actions.add(() -> SchemeScreen.open(a, code));
        names.add("Show on 2D layout"); actions.add(() -> showOnPanel(a, code));
        if (MoreScreen.engineering(a)) { names.add("Engineering verification"); actions.add(() -> VerifyScreen.open(a, code)); }
        a.choose(code, names, actions);
    }

    /** The card's own tabs followed by the two every object has: its tech process and handwritten notes. */
    static String[][] cardTabs(MainActivity a, String code, String[]... own) {
        // the object's tech process is the technologist's view: only in the engineering mode
        boolean tp = MoreScreen.engineering(a);
        if (!tp && "tp".equals(a.section)) a.section = own[0][0];
        String[][] t = java.util.Arrays.copyOf(own, own.length + (tp ? 2 : 1));
        long notes=a.db.noteCount(a.cabinet,code);
        if (tp) t[own.length] = new String[]{"tp", "Process"};
        t[t.length - 1] = new String[]{"notes", notes == 0 ? "Notes" : "Notes · " + notes};
        return t;
    }

    /** Renders the tech process or the notes tab; false for the card's own tabs. */
    static boolean cardTab(MainActivity a, String code) {
        if ("notes".equals(a.section)) { Notes.render(a, code); return true; }
        if (!"tp".equals(a.section)) return false;
        int before = a.content.getChildCount();
        ObjectProcess.render(a, code);
        TpScreen.renderForObject(a, code);
        if (a.content.getChildCount() == before) a.label(a.content, "No parts or connections are listed for this item. No work instructions are available.");
        return true;
    }

    static void renderObjectSerial(MainActivity a, String position) {
        Object[] hit = a.db.passportFor(a.cabinet, position);
        if (hit == null) return;
        ContentValues item = (ContentValues) hit[0];
        int inst = (Integer) hit[1];
        a.label(a.content, "Equipment passport · " + Db.instanceLabel(item, inst));
        if (!Db.b(item, "serial_mode") || inst > Db.instances(item)) {
            a.label(a.content, "No passport");
            return;
        }
        ContentValues serial = null;
        for (ContentValues value : a.db.serials(Db.id(item))) if (value.getAsInteger("inst") == inst) serial = value;
        String value = serial == null ? "" : s(serial, "value");
        boolean absent = serial != null && Db.b(serial, "absent");
        a.btn(a.content, "Serial number: " + (absent ? "no number" : value.isEmpty() ? "not supplied" : value) + " ›",
                () -> editOneSerial(a, item, inst, a::render), false);
    }

    static final String[][] NODE_FILTERS = {{"all", "All"}, {"left", "Remaining here"}, {"internal", "Inside the cabinet"}, {"la", "To LA.A01 block"}, {"special", "Shield · Spare · Open end"}};

    /** Position + pin of the end located here ("UD.X077 : a3"); "" for a reserve attached through its cable. */
    static String hereEnd(ContentValues w, int ends) {
        if ((ends & 1) != 0) return Db.endText(w, true);
        if ((ends & 2) != 0) return Db.endText(w, false);
        return "";
    }

    /** The opposite end ("LA.A01.X10 : A1"), or a marker such as "Откр.". */
    static String otherEnd(ContentValues w, int ends) {
        if (ends == 1) return endText(w, false);
        if (ends == 2) return endText(w, true);
        return "";
    }

    static String otherDevice(ContentValues w, int ends) {
        String p = ends == 1 ? s(w, "to_point") : ends == 2 ? s(w, "from_point") : "";
        return Wiring.isRealPoint(p) ? Wiring.normPos(p) : "";
    }

    /**
     * Pinout of a node / device: one line per conductor sorted by this side's contact, a summary
     * "where the wires come from" (tap to filter) and a mark for this side only.
     */
    static void renderNodeWires(MainActivity a, List<ContentValues> wires, Map<Long, Integer> att, List<String> pre) {
        int left = 0, total = 0;
        for (ContentValues w : wires) {
            int ends = att.get(Db.id(w));
            left += Db.remainingAt(w, ends);
            total += Db.requiredAt(w, ends);
        }
        a.allRowsCheck = !wires.isEmpty();
        for (ContentValues w : wires) if ("ok".equals(s(w, "verify"))) a.allRowsCheck = false;
        // counter and the «check» note on one line: the contacts start higher on a phone
        float font = a.getResources().getConfiguration().fontScale;
        boolean stacked = a.bodyWidth() < (a.tablet() ? 450 : 350) * font;
        LinearLayout state = stacked ? a.col() : a.row();
        a.operationsLabel = a.text("Remaining: " + left + " of " + total + " operations", 13, SUB, false);
        state.addView(a.operationsLabel, stacked ? a.lp() : a.weight());
        if (a.allRowsCheck) state.addView(a.badge("All rows need source review", WARN, WARN_BG));
        a.content.addView(state, a.lp());
        a.displayedWires = wires; a.displayedAttachments = att;
        a.space(a.content, 6);
        // the chips share their line with the counterpart filter on a phone: the contacts stay high (audit 25.10.2026)
        LinearLayout modes = a.row();
        ConnectionOrder order = ConnectionOrder.stored(Theme.prefs(a).getString("connectionOrder",""),ConnectionOrder.NUMBER);
        ConnectionOrder[] orders = ConnectionOrder.values();
        String[] labels = {orders[0].label, orders[1].label, orders[2].label, "Cables"};
        int selection = a.byCable ? orders.length : order.ordinal();
        Button orderButton = a.button(labels[selection] + " ▾", () -> new AlertDialog.Builder(a)
                .setTitle("Wiring order")
                .setSingleChoiceItems(labels, selection, (dialog, choice) -> {
                    dialog.dismiss();
                    if (choice == selection) return;
                    a.byCable = choice == orders.length;
                    if (!a.byCable) Theme.prefs(a).edit().putString("connectionOrder", orders[choice].name()).apply();
                    a.wireShow = MainActivity.PAGE;
                    a.render();
                }).setNegativeButton("Cancel", null).show(), false);
        orderButton.setContentDescription("Wiring order · " + labels[selection]);
        modes.addView(orderButton, a.weight());
        a.content.addView(modes, a.lp());
        a.space(a.content, 8);
        // One row of secondary actions keeps the contact list high on a phone screen.
        LinearLayout tools=a.narrowText() ? a.col() : a.row();
        boolean notes="notes".equals(a.nodeWireFilter);
        if (notes && a.wireFlags==null) a.wireFlags=a.db.wireFlags(a,a.cabinet);
        boolean localFilter="left".equals(a.nodeWireFilter) || notes;
        Button hide=a.button(localFilter?"All contacts":a.hideCompleted?"Show completed":"Hide completed",()->{
            if (localFilter) { a.nodeWireFilter="all"; a.hideCompleted=false; }
            else a.hideCompleted=!a.hideCompleted;
            a.wireShow=CARD_PAGE;
            a.render();
        },false);
        hide.setTextSize(13);toolButton(a,tools,hide);
        List<ContentValues> list = new ArrayList<>();
        Button marks=a.button("Wire labels",()->{},false);
        if (!wires.isEmpty()) {
            marks.setTextSize(13);
            marks.setContentDescription("Prepare labels for the wires on this list");
            toolButton(a,tools,marks);
        }
        List<String> counterparts=new ArrayList<>();counterparts.add("All");
        for(ContentValues w:wires){String other=owner(a,otherDevice(w,att.get(Db.id(w))));if(!other.isEmpty()&&!counterparts.contains(other))counterparts.add(other);}
        counterparts.subList(1,counterparts.size()).sort(Wiring::natCompare);
        Spinner target=new Spinner(a);target.setAdapter(new ArrayAdapter<>(a,android.R.layout.simple_spinner_dropdown_item,counterparts));
        target.setContentDescription("Device at the other end");target.setSelection(Math.max(0,counterparts.indexOf(a.otherFilter)));
        target.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){public void onNothingSelected(android.widget.AdapterView<?> p){} public void onItemSelected(android.widget.AdapterView<?> p,View v,int i,long id){String selected=i==0?"":counterparts.get(i);if(!selected.equals(a.otherFilter)){a.otherFilter=selected;a.render();}}});
        target.setMinimumHeight(a.dp(48));
        if (!stacked && a.tablet()) {
            LinearLayout.LayoutParams tp = a.weight(); tp.leftMargin = a.dp(4); tools.addView(target, tp);
        }
        if (stacked) a.content.addView(target, a.lp());
        a.content.addView(tools,a.lp());
        if (!a.tablet() && !stacked) { LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(a.dp(128), -2); tp.leftMargin = a.dp(6); modes.addView(target, tp); }
        a.space(a.content, 6);
        if (!a.otherFilter.isEmpty()) {
            Button reset = a.button("Showing: " + a.otherFilter + "  ✕", () -> { a.otherFilter = ""; a.render(); }, false);
            a.content.addView(reset, a.lp()); a.space(a.content, 6);
        }
        for (ContentValues w : wires) {
            int ends = att.get(Db.id(w));
            String oz = Wiring.zone(otherDevice(w, ends));
            String o = otherDevice(w, ends);
            if(!notes && a.hideCompleted && Db.state(w).complete() && a.highlightWire!=Db.id(w))continue;
            o=owner(a,o);
            if (!a.otherFilter.isEmpty() && !a.otherFilter.equals(o.isEmpty() ? (ends == 3 ? "inside subassembly" : Wiring.needsSleeve(s(w, "kind")) ? "spare or open" : "no other endpoint") : o)) continue;
            boolean keep;
            switch (a.nodeWireFilter) {
                case "left": keep = Db.remainingAt(w, ends) > 0; break;
                case "notes":
                    keep=!s(w,"field_note").trim().isEmpty() || (a.wireFlags.getOrDefault(Db.id(w),0)&Db.FLAG_REMARK)!=0;
                    break;
                case "internal": keep = !Wiring.Z_LA.equals(oz); break;
                case "la": keep = Wiring.Z_LA.equals(oz); break;
                case "special": keep = filterMatches(w, "special"); break;
                default: keep = true;
            }
            if (keep) list.add(w);
        }
        if (notes && !list.isEmpty()) a.caption(a.content,"Wires with notes · "+list.size());
        java.util.Comparator<ContentValues> ordering = order.comparator(Db::id, w -> {
            String here = hereEnd(w, att.get(Db.id(w)));
            int split = here.lastIndexOf(" : ");
            return split < 0 ? "" : here.substring(split + 3).trim();
        });
        list.sort((x, y) -> {
            if (a.byCable) {
                int cableOrder = Wiring.natCompare(Wiring.cableOf(s(x, "cable"), s(x, "core")), Wiring.cableOf(s(y, "cable"), s(y, "core")));
                if (cableOrder != 0) return cableOrder;
            }
            return ordering.compare(x, y);
        });
        if (a.highlightPending) {
            for (int i=0;i<list.size();i++) if (Db.id(list.get(i))==a.highlightWire) {
                a.wireShow=Math.max(a.wireShow,(i/CARD_PAGE+1)*CARD_PAGE);
                break;
            }
        }
        ContactSearch.bind(a,modes,marks,list,att,pre);
    }

    static void fillNodeWireList(MainActivity a, LinearLayout box, List<ContentValues> list, Map<Long, Integer> att, List<String> pre) {
        box.removeAllViews();
        int shown = 0;
        String group = null, cableGroup = null;
        Set<String> positions = new HashSet<>();
        for (ContentValues w : list) {
            String h = hereEnd(w, att.get(Db.id(w)));
            if (h.contains(" : ")) positions.add(h.substring(0, h.indexOf(" : ")));
        }
        boolean multi = positions.size() > 1;
        for (ContentValues w : list) {
            if (shown >= a.wireShow) break;
            int ends = att.get(Db.id(w));
            String here = hereEnd(w, ends);
            String cable = Wiring.cableOf(s(w, "cable"), s(w, "core"));
            if (a.byCable && !cable.equals(cableGroup)) a.caption(box, cable.isEmpty() ? "Separate wires" : "Cable " + cable);
            cableGroup = cable;
            String pos = here.contains(" : ") ? here.substring(0, here.indexOf(" : ")) : here;
            if (!a.byCable && a.compact && !pos.equals(group) && multi && !pos.isEmpty()) {
                a.caption(box, pos + (equipName(a, pos).isEmpty() ? "" : " · " + equipName(a, pos)));
            } else if (!a.byCable && a.compact && group == null && pos.isEmpty()) a.caption(box, "Spare cores");
            group = pos;
            if (a.compact) pinRow(a, box, w, ends, pre); else wireCard(a, box, w, pre);
            shown++;
        }
        if (list.isEmpty() && "notes".equals(a.nodeWireFilter))
            a.label(box,"No notes for this selection.");
        else if (list.isEmpty()) a.label(box, "left".equals(a.nodeWireFilter) && !att.isEmpty() && a.otherFilter.isEmpty()
                ? "No tasks left here. Choose All contacts to review the marks."
                : "No rows match this location or filter. Check the source table before concluding there are no connections.");
        else moreFooter(a, box, shown, list.size(), () -> fillNodeWireList(a, box, list, att, pre));
    }

    /** One compact pinout line: contact here | where it goes | mark of this side. */
    private static void revealContact(MainActivity a, View r, ContentValues w, int ends) {
        if (Db.id(w) == a.highlightWire) {
            r.setContentDescription("Contact found: " + hereEnd(w, ends));
            if (a.highlightPending) {
                a.highlightPending = false;
                r.post(() -> {
                    int top = r.getTop();
                    android.view.ViewParent ancestor = r.getParent();
                    while (ancestor instanceof View && ancestor != a.scroller) {
                        top += ((View) ancestor).getTop(); ancestor = ancestor.getParent();
                    }
                    if (ancestor!=a.scroller || a.highlightWire!=Db.id(w)) return;
                    int visibleTop = a.scroller.getScrollY();
                    int visibleBottom = visibleTop + a.scroller.getHeight();
                    // Keep the object heading in view when the selected row is
                    // already visible; scroll only to contacts below the fold.
                    if (top < visibleTop || top + r.getHeight() > visibleBottom)
                        a.scroller.scrollTo(0, Math.max(0, top - a.dp(8)));
                });
            }
        }
    }

    static void pinRow(MainActivity a, LinearLayout parent, ContentValues w, int ends, List<String> pre) {
        LinearLayout r = a.row();
        r.setPadding(a.dp(4), a.dp(2), a.dp(4), a.dp(2));
        r.setBackground(Db.id(w) == a.highlightWire ? a.outlined(Theme.INFO_BG, ACCENT, 10) : a.outlined(CARD, Theme.TRACK, 10));
        revealContact(a,r,w,ends);
        LinearLayout.LayoutParams lpr = a.lp(); lpr.bottomMargin = a.dp(4);
        parent.addView(r, lpr);
        fillPinRow(a, r, w, ends, pre);
    }

    /**
     * One table line of the pinout (52 dp): contact · core and badges / where it goes · mark · ⋮. A tap anywhere on
     * the line — the contact number too — opens the wire's parameters in place; a long press, the wire's actions.
     */
    static void fillPinRow(MainActivity a, LinearLayout r, ContentValues w, int ends, List<String> pre) {
        r.removeAllViews();
        String identity=a.shownCabinetIdentity;
        int version=a.contactVersion;
        r.setMinimumHeight(a.dp(52));
        // Reserve a real line for both addresses even beside a tablet index or in large type.
        boolean stacked = a.bodyWidth() < 430 * a.getResources().getConfiguration().fontScale;
        LinearLayout address = r, actions = r;
        if (stacked) {
            r.setOrientation(LinearLayout.VERTICAL);
            r.setPadding(a.dp(8), a.dp(8), a.dp(8), a.dp(8));
            address = a.row(); actions = a.row();
            r.addView(address, a.lp());
            LinearLayout.LayoutParams buttons = a.lp(); buttons.topMargin = a.dp(6);
            r.addView(actions, buttons);
        }
        String kind = s(w, "kind");
        Wiring.State st = Db.state(w);
        boolean isA = (ends & 1) != 0;
        String pin = ends==4?"":s(w,isA?"from_pin":"to_pin");
        if (pin.trim().isEmpty()) pin="—";
        TextView pinView = a.mono(pin, 17, INK);
        pinView.setGravity(Gravity.CENTER);
        int pinWidth = Math.max(a.dp(48), Math.round(pinView.getPaint().measureText(pin)) + a.dp(4));
        address.addView(pinView, new LinearLayout.LayoutParams(Math.min(pinWidth, a.dp(96)), -2));
        LinearLayout info = a.col();
        String localPlace=s(w,isA?"from_place":"to_place").trim();
        if (!localPlace.isEmpty() && ends!=4) info.addView(a.text("Place · "+localPlace,13,SUB,true));
        String other = otherEnd(w, ends);
        String head;
        // «перемычка» only for both ends on one terminal block / connector, whatever node is open (owner 26.10.2026, Q6)
        if (ends == 3) head = "↔ " + endText(w, false) + (jumper(w) ? " (jumper)" : "");
        else if (ends == 4) head = Wiring.cableOf(s(w, "cable"), s(w, "core")).isEmpty() ? "no other endpoint" : "cable " + Wiring.cableOf(s(w, "cable"), s(w, "core"));
        else if (!other.isEmpty() && !other.startsWith("—")) head = "→ " + other;
        else {
            String raw = s(w, ends == 1 ? "to_point" : "from_point");
            head = "→ " + (raw.trim().isEmpty() ? "other endpoint not specified" : raw.trim());
        }
        // the designation on its own line: badges beside it squeezed it to «LA09» on a narrow phone (owner 25.10.2026)
        TextView core = a.mono(designation(w), 14, INK);
        info.addView(core);
        if (ends==4) info.addView(a.text(FieldRecords.sourceLabel(w),13,SUB,true));
        Flow top = new Flow(a);
        if (Wiring.SCREEN.equals(kind)) a.addBadge(top, a.badge("Shield", ACCENT, ACCENT_BG));
        if (jumper(w)) a.addBadge(top, a.badge("Jumper", ACCENT, ACCENT_BG));
        if (Wiring.RESERVE.equals(kind)) a.addBadge(top, a.badge("Spare conductor", WARN, WARN_BG));
        if (Wiring.OPEN.equals(kind)) a.addBadge(top, a.badge("Unterminated end", WARN, WARN_BG));
        if (Db.pe(w)) a.addBadge(top, a.badge("PE", OK, OK_BG));
        if (!"ok".equals(s(w, "verify")) && !a.allRowsCheck) a.addBadge(top, a.badge("Check against the source", WARN, WARN_BG));
        statusBadges(a,top,w);
        if (st.otherEndUnknown()) a.addBadge(top,a.badge("Second end not specified",WARN,WARN_BG));
        if (top.getChildCount() > 0) info.addView(top);
        // the far end always in full, wrapped on a narrow phone: «куда» is the fitter's next step (audit 25.10.2026)
        TextView to = a.text(head, 15, INK, true);
        info.addView(to);
        if ("notes".equals(a.nodeWireFilter) && !opened.contains(Db.id(w)) && !s(w,"field_note").trim().isEmpty())
            info.addView(a.text("Note · "+s(w,"field_note"),15,WARN,true));
        String od = otherDevice(w, ends);
        // a tap opens the wire's parameters in place: the fitter stays on the connector he is wiring
        if (opened.contains(Db.id(w))) {
            LinearLayout box = a.col(); box.setPadding(0, a.dp(4), 0, a.dp(2));
            for (String p : contactParams(w,displayLength(a,w),ends))
                box.addView(a.text(p, 14, INK, p.startsWith("Termination:")));
            info.addView(box);
        }
        Runnable refill = () -> fillPinRow(a, r, w, ends, pre);
        View.OnClickListener tap = v -> { long id = Db.id(w); if (!opened.remove(id)) opened.add(id); a.smooth(r); refill.run(); };
        View.OnLongClickListener hold = v -> { wireActions(a, w, od); return true; };
        // the whole line answers, the contact number too (owner 24.10.2026: a tap on the number did nothing)
        r.setOnClickListener(tap); r.setOnLongClickListener(hold);
        if (stacked) { address.setOnClickListener(tap); address.setOnLongClickListener(hold); }
        info.setOnClickListener(tap); info.setOnLongClickListener(hold);
        LinearLayout.LayoutParams ip = a.weight(); ip.leftMargin = a.dp(4); ip.rightMargin = a.dp(6);
        address.addView(info, ip);
        boolean narrow = !a.tablet();
        LinearLayout marks = a.col();
        if ((ends & 1) != 0 && st.needA) endMark(a, marks, narrow, ends == 3 ? "From" : "Connect", ends == 3 ? "From" : "Connected", st.doneA, () -> mark(a, version, identity, w, "done_a", !st.doneA), refill, true);
        if ((ends & 2) != 0 && st.needB) endMark(a, marks, narrow, ends == 3 ? "To" : "Connect", ends == 3 ? "To" : "Connected", st.doneB, () -> mark(a, version, identity, w, "done_b", !st.doneB), refill, true);
        String sleeve = Wiring.OPEN.equals(kind) ? "Finish open end" : Wiring.SCREEN.equals(kind) ? "Finish shield end" : "Fit sleeve";
        if (st.needSleeve) endMark(a, marks, narrow, st.needSleeve2 ? sleeve + " · origin" : sleeve, st.needSleeve2 ? sleeve + " · origin" : sleeve, st.sleeve, () -> mark(a, version, identity, w, "sleeve_done", !st.sleeve), refill, false);
        if (st.needSleeve2) endMark(a, marks, narrow, sleeve + " · destination", sleeve + " · destination", st.sleeve2, () -> mark(a, version, identity, w, "sleeve_b_done", !st.sleeve2), refill, false);
        if (stacked) actions.addView(marks, a.weight());
        else actions.addView(marks);
        Button menu = a.button("⋮", () -> wireActions(a, w, od), false);
        menu.setPadding(0, 0, 0, 0); menu.setContentDescription("Connection actions " + designation(w));
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(a.dp(48), a.dp(48)); mp.leftMargin = a.dp(stacked ? 8 : 2); actions.addView(menu, mp);
    }

    /** One mark of the contact line: «○ Подключить» turns into «✓ Подключено»; the whole word is always shown. */
    private static void endMark(MainActivity a, LinearLayout marks, boolean narrow, String todo, String did, boolean done, Runnable mark, Runnable refill, boolean wireEnd) {
        // a wire end: the plug halves apart / joined instead of an empty box
        Button b = a.toggle(done ? did : todo, done, () -> { a.popMark = did; mark.run(); refill.run(); }, wireEnd ? R.drawable.ic_plug : R.drawable.ic_box, wireEnd ? R.drawable.ic_plug_on : R.drawable.ic_box_on);
        boolean stacked = a.bodyWidth() < 430 * a.getResources().getConfiguration().fontScale;
        int height=a.dp(MoreScreen.gloves(a)?64:56);
        b.setMinHeight(height); b.setMinimumHeight(height);
        b.setTextSize(stacked ? 15 : narrow ? 13 : 14);
        b.setPadding(a.dp(6), a.dp(4), a.dp(6), a.dp(4));
        if (!stacked) MainActivity.fit(b);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(stacked ? -1 : a.dp(narrow ? 116 : 136), -2);
        if (marks.getChildCount() > 0) p.topMargin = a.dp(4);
        marks.addView(b, p);
    }

    /** Wires whose parameters are open in a contact list (a tap shows them in place, it never leaves the connector). */
    static final java.util.Set<Long> opened = new java.util.HashSet<>();

    /** What the fitter checks before cutting and crimping: cable and core, mark, section, length, lugs at both ends. */
    static List<String> params(ContentValues w) {
        return params(w,length(w));
    }

    static String displayLength(MainActivity a,ContentValues w) {
        if(!FactoryRevision.csvKey(s(w,"source_key")).startsWith("W|t9-v03"))return length(w);
        String old=a.db.previousLength(a.db.one("cabinets",a.cabinet),w);
        return old.isEmpty()?length(w):old.replace(',','.')+" m · previous revision";
    }

    static List<String> contactParams(ContentValues wire,String displayLength,int ends) {
        List<String> lines=new ArrayList<>();
        if(ends==1 || ends==2) lines.add("Termination: "+dash(s(wire,ends==1?"termin_a":"termin_b")));
        if(ends==3) {
            lines.add("Termination: "+dash(s(wire,"from_pin"))+" · "+dash(s(wire,"termin_a")));
            lines.add("Termination: "+dash(s(wire,"to_pin"))+" · "+dash(s(wire,"termin_b")));
        }
        lines.add("Make: "+dash(s(wire,"cable_mark")));
        lines.add("Cross-section: "+section(wire));
        lines.add("Length: "+displayLength);
        lines.add("Harness: "+dash(s(wire,"harness")));
        if(!s(wire,"measured_m").isEmpty()) lines.add("Measured length: "+s(wire,"measured_m")+" m");
        if(!s(wire,"field_note").isEmpty()) lines.add("Note: "+s(wire,"field_note"));
        return lines;
    }

    private static List<String> params(ContentValues w,String displayLength) {
        List<String> out = new ArrayList<>();
        String cable = Wiring.cableOf(s(w, "cable"), s(w, "core"));
        if (!cable.isEmpty()) out.add("Cable: " + cable);
        out.add("Make: " + dash(s(w, "cable_mark")));
        out.add("Length: " + displayLength);
        if (!s(w, "measured_m").isEmpty()) out.add("Measured length: " + s(w, "measured_m") + " m");
        if (!s(w, "field_note").isEmpty()) out.add("Note: " + s(w, "field_note"));
        out.add("Cross-section: " + section(w));
        out.add("Terminations: A · " + dash(s(w, "termin_a")) + "  /  B · " + dash(s(w, "termin_b")));
        if (!s(w, "note").isEmpty()) out.add("Note: " + s(w, "note"));
        return out;
    }

    private static String dash(String v) { return v.isEmpty() ? "—" : v; }

    /** Length of the table in metres (as {@link FieldCheck#metresToMm} reads it): «0,6 м»; a value typed with a unit stays as typed. */
    static String length(ContentValues w) {
        String v = s(w, "length").trim();
        if (!v.isEmpty() && !FactoryRevision.hasLengthUnit(s(w, "source_ref"))) return v + " (unit unspecified)";
        return v.isEmpty() ? "—" : v.matches("[0-9.,]+") ? v.replace(',', '.') + " m" : v;
    }

    static String section(ContentValues w) {
        String v = s(w, "section").trim();
        return v.isEmpty() ? "—" : v.matches("[0-9.,]+") ? v.replace('.', ',') + " mm2" : v;
    }

    /**
     * Long press on a contact (or ⋮): go to the wire's other end, correct its parameters (journaled), report an error,
     * read the source. {@code other}: the device of the other end, "" when there is none to go to.
     */
    static void wireActions(MainActivity a, ContentValues wire, String other) {
        List<String> names = new ArrayList<>(); List<Runnable> actions = new ArrayList<>();
        if (!other.isEmpty()) {
            Integer local=a.displayedAttachments==null?null:a.displayedAttachments.get(Db.id(wire));
            String target=local!=null && (local==1 || local==2) ? otherEnd(wire,local) : other;
            names.add("Open other end: "+target+" ›");
            actions.add(()->openContact(a,other,Db.id(wire)));
        }
        names.add("Measurement and note"); actions.add(() -> FieldRecords.editWire(a, wire, a::render));
        names.add("Note: length, section, contact…"); actions.add(() -> remark(a, wire));
        // where the wire is: the device of each end with a device, in 3D and on the schemes
        for (String key : new String[]{"from_point", "to_point"}) {
            if (!Wiring.isRealPoint(s(wire, key))) continue;
            String dev = Wiring.normPos(s(wire, key));
            Runnable model = modelAction(a, dev);
            if (model != null) { names.add("Show in 3D: " + dev + " ›"); actions.add(model); }
            names.add("Connection diagram: " + dev + " ›"); actions.add(() -> SchemeScreen.open(a, dev));
        }
        names.add("Edit length, cross-section or cable type…"); actions.add(() -> editParams(a, wire));
        if (a.db.hasEdit(Db.id(wire))) {
            CorrectionForm target=new CorrectionForm(a,CorrectionForm.Kind.VALUES,wire);
            names.add("Undo last edit");
            actions.add(()->{
                int[] changes={0};
                if (target.apply(()->changes[0]=a.db.undoLastEdit(Db.id(wire)))) {
                    a.toast(changes[0]==0?"No edits to undo.":"Edit undone and recorded in the change log.");
                    a.render();
                }
            });
        }
        names.add("Source and note"); actions.add(() -> a.alert("Source · " + designation(wire), s(wire, "source_ref") + "\n" + s(wire, "source_file") + ":" + s(wire, "source_row")
                + (s(wire, "note").isEmpty() ? "" : "\n\n" + s(wire, "note")) + "\n\n" + ImportModel.verifyLabel(s(wire, "verify"))));
        a.sheet(new AlertDialog.Builder(a).setTitle(designation(wire)).setItems(names.toArray(new String[0]), (d, i) -> actions.get(i).run()).setNegativeButton("Close", null));
    }

    /** «Контакты» (the strip): a tap on a row shows the wire's parameters; the other end only by its button. */
    static void wireDetails(MainActivity a, ContentValues wire, String other) {
        AlertDialog.Builder b = new AlertDialog.Builder(a).setTitle(designation(wire)).setMessage(TextUtils.join("\n", params(wire,displayLength(a,wire))))
                .setNegativeButton("Close", null).setNeutralButton("Change…", (d, i) -> editParams(a, wire));
        if (!other.isEmpty()) b.setPositiveButton("Other end", (d, i) -> openContact(a, other, Db.id(wire)));
        a.sheet(b);
    }

    /**
     * Length, section, cable mark, lugs and note of one wire as found at the cabinet. Each changed field goes to the
     * corrections journal (was → now, time) through {@link Db#editEngineering}; none of these fields clears a mark.
     */
    static void editParams(MainActivity a, ContentValues w) {
        CorrectionForm form=new CorrectionForm(a,CorrectionForm.Kind.VALUES,w);
        LinearLayout f = a.form();
        EditText length = a.field(f, "Length", s(w, "length"), false, false);
        EditText section = a.field(f, "Cross-section, mm²", s(w, "section"), false, false);
        EditText mark = a.field(f, "Cable or wire type", s(w, "cable_mark"), false, false);
        EditText ta = a.field(f, "Termination at A (from)", s(w, "termin_a"), false, false);
        EditText tb = a.field(f, "Termination at B (to)", s(w, "termin_b"), false, false);
        EditText note = a.field(f, "Note", s(w, "note"), false, false);
        a.label(f, "Changes are recorded in the change log.");
        AlertDialog dialog = new AlertDialog.Builder(a).setTitle(designation(w)).setView(a.scroll(f)).setNegativeButton("Cancel", null).setPositiveButton("Save", null).create();
        dialog.setOnShowListener(x -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            // length and section are numbers or nothing: a word here would break the cut list and the documents
            if (!str(length).equals(s(w,"length")) && !number(str(length))) { length.setError("Enter the length in metres, e.g. 0.6, or leave blank."); return; }
            if (!str(section).equals(s(w,"section")) && !number(str(section))) { section.setError("Enter the cross-section in mm², e.g. 0.75, or leave blank."); return; }
            ContentValues cv = new ContentValues();
            String[] fields={"length","section","cable_mark","termin_a","termin_b","note"};
            EditText[] inputs={length,section,mark,ta,tb,note};
            for (int i=0;i<fields.length;i++)
                if (!inputs[i].getText().toString().equals(s(w,fields[i]))) cv.put(fields[i],str(inputs[i]));
            if (cv.size()==0) { dialog.dismiss(); a.toast("No change"); return; }
            int[] changes={0};
            if (form.apply(()->changes[0]=a.db.editEngineering("wires",Db.id(w),cv))) {
                a.toast(changes[0]==0?"No change":"Changes recorded: "+changes[0]);
                dialog.dismiss(); a.render();
            }
        }));
        form.show(dialog,f);
    }

    /** A length or a section as the fitter types it: «0,6», «1.5», or nothing. */
    static boolean number(String v) { return v.isEmpty() || v.matches("\\d+([.,]\\d+)?");
    }
    /** What a remark is about: chip key, label, the table's value shown next to it. */
    static final String[] REMARK_KINDS = {"Length", "Cross-section", "Cable type", "Termination", "Contact", "Labeling", "Other"};

    static String tableValue(ContentValues w, String kind) {
        switch (kind) {
            case "Length": return s(w, "length");
            case "Cross-section": return s(w, "section");
            case "Cable type": return s(w, "cable_mark");
            case "Termination": return s(w, "termin_a") + " → " + s(w, "termin_b");
            case "Contact": return endText(w, true) + " → " + endText(w, false);
            case "Labeling": return s(w, "core");
            default: return "";
        }
    }

    /**
     * A remark on a wire or its contact as found at the cabinet: what it is about, the value in the table, the value in
     * fact and a comment. Only noted (journal of remarks, exported with the cabinet): the table itself is not changed.
     */
    static void remark(MainActivity a, ContentValues wire) {
        RemarkEditor.wire(a,wire);
    }

    /** What a remark on a position of the composition is about (owner 25.10.2026: wrong part, holes do not match). */
    static final String[] OBJECT_KINDS = {"Wrong part", "Openings", "Quantity", "Size", "Other"};

    /** A remark on a position held in «Состав» or on a stage card; {@code what}: designation and name as shown. */
    static void objectRemark(MainActivity a, String object, String what, String quantity) {
        RemarkEditor.position(a,object,what,quantity);
    }

    /** «Длина: в таблице 1.9 · по факту 2.1 · не хватает до клеммы»; empty when nothing was said. */
    static String remarkText(String kind, String table, String fact, String note) {
        if (fact.trim().isEmpty() && note.trim().isEmpty()) return "";
        List<String> parts = new ArrayList<>();
        if (!table.trim().isEmpty() && !"→".equals(table.trim())) parts.add("table " + table.trim());
        if (!fact.trim().isEmpty()) parts.add("actual " + fact.trim());
        if (!note.trim().isEmpty()) parts.add(note.trim());
        return kind + ": " + String.join(" · ", parts);
    }

    /** Remarks of the cabinet, open ones first, newest first; a tap: the place, a photo, close or reopen. */
    static void remarks(MainActivity a) {
        List<ContentValues> all = a.db.rows("error_reports", "cabinet_id=?", new String[]{"" + a.cabinet}, "resolved_at<>0, id DESC", null);
        if (all.isEmpty()) { a.toast("No comments yet. Open a connection and add a comment to report an issue."); return; }
        remarkList(a,all);
    }

    private static void remarkList(MainActivity a,List<ContentValues> all) {
        java.text.SimpleDateFormat time = new java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale.ROOT);
        String[] items = new String[all.size()];
        int open = 0;
        for (int i = 0; i < all.size(); i++) {
            ContentValues r = all.get(i), w = r.getAsLong("wire_id") == null ? null : a.db.one("wires", r.getAsLong("wire_id"));
            boolean closed = r.getAsLong("resolved_at") != 0;
            if (!closed) open++;
            // state in words, not only colour: «открыто» / «закрыто»; who wrote it and whether a photo is attached
            items[i] = (closed ? "✓ Closed · " : "Open · ") + "№ " + Db.id(r) + " · " + time.format(new java.util.Date(r.getAsLong("created_at")))
                    + (s(r, "actor").isEmpty() ? "" : " · " + s(r, "actor")) + (s(r, "photo").isEmpty() ? "" : " · photo")
                    + (w == null ? Db.reportObject(r).isEmpty() ? "" : " · " + reportLabel(r) : " · " + designation(w)) + "\n" + s(r, "note");
        }
        CabinetGuard target=new CabinetGuard(a);
        a.sheet(new AlertDialog.Builder(a).setTitle("Comments · open " + open + " of " + all.size())
                .setItems(items,(d,i)->{
                    if (target.current(a)) remarkActions(a,all.get(i));
                    else a.toast("Reopen this cabinet’s log.");
                }).setNegativeButton("Close", null));
    }

    /** Android hides setItems when the dialog also has a message. Keep the note and actions together. */
    private static void remarkActions(MainActivity a, ContentValues report) {
        CabinetGuard target=new CabinetGuard(a);
        long number=Db.id(report);
        String revision=CabinetGuard.fingerprint(report);
        Runnable check=()->CabinetGuard.sameRow(a.db,"error_reports",number,a.cabinet,revision);
        if (!target.apply(a,check)) return;
        Long id=report.getAsLong("wire_id");
        ContentValues w=id==null?null:a.db.one("wires",id);
        boolean closed=report.getAsLong("resolved_at")!=0;
        String photo=s(report,"photo");
        LinearLayout form=a.form();
        form.addView(a.text(closed ? "Closed" : "Open",14,closed ? OK : WARN,true));
        a.space(form,6);
        form.addView(a.text(s(report,"note"),17,INK,false));
        a.space(form,8);
        if (!photo.isEmpty()) {
            if ("yes".equals(Photos.state(photo))) a.btn(form,"View photo",()->{
                if (target.apply(a,check)) PhotoAttachment.open(a,number,photo);
            },false);
            else a.label(form,"Photo not available on this device");
        }
        AlertDialog dialog=new AlertDialog.Builder(a).setTitle("Note № "+number).setView(a.scroll(form))
                .setNegativeButton("Activity log",(d,i)->{ if (target.current(a)) remarks(a); }).create();
        if (w!=null && Long.valueOf(a.cabinet).equals(w.getAsLong("cabinet_id"))) {
            for (boolean from:new boolean[]{true,false}) {
                String point=s(w,from?"from_point":"to_point");
                if (!Wiring.isRealPoint(point)) continue;
                a.btn(form,"Open Contact · "+endText(w,from)+" ›",()->{
                    if (!target.current(a)) { a.toast("Open the cabinet again."); return; }
                    ContentValues now=a.db.one("wires",id);
                    if (now==null || !now.getAsLong("cabinet_id").equals(a.cabinet)
                            || !endText(w,from).equals(endText(now,from)) || !Db.wireKey(w).equals(Db.wireKey(now))) {
                        a.toast("Contact changed. Open the record again.");
                        return;
                    }
                    dialog.dismiss();
                    if (CabinetLinks.available(a)) CabinetLinks.openEnd(a,now,from);
                    else openContact(a,Wiring.normPos(point),id);
                },false);
            }
        } else if (!Db.reportObject(report).isEmpty()) {
            a.btn(form,"Open position",()->{
                if (!target.apply(a,check)) return;
                dialog.dismiss();
                MontageScreen.openFromList(a,Db.reportObject(report));
            },false);
        }
        a.btn(form,photo.isEmpty()?"Add Photo":"Replace Photo",()->{
            if (!target.apply(a,check)) return;
            dialog.dismiss();
            a.photoForReport=number;
            MoreScreen.openImage(a);
        },false);
        a.btn(form,closed?"Open again":"Mark resolved",()->{
            if (!target.apply(a,()->{check.run(); a.db.resolveReport(a.cabinet,number,!closed);})) return;
            dialog.dismiss();
            a.toast(closed?"Comment reopened":"Closed");
            a.render();
        },true);
        a.sheet(dialog);
    }

    /** What a position remark is about, in the fitter's words (a BOM line by its designation and name). */
    static String reportLabel(ContentValues report) {
        String object = Db.reportObject(report);
        if (!object.startsWith("BOM|")) return object;
        try { return new org.json.JSONObject(s(report, "snapshot_json")).optString("name", ""); } catch (org.json.JSONException e) { return ""; }
    }

    /** One conductor. If {@code here} is given, the end located in this node is shown first. */
    static void wireCard(MainActivity a, LinearLayout parent, ContentValues w, List<String> here) {
        LinearLayout c = a.card(parent);
        fillWire(a, c, w, here);
    }

    /** Both the compact row and the single-wire view lead directly to the same open report. */
    private static void statusBadges(MainActivity a,Flow top,ContentValues w) {
        if (a.wireFlags==null) a.wireFlags=a.db.wireFlags(a,a.cabinet);
        int flags=a.wireFlags.getOrDefault(Db.id(w),0);
        if ((flags & Db.FLAG_REMARK)!=0) {
            CabinetGuard target=new CabinetGuard(a);
            Button alert=a.button("Open comment",()->{
                if (!target.current(a)) { a.toast("Reopen the original cabinet."); return; }
                List<ContentValues> open=a.db.rows("error_reports","cabinet_id=? AND wire_id=? AND resolved_at=0",
                        new String[]{""+a.cabinet,""+Db.id(w)},"id DESC",null);
                if (open.isEmpty()) { a.toast("No unresolved comments"); a.render(); }
                else if (open.size()==1) remarkActions(a,open.get(0));
                else remarkList(a,open);
            },false);
            alert.setTextSize(14);
            alert.setTextColor(WARN);
            alert.setBackground(a.press(a.shape(WARN_BG,12),12));
            alert.setContentDescription("Open comments for wire "+designation(w));
            a.addBadge(top,alert);
        }
        // A completed operation is independent of inspection and of any outstanding discrepancy.
        if ((flags & Db.FLAG_MISMATCH)!=0) a.addBadge(top,a.badge("Mismatch",BAD,BAD_BG));
        if ((flags & Db.FLAG_CHECKED)!=0) a.addBadge(top,a.badge("✓ Checked",OK,OK_BG));
    }

    /** Designation with its badges and the cable / core / harness line; shared by list rows and the wire-by-wire card. */
    static void header(MainActivity a, LinearLayout c, ContentValues w, int size) {
        String kind = s(w, "kind");
        Wiring.State st = Db.state(w);
        // designation on its own line, the state badges on the next: at a large font badges squeezed the designation
        // to a few pixels (owner task 26.10.2026, п. 7); the badges wrap onto as many rows as they need
        c.addView(a.text(designation(w), size, INK, true));
        Flow top = new Flow(a);
        if (Wiring.SCREEN.equals(kind)) a.addBadge(top, a.badge("Shield", ACCENT, ACCENT_BG));
        if (jumper(w)) a.addBadge(top, a.badge("Jumper", ACCENT, ACCENT_BG));
        if (Wiring.RESERVE.equals(kind)) a.addBadge(top, a.badge("Spare conductor", WARN, WARN_BG));
        if (Wiring.OPEN.equals(kind)) a.addBadge(top, a.badge("Unterminated end", WARN, WARN_BG));
        if (Db.pe(w)) a.addBadge(top, a.badge("PE", OK, OK_BG));
        if (!"ok".equals(s(w, "verify")) && !a.allRowsCheck) a.addBadge(top, a.badge("Check against the source", WARN, WARN_BG));
        if (st.otherEndUnknown()) a.addBadge(top, a.badge("Second end not specified in the table", WARN, WARN_BG));
        statusBadges(a,top,w);
        if (st.complete()) a.addBadge(top, a.badge(st.otherEndUnknown() ? "✓ One end connected" : "✓ Connected", OK, OK_BG));
        c.addView(top);
        String cable = Wiring.cableOf(s(w, "cable"), s(w, "core"));
        List<String> meta = new ArrayList<>();
        if (!cable.isEmpty() && !cable.equals(designation(w))) meta.add("cable " + cable + " · guide " + Wiring.coreLabel(s(w, "cable"), s(w, "core")));
        if (!s(w, "harness").isEmpty()) meta.add("burns " + s(w, "harness"));
        if (!meta.isEmpty()) a.label(c, TextUtils.join(" · ", meta));
    }

    static void fillWire(MainActivity a, LinearLayout c, ContentValues w, List<String> here) {
        c.removeAllViews();
        String kind = s(w, "kind");
        Wiring.State st = Db.state(w);
        String identity=a.shownCabinetIdentity;
        int version=a.contactVersion;
        header(a, c, w, 17);
        if (here!=null && "notes".equals(a.nodeWireFilter) && !s(w,"field_note").trim().isEmpty())
            c.addView(a.text("Note · "+s(w,"field_note"),15,WARN,true));
        if (!st.needA && !st.needB) a.label(c,FieldRecords.sourceLabel(w));
        a.space(c, 6);
        int ends=here==null ? 0 : a.displayedAttachments!=null && a.displayedAttachments.containsKey(Db.id(w))
                ? a.displayedAttachments.get(Db.id(w)) : Db.endsIn(w,here);
        if (here!=null && a.pinSearch!=null && a.pinSearch.trim().startsWith(":"))
            ends=ContactSearch.matchingEnds(w,ends,a.pinSearch.trim());
        if (here!=null && Db.id(w)==a.highlightWire) {
            c.setBackground(a.outlined(Theme.INFO_BG,ACCENT,12));
            revealContact(a,c,w,ends);
        }
        boolean bFirst = ends == 2;
        endRow(a, c, w, !bFirst, here != null && ((ends & (bFirst ? 2 : 1)) != 0), here);
        endRow(a, c, w, bFirst, here != null && ends == 3, here);
        if (st.needSleeve) {
            Button b = a.toggle(Wiring.sleeveLabel(kind, false, st.needSleeve2), st.sleeve, () -> { mark(a, version, identity, w, "sleeve_done", !st.sleeve); fillWire(a, c, w, here); });
            LinearLayout.LayoutParams p = a.lp(); p.topMargin = a.dp(2); p.bottomMargin = a.dp(4); c.addView(b, p);
            if (st.needSleeve2) {
                Button b2 = a.toggle(Wiring.sleeveLabel(kind, true, true), st.sleeve2, () -> { mark(a, version, identity, w, "sleeve_b_done", !st.sleeve2); fillWire(a, c, w, here); });
                LinearLayout.LayoutParams p2 = a.lp(); p2.bottomMargin = a.dp(4); c.addView(b2, p2);
            }
            if (Wiring.OPEN.equals(kind)) a.label(c, "This is an open end, not a spare. Verify the required finish against the drawing.");
        }
        LinearLayout foot = a.row();
        List<String> spec = new ArrayList<>();
        if (!s(w, "note").isEmpty()) spec.add(s(w, "note"));
        TextView t = a.text(TextUtils.join(" · ", spec), 12, SUB, false);
        foot.addView(t, a.weight());
        Button more = a.button("⋮", () -> {}, false);
        more.setContentDescription("Connection actions "+designation(w));more.setOnClickListener(v->wireActions(a, w, ""));
        foot.addView(more, new LinearLayout.LayoutParams(a.dp(48), a.dp(48)));
        c.addView(foot);
    }

    /** Stores a mark and updates the same row object, so lists kept for search / paging stay current. */
    /** Marking is one tap with the undo strip; un-marking asks first (owner decision 20.10.2026). */
    static void mark(MainActivity a, ContentValues w, String field, boolean on) {
        mark(a,a.contactVersion,a.shownCabinetIdentity,w,field,on);
    }

    private static void mark(MainActivity a,int version,String identity,ContentValues w,String field,boolean on) {
        if (a.contactVersion!=version) { a.toast("The list changed. Check the contact again."); return; }
        long since=android.os.SystemClock.uptimeMillis()-a.contactMovedAt;
        if (a.contactMovedAt>=0 && since>=0 && since<WireByWireScreen.DOUBLE_TAP_MS) {
            a.toast("Double tap ignored. Only one contact was marked.");
            return;
        }
        if (on) { apply(a, w, field, true,identity); return; }
        a.confirm("Clear mark?", "Conductor " + designation(w) + ": this will clear the mark and record the change in the log.", "Clear mark",
                () -> { apply(a, w, field, false,identity); a.render(); });
    }

    private static void apply(MainActivity a, ContentValues w, String field, boolean on,String identity) {
        if (!DisplayedMark.save(a,w,field,on,identity)) return;
        w.put(field, on ? 1L : 0L);
        MontageScreen.showUndo(a);
        if ((a.hideCompleted && !"notes".equals(a.nodeWireFilter) && Db.state(w).complete()) || ("left".equals(a.nodeWireFilter) && a.displayedAttachments!=null
                && Db.remainingAt(w,a.displayedAttachments.getOrDefault(Db.id(w),0))==0)) {
            a.contactMovedAt=android.os.SystemClock.uptimeMillis();
            LinearLayout previous=a.content;
            a.handler.post(()->{
                if (a.isDestroyed() || a.isFinishing() || previous!=a.content) return;
                a.render();
                a.contactMovedAt=android.os.SystemClock.uptimeMillis();
            });
        }
        if (a.operationsLabel != null && a.displayedWires != null) {
            int remaining = 0, total = 0;
            for (ContentValues wire : a.displayedWires) {
                int ends = a.displayedAttachments.get(Db.id(wire));
                Wiring.State state = Db.state(wire);
                remaining += Db.remainingAt(wire, ends);
                total += Db.requiredAt(wire, ends);
            }
            a.operationsLabel.setText("Remaining: " + remaining + " of " + total + " operations");
            // the last operation of this connector / device: confirm it once
            if (on && remaining == 0 && total > 0) a.done("All listed tasks are complete.", a.device.isEmpty() ? "" : a.device);
        }
    }

    static void endRow(MainActivity a, LinearLayout c, ContentValues w, boolean isA, boolean isHere, List<String> here) {
        String point = s(w, isA ? "from_point" : "to_point");
        boolean real = Wiring.isRealPoint(point);
        boolean done = Db.b(w, isA ? "done_a" : "done_b");
        LinearLayout r = a.row();
        r.setPadding(a.dp(8), a.dp(6), a.dp(4), a.dp(6));
        r.setBackground(a.shape(isHere ? Theme.INFO_BG : Theme.ELEVATED, 10));
        LinearLayout info = a.col();
        info.addView(a.text((isA ? "From" : "To") + (isHere ? " · here" : ""), 14, SUB, true));
        TextView pt = a.text(real ? Db.endText(w,isA) : FieldRecords.freeEnd(w,isA), 16, INK, true);
        info.addView(pt);
        String equip = real ? equipName(a, point) : "";
        if (!equip.isEmpty()) info.addView(a.text(equip, 12, ACCENT, false));
        String term = s(w, isA ? "termin_a" : "termin_b"), place = s(w, isA ? "from_place" : "to_place");
        if (!term.isEmpty() || !place.isEmpty()) info.addView(a.text(term + (term.isEmpty() || place.isEmpty() ? "" : " · ") + place, 12, SUB, false));
        if (real && !isHere) info.setOnClickListener(v->{
            if (CabinetLinks.available(a)) CabinetLinks.openEnd(a,w,isA);
            else openContact(a,Wiring.normPos(point),Db.id(w));
        });
        r.addView(info, a.weight());
        if (real) {
            String identity=a.shownCabinetIdentity;
            int version=a.contactVersion;
            Button b = a.toggle(done ? "Connected" : (isA ? "From" : "To"), done, () -> {
                mark(a, version, identity, w, isA ? "done_a" : "done_b", !done);
                fillWire(a, c, w, here);
            }, R.drawable.ic_plug, R.drawable.ic_plug_on);
            b.setContentDescription((isA ? "From " : "To ") + endText(w, isA) + (done ? ": connected" : ": unconnected"));
            int height=a.dp(MoreScreen.gloves(a)?64:56);
            b.setMinHeight(height); b.setMinimumHeight(height);
            r.addView(MainActivity.fit(b), new LinearLayout.LayoutParams(a.dp(112), -2));
        }
        LinearLayout.LayoutParams p = a.lp(); p.bottomMargin = a.dp(6); c.addView(r, p);
    }

    static void editWire(MainActivity a, ContentValues old) {
        CorrectionForm form=new CorrectionForm(a,CorrectionForm.Kind.WIRE,old);
        LinearLayout f = a.form();
        EditText harness = a.field(f, "Harness", old == null ? "" : s(old, "harness"), false, false);
        EditText cable = a.field(f, "Cable ID (leave blank for a single wire)", old == null ? "" : s(old, "cable"), false, false);
        EditText core = a.field(f, "Wire or core ID (e.g. W109 or 1-C1)", old == null ? "" : s(old, "core"), false, false);
        EditText fpl = a.field(f, "From: location", old == null ? "" : s(old, "from_place"), false, false);
        EditText from = a.field(f, "From: device (e.g. K1)", old == null ? "" : s(old, "from_point"), false, false);
        EditText fp = a.field(f, "From: pin", old == null ? "" : s(old, "from_pin"), false, false);
        EditText ta = a.field(f, "From: termination", old == null ? "" : s(old, "termin_a"), false, false);
        EditText tpl = a.field(f, "To: location", old == null ? "" : s(old, "to_place"), false, false);
        EditText to = a.field(f, "To: device (e.g. X1)", old == null ? "" : s(old, "to_point"), false, false);
        EditText tp = a.field(f, "To: pin", old == null ? "" : s(old, "to_pin"), false, false);
        EditText tb = a.field(f, "To: termination", old == null ? "" : s(old, "termin_b"), false, false);
        EditText article = a.field(f, "Part number or supply document", old == null ? "" : s(old, "article"), false, false);
        EditText note = a.field(f, "Note", old == null ? "" : s(old, "note"), false, false);
        a.label(f, "Operation type");
        Spinner kind = new Spinner(a);
        kind.setAdapter(new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, Wiring.KIND_LABELS));
        if (old != null) kind.setSelection(Math.max(0, Arrays.asList(Wiring.KINDS).indexOf(s(old, "kind"))));
        f.addView(kind, a.lp()); a.space(f, 8);
        // a wire typed in by hand has no document behind it until one is named (audit 26.10.2026: it showed as checked)
        Spinner verify = MontageScreen.verifySpinner(a, f, old == null ? ImportModel.V_NOSRC : s(old, "verify"));
        if (old != null && !s(old, "source_file").isEmpty())
            a.label(f, "Source: " + s(old, "source_file") + ", line " + s(old, "source_row") + (s(old, "source_ref").isEmpty() ? "" : ", " + s(old, "source_ref")));
        AlertDialog.Builder bld = new AlertDialog.Builder(a).setTitle(old == null ? "New connection" : designation(old)).setView(a.scroll(f))
                .setNegativeButton("Cancel", null).setPositiveButton("Save", null);
        if (old != null) bld.setNeutralButton("Remove", (d, w) -> a.confirm("Remove connection?", designation(old) + "\nThis cannot be undone.", "Remove",
                () -> {
                    if (!MoreScreen.autoBackup(a, "before-delete-wire", true)) return;
                    if (form.apply(()->{
                        String why=a.db.deleteWire(a.cabinet,Db.id(old));
                        if (why!=null) throw new IllegalStateException(why);
                    })) a.render();
                }));
        AlertDialog dlg = bld.create();
        dlg.setOnShowListener(x -> dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                if (str(cable).isEmpty() && str(core).isEmpty()) throw new IllegalArgumentException("Enter a cable ID or a wire designation.");
                String k = Wiring.KINDS[kind.getSelectedItemPosition()];
                if (!Wiring.needsSleeve(k) && !Wiring.isRealPoint(str(from)) && !Wiring.isRealPoint(str(to)))
                    throw new IllegalArgumentException("Specify at least one endpoint.");
                ContentValues cv = new ContentValues();
                cv.put("harness", str(harness)); cv.put("cable", str(cable)); cv.put("core", str(core));
                cv.put("from_place", str(fpl)); cv.put("from_point", str(from)); cv.put("from_pin", str(fp)); cv.put("termin_a", str(ta));
                cv.put("to_place", str(tpl)); cv.put("to_point", str(to)); cv.put("to_pin", str(tp)); cv.put("termin_b", str(tb));
                cv.put("article", str(article)); cv.put("note", str(note));
                cv.put("kind", k); cv.put("verify", MontageScreen.verifyValue(verify));
                if (form.apply(()->{
                    if (old==null) a.db.addWire(a.cabinet,cv);
                    else a.db.editEngineering("wires",Db.id(old),cv);
                })) { dlg.dismiss(); a.render(); }
            } catch (IllegalArgumentException ex) { a.toast(ex.getMessage()); }
        }));
        form.show(dlg,f);
    }

    // ================================================================ equipment (passport position <-> connection table)

    /** Name of the equipment at a position as its package names it ("JH.K01.X1" -> "Реле промежуточное"), "" if none. */
    static String deviceName(MainActivity a, String position) { CabinetProfile r = CabinetWork.route(a.db, a.cabinet); return r == null ? "" : r.name(position); }
    static String deviceModel(MainActivity a, String position) { CabinetProfile r = CabinetWork.route(a.db, a.cabinet); return r == null ? "" : r.model(position); }
    /** The device or connector a pin belongs to (LA.A01.X10 -> LA.A01), the point itself without a package. */
    static String owner(MainActivity a, String position) { CabinetProfile r = CabinetWork.route(a.db, a.cabinet); return r == null ? Wiring.normPos(position).replace(" ", "") : r.owner(position); }

    static String equipName(MainActivity a, String position) {
        if (a.cabinet < 0) return "";
        if (a.equipNames == null) a.equipNames = new HashMap<>();
        String p = Wiring.normPos(position);
        String cached = a.equipNames.get(p);
        if (cached != null) return cached;
        Object[] hit = a.db.passportFor(a.cabinet, p);
        String name = deviceName(a, p);
        if (name.isEmpty()) name = hit == null ? "" : s((ContentValues) hit[0], "name");
        a.equipNames.put(p, name);
        return name;
    }

    /** {done, required} connection operations at an equipment position and its connectors. */
    static int[] endsAt(List<ContentValues> wires, String position) {
        int[] r = new int[2];
        List<String> pre = Collections.singletonList(position);
        for (ContentValues w : wires) {
            int ends = Db.endsIn(w, pre);
            if (ends == 0) continue;
            Wiring.State st = Db.state(w);
            if ((ends & 1) != 0 && st.needA) { r[1]++; if (st.doneA) r[0]++; }
            if ((ends & 2) != 0 && st.needB) { r[1]++; if (st.doneB) r[0]++; }
        }
        return r;
    }

    static void editOneSerial(MainActivity a, ContentValues item, int inst, Runnable after) {
        SerialEditor.open(a,item,inst,after);
    }
}
