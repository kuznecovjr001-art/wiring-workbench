package ru.electromontazh.lite;

import android.content.ContentValues;
import android.content.Context;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The work route of a cabinet type kept as data (owner task 26.10.2026, п. 9): stages with their drawing, the assembly
 * units marked «Сборка выполнена» and the wire ends wired at each stage. A type names its route file in the catalog
 * ({@code "profile": "<type>/route.json"}) or comes as a package, every KD route among them;
 * a type without a route keeps the generic «одна корневая сборка — одна отметка».
 *
 * <p>Each wire end belongs to exactly one stage: the first stage, in order, whose rule takes it — {@code "pe"} (the
 * one PE rule, {@link Db#pe}), a device prefix, or {@code "rest"}. A loose core (reserve, open end) goes with the
 * {@code "rest"} stage for its sleeve. Nothing here invents a node, a contact or an order: the file is the source.
 *
 * <p>A type from a package ({@link TypeStore}, docs/CABINET_PACKAGE_RU.md) has no rules here: the package names the stage
 * of every end, sleeve and mark, resolved on the engineer's PC. A wire added on site goes to the package's default stage.
 */
final class CabinetProfile {
    static final String FORMAT = "electromontazh-route";

    static final class Stage {
        final String title, view;
        /** nodes: marked «Сборка выполнена»; install: marked «Установлено» (package only); ends: rules of schema 1. */
        final List<String> nodes = new ArrayList<>(), install = new ArrayList<>(), ends = new ArrayList<>(), norms = new ArrayList<>();
        /** Stages whose «Установлено» left undone is recalled before this stage's work (package only). */
        final List<Integer> warnUnmarked = new ArrayList<>();
        final Map<String, String> titles = new HashMap<>();
        /** The stage screen: its marks in the package's order, its cards, reference rows and wire list caption. */
        final List<TypePackage.Mark> marks = new ArrayList<>();
        final List<String> cards = new ArrayList<>(), reference = new ArrayList<>();
        String wireList = "";
        /** Title of the stage's queue in «Расключение»; empty — none. */
        String queue = "";
        Stage(String title, String view) { this.title = title; this.view = view; }
        String title(String code) { String t = titles.get(code); return t == null || t.isEmpty() ? code : t; }
        boolean takes(ContentValues w, String point) {
            for (String rule : ends) {
                if ("pe".equals(rule)) { if (Db.pe(w)) return true; }
                else if ("rest".equals(rule)) return true;
                else if (Wiring.isRealPoint(point) && Wiring.matchesAny(Wiring.normPos(point), rule)) return true;
            }
            return false;
        }
        boolean rest() { return ends.contains("rest"); }
    }

    final String type, source;
    final List<Stage> stages;
    /** The package this route comes from; null for a schema 1 route file with rules. */
    final TypePackage.Pkg pkg;

    private final Map<String, TypePackage.Mark> marks = new HashMap<>();
    /** Devices and connectors by code; a device's own composition row (objects.csv part) and back. */
    private final Map<String, TypePackage.Mark> places = new HashMap<>();
    private final Map<String, String> synonyms = new HashMap<>(), byDesignation = new HashMap<>();

    private CabinetProfile(String type, String source, List<Stage> stages, TypePackage.Pkg pkg) {
        this.type = type; this.source = source; this.stages = Collections.unmodifiableList(stages); this.pkg = pkg;
        for (Stage s : stages) for (TypePackage.Mark m : s.marks) {
            marks.put(m.code, m);
            if ("device".equals(m.card) || "connector".equals(m.card)) places.put(m.code, m);
            if ("device".equals(m.card) && !m.link.isEmpty()) {
                synonyms.put(m.link, m.code);
                String des = m.link.substring(m.link.lastIndexOf('|') + 1).replaceFirst("#[0-9]+$", "");
                byDesignation.put(des, byDesignation.containsKey(des) ? "" : m.code); // two devices of one designation: neither
            }
        }
    }

    /**
     * The device or connector a pin belongs to, as the package names them: UD.X077 stays UD.X077, JH.A03.X1 is JH.A03,
     * LA.A01.X10 is its unit LA.A01 (column parent); a point no device or connector of the package names stays itself.
     */
    String owner(String position) {
        String p = Wiring.normPos(position).replace(" ", ""), best = place(position);
        if (best.isEmpty()) return p;
        String parent = places.get(best).parent;
        return parent.isEmpty() ? best : parent;
    }

    /** The device or connector a pin is on as a place of its own: LA.A01.X10 stays LA.A01.X10, JH.A03.X1 is JH.A03; "" for none. */
    String place(String position) {
        String p = Wiring.normPos(position).replace(" ", ""), best = "";
        for (String code : places.keySet()) if (code.length() > best.length() && (p.equals(code) || p.startsWith(code + "."))) best = code;
        return best;
    }

    /** Zone of the scheme at a pin (objects.csv zone, its parent's when empty), "" when the package names none. */
    String zone(String position) {
        TypePackage.Mark m = places.get(place(position));
        if (m == null) return "";
        if (m.zone.isEmpty() && !m.parent.isEmpty() && places.containsKey(m.parent)) return places.get(m.parent).zone;
        return m.zone;
    }

    /** The device's name and model at a pin («Блок питания» at JH.A03.X1), empty when the package names none. */
    String name(String position) { TypePackage.Mark m = places.get(owner(position)); return m == null ? "" : m.name; }
    String model(String position) { TypePackage.Mark m = places.get(owner(position)); return m == null ? "" : m.model; }

    /**
     * The device whose own row this composition row is (one mark for both), or null. A row of an old base has no key:
     * its designation decides, when one device of the package names it.
     */
    String synonym(ContentValues part) {
        String key = Db.s(part, "source_key");
        if (!key.isEmpty()) return synonyms.get(key);
        String d = byDesignation.get(ImportModel.normKey(Db.s(part, "designation")));
        return d == null || d.isEmpty() ? null : d;
    }

    /** The composition row of a device (objects.csv part), or empty. */
    String row(String code) { TypePackage.Mark m = places.get(code); return m == null || !"device".equals(m.card) ? "" : m.link; }

    /** Connectors of a unit (LA.A01.X2–X11 of LA.A01) in the package's order. */
    List<String> connectors(String unit) {
        List<String> out = new ArrayList<>();
        for (Stage s : stages) for (TypePackage.Mark m : s.marks) if (unit.equals(m.parent)) out.add(m.code);
        return out;
    }

    /** A connector, or a unit of connectors: listed under «Разъёмы» in «Расключение». */
    boolean connector(String code) { return "connector".equals(card(code)) || !connectors(code).isEmpty(); }

    /** The mark of this code, or null when the route marks nothing under it. */
    TypePackage.Mark mark(String code) { return marks.get(code); }

    /** «Сборка выполнена» (asks first) rather than «Установлено». */
    boolean assembly(String code) { TypePackage.Mark m = marks.get(code); return m != null && m.assembly(); }

    /** How the stage screen shows this code: unit, panel, device, connector, position, none; empty — not a mark. */
    String card(String code) { TypePackage.Mark m = marks.get(code); return m == null ? "" : m.card; }

    /** Why a composition row is not applied to the product, or empty. */
    String notApplied(String partKey) { String t = pkg == null ? null : pkg.notApplied.get(partKey); return t == null ? "" : t; }

    private static final Map<String, CabinetProfile> byPackage = new HashMap<>();

    /** The route of a package: its stages, marks and resolved wire ends, nothing computed here. */
    static CabinetProfile of(TypePackage.Pkg p) {
        synchronized (byPackage) {
            CabinetProfile known = byPackage.get(p.sha256);
            if (known != null) return known;
            List<Stage> out = new ArrayList<>();
            for (TypePackage.Stage s : p.stages) {
                Stage st = new Stage(s.title, s.view);
                st.norms.addAll(s.norms); st.warnUnmarked.addAll(s.warnUnmarked);
                st.cards.addAll(s.cards); st.reference.addAll(s.reference); st.wireList = s.wireList; st.queue = s.queue;
                out.add(st);
            }
            for (TypePackage.Mark m : p.marks) {
                Stage st = out.get(m.stage - 1);
                (m.assembly() ? st.nodes : st.install).add(m.code);
                st.titles.put(m.code, m.title);
                st.marks.add(m);
            }
            CabinetProfile r = new CabinetProfile(p.type, p.fileName, out, p);
            byPackage.put(p.sha256, r);
            return r;
        }
    }

    /** Parses and checks a route file; every error names the stage and what is wrong, in the fitter's words. */
    static CabinetProfile parse(String json, String typeCode, String source) {
        try {
            JSONObject root = new JSONObject(json);
            if (!FORMAT.equals(root.optString("format"))) throw new IllegalArgumentException("this is not a route file (format ) " + FORMAT + ")");
            if (root.optInt("schema") != 1) throw new IllegalArgumentException("scheme version " + root.optInt("schema") + " not supported by this version of the annex (need 1))");
            if (!typeCode.equals(root.optString("type"))) throw new IllegalArgumentException("route for type «" + root.optString("type") + "», and the cabinet — «" + typeCode + "»");
            JSONArray arr = root.optJSONArray("stages");
            if (arr == null || arr.length() == 0) throw new IllegalArgumentException("no steps");
            List<Stage> out = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Stage s = new Stage(o.optString("title").trim(), o.optString("view").trim());
                if (s.title.isEmpty()) throw new IllegalArgumentException("phase " + (i + 1) + ": no name");
                JSONArray nodes = o.optJSONArray("nodes"), ends = o.optJSONArray("ends");
                for (int j = 0; nodes != null && j < nodes.length(); j++) {
                    String n = nodes.getString(j).trim();
                    s.nodes.add(n); s.marks.add(new TypePackage.Mark(n, n, "assembly", i + 1, n, "", "", "unit", ""));
                }
                for (int j = 0; ends != null && j < ends.length(); j++) s.ends.add(ends.getString(j).trim());
                if (s.nodes.isEmpty() && s.ends.isEmpty()) throw new IllegalArgumentException("phase " + (i + 1) + " «" + s.title + "»: no subassemblies, no end of wires");
                out.add(s);
            }
            return new CabinetProfile(typeCode, source, out, null);
        } catch (org.json.JSONException e) {
            throw new IllegalArgumentException("route file damaged: " + e.getMessage());
        }
    }

    private static final Map<String, CabinetProfile> cache = new HashMap<>();
    /** Why the route file of a type could not be read, by its asset path; the main screen says it instead of crashing. */
    static final Map<String, String> errors = new HashMap<>();

    /** Why this instance's type route was not read, or null. */
    static String error(Context c, Db db, long cabinet) {
        if (cabinet < 0) return null;
        Catalog.Type t = Catalog.type(c, db.typeCode(cabinet));
        if (t != null && Catalog.ROUTE_PACKAGE.equals(t.route) && TypeStore.packageOf(c, db, cabinet) == null) {
            ContentValues cab = db.one("cabinets", cabinet);
            return "Type package " + t.code + (Db.s(cab, "variant_code").isEmpty() ? "" : ", signature " + Db.s(cab, "variant_code"))
                    + ", revision " + Db.s(cab, "revision_code")
                    + (!TypeStore.boundToTypePackage(cab) ? "" : ", SHA-256 " + Db.s(cab, "package_sha256")) + " no on the tablet, install it (Engineer › › Set a bag like the cabinet).";
        }
        synchronized (cache) { return t == null ? null : errors.get(t.profile); }
    }

    /** The route of this instance's type, or null (a type without a route, its package not here, a damaged file — see {@link #error}). */
    static CabinetProfile of(Context c, Db db, long cabinet) {
        if (cabinet < 0) return null;
        String code = db.typeCode(cabinet);
        Catalog.Type t = Catalog.type(c, code);
        if (t != null && Catalog.ROUTE_PACKAGE.equals(t.route)) { TypePackage.Pkg p = TypeStore.packageOf(c, db, cabinet); return p == null ? null : of(p); }
        if (t == null || t.profile.isEmpty()) return null;
        synchronized (cache) {
            CabinetProfile p = cache.get(t.profile);
            if (p == null && !errors.containsKey(t.profile)) {
                try { p = parse(Catalog.asset(c, t.profile), code, t.profile); cache.put(t.profile, p); }
                catch (IllegalArgumentException e) { errors.put(t.profile, "Route Type " + code + " (" + t.profile + "): " + e.getMessage()); }
                catch (Exception e) { errors.put(t.profile, "Route Type " + code + " not read: " + t.profile); }
            }
            return p;
        }
    }

    /**
     * The type dictates the cabinet's tree (nodes.csv of its package): its units come back from the package after a
     * deletion, grouping nodes hold no rows of their own, and the fitter marks every position in «Сборка».
     */
    boolean dictated() { return pkg != null && !pkg.nodes.isEmpty(); }

    /** A node the package makes again at the next opening (nodes.csv): deleting it would only erase its composition and marks. */
    boolean keeps(String node) {
        if (pkg != null) for (TypePackage.Node n : pkg.nodes) if (ImportModel.normKey(n.name).equals(ImportModel.normKey(node))) return true;
        return false;
    }

    /** Problems of this route against one instance: an assembly unit missing from its composition, an end no stage takes. */
    List<String> check(Db db, long cabinet) {
        List<String> out = new ArrayList<>();
        if (pkg != null) {
            for (TypePackage.Mark m : pkg.marks) if (!m.node.isEmpty() && db.findNode(cabinet, m.node) < 0) out.add("phase " + m.stage + ": unit «" + m.node + "» none");
        } else for (int i = 0; i < stages.size(); i++)
            for (String n : stages.get(i).nodes) if (db.findNode(cabinet, n) < 0) out.add("phase " + (i + 1) + ": unit «" + n + "» none");
        for (ContentValues w : db.wires(cabinet)) {
            Wiring.State st = Db.state(w);
            if (st.needA && stageOf(w, true) < 0) out.add(Db.designation(w) + ": the end of \"from where\" never came to any stage");
            if (st.needB && stageOf(w, false) < 0) out.add(Db.designation(w) + ": the end of \"where\" has not reached any stage");
            if (st.needSleeve && !st.needA && !st.needB && sleeveStages(w).isEmpty()) out.add(Db.designation(w) + ": no point in the marker sleeves" + (pkg == null ? " (no phase \"»)" : ""));
        }
        return out;
    }

    /** What a wire rule reads: a wire whose fields here are as in the package keeps the package's stages. */
    private static final String[] RULE_FIELDS = {"from_point", "to_point", "cable", "core", "kind"};

    /** The package's own stages hold for this wire: its row is in the package, and with rules — its ends are as there. */
    private boolean packaged(ContentValues w) {
        ImportModel.Row r = pkg.wireRows.get(Db.s(w, "source_key"));
        if (r == null) return false;
        if (pkg.wireRules.isEmpty()) return true;
        for (String f : RULE_FIELDS) if (!r.get(f).equals(Db.s(w, f))) return false;
        return true;
    }

    /** 1-based stage of an end by the package's wire rules, 0 when no rule takes it (tools/pack/wiring.py end_stage). */
    static int ruleStage(TypePackage.Pkg p, ContentValues w, boolean isA) {
        String point = Db.s(w, isA ? "from_point" : "to_point");
        for (TypePackage.WireRule r : p.wireRules) if (takes(r.end, w, point, p.ground)) return r.stage;
        return 0;
    }

    private static boolean takes(String rule, ContentValues w, String point, String ground) {
        boolean loose = !Wiring.isRealPoint(Db.s(w, "from_point")) && !Wiring.isRealPoint(Db.s(w, "to_point"));
        if ("pe".equals(rule)) return Db.pe(w, ground);
        if ("rest".equals(rule)) return true;
        if ("loose".equals(rule)) return loose;
        if (rule.startsWith("loose:")) return loose && Wiring.cableOf(Db.s(w, "cable"), Db.s(w, "core")).startsWith(rule.substring(6));
        if (rule.startsWith("re:")) return Wiring.normPos(point).matches(rule.substring(3));
        if ("panel_ground".equals(rule)) return Wiring.isPanelGround(point);
        return Wiring.isRealPoint(point) && Wiring.matchesAny(Wiring.normPos(point), rule);
    }

    /** 0-based stage that wires this end, -1 when none does. */
    int stageOf(ContentValues w, boolean isA) {
        String point = Db.s(w, isA ? "from_point" : "to_point");
        if (pkg != null) {
            if (packaged(w)) return pkg.wireStages.get(Db.s(w, "source_key"))[isA ? 0 : 1] - 1;
            if (!pkg.wireRules.isEmpty()) return ruleStage(pkg, w, isA) - 1; // added on site or moved: by the rules
            return Wiring.isRealPoint(point) ? pkg.defaultStage - 1 : -1; // added on site: the package's default stage
        }
        for (int i = 0; i < stages.size(); i++) if (stages.get(i).takes(w, point)) return i;
        return -1;
    }

    int restStage() { for (int i = 0; i < stages.size(); i++) if (stages.get(i).rest()) return i; return -1; }

    /** 0-based stages that count a wire's sleeve: one for a schema 1 route, those the package names. */
    List<Integer> sleeveStages(ContentValues w) {
        if (pkg == null || !Db.state(w).needSleeve) { int s = sleeveStage(w); return s < 0 ? Collections.<Integer>emptyList() : Collections.singletonList(s); }
        List<Integer> out = new ArrayList<>();
        if (packaged(w)) {
            List<Integer> named = pkg.sleeves.get(Db.s(w, "source_key"));
            if (named != null) for (int n : named) out.add(n - 1);
        } else if (!pkg.wireRules.isEmpty()) {
            // where its ends are, as the built-in route counted it (tools/pack/wiring.py rule_stages)
            for (int s : new TreeSet<>(java.util.Arrays.asList(ruleStage(pkg, w, true), ruleStage(pkg, w, false)))) if (s > 0) out.add(s - 1);
        } else out.add(pkg.defaultStage - 1); // added on site
        return out;
    }

    /** Stage of a wire's sleeve: a loose core's at «rest», otherwise with its first end that has a device; -1 none. */
    int sleeveStage(ContentValues w) {
        Wiring.State st = Db.state(w);
        if (!st.needSleeve) return -1;
        if (pkg != null) { List<Integer> s = sleeveStages(w); return s.isEmpty() ? -1 : s.get(0); }
        if (!st.needA && !st.needB) return restStage();
        return stageOf(w, st.needA);
    }

    /** Ends of a wire wired at stage {@code i} (0-based): bit 1 = from, 2 = to; a loose core — both, at the «rest» stage. */
    int ends(ContentValues w, int i) {
        Wiring.State st = Db.state(w);
        if (!st.needA && !st.needB) return sleeveStages(w).contains(i) ? 3 : 0;
        return (st.needA && stageOf(w, true) == i ? 1 : 0) | (st.needB && stageOf(w, false) == i ? 2 : 0);
    }

    /**
     * The marks of the package this cabinet has: a mark of a node not in its tree or of a row not in its composition
     * (a cabinet made before the row, a car variant without it) is not work of this cabinet.
     */
    Set<String> absent(Db db, long cabinet) {
        Set<String> out = new HashSet<>();
        if (pkg == null) return out;
        Set<String> nodes = new HashSet<>(), parts = new HashSet<>();
        for (ContentValues n : db.allNodes(cabinet)) nodes.add(ImportModel.normKey(Db.s(n, "name")));
        for (ContentValues r : db.allParts(cabinet)) parts.add(Db.s(r, "source_key"));
        for (TypePackage.Mark m : pkg.marks) {
            String part = m.own();
            if (!m.node.isEmpty() && !nodes.contains(ImportModel.normKey(m.node)) || !part.isEmpty() && !parts.contains(part)) out.add(m.code);
        }
        return out;
    }

    private static void mark(CabinetWork.Progress p, Db db, long cabinet, String code, boolean milestone) {
        boolean done = db.objectInstalled(cabinet, code);
        p.installations++; if (done) p.installed++;
        if (milestone) { p.milestones++; if (done) p.milestonesDone++; }
    }

    /** The whole cabinet, each mark, end and sleeve once — the one percent of Главная, «Приёмка» and the CSV. */
    CabinetWork.Progress cabinetProgress(Db db, long cabinet) {
        CabinetWork.Progress p = new CabinetWork.Progress();
        Set<String> skip = absent(db, cabinet), seen = new HashSet<>();
        for (Stage s : stages) {
            for (String n : s.nodes) if (!skip.contains(n) && seen.add(n)) mark(p, db, cabinet, n, true);
            for (String n : s.install) if (!skip.contains(n) && seen.add(n)) mark(p, db, cabinet, n, false);
        }
        for (ContentValues w : db.wires(cabinet)) {
            Wiring.State st = Db.state(w);
            if (st.needA) { p.ends++; if (st.doneA) p.endsDone++; }
            if (st.needB) { p.ends++; if (st.doneB) p.endsDone++; }
            if (st.needSleeve) { p.special += st.sleeves(); p.specialDone += st.sleevesDone(); }
        }
        return p;
    }

    /** Progress of one stage: its assembly units and its wire ends (and the sleeves of loose cores at «rest»). */
    CabinetWork.Progress progress(Db db, long cabinet, int i) {
        CabinetWork.Progress p = new CabinetWork.Progress();
        Set<String> skip = absent(db, cabinet);
        for (String n : stages.get(i).nodes) if (!skip.contains(n)) mark(p, db, cabinet, n, true);
        for (String n : stages.get(i).install) if (!skip.contains(n)) mark(p, db, cabinet, n, false);
        for (ContentValues w : db.wires(cabinet)) {
            Wiring.State st = Db.state(w);
            // the sleeve is counted where the stage's queue can reach it (audit 26.10.2026)
            if (sleeveStages(w).contains(i)) { p.special += st.sleeves(); p.specialDone += st.sleevesDone(); }
            int m = ends(w, i);
            if ((m & 1) != 0 && st.needA) { p.ends++; if (st.doneA) p.endsDone++; }
            if ((m & 2) != 0 && st.needB) { p.ends++; if (st.doneB) p.endsDone++; }
        }
        return p;
    }
}
