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

    static final String SRC_KD = "Control cabinet: Table of connections and composition ( out of cipher (www)";
    static final String SRC_STRIP = "GOST ≤23587-96 (departure of installation wires) - not in R01 register, applicability to VS to specify from the tech";
    static final String SRC_CRIMP = "Документация изготовителя наконечника / контакта; IPC/WHMA-A-620 — нет в реестре R01, класс уточнить у технолога";
    static final String SRC_CONTACT = "Documentation of the machine or clemency manufacturer";
    // audit 21.10: IEC 60204-1 (machines) and ГОСТ Р 50571 (buildings) do not apply to a rolling-stock cabinet; PE per the КД
    static final String SRC_PE = "CD/T-Check cabinet (table of connections); PE -)";
    static final String SRC_HARNESS = "GOST mil.87-96 (strength of harnesses); GOST 2.414-75 (candle drawings))";
    static final String SRC_MARK = "GOST 2.709-89; GOST 2.710-81; cabinet marking scheme";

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
            line(t, "Authentication", RouteScreen.strings(op, "tooling"));
            line(t, "Instrument", RouteScreen.strings(op, "tools"));
            line(t, op.optBoolean("otk") ? "Control (OTC point))" : "Monitoring", RouteScreen.strings(op, "control"));
            s.add(new Step(op.optString("no") + " " + op.optString("title"), t.toString(), op.optString("source")));
        }
        int typed = s.size();
        List<ContentValues> parts = db.partsForObject(cabinet, code);
        List<End> ends = ends(db, cabinet, code);
        if (parts.isEmpty() && ends.isEmpty()) return typed > 0 && db.findNode(cabinet, code) >= 0 ? s : new ArrayList<>();
        if (!parts.isEmpty()) s.add(new Step("Training", "Check the complete composition: entries " + parts.size() + ". The label is checked against product labels.", SRC_KD));
        Map<String, Integer> sections = new TreeMap<>(Wiring::natCompare), terms = new TreeMap<>(Wiring::natCompare), harness = new TreeMap<>(Wiring::natCompare);
        int screens = 0, pe = 0, spare = 0, check = 0;
        for (End e : ends) {
            String kind = Db.s(e.w, "kind");
            add(sections, Db.s(e.w, "section").replace('.', ','));
            add(terms, Db.s(e.w, e.a ? "termin_a" : "termin_b"));
            if (!Db.s(e.w, "harness").isEmpty()) add(harness, Db.s(e.w, "harness"));
            if (Wiring.SCREEN.equals(kind)) screens++;
            if (Db.pe(e.w)) pe++;
            if (Wiring.needsSleeve(kind)) spare++;
            if ("check".equals(Db.s(e.w, "verify"))) check++;
        }
        if (!ends.isEmpty()) {
            s.add(new Step("Labeling", "Marker sleeves: " + ends.size() + ", the following shall be indicated in the table of connections.", SRC_MARK));
            s.add(new Step("Wiring", "Ends at site: " + ends.size() + ". By Section: " + count(sections, "end.", "no section specified") + " mm2. Pickup length, based on the documentation of the tip or contact manufacturer.", SRC_STRIP));
            s.add(new Step("End", count(terms, "pcs", "no reference in table - specify in CD") + ". Instrument and matrix - from manufacturer's documentation, under wire section.", SRC_CRIMP));
            if (screens > 0) s.add(new Step("Scene", "The Scattered Ends: " + screens + ". Check only to the point from the table of connections; leave no free wire.", SRC_STRIP));
            if (pe > 0) s.add(new Step("Protection guides", "Ends of PE: " + pe + ". Chain without break, each line check both ends. Color and identification of conductor on CD (specify with the tech)).", SRC_PE));
            if (!harness.isEmpty()) s.add(new Step("Fitting the harness", "Tenders: " + count(harness, "end.", "") + ". Fitting and fastening — by the drawing of the harness.", SRC_HARNESS));
            s.add(new Step("Connect", "Connect " + ends.size() + " end of the table of connections, one wire (sub-wire-by-wire connection), each end to mark.", SRC_KD));
            s.add(new Step("Fixing", "Check the lock of each end; the time of pull-down of screw clamps, as documented by the manufacturer.", SRC_CONTACT));
            if (spare > 0) s.add(new Step("Reserve and open ends", "Ends: " + spare + ". The label tube is mandatory. The marker sleeves does not isolate: the method is to specify the CD-based technology.", SRC_KD));
            s.add(new Step("Monitoring", "Visually check the marking, stowage and no damage to the insulation: " + ends.size() + " — method, instrument and standards for CD/TU (specify from the tech).", SRC_KD));
        }
        if (check > 0) s.add(new Step("Warning", "Line requiring CD verification: " + check + ". Post-Cricket Installation».", SRC_KD));
        return s;
    }

    private static void line(StringBuilder t, String name, List<String> items) { if (!items.isEmpty()) t.append("\n").append(name).append(": ").append(String.join("; ", items)); }

    /** «Технологический процесс» block of an object card. */
    static void render(MainActivity a, String code) {
        List<Step> steps = build(a, a.db, a.cabinet, code);
        if (steps.isEmpty()) return;
        LinearLayout c = a.card(a.content);
        c.addView(a.text("Technology process · " + code, 15, INK, true));
        org.json.JSONObject type = TpScreen.typeMap(a, code);
        a.label(c, (type == null ? "" : "Operational map: " + type.optString("title") + " (ECU, Draft — Not approved by the tech). ")
                + "The following are the transitions calculated by the composition and table of the compounds of this object.");
        int i = 1;
        for (Step st : steps) {
            c.addView(a.text(i++ + ". " + st.op, 14, INK, true));
            c.addView(a.text(st.text, 14, INK, false));
            c.addView(a.text("Source: " + st.source, 11, SUB, false));
        }
    }
}
