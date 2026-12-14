package ru.electromontazh.lite;

import android.content.ContentValues;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * model/model.json of a type package (role {@code model}, docs/CABINET_PACKAGE_RU.md): which 3D packages fit the type,
 * how «Состав модели» groups the model's nodes into units and stages, the zones and panels of the scheme and its tables
 * (STEP places, object nodes, harness routes). A type without the file has no model and a scheme of its own nodes.
 */
final class TypeModel {
    static final String FORMAT = "electromontazh-model";

    /** One rule «part of the model → stage»: a range of unit numbers, a group of the scene, or a word of the part's name. */
    static final class Rule {
        int from = -1, to = -1, stage;
        String group = "", part = "";
        boolean matches(Integer n, String sceneGroup, String label) {
            if (from >= 0) return n != null && n >= from && n <= to;
            if (!group.isEmpty()) return n == null && group.equals(sceneGroup);
            return !part.isEmpty() && label.toLowerCase(java.util.Locale.ROOT).contains(part);
        }
    }

    /** How «Состав модели» reads the scene: units by the node name, their names from the specification, stages. */
    static final class Tree {
        /** No model: no units, nothing staged. */
        static final Tree NONE = new Tree();
        Pattern unitNode, unitDesignation, unitCode, consumables;
        String unitLabel = "{n}";
        final Map<String, String> unitMarks = new HashMap<>();
        /** Scene group → {label, order}: a unit of its own without a number (LA.A01). */
        final Map<String, Object[]> groups = new LinkedHashMap<>();
        final List<Rule> stages = new ArrayList<>(), outside = new ArrayList<>();
        int assemblyUntil;

        /** Number of the unit a scene node stands for ("010"), null when the node is not a numbered unit. */
        String suffix(String nodeName) { Matcher x = unitNode == null ? null : unitNode.matcher(nodeName); return x != null && x.find() ? x.group(1) : null; }

        /** Number of the unit a card stands for: its mark («Каркас» → 010) or its designation; null for anything else. */
        String unitOf(String code) {
            if (unitMarks.containsKey(code)) return unitMarks.get(code);
            Matcher d = unitCode == null ? null : unitCode.matcher(code.trim());
            return d != null && d.matches() ? d.group(1) : null;
        }

        /** Number of the unit a specification row names (its designation), null for other rows. */
        String unitOfRow(String designation) { Matcher x = unitDesignation == null ? null : unitDesignation.matcher(designation); return x != null && x.matches() ? x.group(1) : null; }

        String label(String suffix) { return unitLabel.replace("{n}", suffix); }

        /** Stage of a part of a unit ({@code suffix} null — a group's unit), 0 when no rule says. */
        int stage(String suffix, String sceneGroup, String part) { return first(stages, suffix == null ? null : Integer.valueOf(Integer.parseInt(suffix)), sceneGroup, part); }

        /** Stage of equipment outside the units: only words of its name decide. */
        int outsideStage(String label) { return first(outside, null, "", label); }

        boolean consumable(String name) { return consumables != null && consumables.matcher(name).matches(); }

        private static int first(List<Rule> rules, Integer n, String group, String label) {
            for (Rule r : rules) if (r.matches(n, group, label)) return r.stage;
            return 0;
        }
    }

    /** A surface of the scheme: millimetres of the panel, its drawing (a file of the package) when the model fits. */
    static final class Panel { String key, title, hint, drawing; float l, t, w, h; }

    final String type, variant;
    final Set<String> models = new HashSet<>();
    final Tree tree;
    /** Zones of «Расключение» and of the scheme in their order: key → title. */
    final Map<String, String> zones = new LinkedHashMap<>();
    final Map<String, String> assemblyZones = new HashMap<>();
    final List<Panel> panels = new ArrayList<>();
    private final String stepPlacesFile, objectNodesFile, routesFile;
    private final Map<String, byte[]> files;
    private Map<String, String[]> stepPlaces;
    private Map<String, List<Layout.ObjectNode>> objectNodes;
    private List<String[]> objectRows;
    private Map<String, List<String[]>> routes;

    private TypeModel(JSONObject o, Map<String, byte[]> files) throws JSONException {
        this.files = files;
        if (!FORMAT.equals(o.optString("format")) || o.optInt("schema") != 1) throw new JSONException("format " + o.optString("format"));
        JSONObject applies = o.optJSONObject("applies_to");
        type = applies == null ? "" : applies.optString("type_code");
        variant = applies == null ? "" : applies.optString("variant_code");
        JSONArray ms = o.optJSONArray("models");
        if (ms != null) for (int i = 0; i < ms.length(); i++) models.add(ms.getString(i));
        JSONObject t = o.optJSONObject("tree");
        tree = t == null ? Tree.NONE : tree(t);
        JSONArray zs = o.optJSONArray("zones");
        if (zs != null) for (int i = 0; i < zs.length(); i++) zones.put(zs.getJSONObject(i).getString("key"), zs.getJSONObject(i).optString("title"));
        JSONObject az = o.optJSONObject("assembly_zones");
        if (az != null) for (java.util.Iterator<String> it = az.keys(); it.hasNext(); ) { String k = it.next(); assemblyZones.put(k, az.getString(k)); }
        JSONArray ps = o.optJSONArray("panels");
        if (ps != null) for (int i = 0; i < ps.length(); i++) {
            JSONObject p = ps.getJSONObject(i); JSONArray mm = p.getJSONArray("mm"); Panel x = new Panel();
            x.key = p.getString("key"); x.title = p.optString("title"); x.hint = p.optString("hint"); x.drawing = p.optString("drawing");
            x.l = (float) mm.getDouble(0); x.t = (float) mm.getDouble(1); x.w = (float) mm.getDouble(2); x.h = (float) mm.getDouble(3);
            panels.add(x);
        }
        stepPlacesFile = o.optString("step_places"); objectNodesFile = o.optString("object_nodes"); routesFile = o.optString("routes");
    }

    private static Tree tree(JSONObject t) throws JSONException {
        Tree x = new Tree();
        x.unitNode = pattern(t, "unit_node"); x.unitDesignation = pattern(t, "unit_designation"); x.unitCode = pattern(t, "unit_code"); x.consumables = pattern(t, "consumables");
        x.unitLabel = t.optString("unit_label", "{n}");
        JSONObject marks = t.optJSONObject("unit_marks");
        if (marks != null) for (java.util.Iterator<String> it = marks.keys(); it.hasNext(); ) { String k = it.next(); x.unitMarks.put(k, marks.getString(k)); }
        JSONArray gs = t.optJSONArray("groups");
        if (gs != null) for (int i = 0; i < gs.length(); i++) { JSONObject g = gs.getJSONObject(i); x.groups.put(g.getString("group"), new Object[]{g.optString("label"), g.optInt("order")}); }
        rules(t.optJSONArray("stages"), x.stages); rules(t.optJSONArray("outside_stages"), x.outside);
        x.assemblyUntil = t.optInt("assembly_until");
        return x;
    }

    private static Pattern pattern(JSONObject t, String key) throws JSONException {
        String s = t.optString(key);
        try { return s.isEmpty() ? null : Pattern.compile(s); } catch (java.util.regex.PatternSyntaxException e) { throw new JSONException("tree." + key); }
    }

    private static void rules(JSONArray a, List<Rule> out) throws JSONException {
        if (a != null) for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i); Rule r = new Rule();
            JSONArray u = o.optJSONArray("units");
            if (u != null) { r.from = u.getInt(0); r.to = u.getInt(1); }
            r.group = o.optString("group"); r.part = o.optString("part").toLowerCase(java.util.Locale.ROOT); r.stage = o.getInt("stage");
            out.add(r);
        }
    }

    private static final Map<String, TypeModel> CACHE = new HashMap<>();

    /** The model of a package, read once per package; null when the type has none (or it is unreadable). */
    static synchronized TypeModel of(TypePackage.Pkg p) {
        String path = p == null ? null : p.assets.get("model");
        if (path == null || !p.files.containsKey(path)) return null;
        String key = p.sha256 + "|" + p.fileName;
        if (!CACHE.containsKey(key)) {
            TypeModel m = null;
            try { m = new TypeModel(new JSONObject(new String(p.files.get(path), StandardCharsets.UTF_8)), p.files); }
            catch (JSONException e) { android.util.Log.w("TypeModel", p.fileName + ": " + path + " not read", e); }
            CACHE.put(key, m);
        }
        return CACHE.get(key);
    }

    /** The model of a cabinet's type, null when its type has none. */
    static TypeModel of(Db db, long cabinet) {
        if (cabinet < 0) return null;
        CabinetProfile r = CabinetWork.route(db, cabinet);
        return r == null ? null : of(r.pkg);
    }

    /** The model's own tables (drawings, STEP places, object nodes) describe this cabinet: its variant is the model's. */
    boolean fits(ContentValues cabinet) { return cabinet != null && variant.equals(Db.s(cabinet, "variant_code")); }

    /**
     * Whether a 3D package (cabinet3d.json) is this type's model: it names the type ({@code applies_to.type_code}, or
     * {@code cabinetType} in a package made before the field) and has a schema the type accepts (model.json models).
     */
    boolean accepts(JSONObject meta) {
        String schema=meta.optString("schema");
        return type.equals(Model3d.typeOf(meta)) && models.contains(schema);
    }

    /** Package applicability is checked on import and again on use, including direct entry from a card. */
    static boolean acceptsModel(android.content.Context c,JSONObject meta,String family,boolean importing) {
        String type=Model3d.typeOf(meta);
        if (type.isEmpty() || !(type+"-"+family+"-3d-package-v1").equals(meta.optString("schema"))) return false;
        if (c instanceof MainActivity a && a.db!=null && a.cabinet>=0) {
            TypeModel model=of(a.db,a.cabinet);
            if (model!=null && type.equals(model.type)) {
                ContentValues row=a.db.one("cabinets",a.cabinet);
                return row!=null && model.accepts(meta) && applies(meta,Db.s(row,"variant_code"),Db.s(row,"revision_code"));
            }
            if (!importing) return false;
        }
        for (TypePackage.Pkg p:TypeStore.all(c)) if (type.equals(p.type)) {
            TypeModel model=of(p);
            if (model!=null && model.accepts(meta) && applies(meta,p.variant,p.revision)) return true;
        }
        return false;
    }

    private static boolean applies(JSONObject meta,String variant,String revision) {
        JSONObject a=meta.optJSONObject("applies_to");
        return compatible(meta,variant,revision) && (a==null || compatible(a,variant,revision));
    }

    private static boolean compatible(JSONObject o,String variant,String revision) {
        for (String key:new String[]{"variant_code","variant"}) if (o.has(key) && !variant.equals(o.optString(key))) return false;
        for (String key:new String[]{"revision_code","revision"}) if (o.has(key) && !revision.equals(o.optString(key))) return false;
        return true;
    }

    byte[] file(String path) { return path == null || path.isEmpty() ? null : files.get(path); }

    private String text(String path) { byte[] b = file(path); return b == null ? "" : new String(b, StandardCharsets.UTF_8); }

    synchronized Map<String, String[]> stepPlaces() { if (stepPlaces == null) stepPlaces = Layout.parseStepPlaces(text(stepPlacesFile)); return stepPlaces; }

    synchronized Map<String, List<Layout.ObjectNode>> objectNodes() { if (objectNodes == null) objectNodes = Layout.parseObjectNodes(text(objectNodesFile)); return objectNodes; }

    /** object_nodes.csv as rows (object, node, …) for the 3D screen. */
    synchronized List<String[]> objectRows() {
        if (objectRows == null) {
            List<String[]> rows = new ArrayList<>();
            for (List<String> row : Csv.parse(text(objectNodesFile))) {
                String[] f = row.toArray(new String[0]);
                if (f.length >= 2 && !f[0].isEmpty() && !"object".equals(f[0])) rows.add(f);
            }
            objectRows = Collections.unmodifiableList(rows);
        }
        return objectRows;
    }

    synchronized Map<String, List<String[]>> routes() { if (routes == null) routes = Layout.parseRoutes(text(routesFile)); return routes; }
}
