package ru.electromontazh.lite;

import android.app.AlertDialog;
import android.content.ContentValues;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;

import static ru.electromontazh.lite.MainActivity.*;

/**
 * "Карта связей": the cabinet's link map on the owner's editable layout. View mode never moves anything;
 * edit mode changes only equipment_placements (journaled, undoable). Wires, BOM, passport and montage marks
 * are read here, never written.
 */
final class MapScreen {
    private MapScreen() {}

    static final String[][] FILTERS = {{"all", "All connections"}, {"open", "Not implemented"}, {"check", "Crickets required"}, {"pe", "PE screens"}};

    static void render(MainActivity a) {
        if (CabinetLinks.available(a) && !a.mapEdit) {
            if (!a.links.placement) { CabinetLinks.render(a); return; }
            a.btn(a.content,"› The linkages to the table",()->{a.links.placement=false;a.render();},false);
        }
        Equipment.Model m = Equipment.build(a.db, a.cabinet);
        Layout.Result L = Layout.resolve(a.db, a.cabinet, m);
        if (a.mapSelected != null && !L.placed.containsKey(a.mapSelected)) a.mapSelected = null;
        Layout.Panel focus = L.panels.get(a.mapPanel);
        if (focus == null || !focus.drawn()) a.mapPanel = ""; // «Показать на панели» for a zone without a view: the whole cabinet
        a.title(a.content, "Layout");
        // the 3D model of the whole cabinet lives next to the 2D map: both answer «где это в шкафу»
        if (CabinetModelRepository.available(a)) a.btn(a.content, "3D cabinet model ›", () -> CabinetScreen.open(a), false);
        a.space(a.content, 6);
        // Editing is entered from the «Инженер» menu only; here it can just be finished.
        if (a.mapEdit) {
            a.btn(a.content, "Finish the layout", () -> { a.mapEdit = false; a.render(); }, true);
            LinearLayout r = a.row(); r.addView(a.badge("THE COMPONENT'S EDITION REFERENCE", WARN, WARN_BG)); a.content.addView(r);
            a.label(a.content, "Long press on the instrument and drag it to another panel or inside the panel. Only the position on the map is changed: the wires, composition and installation marks are not changed.");
            LinearLayout tools = a.row();
            a.rowButton(tools, ", Cancel", () -> { String x = Layout.undo(a.db, a.cabinet); a.toast(x == null ? "Nothing to cancel." : "Cancelled: " + x); a.render(); }, false);
            a.rowButton(tools, ", return", () -> { String x = Layout.redo(a.db, a.cabinet); a.toast(x == null ? "Nothing to return." : "Returned: " + x); a.render(); }, false);
            a.content.addView(tools);
        } else a.label(a.content, (m.handbook ? "Panels - 3D types of cabinet, instruments on a scale. " : "Conditional diagram, not a mounting drawing. ")
                + "Touch the instrument — its connection to the number of wires; touch the line — the list of wires. One finger — a shift, two — scale, two touch — write.");
        a.space(a.content, 6);
        a.content.addView(a.chips(FILTERS, a.mapFilter, k -> { a.mapFilter = k; a.render(); }));
        List<String[]> panels = new ArrayList<>();
        panels.add(new String[]{"", "All panels"});
        for (Layout.Panel p : L.panels.values()) if (p.drawn()) panels.add(new String[]{p.key, p.title});
        a.content.addView(a.chips(panels.toArray(new String[0][]), a.mapPanel, k -> { a.mapPanel = k; a.mapMatrix[8] = 0; a.render(); }));
        LinearLayout find = a.row();
        EditText query = new EditText(a); query.setSingleLine(true); query.setHint("Find: code, name, cable or label");
        query.setTextColor(INK); query.setHintTextColor(Theme.HINT); query.setText(a.mapSearch);
        find.addView(query, new LinearLayout.LayoutParams(0, a.dp(52), 1));
        a.rowButton(find, "Find", () -> {
            a.mapSearch = query.getText().toString().trim();
            String hit = search(a, m, a.mapSearch);
            if (hit == null) a.toast("Not found: " + a.mapSearch); else { a.mapSelected = hit; a.mapPanel = ""; a.render(); }
        }, false);
        a.content.addView(find, a.lp());
        a.space(a.content, 6);

        LinearLayout info = a.col();
        SchemeViews.CabinetMapView map = new SchemeViews.CabinetMapView(a, m, L, a.mapMatrix, new SchemeViews.MapListener() {
            @Override public void onSelect(String device) { a.mapSelected = device; card(a, info, m, L, device); }
            @Override public void onMove(String device, Layout.Panel panel, float cx, float cy, float w, float h) {
                float[] n = Layout.normalize(panel, cx, cy, w, h);
                ContentValues v = new ContentValues();
                v.put("panel_key", panel.key); v.put("x", n[0]); v.put("y", n[1]);
                Layout.Placed p = L.placed.get(device);
                if (!Layout.CONFIRMED.equals(p.status) || !panel.key.equals(p.panel)) v.put("source", Layout.UNPLACED.equals(panel.key) ? Layout.OWNER_UNPLACED : Layout.MANUAL);
                if (Layout.UNPLACED.equals(panel.key)) { v.put("panel_key", ""); v.put("x", -1); v.put("y", -1); }
                Layout.save(a.db, a.cabinet, device, v, "move");
                a.mapSelected = device; a.render();
            }
            @Override public void onEdge(Equipment.Edge edge) { a.mapSelected = null; edgeCard(a, info, edge); }
            @Override public void onRefuse(String message) { a.toast(message); }
        });
        map.edit = a.mapEdit; map.filter = a.mapFilter; map.focusPanel = a.mapPanel.isEmpty() ? null : a.mapPanel; map.select(a.mapSelected);
        android.util.DisplayMetrics dm = a.getResources().getDisplayMetrics();
        // Wide landscape screens: map and its side column next to each other, so the page never has to be scrolled
        // by dragging on the map (the map keeps one-finger pan). Phones: the map leaves room above and below to scroll.
        boolean wide = a.rail() && dm.widthPixels > dm.heightPixels;
        int height = wide ? (int) (dm.heightPixels * 0.66f) : Math.min((int) (dm.heightPixels * 0.6f), Math.max(a.dp(300), (int) ((dm.widthPixels - a.dp(24)) * map.aspect())));
        map.setBackground(a.outlined(Theme.BG, a.mapEdit ? Theme.STEEL : Theme.TRACK, 12));
        LinearLayout side = a.content;
        if (wide) {
            LinearLayout pane = a.row(); pane.setGravity(android.view.Gravity.TOP);
            pane.addView(map, new LinearLayout.LayoutParams(0, height, 3));
            android.widget.ScrollView column = new android.widget.ScrollView(a);
            side = a.col(); side.setPadding(a.dp(12), 0, 0, 0); column.addView(side);
            pane.addView(column, new LinearLayout.LayoutParams(0, height, 2));
            a.content.addView(pane, a.lp());
        } else { a.content.addView(map, new LinearLayout.LayoutParams(-1, height)); a.space(a.content, 8); }
        android.widget.Button all = a.toggle("Overview of all linkages", a.mapShowAll, () -> {});
        map.showAll = a.mapShowAll;
        all.setOnClickListener(v -> { a.mapShowAll = !a.mapShowAll; a.mapSelected = null; a.render(); });
        side.addView(all, a.lp());
        a.space(side, 8);
        side.addView(info, a.lp());
        card(a, info, m, L, a.mapSelected);

        if (m.handbook) offMap(a, side, m, L);
        else {
            a.caption(side, "Not available · " + L.unplaced.size());
            if (L.unplaced.isEmpty()) a.label(side, "All devices assigned to panels.");
        }
        if (!m.handbook) for (String d : L.unplaced) {
            Layout.Placed p = L.placed.get(d);
            String name = WiresScreen.equipName(a, d);
            int[] ends = m.ends.get(d);
            String why = Layout.statusText(p.status) + (ends != null && ends[1] > 0 ? " · in the table of connections" : " · only in the composition, no wires");
            a.btn(side, d + (name.isEmpty() ? "" : " · " + name) + "\n" + why, () -> { a.mapSelected = d; a.render(); }, d.equals(a.mapSelected));
        }
        if (!L.conflicts.isEmpty()) {
            a.caption(side, "No object-to-describe · " + L.conflicts.size());
            a.label(side, "The saved space refers to an object that is not currently in the cabinet data (named or removed at import) or to a non-existent panel. The reference is not applied or removed by itself.");
            for (ContentValues c : L.conflicts) {
                String key = Db.s(c, "object_key");
                LinearLayout row = a.card(side);
                row.addView(a.text(key + " → " + Db.s(c, "panel_key"), 15, INK, true));
                if (a.mapEdit) a.btn(row, "Remove Link", () -> a.confirm("Remove Link?", key + ": saved space will be removed (can be cancelled)).", "Remove",
                        () -> { Layout.clear(a.db, a.cabinet, key, "conflict"); a.render(); }), false);
            }
        }
        if (a.mapEdit) {
            a.caption(side, "Full control cabinet set-up");
            List<ContentValues> others = new ArrayList<>();
            ContentValues me = a.db.one("cabinets", a.cabinet);
            for (ContentValues c : a.db.cabinets())
                if (Db.id(c) != a.cabinet && Db.s(c, "type_code").equals(Db.s(me, "type_code")) && !Layout.rows(a.db, Db.id(c)).isEmpty()) others.add(c);
            for (ContentValues c : others)
                a.btn(side, "Copy the layout from «" + Db.s(c, "name") + " · " + Db.s(c, "serial") + "»", () -> a.confirm("Copy the layout?",
                        "The layout of this cabinet will be replaced by the layout of the selected copy. The wires and marks remain unchanged. Action can be cancelled.", "Copy",
                        () -> { if (!MoreScreen.autoBackup(a, "layout-copy", true)) return; a.toast("Splitting of sites: " + Layout.copyFrom(a.db, Db.id(c), a.cabinet)); a.render(); }), false);
            a.btn(side, "Reset the cabinet space…", () -> a.confirm("Reset?",
                    "All the manual parts of this cabinet will return to automatic. A backup copy will be made before the drop; the action can be cancelled. The wires and marks remain unchanged.", "Drop",
                    () -> { if (!MoreScreen.autoBackup(a, "layout-reset", true)) return; Layout.reset(a.db, a.cabinet); a.render(); }), false);
        }
        a.space(side, 8);
        side.addView(a.text("Symbols: the mark \"perfect/total\" on the counter-mechanism — wire between it and the chosen one, green — all complete; stripes at the bottom — its marked ends; lock — instrument secured; "
                + (m.handbook ? "point frames - possible locations of instrument to be checked." : "\"Not located\" point frame — unknown.")
                + " Line - the link between the instruments in a straight line: neither the track of the harness nor the length of the wire.", 12, SUB, false));
    }

    /** A type with a model: devices with no place on the drawn panels, in two honest groups instead of a grid. */
    private static void offMap(MainActivity a, LinearLayout side, Equipment.Model m, Layout.Result L) {
        List<String> check = new ArrayList<>(), absent = new ArrayList<>();
        for (String d : L.offMap) (L.placed.get(d).inModel ? check : absent).add(d);
        a.caption(side, "Check the location · " + check.size());
        if (check.isEmpty()) a.label(side, "All 3D models are on panels.");
        for (String d : check) offMapButton(a, side, m, L, d, L.placed.get(d).check);
        a.caption(side, "Not in the model · " + absent.size());
        if (absent.isEmpty()) a.label(side, "All instruments found in 3D cabinet models.");
        for (String d : absent) {
            Layout.Placed p = L.placed.get(d);
            String zone = Layout.UNPLACED.equals(p.panel) ? "" : L.panels.get(p.panel).title + " · ";
            offMapButton(a, side, m, L, d, zone + Layout.statusText(p.status));
        }
    }

    private static void offMapButton(MainActivity a, LinearLayout side, Equipment.Model m, Layout.Result L, String d, String why) {
        String name = WiresScreen.equipName(a, d);
        int[] ends = m.ends.get(d);
        why += ends != null && ends[1] > 0 ? " · of the table: " + ends[1] : " · no wires";
        a.btn(side, d + (name.isEmpty() ? "" : " · " + name) + "\n" + why, () -> { a.mapSelected = d; a.render(); }, d.equals(a.mapSelected));
    }

    private static void card(MainActivity a, LinearLayout box, Equipment.Model m, Layout.Result L, String device) {
        box.removeAllViews();
        if (device == null) {
            a.label(box, "Apparatus: " + L.placed.size() + (m.handbook ? " · on board panels: " + (L.placed.size() - L.offMap.size()) + " · outside the map: " + L.offMap.size()
                    : " · not available: " + L.unplaced.size()) + " · › A bunch of connections ›: " + m.edges.size());
            return;
        }
        Layout.Placed p = L.placed.get(device);
        LinearLayout c = a.card(box);
        String name = WiresScreen.equipName(a, device);
        c.addView(a.text(device + (name.isEmpty() ? "" : " · " + name), 17, INK, true));
        if (!p.label.equals(Equipment.shortName(device))) a.label(c, "Signature on map: " + p.label + " (the designation in the diagram does not change)");
        a.label(c, "Place: " + L.panels.get(p.panel).title + " · " + Layout.statusText(p.status) + (p.locked ? " · fixed" : "")
                + (m.handbook && p.box.isEmpty() ? " · no map shown" : ""));
        if (!p.conflict.isEmpty()) c.addView(a.text("Sources are scattered (" + p.conflict + "): instrument not confirmed - see conflict register", 13, WARN, false));
        if (!p.check.isEmpty()) c.addView(a.text("Check: " + p.check + (p.ghosts.isEmpty() ? "" : " — possible locations surrounded by a dot"), 13, WARN, false));
        if (!p.note.isEmpty()) a.label(c, "Note: " + p.note);
        int[] ends = m.ends.get(device);
        if (ends != null && ends[1] > 0) a.label(c, "Ends noted: " + ends[0] + " of " + ends[1]);
        List<String> overlap = Layout.overlaps(L, device);
        if (!overlap.isEmpty()) c.addView(a.text("Covered on map with: " + android.text.TextUtils.join(", ", overlap) + " (it's permissible if you stand next to me)", 12, WARN, false));
        List<Equipment.Edge> edges = m.edgesOf(device);
        edges.sort((x, y) -> y.wires - x.wires);
        for (Equipment.Edge e : edges) {
            String other = e.a.equals(device) ? e.b : e.a;
            a.btn(c, "↔ " + other + " · wire " + e.wires + (e.done == e.wires ? " · ✓ all implemented" : " · implemented " + e.done) + " ›", () -> edgeCard(a, box, e), false);
        }
        a.btn(c, "Open " + device + " ›", () -> MontageScreen.openFromList(a, device), true);
        if (a.mapEdit) editActions(a, c, L, p);
    }

    private static void editActions(MainActivity a, LinearLayout c, Layout.Result L, Layout.Placed p) {
        String d = p.device;
        a.caption(c, "Compilation (map only))");
        a.btn(c, "Set the panel…", () -> {
            List<Layout.Panel> list = new ArrayList<>();
            for (Layout.Panel x : L.panels.values()) if (!Layout.UNPLACED.equals(x.key) && x.drawn()) list.add(x);
            String[] titles = new String[list.size()];
            for (int i = 0; i < titles.length; i++) titles[i] = list.get(i).title;
            a.sheet(new AlertDialog.Builder(a).setTitle("Panel for " + d).setItems(titles, (dlg, i) -> save(a, d, "panel",
                    "panel_key", list.get(i).key, "x", 0.5, "y", 0.5, "source", Layout.MANUAL)).setNegativeButton("Cancel", null));
        }, false);
        if (!Layout.UNPLACED.equals(p.panel)) {
            if (p.locked) a.label(c, "Locked: Movement and rotation off until unlock.");
            else if (!p.box.isEmpty()) {
                Layout.Panel panel = L.panels.get(p.panel);
                LinearLayout arrows = a.row();
                for (String[] s : new String[][]{{"←", "-1", "0"}, {"→", "1", "0"}, {"↑", "0", "-1"}, {"↓", "0", "1"}})
                    a.rowButton(arrows, s[0], () -> {
                        float cx = p.box.centerX() + Integer.parseInt(s[1]) * Layout.SNAP * panel.inner.width();
                        float cy = p.box.centerY() + Integer.parseInt(s[2]) * Layout.SNAP * panel.inner.height();
                        float[] n = Layout.normalize(panel, cx, cy, p.box.width(), p.box.height());
                        save(a, d, "move", "panel_key", p.panel, "x", (double) n[0], "y", (double) n[1], "source", Layout.CONFIRMED.equals(p.status) ? Layout.CONFIRMED : Layout.MANUAL);
                    }, false);
                c.addView(arrows);
                LinearLayout row = a.row();
                a.rowButton(row, "Turn 90°", () -> save(a, d, "rotate", "panel_key", p.panel, "rotation", (p.rotation + 90) % 360, "source", own(p)), false);
                a.rowButton(row, "Badge -", () -> save(a, d, "scale", "panel_key", p.panel, "icon_scale", (double) Math.max(0.6f, p.scale - 0.2f), "source", own(p)), false);
                a.rowButton(row, "Badge +", () -> save(a, d, "scale", "panel_key", p.panel, "icon_scale", (double) Math.min(2f, p.scale + 0.2f), "source", own(p)), false);
                c.addView(row);
            }
            a.btn(c, p.locked ? "Unlock" : "Secure on panel", () -> save(a, d, p.locked ? "unlock" : "lock",
                    "panel_key", p.panel, "locked", p.locked ? 0 : 1, "source", own(p)), false);
            if (!Layout.CONFIRMED.equals(p.status)) a.btn(c, "Confirm Place (owner))", () -> save(a, d, "confirm", "panel_key", p.panel, "source", Layout.CONFIRMED), false);
            a.btn(c, "Return to \"Not Available»", () -> save(a, d, "unplace", "panel_key", "", "x", -1.0, "y", -1.0, "locked", 0, "source", Layout.OWNER_UNPLACED), false);
        }
        a.btn(c, "The signature on the map…", () -> text(a, "Signature for " + d, p.label, v -> save(a, d, "label", "display_name", v.equals(Equipment.shortName(d)) ? "" : v)), false);
        a.btn(c, "Note…", () -> text(a, "Note to " + d, p.note, v -> save(a, d, "note", "note", v)), false);
        if (Layout.MANUAL.equals(p.status) || Layout.CONFIRMED.equals(p.status) || Layout.OWNER_UNPLACED.equals(p.status))
            a.btn(c, "Disable (automatically))", () -> { Layout.clear(a.db, a.cabinet, d, "auto"); a.render(); }, false);
    }

    /** First device whose code, name or map label matches; otherwise a device at an end of a wire with that cable/core mark. */
    static String search(MainActivity a, Equipment.Model m, String query) {
        String q = Wiring.upper(query).replace(" ", "");
        if (q.isEmpty()) return null;
        List<String> devices = new ArrayList<>(m.ends.keySet());
        devices.sort(Wiring::natCompare);
        for (String d : devices) if (Wiring.upper(d).replace(" ", "").contains(q)) return d;
        for (String d : devices) if (Wiring.upper(WiresScreen.equipName(a, d)).replace(" ", "").contains(q)) return d;
        for (ContentValues w : a.db.wires(a.cabinet)) {
            if (!Wiring.upper(Db.s(w, "cable") + "|" + Db.s(w, "core")).replace(" ", "").contains(q)) continue;
            String d = Equipment.key(CabinetWork.route(a.db, a.cabinet), Db.s(w, "from_point"));
            if (d == null) d = Equipment.key(CabinetWork.route(a.db, a.cabinet), Db.s(w, "to_point"));
            if (d != null) return d;
        }
        return null;
    }

    /** Keeps "confirmed" when only the look changes; any owner edit otherwise makes the place "manual". */
    private static String own(Layout.Placed p) { return Layout.CONFIRMED.equals(p.status) ? Layout.CONFIRMED : Layout.MANUAL; }

    private static void save(MainActivity a, String device, String action, Object... kv) {
        ContentValues v = new ContentValues();
        for (int i = 0; i < kv.length; i += 2) {
            Object x = kv[i + 1];
            if (x instanceof String) v.put((String) kv[i], (String) x);
            else if (x instanceof Integer) v.put((String) kv[i], (Integer) x);
            else v.put((String) kv[i], ((Number) x).doubleValue());
        }
        Layout.save(a.db, a.cabinet, device, v, action);
        a.mapSelected = device; a.render();
    }

    private static void text(MainActivity a, String title, String value, java.util.function.Consumer<String> done) {
        EditText f = new EditText(a); f.setText(value); f.setSingleLine(true); f.setInputType(InputType.TYPE_CLASS_TEXT);
        a.sheet(new AlertDialog.Builder(a).setTitle(title).setView(f).setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (dlg, w) -> done.accept(f.getText().toString().trim())));
    }

    /** One bundle: every physical conductor once, both ends with their own state, link to the source row. */
    static void edgeCard(MainActivity a, LinearLayout box, Equipment.Edge e) {
        box.removeAllViews();
        LinearLayout c = a.card(box);
        c.addView(a.text(e.a + " ↔ " + e.b, 17, INK, true));
        a.label(c, "Wire: " + e.wires + " · fully implemented: " + e.done + " of " + e.wires
                + (e.pe > 0 ? " · PE: " + e.pe : "") + (e.screen > 0 ? " · screens: " + e.screen : "") + (e.check > 0 ? " · require verification: " + e.check : ""));
        a.label(c, "Line in diagram - the link between instruments in a straight line: neither the track of the harness nor the length of the wire.");
        List<ContentValues> rows = new ArrayList<>();
        for (Long id : e.ids) { ContentValues w = a.db.one("wires", id); if (w != null) rows.add(w); }
        rows.sort((x, y) -> Wiring.natCompare(WiresScreen.endText(x, true), WiresScreen.endText(y, true)));
        for (ContentValues w : rows) {
            Wiring.State st = Db.state(w);
            String mark = Db.s(w, "core").isEmpty() ? Db.s(w, "cable") : Db.s(w, "core");
            String term = (Db.s(w, "termin_a") + " / " + Db.s(w, "termin_b")).trim();
            LinearLayout r = a.card(c);
            r.addView(a.text((mark.isEmpty() ? "without marking" : mark), 15, INK, true));
            r.addView(a.text("A " + (st.needA ? st.doneA ? "✓" : "○" : "—") + " " + WiresScreen.endText(w, true)
                    + "   B " + (st.needB ? st.doneB ? "✓" : "○" : "—") + " " + WiresScreen.endText(w, false), 14, INK, false));
            String src = Db.s(w, "source_ref");
            a.label(r, (term.equals("/") ? "" : "Termination: " + term + " · ") + (src.isEmpty() ? "" : "Source: " + src) + ("ok".equals(Db.s(w, "verify")) ? "" : " · requires verification"));
            String dev = Wiring.normPos(Db.s(w, "from_point"));
            long id = Db.id(w);
            a.btn(r, "Go to connection ›", () -> WiresScreen.openContact(a, dev.isEmpty() ? e.a : dev, id), false);
        }
    }
}
