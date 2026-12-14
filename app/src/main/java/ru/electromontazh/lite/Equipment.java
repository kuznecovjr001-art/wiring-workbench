package ru.electromontazh.lite;

import android.content.ContentValues;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Equipment of one cabinet derived only from the wire table: a device per real end point, its zone in
 * the cabinet and the wire bundles between devices. Zones come from the type's model (model.json zones, objects.csv
 * zone, assembly_zones): the first type followed the fitter's description (panel 30 left wall, 20 front, 40 right wall,
 * connectors on the top cover, LA.A01 front-lower, JH.A02 on the door, strip along the bottom). A type without a model
 * groups its devices by its own nodes. Unknown placement stays "не задано", never guessed.
 */
final class Equipment {
    private Equipment() {}

    static final String TOP = "top", LEFT = "left", FRONT = "front", RIGHT = "right", INSIDE = "inside", LA = "la", DOOR = "door", GROUND = "ground", BOTTOM = "bottom";

    static final class Zone {
        final String key, title;
        final List<String> devices = new ArrayList<>();
        Zone(String key, String title) { this.key = key; this.title = title; }
    }

    static final class Edge {
        final String a, b;
        int wires, done, pe, screen, check;
        /** Source rows of the bundle: one physical conductor = one row, counted once. */
        final List<Long> ids = new ArrayList<>();
        Edge(String a, String b) { this.a = a; this.b = b; }
    }

    static final class Model {
        final Map<String, Zone> zones = new LinkedHashMap<>();
        final Map<String, String> zoneOf = new HashMap<>();
        /** Why the zone is known: "bom" (exact BOM / assembly link), "rule" (the package's zone or a ground point), "unknown". */
        final Map<String, String> sourceOf = new HashMap<>();
        /** {ends done, ends total} at each device. */
        final Map<String, int[]> ends = new HashMap<>();
        final Map<String, Edge> edges = new LinkedHashMap<>();
        /** The type has a model with zones (model.json): its scheme, not one of its nodes. */
        boolean handbook;
        TypeModel model;
        /** The cabinet's route: names the devices and connectors the ends belong to ({@link #key}). */
        CabinetProfile route;
        List<Edge> edgesOf(String device) {
            List<Edge> out = new ArrayList<>();
            for (Edge e : edges.values()) if (e.a.equals(device) || e.b.equals(device)) out.add(e);
            return out;
        }
    }

    /** Map key of an end point: connector of the block / cover keeps its own box, devices own their X (the package's owner). */
    static String key(CabinetProfile route, String point) {
        // the panel body a screen is grounded to is not a device on the map (owner 26.10.2026, Q3)
        if (!Wiring.isRealPoint(point) || Wiring.isPanelGround(point)) return null;
        String p = Wiring.normPos(point).replace(" ", "");
        int colon = p.indexOf(':');
        if (colon > 0) p = p.substring(0, colon);
        if (route == null) return p;
        String place = route.place(p);
        return !place.isEmpty() && route.connector(place) ? place : route.owner(p);
    }

    static Model build(Db db, long cabinet) {
        Model m = new Model();
        m.route = CabinetWork.route(db, cabinet);
        m.model = m.route == null ? null : TypeModel.of(m.route.pkg);
        m.handbook = m.model != null && !m.model.zones.isEmpty();
        Map<String, String> panels = m.handbook ? panels(db, cabinet, m.route, m.model) : new HashMap<>();
        List<ContentValues> roots = m.handbook ? new ArrayList<>() : db.nodes(cabinet, -1);
        if (m.handbook) {
            for (Map.Entry<String, String> z : m.model.zones.entrySet()) m.zones.put(z.getKey(), new Zone(z.getKey(), z.getValue()));
        } else {
            for (ContentValues r : roots) m.zones.put("n:" + Db.s(r, "name"), new Zone("n:" + Db.s(r, "name"), Db.s(r, "name")));
            m.zones.put(INSIDE, new Zone(INSIDE, "Other points"));
        }
        for (ContentValues w : db.wires(cabinet)) {
            Wiring.State st = Db.state(w);
            String a = key(m.route, Db.s(w, "from_point")), b = key(m.route, Db.s(w, "to_point"));
            if (a != null && st.needA) add(m, a, st.doneA);
            if (b != null && st.needB) add(m, b, st.doneB);
            if (a != null && b != null && !a.equals(b)) {
                boolean ordered = a.compareTo(b) < 0;
                String k = ordered ? a + "|" + b : b + "|" + a;
                Edge e = m.edges.get(k);
                if (e == null) m.edges.put(k, e = new Edge(ordered ? a : b, ordered ? b : a));
                e.wires++; e.ids.add(Db.id(w));
                if (st.complete()) e.done++;
                if (Db.pe(w)) e.pe++;
                if (Wiring.SCREEN.equals(Db.s(w, "kind"))) e.screen++;
                if (!"ok".equals(Db.s(w, "verify"))) e.check++;
            }
        }
        // Equipment with no rows in the table still exists physically (installed, not wired).
        if (m.handbook) for (String code : CabinetWork.functionalObjects(db, cabinet)) if (!code.equals("LA.A01")) m.ends.putIfAbsent(code, new int[2]);
        Map<String, List<String>> grouped = new TreeMap<>();
        for (String device : m.ends.keySet()) {
            String zone = m.handbook ? zone(m.route, device, panels) : zoneGeneric(device, roots);
            m.zoneOf.put(device, zone);
            m.sourceOf.put(device, INSIDE.equals(zone) ? "unknown" : !m.handbook || m.model.assemblyZones.containsValue(zone) ? "bom" : "rule");
            grouped.computeIfAbsent(zone, k -> new ArrayList<>()).add(device);
        }
        for (Map.Entry<String, List<String>> e : grouped.entrySet()) {
            e.getValue().sort(Wiring::natCompare);
            m.zones.get(e.getKey()).devices.addAll(e.getValue());
        }
        m.zones.values().removeIf(z -> z.devices.isEmpty());
        return m;
    }

    private static void add(Model m, String device, boolean done) {
        int[] c = m.ends.computeIfAbsent(device, k -> new int[2]);
        c[1]++;
        if (done) c[0]++;
    }

    /** The package's zone of the device (objects.csv zone), a ground point, the zone of its assembly, else «inside». */
    static String zone(CabinetProfile route, String device, Map<String, String> panels) {
        String z = route == null ? "" : route.zone(device);
        if (!z.isEmpty()) return z;
        if (Wiring.Z_GROUND.equals(Wiring.zone(device))) return GROUND;
        String panel = panels.get(device); // a device key is already its owner (key)
        return panel != null ? panel : INSIDE;
    }

    private static String zoneGeneric(String device, List<ContentValues> roots) {
        for (ContentValues r : roots) if (Wiring.matchesAny(device, Db.prefixes(r))) return "n:" + Db.s(r, "name");
        return INSIDE;
    }

    /** Device code → zone of its assembly (model.json assembly_zones), only through exact device rows (objects.csv part). */
    static Map<String, String> panels(Db db, long cabinet, CabinetProfile route, TypeModel model) {
        Map<String, String> out = new HashMap<>();
        Map<Long, String> names = new HashMap<>();
        for (ContentValues n : db.allNodes(cabinet)) names.put(Db.id(n), Db.s(n, "name"));
        for (ContentValues part : db.allParts(cabinet)) {
            String zone = model.assemblyZones.get(names.get(part.getAsLong("assembly_id")));
            if (zone == null) continue;
            String code = CabinetWork.partCode(route, part);
            if (!code.startsWith("BOM|")) out.put(code, zone);
        }
        return out;
    }

    /** Short caption inside a map box: "X10", "X077", otherwise the full code. */
    static String shortName(String device) {
        if (device.startsWith("LA.A01.")) return device.substring(7);
        if (device.startsWith("UD.X0")) return device.substring(3);
        return device;
    }
}
