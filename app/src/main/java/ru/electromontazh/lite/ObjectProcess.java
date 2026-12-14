package ru.electromontazh.lite;

import android.content.ContentValues;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static ru.electromontazh.lite.MainActivity.*;

/**
 * Operation card of ONE object, counted from its own data: the composition (parts) and the ends of the connection
 * table that land on it. Every transition names its source (docs/process/NORMATIVE_REGISTRY_R01.csv); figures the data
 * does not hold — tightening torques, strip lengths, crimp settings — are never filled in: «по документации изготовителя».
 */
final class ObjectProcess {
    private ObjectProcess() { }

    static final class Step {
        final String op, text, source;
        Step(String op, String text, String source) { this.op = op; this.text = text; this.source = source; }
    }

    static final String SRC_KD = "Cabinet connection table and parts list";
    static final String SRC_STRIP = "Approved work instructions and the terminal manufacturer’s specifications";
    static final String SRC_CRIMP = "Terminal or contact manufacturer’s instructions; confirm the applicable acceptance criteria with the responsible engineer";
    static final String SRC_CONTACT = "Device or terminal manufacturer’s instructions";
    // audit 21.10: IEC 60204-1 (machines) and ГОСТ Р 50571 (buildings) do not apply to a rolling-stock cabinet; PE per the КД
    static final String SRC_PE = "Approved protective earth drawing and connection table";
    static final String SRC_HARNESS = "Approved harness drawings and assembly instructions";
    static final String SRC_MARK = "Approved cabinet marking plan";

    /** One end of a wire on this object. */
    private static final class End { final ContentValues w; final boolean a; End(ContentValues w, boolean a) { this.w = w; this.a = a; } }

    /** Ends of the connection table on the object and on its sub-objects (a block with its connectors). */
    private static List<End> ends(Db db, long cabinet, String code) {
        long n = db.findNode(cabinet, code);
        List<String> pre = n >= 0 ? Db.prefixList(db.subtree(cabinet, n)) : Collections.singletonList(code);
        List<ContentValues> all = db.wires(cabinet);
        Map<Long, Integer> att = Db.attached(all, pre);
        List<End> out = new ArrayList<>();
        for (ContentValues w : all) {
            Integer m = att.get(Db.id(w));
            if (m == null) continue;
            if ((m & 1) != 0 && Wiring.isRealPoint(Db.s(w, "from_point"))) out.add(new End(w, true));
            if ((m & 2) != 0 && Wiring.isRealPoint(Db.s(w, "to_point"))) out.add(new End(w, false));
        }
        return out;
    }

    private static String count(Map<String, Integer> m, String unit, String empty) {
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, Integer> e : m.entrySet()) parts.add((e.getKey().isEmpty() ? empty : e.getKey()) + " — " + e.getValue() + " " + unit);
        return android.text.TextUtils.join("; ", parts);
    }

    private static void add(Map<String, Integer> m, String k) { m.merge(k.trim(), 1, Integer::sum); }

    /** The transitions of the object, in the order of work; empty when the object has neither parts nor ends. */
    static List<Step> build(Db db, long cabinet, String code) { return build(null, db, cabinet, code); }

    /**
     * The operations of the object's type map (TpScreen.typeMap, numbered 005, 010…) first, then the transitions counted
     * from the object's own parts and ends. Without a context or a type map only the counted transitions.
     */
    static List<Step> build(android.content.Context c, Db db, long cabinet, String code) {
        List<Step> s = new ArrayList<>();
        org.json.JSONObject type = TpScreen.typeMap(c, code);
        if (type != null) for (org.json.JSONObject op : RouteScreen.list(type, "operations")) {
            StringBuilder t = new StringBuilder();
            List<String> tr = RouteScreen.strings(op, "transitions");
            for (int i = 0; i < tr.size(); i++) t.append(i == 0 ? "" : "\n").append(i + 1).append(". ").append(tr.get(i));
            line(t, "Equipment", RouteScreen.strings(op, "equipment"));
            line(t, "Tooling", RouteScreen.strings(op, "tooling"));
            line(t, "Tools", RouteScreen.strings(op, "tools"));
            line(t, op.optBoolean("otk") ? "Quality checkpoint" : "Inspection", RouteScreen.strings(op, "control"));
            s.add(new Step(op.optString("no") + " " + op.optString("title"), t.toString(), op.optString("source")));
        }
        int typed = s.size();
        List<ContentValues> parts = db.partsForObject(cabinet, code);
        List<End> ends = ends(db, cabinet, code);
        if (parts.isEmpty() && ends.isEmpty()) return typed > 0 && db.findNode(cabinet, code) >= 0 ? s : new ArrayList<>();
        if (!parts.isEmpty()) s.add(new Step("Parts check", "Parts list entries: " + parts.size() + ". Compare each item with the product label.", SRC_KD));
        Map<String, Integer> sections = new TreeMap<>(Wiring::natCompare), terms = new TreeMap<>(Wiring::natCompare), harness = new TreeMap<>(Wiring::natCompare);
        int screens = 0, pe = 0, spare = 0, check = 0;
        for (End e : ends) {
            String kind = Db.s(e.w, "kind");
            add(sections, Db.s(e.w, "section").replace(',', '.'));
            add(terms, Db.s(e.w, e.a ? "termin_a" : "termin_b"));
            if (!Db.s(e.w, "harness").isEmpty()) add(harness, Db.s(e.w, "harness"));
            if (Wiring.SCREEN.equals(kind)) screens++;
            if (Db.pe(e.w)) pe++;
            if (Wiring.needsSleeve(kind)) spare++;
            if ("check".equals(Db.s(e.w, "verify"))) check++;
        }
        if (!ends.isEmpty()) {
            s.add(new Step("Labeling", "Listed wire ends: " + ends.size() + ". Check their marking against the connection table.", SRC_MARK));
            s.add(new Step("Wire preparation", "Wire ends at this location: " + ends.size() + ". Ends by cross-section (mm²): " + count(sections, "ends", "unspecified") + ". Use the manufacturer’s specified strip length.", SRC_STRIP));
            s.add(new Step("Terminations", count(terms, "ends", "unspecified in table") + ". Confirm the tool and die for each cross-section in the manufacturer’s instructions.", SRC_CRIMP));
            if (screens > 0) s.add(new Step("Shields", "Shield ends: " + screens + ". Check each against the connection table. Never infer a termination from the model.", SRC_STRIP));
            if (pe > 0) s.add(new Step("Protective earth", "PE ends: " + pe + ". Verify both ends and the required identification against the approved drawings.", SRC_PE));
            if (!harness.isEmpty()) s.add(new Step("Harness routing", "Ends by harness: " + count(harness, "ends", "") + ". Check routing and fastening against the harness drawing.", SRC_HARNESS));
            s.add(new Step("Connections", "Listed ends: " + ends.size() + ". Check each end against the table and record its status separately.", SRC_KD));
            s.add(new Step("Retention", "Check retention at each end. Use the manufacturer’s specified torque for screw terminals.", SRC_CONTACT));
            if (spare > 0) s.add(new Step("Spare and open ends", "Listed ends: " + spare + ". A marker sleeve is not insulation. Check the approved end-finishing procedure.", SRC_KD));
            s.add(new Step("Inspection", "Wire ends to check: " + ends.size() + ". Inspect marking, routing and insulation using the approved criteria.", SRC_KD));
        }
        if (check > 0) s.add(new Step("Source review", "Ends flagged for source review: " + check + ". Resolve any discrepancies before relying on these rows.", SRC_KD));
        return s;
    }

    private static void line(StringBuilder t, String name, List<String> items) { if (!items.isEmpty()) t.append("\n").append(name).append(": ").append(String.join("; ", items)); }

    /** «Технологический процесс» block of an object card. */
    static void render(MainActivity a, String code) {
        List<Step> steps = build(a, a.db, a.cabinet, code);
        if (steps.isEmpty()) return;
        LinearLayout c = a.card(a.content);
        c.addView(a.text("Work instructions · " + code, 15, INK, true));
        org.json.JSONObject type = TpScreen.typeMap(a, code);
        a.label(c, (type == null ? "" : "Process sheet: " + type.optString("title") + " (draft, not approved for production). ")
                + "This checklist summarizes the parts and connections recorded here. It does not replace approved instructions.");
        int i = 1;
        for (Step st : steps) {
            c.addView(a.text(i++ + ". " + st.op, 14, INK, true));
            c.addView(a.text(st.text, 14, INK, false));
            c.addView(a.text("Source: " + st.source, 11, SUB, false));
        }
    }
}
