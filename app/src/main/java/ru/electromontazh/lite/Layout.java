package ru.electromontazh.lite;

import android.content.ContentValues;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.RectF;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Owner-editable physical layout of the link map: which panel/surface each device is drawn on and where.
 * Stored per cabinet instance in equipment_placements; the electrical data (wires, parts, marks) is never read
 * for writing here. Resolution order: owner's placement > exact BOM/assembly link > the package's zone > «Не размещено».
 */
final class Layout {
    private Layout() {}

    static final String UNPLACED = "unplaced";
    static final String MANUAL = "manual", CONFIRMED = "confirmed", BOM = "bom", RULE = "rule", UNKNOWN = "unknown", OWNER_UNPLACED = "owner_unplaced", STEP = "step";
    /** A table a test stands in for the model's step_places.csv; empty — the model's own. Device → {panel, x, y, w, h}, w, h —
     *  box size in panel fractions, "" in an older table; below the owner's rows. */
    static Map<String, String[]> stepPlaces = new java.util.HashMap<>();

    /** A cabinet the type's model fits (its variant) has the model's STEP places; a variant package's instance only its own (maybe none). */
    static Map<String, String[]> stepPlaces(Db db, long cabinet) {
        ContentValues c = db.one("cabinets", cabinet);
        TypeModel tm = TypeModel.of(db, cabinet);
        if (tm != null && tm.fits(c)) return stepPlaces.isEmpty() ? tm.stepPlaces() : stepPlaces;
        return parseStepPlaces(Db.s(c, "step_places"));
    }

    /** Asset rows device,panel,x,y,step_product[,w,h]; malformed rows are skipped, the header is not a device; a bad size is just dropped. */
    static Map<String, String[]> parseStepPlaces(String csv) {
        Map<String, String[]> out = new java.util.HashMap<>();
        for (List<String> row : Csv.parse(csv)) {
            if (row.size() < 4 || "device".equals(row.get(0))) continue;
            try {
                float x = Float.parseFloat(row.get(2)), y = Float.parseFloat(row.get(3));
                if (!(x >= 0 && x <= 1 && y >= 0 && y <= 1)) continue; // also rejects NaN, which no comparison catches
                String w = "", h = "";
                if (row.size() >= 7) try {
                    float fw = Float.parseFloat(row.get(5)), fh = Float.parseFloat(row.get(6));
                    if (fw > 0 && fw <= 1 && fh > 0 && fh <= 1) { w = row.get(5); h = row.get(6); }
                } catch (NumberFormatException ignored) { }
                // 8th column: why a group place (a relay row, a terminal strip) still needs checking; "" for an exact place
                // a repeated device keeps its first row: a later duplicate must not silently move it
                out.putIfAbsent(row.get(0), new String[]{row.get(1), row.get(2), row.get(3), w, h, row.size() >= 8 ? row.get(7).trim() : ""});
            } catch (NumberFormatException ignored) { }
        }
        return out;
    }

    /** One row of object_nodes.csv: a cabinet object and one node of the whole-cabinet model (a group or candidates give several). */
    static final class ObjectNode {
        String object, node, panel, status, note, conflict = "";
        float px = -1, py = -1;
        boolean check() { return !"STEP".equals(status); }
    }

    /** A table a test stands in for the model's object_nodes.csv (tools/model/object_nodes.py); empty — the model's own. */
    static Map<String, List<ObjectNode>> objectNodes = new java.util.HashMap<>();

    /** A table a test stands in for the model's routes.csv: {@link #routeKey} → route points {panel, u, v} along the STEP
     *  harnesses (tools/model/routes.py); empty — the model's own. */
    static Map<String, List<String[]>> routes = new java.util.HashMap<>();

    private static Map<String, List<String[]>> routes(Result r) { return !routes.isEmpty() || r.scheme == null ? routes : r.scheme.routes(); }

    private static Map<String, List<ObjectNode>> objectNodes(Result r) { return !objectNodes.isEmpty() || r.scheme == null ? objectNodes : r.scheme.objectNodes(); }

    /** Rows harness,from,to,"panel:u:v panel:u:v …"; a bad point (no panel, not a finite fraction near 0…1) drops the whole route: better none than a wrong one. */
    static Map<String, List<String[]>> parseRoutes(String csv) {
        Map<String, List<String[]>> out = new java.util.HashMap<>();
        for (List<String> row : Csv.parse(csv)) {
            if (row.size() < 4 || "harness".equals(row.get(0))) continue;
            List<String[]> pts = new ArrayList<>();
            for (String t : row.get(3).trim().split("\\s+")) {
                String[] p = t.split(":");
                try {
                    if (p.length != 3 || p[0].isEmpty() || !fraction(Float.parseFloat(p[1])) || !fraction(Float.parseFloat(p[2]))) { pts = null; break; }
                } catch (NumberFormatException e) { pts = null; break; }
                pts.add(p);
            }
            if (pts != null && pts.size() >= 2) out.put(routeKey(row.get(0), row.get(1), row.get(2)), pts);
        }
        return out;
    }

    /** routes.py keeps a route point within 5 % outside its panel (a harness along the edge). */
    private static boolean fraction(float v) { return Float.isFinite(v) && v >= -0.1f && v <= 1.1f; }

    /** One key for both wire tables: harness without dots (24.9.20C.001 = 249.20C.001, Cyrillic А/В/С as Latin), ends as {@link Wiring#normPos} (-DC.K01 = DC.K01). */
    static String routeKey(String harness, String from, String to) {
        String h = Wiring.upper(harness).replace('А', 'A').replace('В', 'B').replace('С', 'C').replace('Е', 'E').replaceAll("[^0-9A-Z]", "");
        return h + "|" + Wiring.normPos(from).replace(" ", "") + "|" + Wiring.normPos(to).replace(" ", "");
    }

    /** Wires of one bundle that share a route: the drawn line, where it jumps between panels, what runs in it. */
    static final class Trace {
        /** World points: from one device's box, along the harness, to the other's; empty when one device is off the map. */
        final List<android.graphics.PointF> points = new ArrayList<>();
        /** Segment i (points i → i+1) crosses from one panel to another: drawn as a jump, not as wire on a panel. */
        final Set<Integer> jumps = new HashSet<>();
        /** false — no route in the model (no harness geometry, ambiguous place): drawn dashed, «трасса не определена». */
        boolean known;
        int wires, done;
        final List<String> cores = new ArrayList<>();
    }

    /** Groups the wires of every bundle by their route; the map draws these instead of straight lines. */
    static void traces(Result r, List<ContentValues> wires) {
        Map<String, Trace> byRoute = new LinkedHashMap<>();
        for (ContentValues w : wires) {
            String fa = Db.s(w, "from_point").trim(), fb = Db.s(w, "to_point").trim(), a = Equipment.key(r.route, fa), b = Equipment.key(r.route, fb);
            if (a == null || b == null || a.equals(b) || !r.placed.containsKey(a) || !r.placed.containsKey(b)) continue;
            String h = Db.s(w, "harness"), edge = a.compareTo(b) < 0 ? a + "|" + b : b + "|" + a;
            List<String[]> pts = routes(r).get(routeKey(h, fa, fb));
            boolean back = false;
            if (pts == null) { pts = routes(r).get(routeKey(h, fb, fa)); back = pts != null; }
            String id = edge + "|" + (pts == null ? "" : back ? routeKey(h, fb, fa) : routeKey(h, fa, fb));
            Trace t = byRoute.get(id);
            if (t == null) {
                byRoute.put(id, t = new Trace());
                r.traces.computeIfAbsent(edge, k -> new ArrayList<>()).add(t);
                Placed start = r.placed.get(back ? b : a), end = r.placed.get(back ? a : b);
                if (!start.box.isEmpty() && !end.box.isEmpty()) {
                    List<String> on = new ArrayList<>();
                    t.points.add(new android.graphics.PointF(start.box.centerX(), start.box.centerY())); on.add(start.panel);
                    boolean whole = pts != null;
                    if (pts != null) for (String[] p : pts) {
                        Panel panel = r.panels.get(p[0]);
                        if (panel == null || !panel.drawn()) { whole = false; break; } // a piece off the map: never a solid line across it
                        t.points.add(new android.graphics.PointF(panel.inner.left + Float.parseFloat(p[1]) * panel.inner.width(),
                                panel.inner.top + Float.parseFloat(p[2]) * panel.inner.height()));
                        on.add(p[0]);
                    }
                    if (!whole) while (t.points.size() > 1) { t.points.remove(1); on.remove(1); }
                    t.points.add(new android.graphics.PointF(end.box.centerX(), end.box.centerY())); on.add(end.panel);
                    for (int i = 0; i + 1 < on.size(); i++) if (!on.get(i).equals(on.get(i + 1))) t.jumps.add(i);
                    t.known = whole;
                }
            }
            t.wires++;
            if (Db.state(w).complete()) t.done++;
            String mark = Db.s(w, "core").isEmpty() ? Db.s(w, "cable") : Db.s(w, "core");
            if (!mark.isEmpty()) t.cores.add(mark);
        }
    }

    /** Columns are found by the header (object,node,panel,px,py,…,status,note); rows without an object are skipped. */
    static Map<String, List<ObjectNode>> parseObjectNodes(String csv) {
        Map<String, List<ObjectNode>> out = new LinkedHashMap<>();
        List<String> head = null;
        for (List<String> row : Csv.parse(csv)) {
            if (head == null) { head = row; continue; }
            ObjectNode n = new ObjectNode();
            n.object = cell(row, head, "object"); n.node = cell(row, head, "node"); n.panel = cell(row, head, "panel");
            n.status = cell(row, head, "status"); n.note = cell(row, head, "note"); n.conflict = cell(row, head, "conflict");
            if (n.object.isEmpty()) continue;
            try {
                float x = Float.parseFloat(cell(row, head, "px")), y = Float.parseFloat(cell(row, head, "py"));
                if (x >= 0 && x <= 1 && y >= 0 && y <= 1) { n.px = x; n.py = y; }
            } catch (NumberFormatException ignored) { }
            out.computeIfAbsent(n.object, k -> new ArrayList<>()).add(n);
        }
        return out;
    }

    private static String cell(List<String> row, List<String> head, String name) {
        int i = head.indexOf(name);
        return i >= 0 && i < row.size() ? row.get(i).trim() : "";
    }
    /** Grid step of a dropped or nudged device, in panel fractions. */
    static final float SNAP = 0.025f;

    static final class Panel {
        final String key, title;
        final RectF frame, inner;
        /** How the panel is seen; the drawing's path in the type package (tools/model/panel_underlays.py), null without one. */
        String hint = "", underlay;
        /** The drawing itself (model.json panels drawing), null without one. */
        byte[] drawing;
        Panel(String key, String title, float l, float t, float r, float b) {
            this.key = key; this.title = title; frame = new RectF(l, t, r, b); inner = new RectF(l + 8, t + 28, r - 8, b - 6);
        }
        /** A type with a model: world units are millimetres of the panel, the frame is the panel itself (its title is drawn above it). */
        Panel(String key, String title, String hint, float l, float t, float w, float h) {
            this.key = key; this.title = title; this.hint = hint; frame = new RectF(l, t, l + w, t + h); inner = new RectF(frame);
        }
        /** Drawn on the map; a zone of the model without a view (door, ground, inside, «Не размещено») has an empty frame. */
        boolean drawn() { return !frame.isEmpty(); }
    }

    static final class Placed {
        String device, panel, status, label, note = "";
        int rotation;
        float scale = 1, x = -1, y = -1, w = -1, h = -1;
        boolean locked;
        /** The object has rows in the model's object_nodes.csv; check — why its place needs checking ("" when nothing). */
        boolean inModel;
        String check = "";
        /** Ids in docs/engineering/CONFLICT_REGISTER.md: the sources disagree on what this device is (not where it is). */
        String conflict = "";
        /** Candidate places of an off-map object (identical relays, breakers), world coordinates. */
        final List<RectF> ghosts = new ArrayList<>();
        /** Box in map world coordinates. */
        final RectF box = new RectF();
    }

    static final class Result {
        final Map<String, Panel> panels = new LinkedHashMap<>();
        CabinetProfile route;
        final Map<String, Placed> placed = new LinkedHashMap<>();
        /** Devices in the «Не размещено» tray, natural order. */
        final List<String> unplaced = new ArrayList<>();
        /** A type with a model: devices not drawn on the map (no STEP or owner point on a drawn panel), natural order; never a grid. */
        final List<String> offMap = new ArrayList<>();
        /** A type with a model: bundle key (Equipment edge "a|b") → its wires grouped by route through the harnesses; filled by {@link #traces}. */
        final Map<String, List<Trace>> traces = new java.util.HashMap<>();
        /** The cabinet is of the model's subtype (TypeModel.fits): drawings, object_nodes and routes apply. */
        /** The type's model: its routes and object nodes. */
        TypeModel scheme;
        boolean model;
        /** Saved placements whose object is no longer in the data, or whose panel does not exist: kept, not applied. */
        final List<ContentValues> conflicts = new ArrayList<>();
        float worldW = 1000, worldH;
        Panel panelAt(float x, float y) {
            for (Panel p : panels.values()) if (p.frame.contains(x, y)) return p;
            return null;
        }
    }

    /** Surfaces of the cabinet: the panels of the type's model (model.json, millimetres); other types: root assemblies of their own data. */
    static Map<String, Panel> panels(Equipment.Model m) {
        Map<String, Panel> out = new LinkedHashMap<>();
        if (m.handbook) {
            for (TypeModel.Panel p : m.model.panels) mm(out, p.key, p.title, p.hint, p.l, p.t, p.w, p.h);
            mm(out, UNPLACED, "Not located · requires accommodation", "", 0, 0, 0, 0);
        } else {
            int i = 0;
            for (Equipment.Zone z : m.zones.values()) {
                if (Equipment.INSIDE.equals(z.key)) continue;
                float x = (i % 2) * 520, y = (i / 2) * 300;
                add(out, z.key, z.title, x, y, x + 480, y + 260);
                i++;
            }
            float y = ((i + 1) / 2) * 300f;
            add(out, Equipment.INSIDE, "Other surfaces", 0, y, 1000, y + 200);
            add(out, UNPLACED, "Not located · requires accommodation", 0, y + 230, 1000, y + 380);
        }
        return out;
    }

    private static void mm(Map<String, Panel> out, String key, String title, String hint, float l, float t, float w, float h) {
        out.put(key, new Panel(key, title, hint, l, t, w, h));
    }

    private static void add(Map<String, Panel> out, String key, String title, float l, float t, float r, float b) {
        out.put(key, new Panel(key, title, l, t, r, b));
    }

    static Map<String, ContentValues> rows(Db db, long cabinet) {
        Map<String, ContentValues> out = new LinkedHashMap<>();
        for (ContentValues r : db.rows("equipment_placements", "cabinet_id=?", new String[]{"" + cabinet}, "id", null)) out.put(Db.s(r, "object_key"), r);
        return out;
    }

    static Result resolve(Db db, long cabinet, Equipment.Model m) {
        Result r = new Result();
        r.route = m.route; r.scheme = m.model;
        r.panels.putAll(panels(m));
        for (Panel p : r.panels.values()) { r.worldH = Math.max(r.worldH, p.frame.bottom); r.worldW = Math.max(r.worldW, p.frame.right); }
        Map<String, ContentValues> rows = rows(db, cabinet);
        for (ContentValues row : rows.values()) {
            String key = Db.s(row, "object_key"), panel = Db.s(row, "panel_key");
            if (!m.ends.containsKey(key) || !panel.isEmpty() && !r.panels.containsKey(panel)) r.conflicts.add(row);
        }
        Map<String, List<Placed>> byPanel = new LinkedHashMap<>();
        Map<String, String[]> steps = m.handbook ? stepPlaces(db, cabinet) : new java.util.HashMap<>();
        // drawings and object_nodes describe the type's model (its variant); a variant package brings only its places
        boolean builtIn = m.handbook && m.model.fits(db.one("cabinets", cabinet));
        if (builtIn) for (TypeModel.Panel x : m.model.panels) {
            Panel p = r.panels.get(x.key);
            if (p != null && p.drawn() && !x.drawing.isEmpty()) { p.underlay = x.drawing; p.drawing = m.model.file(x.drawing); }
        }
        r.model = builtIn;
        List<String> devices = new ArrayList<>(m.ends.keySet());
        devices.sort(Wiring::natCompare);
        for (String device : devices) {
            Placed p = new Placed();
            p.device = device; p.label = Equipment.shortName(device);
            String zone = m.zoneOf.get(device), source = m.sourceOf.getOrDefault(device, UNKNOWN);
            p.panel = UNKNOWN.equals(source) ? UNPLACED : zone; p.status = source;
            String[] step = steps.get(device);
            if (step != null && r.panels.containsKey(step[0])) {
                p.panel = step[0]; p.status = STEP; p.x = Float.parseFloat(step[1]); p.y = Float.parseFloat(step[2]);
                if (step.length > 4 && !step[3].isEmpty()) { p.w = Float.parseFloat(step[3]); p.h = Float.parseFloat(step[4]); }
                if (step.length > 5) p.check = step[5];
            }
            ContentValues row = rows.get(device);
            if (row != null) {
                String panel = Db.s(row, "panel_key");
                Integer rot = row.getAsInteger("rotation"); p.rotation = rot == null ? 0 : rot; p.scale = (float) Db.d(row, "icon_scale"); p.locked = Db.b(row, "locked");
                p.note = Db.s(row, "note");
                if (!Db.s(row, "display_name").isEmpty()) p.label = Db.s(row, "display_name");
                if (OWNER_UNPLACED.equals(Db.s(row, "source"))) { p.panel = UNPLACED; p.status = OWNER_UNPLACED; }
                else if (!panel.isEmpty() && r.panels.containsKey(panel)) {
                    p.panel = panel; p.status = CONFIRMED.equals(Db.s(row, "source")) ? CONFIRMED : MANUAL; p.check = "";
                    p.x = (float) Db.d(row, "x"); p.y = (float) Db.d(row, "y");
                    if (m.handbook && p.x < 0) { p.x = 0.5f; p.y = 0.5f; } // a panel chosen without a point: its middle, never a grid
                }
            }
            if (!r.panels.containsKey(p.panel)) { p.panel = UNPLACED; p.status = UNKNOWN; }
            r.placed.put(device, p);
            byPanel.computeIfAbsent(p.panel, k -> new ArrayList<>()).add(p);
            if (UNPLACED.equals(p.panel)) r.unplaced.add(device);
        }
        for (Map.Entry<String, List<Placed>> e : byPanel.entrySet()) {
            Panel panel = r.panels.get(e.getKey());
            if (m.handbook) place(panel, e.getValue()); else arrange(panel, e.getValue());
        }
        if (m.handbook) for (Placed p : r.placed.values()) {
            if (builtIn) model(r, p);
            if (p.box.isEmpty()) r.offMap.add(p.device);
        }
        return r;
    }

    /** Box of a device without a STEP size: a module of 60 × 40 mm; every box at least 14 mm, so it stays touchable. */
    static final float DEFAULT_W = 60, DEFAULT_H = 40, MIN_MM = 14;

    /** A type with a model: devices at their point on a drawn panel, in millimetres; without a point they stay off the map (box empty). */
    private static void place(Panel panel, List<Placed> list) {
        RectF in = panel.inner;
        for (Placed p : list) {
            if (!panel.drawn() || p.x < 0 || p.y < 0) continue;
            float w = (p.w > 0 ? p.w * in.width() : DEFAULT_W) * p.scale, h = (p.h > 0 ? p.h * in.height() : DEFAULT_H) * p.scale;
            if (p.rotation % 180 != 0) { float t = w; w = h; h = t; }
            w = Math.max(MIN_MM, w); h = Math.max(MIN_MM, h);
            float cx = in.left + p.x * in.width(), cy = in.top + p.y * in.height();
            p.box.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2);
        }
    }

    /** What the cabinet model says about the device: in it or not, why its place needs checking, candidate places. */
    private static void model(Result r, Placed p) {
        List<ObjectNode> rows = objectNodes(r).get(p.device);
        boolean owner = MANUAL.equals(p.status) || CONFIRMED.equals(p.status); // the owner's place answers the model's doubt
        if (rows == null) { if (p.box.isEmpty()) p.check = "not compared to 3D control cabinet model (no line in)"; return; }
        p.inModel = true;
        for (ObjectNode n : rows) if (!n.conflict.isEmpty()) p.conflict = n.conflict;
        if (owner) { p.check = ""; return; }
        for (ObjectNode n : rows) {
            if (n.check() && p.check.isEmpty()) p.check = n.note.isEmpty() ? "place requires verification" : n.note;
            if (n.panel.isEmpty() && p.check.isEmpty()) p.check = "3D models have them, no maps on the panels." + (n.note.isEmpty() ? "" : " · " + n.note);
            Panel panel = r.panels.get(n.panel);
            // shortcut: a candidate is marked by a fixed 24 mm square, not its size; size it when the table gets candidate w,h
            if (p.box.isEmpty() && panel != null && panel.drawn() && n.px >= 0) {
                float cx = panel.inner.left + n.px * panel.inner.width(), cy = panel.inner.top + n.py * panel.inner.height();
                p.ghosts.add(new RectF(cx - 12, cy - 12, cx + 12, cy + 12));
            }
        }
    }

    /** Equipment model whose zones follow the resolved layout (owner's moves, «Не размещено» last): for lists. */
    static Equipment.Model grouped(Db db, long cabinet) {
        Equipment.Model m = Equipment.build(db, cabinet);
        Result r = resolve(db, cabinet, m);
        m.zones.clear();
        for (Panel p : r.panels.values()) {
            Equipment.Zone z = new Equipment.Zone(p.key, UNPLACED.equals(p.key) ? "Not located · requires accommodation" : p.title);
            for (Placed x : r.placed.values()) if (x.panel.equals(p.key)) z.devices.add(x.device);
            if (!z.devices.isEmpty()) m.zones.put(p.key, z);
        }
        return m;
    }

    /** Grid size from all devices of the panel; owner-placed ones at their point, the rest fill the grid in order. */
    private static void arrange(Panel panel, List<Placed> list) {
        RectF in = panel.inner;
        int n = list.size();
        int cols = Math.max(1, Math.min(n, (int) (in.width() / 86)));
        int rowsN = (n + cols - 1) / cols;
        if (rowsN * 30 > in.height()) { cols = (int) Math.ceil(n / Math.max(1f, in.height() / 30)); rowsN = (n + cols - 1) / cols; }
        float bw = in.width() / cols - 6, bh = Math.min(44, in.height() / rowsN - 6);
        int slot = 0;
        for (Placed p : list) {
            float w = bw * p.scale, h = bh * p.scale;
            if (p.rotation % 180 != 0) { float t = w; w = h; h = t; }
            float cx, cy;
            if (p.x >= 0 && p.y >= 0) { cx = in.left + p.x * in.width(); cy = in.top + p.y * in.height(); }
            else { cx = in.left + (slot % cols) * (bw + 6) + bw / 2; cy = in.top + (slot / cols) * (bh + 6) + bh / 2; slot++; }
            p.box.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2);
        }
    }

    /** Panel-relative centre for a box dropped at world (cx, cy): snapped to the grid, the whole box kept inside. */
    static float[] normalize(Panel panel, float cx, float cy, float w, float h) {
        RectF in = panel.inner;
        float x = (cx - in.left) / in.width(), y = (cy - in.top) / in.height();
        x = Math.round(x / SNAP) * SNAP; y = Math.round(y / SNAP) * SNAP;
        float hx = Math.min(0.5f, w / 2 / in.width()), hy = Math.min(0.5f, h / 2 / in.height());
        return new float[]{Math.max(hx, Math.min(1 - hx, x)), Math.max(hy, Math.min(1 - hy, y))};
    }

    /** Devices of the same panel whose boxes overlap this one: a warning, never a block. */
    static List<String> overlaps(Result r, String device) {
        List<String> out = new ArrayList<>();
        Placed me = r.placed.get(device);
        if (me == null || UNPLACED.equals(me.panel) || me.box.isEmpty()) return out;
        for (Placed p : r.placed.values()) // two STEP places overlap for real (a connector on its block): not a warning
            if (p != me && p.panel.equals(me.panel) && !(STEP.equals(p.status) && STEP.equals(me.status)) && RectF.intersects(p.box, me.box)) out.add(p.device);
        return out;
    }

    static String statusText(String status) {
        switch (status) {
            case MANUAL: return "specified by the owner";
            case CONFIRMED: return "confirmed by the owner";
            case BOM: return "by specification";
            case RULE: return "by the area of the type of package";
            case STEP: return "3D cabinet model (STEP))";
            case OWNER_UNPLACED: return "returned by the owner to \"Not located»";
            default: return "unknown - no bar reference in specification";
        }
    }

    // ------------------------------------------------------------------ writes, journal

    /** Applies field changes to the device's placement row (created when absent) and journals before/after. */
    static void save(Db db, long cabinet, String device, ContentValues change, String action) {
        Map<String, ContentValues> rows = rows(db, cabinet);
        ContentValues before = rows.get(device);
        ContentValues after = new ContentValues();
        if (before != null) after.putAll(before);
        after.remove("id");
        after.put("cabinet_id", cabinet); after.put("object_key", device);
        after.putAll(change);
        after.put("updated_at", System.currentTimeMillis());
        write(db, cabinet, device, action, before == null ? new ArrayList<>() : listOf(before), listOf(after));
    }

    /** Back to the automatic position: the owner's row is removed (journaled, so it can be undone). */
    static void clear(Db db, long cabinet, String device, String action) {
        ContentValues before = rows(db, cabinet).get(device);
        if (before != null) write(db, cabinet, device, action, listOf(before), new ArrayList<>());
    }

    /** Whole layout of this instance back to automatic; the caller has made a backup copy first. */
    static void reset(Db db, long cabinet) {
        List<ContentValues> before = new ArrayList<>(rows(db, cabinet).values());
        if (!before.isEmpty()) write(db, cabinet, "", "reset", before, new ArrayList<>());
    }

    /** Explicit command only: another instance's layout replaces this one's. */
    static int copyFrom(Db db, long source, long cabinet) {
        List<ContentValues> after = new ArrayList<>();
        for (ContentValues r : rows(db, source).values()) {
            ContentValues c = new ContentValues(r); c.remove("id"); c.put("cabinet_id", cabinet); c.put("updated_at", System.currentTimeMillis());
            after.add(c);
        }
        write(db, cabinet, "", "copy", new ArrayList<>(rows(db, cabinet).values()), after);
        return after.size();
    }

    private static List<ContentValues> listOf(ContentValues v) { List<ContentValues> l = new ArrayList<>(); l.add(v); return l; }

    private static void write(Db db, long cabinet, String key, String action, List<ContentValues> before, List<ContentValues> after) {
        SQLiteDatabase d = db.getWritableDatabase();
        d.beginTransaction();
        try {
            apply(d, cabinet, before, after);
            d.delete("layout_log", "cabinet_id=? AND undone=1", new String[]{"" + cabinet}); // a new edit ends the redo branch
            ContentValues log = new ContentValues();
            log.put("cabinet_id", cabinet); log.put("at", System.currentTimeMillis()); log.put("object_key", key); log.put("action", action);
            log.put("before_json", json(before)); log.put("after_json", json(after));
            d.insertOrThrow("layout_log", null, log);
            d.setTransactionSuccessful();
        } finally { d.endTransaction(); }
    }

    /** Replaces the rows named in from/to by the rows of "to". */
    private static void apply(SQLiteDatabase d, long cabinet, List<ContentValues> from, List<ContentValues> to) {
        Set<String> keys = new HashSet<>();
        for (ContentValues v : from) keys.add(Db.s(v, "object_key"));
        for (ContentValues v : to) keys.add(Db.s(v, "object_key"));
        for (String k : keys) d.delete("equipment_placements", "cabinet_id=? AND object_key=?", new String[]{"" + cabinet, k});
        for (ContentValues v : to) {
            ContentValues c = new ContentValues(v); c.remove("id"); c.put("cabinet_id", cabinet);
            d.insertOrThrow("equipment_placements", null, c);
        }
    }

    /** @return the undone action's name, or null when there is nothing to undo. */
    static String undo(Db db, long cabinet) { return step(db, cabinet, true); }
    static String redo(Db db, long cabinet) { return step(db, cabinet, false); }

    private static String step(Db db, long cabinet, boolean undo) {
        List<ContentValues> e = db.rows("layout_log", "cabinet_id=? AND undone=?", new String[]{"" + cabinet, undo ? "0" : "1"}, undo ? "id DESC" : "id", "1");
        if (e.isEmpty()) return null;
        ContentValues entry = e.get(0);
        SQLiteDatabase d = db.getWritableDatabase();
        d.beginTransaction();
        try {
            List<ContentValues> before = parse(Db.s(entry, "before_json")), after = parse(Db.s(entry, "after_json"));
            if (undo) apply(d, cabinet, after, before); else apply(d, cabinet, before, after);
            ContentValues cv = new ContentValues(); cv.put("undone", undo ? 1 : 0);
            d.update("layout_log", cv, "id=?", new String[]{"" + Db.id(entry)});
            d.setTransactionSuccessful();
        } catch (JSONException x) { throw new IllegalStateException(x); }
        finally { d.endTransaction(); }
        String key = Db.s(entry, "object_key");
        return actionText(Db.s(entry, "action")) + (key.isEmpty() ? "" : " · " + key);
    }

    static String actionText(String action) {
        switch (action) {
            case "move": return "movement";
            case "panel": return "panel function";
            case "rotate": return "turn";
            case "scale": return "sign size";
            case "lock": return "securing";
            case "unlock": return "unlocking";
            case "label": return "signature";
            case "note": return "note";
            case "confirm": return "confirmation of location";
            case "unplace": return "return to \"Not located»";
            case "auto": return "position release";
            case "reset": return "flat drop";
            case "copy": return "copying the layout";
            case "conflict": return "delinking";
            default: return action;
        }
    }

    private static String json(List<ContentValues> rows) {
        JSONArray a = new JSONArray();
        try {
            for (ContentValues v : rows) {
                JSONObject o = new JSONObject();
                for (String k : v.keySet()) if (!"id".equals(k)) o.put(k, v.get(k) == null ? JSONObject.NULL : v.get(k));
                a.put(o);
            }
        } catch (JSONException x) { throw new IllegalStateException(x); }
        return a.toString();
    }

    private static List<ContentValues> parse(String json) throws JSONException {
        List<ContentValues> out = new ArrayList<>();
        JSONArray a = new JSONArray(json);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i); ContentValues v = new ContentValues();
            for (Iterator<String> it = o.keys(); it.hasNext(); ) {
                String k = it.next(); Object x = o.get(k);
                if (x == JSONObject.NULL) v.putNull(k);
                else if (x instanceof Integer || x instanceof Long) v.put(k, ((Number) x).longValue());
                else if (x instanceof Number) v.put(k, ((Number) x).doubleValue());
                else v.put(k, String.valueOf(x));
            }
            out.add(v);
        }
        return out;
    }
}
