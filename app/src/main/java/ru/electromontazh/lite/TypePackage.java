package ru.electromontazh.lite;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Package of a cabinet type (docs/CABINET_PACKAGE_RU.md, owner 08.11.2026): one ZIP per type, subtype and revision,
 * built on the engineer's PC (tools/pack) with every stage list already resolved, so the tablet runs a new type without a
 * new APK. The file comes from outside: everything is checked here again, in memory, before anything is written.
 */
final class TypePackage {
    private TypePackage() { }

    static final String FORMAT = "electromontazh-cabinet-package", MANIFEST = "type.json";
    static final int SCHEMA = 2, ROUTE_SCHEMA = 2, MAX_FILES = 500;
    static final long MAX_TOTAL = 150L << 20, MAX_GLB = 100_000_000L;
    static final String[] REQUIRED = {"parts.csv", "wires.csv", "route.json"};
    /** Columns of objects.csv by name: code, title, kind and stage are required; card and part say how the stage screen shows a mark. */
    static final List<String> OBJECT_COLS = java.util.Arrays.asList("code", "title", "kind", "stage", "node", "note", "card", "part", "parent", "name", "model", "zone"),
            OBJECT_NEED = java.util.Arrays.asList("code", "title", "kind", "stage"),
            CARDS = java.util.Arrays.asList("unit", "panel", "device", "connector", "position", "none");
    /** Columns of nodes.csv (schema 2); name is required, a parent stands above its children. */
    static final List<String> NODE_COLS = java.util.Arrays.asList("name", "parent", "order", "prefixes", "hint");
    /** Header of renames.csv (schema 2). */
    static final String RENAMES_HEADER = "table;old;new;field;was;now;keep;reason";
    private static final Pattern PATH = Pattern.compile("[A-Za-z0-9._-]+(/[A-Za-z0-9._-]+)*"),
            CODE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*"), ROLE = Pattern.compile("[a-z][a-z0-9_]*");

    static boolean validVariantCode(String code) { return code.isEmpty() || CODE.matcher(code).matches(); }

    static final class Stage {
        final int n; final String title, view;
        final List<String> norms = new ArrayList<>();
        /** Cards of the stage screen in order (a mark's code or a node's name); reference rows (part keys) in order. */
        final List<String> cards = new ArrayList<>(), reference = new ArrayList<>();
        /** Caption of the stage's own wire list on its screen; empty — no list, the wires open through «Подключение по жилам». */
        String wireList = "";
        /** Title of the stage's queue in «Расключение»; empty — the stage has no queue of its own there. */
        String queue = "";
        final List<Integer> warnUnmarked = new ArrayList<>();
        Stage(int n, String title, String view) { this.n = n; this.title = title; this.view = view; }
    }

    /**
     * One «Установлено» / «Сборка выполнена» mark: a row of objects.csv, or a row of parts.csv with its object code.
     * partKey: the row of parts.csv that is this mark; link: the row a card of objects.csv covers (its column part), listed
     * with the card, not as a fastener — a device's own row: the device and its row are one mark. card: how the stage
     * screen shows it (unit, panel, device, connector, position, none); note: the card's subtitle; parent: the unit a
     * connector belongs to (LA.A01.X2 of LA.A01); name, model: what the fitter reads for a device and its pins.
     */
    static final class Mark {
        final String code, title, kind, node, partKey, link, card, note, parent, name, model; final int stage;
        /** Zone of the scheme the device or connector stands in (model.json zones); its parent's when empty. */
        String zone = "";
        Mark(String code, String title, String kind, int stage, String node, String partKey, String link, String card, String note) {
            this(code, title, kind, stage, node, partKey, link, card, note, "", "", "");
        }
        Mark(String code, String title, String kind, int stage, String node, String partKey, String link, String card, String note, String parent, String name, String model) {
            this.code = code; this.title = title; this.kind = kind; this.stage = stage; this.node = node; this.partKey = partKey; this.link = link; this.note = note;
            this.card = !card.isEmpty() ? card : code.startsWith("BOM|") ? "position" : node.isEmpty() ? "none" : "unit";
            this.parent = parent; this.name = name; this.model = model;
        }
        /** The row that is this mark: its parts.csv row or the row of a «BOM|» code; empty — none (a cabinet without it has no such work). */
        String own() { return !partKey.isEmpty() ? partKey : code.startsWith("BOM|") ? code.substring(4) : ""; }
        /** The composition row shown with this mark: its own, or the row its card stands for. */
        String part() { return own().isEmpty() ? link : own(); }
        boolean assembly() { return "assembly".equals(kind); }
    }

    /** One rule of route.json {@code wire_rules}: an end it takes goes to its stage (tools/pack/wiring.py, the same words). */
    static final class WireRule {
        final int stage; final String end;
        WireRule(int stage, String end) { this.stage = stage; this.end = end; }
    }

    /** A node of the cabinet tree (nodes.csv): created before the composition is loaded, in the file's order. */
    static final class Node {
        final String name, parent, prefixes, hint; final int order;
        Node(String name, String parent, int order, String prefixes, String hint) {
            this.name = name; this.parent = parent; this.order = order; this.prefixes = prefixes; this.hint = hint;
        }
    }

    /**
     * A line of renames.csv: what an older cabinet of the type lacks — a node under its earlier name, a row the package
     * added (old empty), a row under its earlier key, a field of a row before a correction (field, was → now).
     */
    static final class Rename {
        final String table, old, key, field, was, now, reason; final boolean keep;
        Rename(String table, String old, String key, String field, String was, String now, boolean keep, String reason) {
            this.table = table; this.old = old; this.key = key; this.field = field; this.was = was; this.now = now; this.keep = keep; this.reason = reason;
        }
    }

    static final class Pkg {
        String type = "", designation = "", name = "", variant = "", variantName = "", baseRevision = "", baseSha256 = "";
        String revision = "", revisionTitle = "", revisionDate = "", revisionNote = "", wiresFormat = "csv", fileName = "", sha256 = "";
        boolean synthetic;
        int defaultStage, schema;
        final Map<String, byte[]> files = new LinkedHashMap<>();
        final Map<String, String> assets = new LinkedHashMap<>();
        ImportModel.Parsed parts, wires, passport;
        final List<Stage> stages = new ArrayList<>();
        final List<Mark> marks = new ArrayList<>();
        final List<Node> nodes = new ArrayList<>();
        final List<Rename> renames = new ArrayList<>();
        /** Part key → why the row is not applied to the product (parts.csv not_applied): kept in the data, out of every count. */
        final Map<String, String> notApplied = new HashMap<>();
        /** Wire key → {stage of the «from» end, stage of the «to» end}; 0 = in no stage. */
        final Map<String, int[]> wireStages = new LinkedHashMap<>();
        /** Wire key → stages that count its sleeve (reserve cambric, open end). */
        final Map<String, List<Integer>> sleeves = new LinkedHashMap<>();
        /** Wire key → its row: a wire of the cabinet whose ends are as here keeps the stages of the package. */
        final Map<String, ImportModel.Row> wireRows = new HashMap<>();
        /** Ordered «end → stage» for a wire added on site or moved against the package (schema 2); empty — default_stage. */
        final List<WireRule> wireRules = new ArrayList<>();
        /** Ground points of the type for the rule «pe». */
        String ground = Db.GROUND_PREFIXES;
        final List<String> errors = new ArrayList<>();
        /** Revision codes of earlier cabinets of the type this revision takes when no row tells (type.json revision.replaces; "" — no code). */
        final List<String> replaces = new ArrayList<>();
        private final Map<String, JSONObject> docs = new HashMap<>();

        /** A document of the package by its role (qa/tp.json → «tp»), read once; empty when the package has none. Read-only. */
        synchronized JSONObject doc(String role) {
            if (!docs.containsKey(role)) {
                byte[] b = files.get(assets.get(role));
                JSONObject o = new JSONObject();
                try { if (b != null) o = new JSONObject(new String(b, StandardCharsets.UTF_8)); }
                catch (JSONException e) { android.util.Log.w("TypePackage", fileName + ": " + assets.get(role) + " not read", e); }
                docs.put(role, o);
            }
            return docs.get(role);
        }
        boolean ok() {
            return errors.isEmpty() && parts != null && wires != null && parts.ok() && wires.ok() && (passport == null || passport.ok());
        }
    }

    /** Reads and checks a package. A file that is not a sound package throws with the reason in words; data errors go to {@link Pkg#errors}. */
    static Pkg read(byte[] zip, String fileName) throws IOException {
        Pkg p = new Pkg();
        p.fileName = fileName; p.sha256 = UdxModelRepository.sha256(zip);
        unzip(zip, p.files);
        byte[] meta = p.files.get(MANIFEST);
        if (meta == null) throw new IOException("Not in the bag " + MANIFEST + " — it's not a bag like a cabinet");
        try { manifest(new JSONObject(new String(meta, StandardCharsets.UTF_8)), p); }
        catch (JSONException e) { throw new IOException(MANIFEST + " damaged: " + e.getMessage()); }
        for (String need : REQUIRED) if (!p.files.containsKey(need)) throw new IOException("No mandatory file " + need);
        try { route(new JSONObject(text(p, "route.json")), p); }
        catch (JSONException e) { throw new IOException("240.jconcial damaged: " + e.getMessage()); }
        ImportModel.Parsed[] t = tables(p);
        p.parts = t[0]; p.wires = t[1]; p.passport = t[2];
        for (ImportModel.Parsed x : new ImportModel.Parsed[]{p.parts, p.wires, p.passport})
            if (x != null) for (String e : x.errors) p.errors.add(x.type + ": " + e);
        if (p.files.containsKey("nodes.csv")) {
            if (p.schema < 2) p.errors.add("the only thing that's available is diagram 2: in the first place.jcyn needs s172");
            nodes(p);
        }
        if (p.files.containsKey("renames.csv")) {
            if (p.schema < 2) p.errors.add("re between.CSV is only available in diagram 2: in 1x1.jclon needs sc19-2");
            if (p.parts.ok() && p.wires.ok()) renames(p);
        }
        if (p.files.containsKey("step_places.csv")) { // the instance's map takes them as they are (TypeStore)
            String places = Csv.decode(p.files.get("step_places.csv"));
            int rows = 0;
            for (List<String> r : Csv.parse(places)) if (!r.isEmpty() && !"device".equals(r.get(0)) && !String.join("", r).trim().isEmpty()) rows++;
            if (rows != Layout.parseStepPlaces(places).size()) p.errors.add("kP_21s.CSV: Re-engineer, row without panel or fraction outside 0.1");
        }
        Set<String> codes = new HashSet<>();
        if (p.files.containsKey("objects.csv")) objects(p, codes);
        stageColumns(p, codes);
        return p;
    }

    private static void unzip(byte[] zip, Map<String, byte[]> files) throws IOException {
        long total = 0;
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                String n = e.getName();
                if (e.isDirectory() || !PATH.matcher(n).matches() || ("/" + n + "/").contains("/../"))
                    throw new IOException("Unacceptable name in the package: " + n);
                if (files.containsKey(n)) throw new IOException("File repeated in package: " + n);
                if (files.size() == MAX_FILES) throw new IOException("There's more in the bag " + MAX_FILES + " files");
                ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] buf = new byte[65536];
                for (int k; (k = z.read(buf)) > 0; ) { total += k; if (total > MAX_TOTAL) throw new IOException("Unpacked package above 150 MB"); out.write(buf, 0, k); }
                files.put(n, out.toByteArray());
            }
        } catch (java.util.zip.ZipException | java.io.EOFException e) {
            throw new IOException("Package file damaged or cut (not read as ZIP))" + (e.getMessage() == null ? "" : ": " + e.getMessage()));
        }
        if (files.isEmpty()) throw new IOException("Package File, empty or not ZIP");
    }

    private static void manifest(JSONObject m, Pkg p) throws IOException, JSONException {
        if (!FORMAT.equals(m.optString("format"))) throw new IOException("It's not a package like a cabinet " + FORMAT + ")");
        int schema = m.optInt("schema", 0);
        if (schema < 1) throw new IOException(MANIFEST + ": the version of the diagram shall be a whole number from 1");
        if (schema > SCHEMA) throw new IOException("Package diagram " + schema + ", and that app only knows until " + SCHEMA + ": need a new version of the application");
        p.schema = schema;
        JSONObject t = m.optJSONObject("type"), r = m.optJSONObject("revision"), v = m.optJSONObject("variant");
        if (t == null || r == null) throw new IOException(MANIFEST + ": no type or version description");
        p.type = t.optString("code"); p.designation = t.optString("designation"); p.name = t.optString("name").trim();
        p.revision = r.optString("code"); p.revisionTitle = r.optString("title"); p.revisionDate = r.optString("date"); p.revisionNote = r.optString("note");
        JSONArray rep = r.optJSONArray("replaces");
        for (int i = 0; rep != null && i < rep.length(); i++) p.replaces.add(rep.optString(i));
        if (v != null) {
            p.variant = v.optString("code"); p.variantName = v.optString("name");
            JSONObject base = v.optJSONObject("base");
            if (base != null) { p.baseRevision = base.optString("revision"); p.baseSha256 = base.optString("sha256"); }
        }
        if (!CODE.matcher(p.type).matches()) throw new IOException(MANIFEST + ": type code «" + p.type + "» — latin only, numbers and -_.");
        if (!CODE.matcher(p.revision).matches()) throw new IOException(MANIFEST + ": version code «" + p.revision + "» — latin only, numbers and -_.");
        if (!validVariantCode(p.variant)) throw new IOException(MANIFEST + ": type code «" + p.variant + "» — latin only, numbers and -_.");
        if (p.name.isEmpty()) throw new IOException(MANIFEST + ": no type name");
        p.synthetic = m.optBoolean("synthetic");
        p.wiresFormat = m.optString("wires_format", "csv");
        if (!"csv".equals(p.wiresFormat) && !"excel".equals(p.wiresFormat)) throw new IOException(MANIFEST + ": format of the table of connections «" + p.wiresFormat + "» — I need CSV or 190");
        // the described files must be exactly the files in the ZIP: a name listed twice must not cover an unchecked file
        JSONArray list = m.optJSONArray("files");
        Map<String, JSONObject> described = new LinkedHashMap<>();
        for (int i = 0; list != null && i < list.length(); i++) {
            JSONObject f = list.getJSONObject(i);
            if (described.put(f.optString("path"), f) != null) throw new IOException(MANIFEST + ": file described twice: " + f.optString("path"));
        }
        Set<String> present = new TreeSet<>(p.files.keySet()); present.remove(MANIFEST);
        if (!present.equals(new TreeSet<>(described.keySet())))
            throw new IOException("The package composition is not the same as the description: in ZIP " + present + ", in the description " + new TreeSet<>(described.keySet()));
        for (Map.Entry<String, JSONObject> e : described.entrySet()) {
            byte[] data = p.files.get(e.getKey());
            if (e.getValue().optLong("bytes", -1) != data.length) throw new IOException(e.getKey() + ": size did not match the description");
            if (!UdxModelRepository.sha256(data).equals(e.getValue().optString("sha256"))) throw new IOException(e.getKey() + ": s-I did not match");
            boolean glb = data.length >= 4 && data[0] == 'g' && data[1] == 'l' && data[2] == 'T' && data[3] == 'F';
            if (e.getKey().toLowerCase(java.util.Locale.ROOT).endsWith(".glb") && (data.length > MAX_GLB || !glb))
                throw new IOException(e.getKey() + ": not GLB or more than 100 MB");
        }
        JSONObject assets = m.optJSONObject("assets");
        if (assets != null) for (java.util.Iterator<String> it = assets.keys(); it.hasNext(); ) {
            String role = it.next(), path = assets.optString(role);
            if (!ROLE.matcher(role).matches()) throw new IOException(MANIFEST + ": role «" + role + "» — latin, line, figures and _");
            if (!present.contains(path)) throw new IOException(MANIFEST + ": role «" + role + "» indicates file " + path + ", the one that's not in the bag");
            p.assets.put(role, path);
        }
    }

    private static void route(JSONObject r, Pkg p) throws IOException, JSONException {
        if (!CabinetProfile.FORMAT.equals(r.optString("format")) || r.optInt("schema") != ROUTE_SCHEMA)
            throw new IOException("1978.jc: needed " + CabinetProfile.FORMAT + ", schema " + ROUTE_SCHEMA);
        if (!p.type.equals(r.optString("type"))) throw new IOException("240.jcon: route for type «" + r.optString("type") + "», a package — «" + p.type + "»");
        JSONArray arr = r.optJSONArray("stages");
        if (arr == null || arr.length() == 0) throw new IOException("240.jcon: No steps");
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            if (o.optInt("n") != i + 1) throw new IOException("1978.jcon: phase " + (i + 1) + " has a number " + o.opt("n") + " — the numbers are running straight with 1");
            Stage s = new Stage(i + 1, o.optString("title").trim(), o.optString("view").trim());
            if (s.title.isEmpty()) throw new IOException("1978.jcon: phase " + (i + 1) + ": no name");
            JSONArray norms = o.optJSONArray("norms"), warn = o.optJSONArray("warn_unmarked");
            for (int j = 0; norms != null && j < norms.length(); j++) s.norms.add(norms.getString(j));
            JSONArray cards = o.optJSONArray("cards"), reference = o.optJSONArray("reference");
            for (int j = 0; cards != null && j < cards.length(); j++) s.cards.add(cards.getString(j).trim());
            for (int j = 0; reference != null && j < reference.length(); j++) s.reference.add(reference.getString(j).trim());
            s.wireList = o.optString("wire_list").trim();
            s.queue = o.optString("queue").trim();
            for (int j = 0; warn != null && j < warn.length(); j++) {
                int w = warn.optInt(j, 0);
                if (w < 1 || w > arr.length()) throw new IOException("1978.jcon: phase " + (i + 1) + ": (i) The following " + warn.opt(j) + " no");
                s.warnUnmarked.add(w);
            }
            p.stages.add(s);
        }
        p.defaultStage = r.optInt("default_stage", 0);
        if (p.defaultStage < 1 || p.defaultStage > p.stages.size()) throw new IOException("route.json: default_stage " + r.opt("default_stage") + " — there is no such stage");
        JSONArray rules = r.optJSONArray("wire_rules");
        if (rules == null) return;
        if (p.schema < 2) throw new IOException("it's only in the diagram 2:");
        p.ground = r.optString("ground", Db.GROUND_PREFIXES);
        for (int i = 0; i < rules.length(); i++) {
            JSONObject x = rules.optJSONObject(i);
            String where = "240.jc " + (i + 1), end = x == null ? "" : x.optString("end").trim();
            int stage = x == null ? 0 : x.optInt("stage", 0);
            if (stage < 1 || stage > p.stages.size()) throw new IOException(where + ": phase " + (x == null ? rules.opt(i) : x.opt("stage")) + " no");
            if (end.isEmpty()) throw new IOException(where + ": no rule of the end (end))");
            if (end.startsWith("re:")) try { Pattern.compile(end.substring(3)); }
                catch (java.util.regex.PatternSyntaxException e) { throw new IOException(where + ": expression «" + end.substring(3) + "» not read"); }
            p.wireRules.add(new WireRule(stage, end));
        }
    }

    private static void nodes(Pkg p) {
        List<List<String>> rows = Csv.parse(text(p, "nodes.csv"));
        List<String> head = rows.isEmpty() ? new ArrayList<String>() : rows.get(0);
        if (!head.contains("name") || !NODE_COLS.containsAll(head)) { p.errors.add("217.CSV: columns " + String.join(";", NODE_COLS) + ", mandatory"); return; }
        Set<String> seen = new HashSet<>();
        for (int i = 1; i < rows.size(); i++) {
            List<String> r = rows.get(i);
            String where = "comment.CSV, line " + (i + 1), name = cell(r, head.indexOf("name")), parent = cell(r, head.indexOf("parent")), order = cell(r, head.indexOf("order"));
            if (name.isEmpty()) { p.errors.add(where + ": no no node name"); continue; }
            // a parent above its child: the tree has no loops and is built in one pass
            if (!parent.isEmpty() && !seen.contains(ImportModel.normKey(parent))) p.errors.add(where + ": parent «" + parent + "» not above in file");
            if (!seen.add(ImportModel.normKey(name))) p.errors.add(where + ": knot «" + name + "» I already have");
            if (!order.isEmpty() && !order.matches("-?[0-9]{1,6}")) { p.errors.add(where + ": order «" + order + "» — total number"); continue; }
            p.nodes.add(new Node(name, parent, order.isEmpty() ? 900 : Integer.parseInt(order), cell(r, head.indexOf("prefixes")), cell(r, head.indexOf("hint"))));
        }
    }

    /** Every line leads to this package: a renamed node is in nodes.csv, a row is in parts.csv, a correction gives the cell of wires.csv. */
    private static void renames(Pkg p) {
        List<List<String>> rows = Csv.parse(text(p, "renames.csv"));
        if (rows.isEmpty() || !RENAMES_HEADER.equals(String.join(";", rows.get(0)))) { p.errors.add("re17s.CSV: the title should be " + RENAMES_HEADER); return; }
        Set<String> nodes = new HashSet<>();
        for (Node n : p.nodes) nodes.add(ImportModel.normKey(n.name));
        Map<String, ImportModel.Row> parts = new HashMap<>(), wires = new HashMap<>();
        for (ImportModel.Row r : p.parts.rows) parts.put(r.key, r);
        for (ImportModel.Row r : p.wires.rows) wires.put(r.key, r);
        for (int i = 1; i < rows.size(); i++) {
            List<String> r = rows.get(i);
            String where = "reges.CSV, line " + (i + 1), table = cell(r, 0), old = cell(r, 1), key = cell(r, 2), field = cell(r, 3), keep = cell(r, 6);
            Rename x = new Rename(table, old, key, field, cell(r, 4), cell(r, 5), "1".equals(keep), cell(r, 7));
            if (x.reason.isEmpty()) p.errors.add(where + ": no reason");
            if (!keep.isEmpty() && !"1".equals(keep)) p.errors.add(where + ": 1998 - 1 or empty");
            if ("node".equals(table)) {
                if (old.isEmpty() || !nodes.contains(ImportModel.normKey(key)) || !field.isEmpty()) { p.errors.add(where + ": knot is the previous name and name from the journal.CSV"); continue; }
            } else if ("parts".equals(table)) {
                if (!parts.containsKey(key) || !field.isEmpty()) { p.errors.add(where + ": line «" + key + "» no, not in the \"Q\".CSV\""); continue; }
            } else if ("wires".equals(table)) {
                ImportModel.Row w = wires.get(old);
                if (w == null || !key.isEmpty() || !ImportModel.WIRE_CONTENT.contains(field)) { p.errors.add(where + ": the key is the line"); continue; }
                if (!w.get(field).equals(x.now)) p.errors.add(where + ": edit «" + x.now + "», and in.CSV «" + w.get(field) + "»");
            } else { p.errors.add(where + ": let's go"); continue; }
            p.renames.add(x);
        }
    }

    private static void objects(Pkg p, Set<String> codes) {
        List<List<String>> rows = Csv.parse(text(p, "objects.csv"));
        List<String> head = rows.isEmpty() ? new ArrayList<String>() : rows.get(0);
        if (!head.containsAll(OBJECT_NEED) || !OBJECT_COLS.containsAll(head)) {
            p.errors.add("\"20.CSV: columns " + String.join(";", OBJECT_COLS) + ", mandatory " + String.join(";", OBJECT_NEED)); return;
        }
        Set<String> parts = new HashSet<>();
        for (ImportModel.Row r : p.parts.rows) parts.add(r.key);
        for (int i = 1; i < rows.size(); i++) {
            List<String> r = rows.get(i);
            String where = "\"20.CSV, line " + (i + 1), code = cell(r, head.indexOf("code")), kind = cell(r, head.indexOf("kind")),
                    card = cell(r, head.indexOf("card")), part = cell(r, head.indexOf("part"));
            if (code.isEmpty()) { p.errors.add(where + ": no code"); continue; }
            if (!codes.add(code)) p.errors.add(where + ": code «" + code + "» I already have");
            if (!"assembly".equals(kind) && !"install".equals(kind)) p.errors.add(where + ": the number of cases to be considered is between 1 and 10");
            if (cell(r, head.indexOf("title")).isEmpty()) p.errors.add(where + ": no name");
            if (!card.isEmpty() && !CARDS.contains(card)) p.errors.add(where + ": card «" + card + "» — one of the " + String.join(", ", CARDS));
            if (!part.isEmpty() && !parts.contains(part)) p.errors.add(where + ": the lines of composition «" + part + "» no, not in the \"Q\".CSV\"");
            List<Integer> st = stages(cell(r, head.indexOf("stage")), where, p);
            if (st.size() != 1) { p.errors.add(where + ": I need one STEP"); continue; }
            Mark mark = new Mark(code, cell(r, head.indexOf("title")), kind, st.get(0), cell(r, head.indexOf("node")), "", part, card, cell(r, head.indexOf("note")),
                    cell(r, head.indexOf("parent")), cell(r, head.indexOf("name")), cell(r, head.indexOf("model")));
            mark.zone = cell(r, head.indexOf("zone"));
            p.marks.add(mark);
        }
        Set<String> marked = new HashSet<>();
        for (Mark m : p.marks) marked.add(m.code);
        for (Mark m : p.marks) if (!m.parent.isEmpty() && (m.parent.equals(m.code) || !marked.contains(m.parent))) p.errors.add("objects.csv, «" + m.code + "»: parent «" + m.parent + "» no mark");
    }

    /** Stage columns of parts.csv and wires.csv, joined to the import rows by their line (the same Csv.parse rows). */
    private static void stageColumns(Pkg p, Set<String> codes) {
        List<List<String>> parts = Csv.parse(text(p, "parts.csv"));
        int stage = parts.get(0).indexOf("stage"), object = parts.get(0).indexOf("object"), notApplied = parts.get(0).indexOf("not_applied");
        Set<String> keys = new HashSet<>();
        for (ImportModel.Row r : p.parts.rows) {
            keys.add(r.key);
            List<String> line = parts.get(r.line - 1);
            String where = "\"Q.CSV, line " + r.line, obj = cell(line, object), not = cell(line, notApplied);
            List<Integer> st = stages(cell(line, stage), where, p);
            if (!not.isEmpty()) {
                if (!obj.isEmpty() || !st.isEmpty()) p.errors.add(where + ": row \"not applicable\" — without marking and STEP");
                p.notApplied.put(r.key, not);
            }
            if (!obj.isEmpty()) {
                if (st.size() > 1) p.errors.add(where + ": at more than one STEP");
                if (!codes.add(obj)) p.errors.add(where + ": mark code «" + obj + "» I already have");
                if (st.isEmpty()) p.errors.add(where + ": mark «" + obj + "» without phase");
                else p.marks.add(new Mark(obj, r.get("name"), "install", st.get(0), "", r.key, "", "position", ""));
            } else for (int n : st) if (!p.stages.get(n - 1).reference.contains(r.key)) p.stages.get(n - 1).reference.add(r.key); // after the route's own order
        }
        Set<String> names = new HashSet<>(codes);
        for (Node n : p.nodes) names.add(ImportModel.normKey(n.name));
        for (ImportModel.Row r : p.parts.rows) { names.add(ImportModel.normKey(r.get("assembly"))); names.add(ImportModel.normKey(r.get("parent"))); }
        for (Stage s : p.stages) {
            for (String c : s.cards) if (!names.contains(c) && !names.contains(ImportModel.normKey(c))) p.errors.add("1978.jcon: phase " + s.n + ": card «" + c + "» — no mark, no unit of assembly");
            for (String k : s.reference) if (!keys.contains(k)) p.errors.add("1978.jcon: phase " + s.n + ": reference line «" + k + "» no, not in the \"Q\".CSV\"");
        }
        List<List<String>> wires = Csv.parse(text(p, "wires.csv"));
        List<String> head = wires.get(0);
        int a = head.indexOf("stage_a"), b = head.indexOf("stage_b"), sleeve = head.indexOf("sleeve_stages");
        for (ImportModel.Row r : p.wires.rows) {
            List<String> line = wires.get(r.line - 1);
            String where = "CSV, line " + r.line;
            List<Integer> sa = stages(cell(line, a), where, p), sb = stages(cell(line, b), where, p);
            if (sa.size() > 1 || sb.size() > 1) p.errors.add(where + ": at the end more than one stage");
            p.wireStages.put(r.key, new int[]{sa.isEmpty() ? 0 : sa.get(0), sb.isEmpty() ? 0 : sb.get(0)});
            p.wireRows.put(r.key, r);
            List<Integer> sl = stages(cell(line, sleeve), where, p);
            if (!sl.isEmpty()) p.sleeves.put(r.key, Collections.unmodifiableList(sl));
        }
    }

    private static List<Integer> stages(String text, String where, Pkg p) {
        List<Integer> out = new ArrayList<>();
        for (String w : text.trim().split("\\s+")) {
            if (w.isEmpty()) continue;
            int n = w.matches("[0-9]{1,4}") ? Integer.parseInt(w) : 0;
            if (n < 1 || n > p.stages.size()) p.errors.add(where + ": unknown stage " + w + " in route.json");
            else out.add(n);
        }
        return out;
    }

    private static String cell(List<String> row, int i) { return i >= 0 && i < row.size() ? row.get(i).trim() : ""; }

    /** Composition, connections and passport (or null) parsed afresh: a dry run marks the rows it compares, the package's own are shared. */
    static ImportModel.Parsed[] tables(Pkg p) {
        return new ImportModel.Parsed[]{ImportModel.parseParts(text(p, "parts.csv"), ""),
                "excel".equals(p.wiresFormat) ? ImportModel.parseExcelBaseline(text(p, "wires.csv")) : ImportModel.parseWires(text(p, "wires.csv")),
                p.files.containsKey("passport.csv") ? ImportModel.parsePassport(text(p, "passport.csv")) : null};
    }

    private static String text(Pkg p, String name) { return Csv.decode(p.files.get(name)); }

    /** Columns of the package's CSV that the plain CSV import does not use; their presence is not a warning. */
    static final Set<String> STAGE_COLUMNS = new HashSet<>(java.util.Arrays.asList("stage", "object", "not_applied", "stage_a", "stage_b", "sleeve_stages"));
}
