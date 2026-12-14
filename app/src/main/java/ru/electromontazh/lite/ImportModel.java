package ru.electromontazh.lite;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * CSV import without Android dependencies: validation of the WHOLE file, stable record keys
 * and a dry-run plan (new / unchanged / changed / absent in file). Nothing here writes to the DB.
 *
 * Stable keys do not depend on file name or row number, so a renamed or reordered file
 * does not duplicate records and does not lose installation marks.
 */
final class ImportModel {
    private ImportModel() {}

    static final String PARTS = "parts", WIRES = "wires", PASSPORT = "passport";
    static final String V_OK = "ok", V_CHECK = "check", V_NOSRC = "nosrc";
    private static final int MAX_MESSAGES = 60;

    /** Field name -> header aliases (normalized: lower case, ё->е, spaces/dashes -> _). */
    private static final Map<String, String[]> PART_COLS = new LinkedHashMap<>();
    private static final Map<String, String[]> WIRE_COLS = new LinkedHashMap<>();
    private static final Map<String, String[]> PASS_COLS = new LinkedHashMap<>();
    static {
        PART_COLS.put("assembly", new String[]{"assembly", "узел", "разъем", "сборочная_единица"});
        PART_COLS.put("parent", new String[]{"parent", "раздел", "родитель", "группа"});
        PART_COLS.put("pos", new String[]{"position", "pos", "позиция", "поз", "поз."});
        PART_COLS.put("designation", new String[]{"designation", "обозначение"});
        PART_COLS.put("name", new String[]{"name", "наименование"});
        PART_COLS.put("part_type", new String[]{"type", "тип", "вид"});
        PART_COLS.put("unit", new String[]{"unit", "единица", "ед", "ед.", "единица_измерения", "ед._изм."});
        PART_COLS.put("required", new String[]{"required", "количество", "кол_во", "кол-во", "qty"});
        PART_COLS.put("passport", new String[]{"passport", "паспорт", "в_паспорт"});
        PART_COLS.put("note", new String[]{"note", "примечание"});
        PART_COLS.put("verify", new String[]{"verify", "сверка", "статус_сверки"});
        PART_COLS.put("source_ref", new String[]{"source_ref", "источник", "кадр"});

        WIRE_COLS.put("source_key",new String[]{"source_key"});
        WIRE_COLS.put("harness", new String[]{"harness", "жгут"});
        WIRE_COLS.put("cable", new String[]{"cable", "кабель"});
        WIRE_COLS.put("core", new String[]{"core", "жила", "провод", "обозначение", "обозначение_провода", "обозначение_проводов/жил_кабеля"});
        WIRE_COLS.put("from_place", new String[]{"from_place", "место_откуда", "откуда_место"});
        WIRE_COLS.put("from_point", new String[]{"from_device", "from_point", "from", "откуда", "позиция_откуда", "откуда_позиция"});
        WIRE_COLS.put("from_pin", new String[]{"from_pin", "вывод_откуда", "откуда_вывод"});
        WIRE_COLS.put("termin_a", new String[]{"termination_from", "termin_a", "оконцевание_откуда", "откуда_оконцевание"});
        WIRE_COLS.put("to_place", new String[]{"to_place", "место_куда", "куда_место"});
        WIRE_COLS.put("to_point", new String[]{"to_device", "to_point", "to", "куда", "позиция_куда", "куда_позиция"});
        WIRE_COLS.put("to_pin", new String[]{"to_pin", "вывод_куда", "куда_вывод"});
        WIRE_COLS.put("termin_b", new String[]{"termination_to", "termin_b", "оконцевание_куда", "куда_оконцевание"});
        WIRE_COLS.put("cable_mark", new String[]{"cable_mark", "марка", "марка_кабеля", "марка_провода"});
        WIRE_COLS.put("section", new String[]{"section", "сечение", "сечение_мм2", "сечение,_мм2"});
        WIRE_COLS.put("length", new String[]{"length", "длина", "длина_м", "длина,_м"});
        WIRE_COLS.put("article", new String[]{"article", "артикул", "документ", "артикул/документ_на_поставку"});
        WIRE_COLS.put("note", new String[]{"note", "примечание"});
        WIRE_COLS.put("kind", new String[]{"kind", "тип", "тип_операции", "операция"});
        WIRE_COLS.put("verify", new String[]{"verify", "сверка", "статус_сверки"});
        WIRE_COLS.put("source_ref", new String[]{"source_ref", "источник", "кадр"});

        PASS_COLS.put("no", new String[]{"no", "№", "номер", "№_п/п", "n", "п/п"});
        PASS_COLS.put("designation", new String[]{"designation", "обозначение"});
        PASS_COLS.put("name", new String[]{"name", "наименование"});
        PASS_COLS.put("unit", new String[]{"unit", "единица", "ед", "ед.", "единица_измерения"});
        PASS_COLS.put("qty", new String[]{"qty", "количество", "кол_во", "кол-во", "required"});
        PASS_COLS.put("serial_mode", new String[]{"serial", "serial_required", "заводской_номер", "номер_предусмотрен"});
        PASS_COLS.put("positions", new String[]{"positions", "позиции", "позиционное_обозначение", "поз._обозначение", "позиции_в_схеме", "обозначение_в_схеме"});
        PASS_COLS.put("verify", new String[]{"verify", "сверка", "статус_сверки"});
        PASS_COLS.put("source_ref", new String[]{"source_ref", "источник", "кадр"});
    }

    /**
     * Fields compared on re-import. Only columns present in the file are compared, so an older file
     * without a column never "changes" (and never wipes) a value entered in the app.
     */
    static final List<String> PART_CONTENT = Arrays.asList("name", "part_type", "unit", "required", "note");
    static final List<String> WIRE_CONTENT = Arrays.asList("harness", "cable", "core", "from_place", "from_point", "from_pin", "termin_a",
            "to_place", "to_point", "to_pin", "termin_b", "cable_mark", "section", "length", "article", "note", "kind");
    static final List<String> PASS_CONTENT = Arrays.asList("no", "designation", "name", "unit", "qty", "serial_mode", "positions");
    static final Set<String> END_A = new HashSet<>(Arrays.asList("from_place", "from_point", "from_pin"));
    static final Set<String> END_B = new HashSet<>(Arrays.asList("to_place", "to_point", "to_pin"));
    private static final Set<String> NUMERIC = new HashSet<>(Arrays.asList("required", "qty", "section", "length"));

    static final Map<String, String> LABELS = new HashMap<>();
    static {
        String[][] l = {{"name", "name"}, {"part_type", "type"}, {"unit", "unit"}, {"required", "required quantity"}, {"note", "note"},
                {"harness", "harness"}, {"cable", "cable"}, {"core", "conductor"}, {"from_place", "end A location"}, {"from_point", "end A device"},
                {"from_pin", "end A contact"}, {"termin_a", "end A termination"}, {"to_place", "end B location"}, {"to_point", "end B device"},
                {"to_pin", "end B contact"}, {"termin_b", "end B termination"}, {"cable_mark", "cable type"}, {"section", "cross-section"},
                {"length", "length"}, {"article", "part number"}, {"kind", "conductor type"}, {"verify", "verification status"},
                {"no", "item number"}, {"designation", "designation"}, {"qty", "quantity"}, {"serial_mode", "serial number required"},
                {"positions", "positions in wiring table"}, {"source_ref", "source"}};
        for (String[] p : l) LABELS.put(p[0], p[1]);
    }

    static final class Row {
        final int line;
        String key = "";
        final Map<String, String> f = new LinkedHashMap<>();
        final Set<String> changed = new LinkedHashSet<>();
        Row(int line) { this.line = line; }
        String get(String k) { String v = f.get(k); return v == null ? "" : v; }
    }

    static final class Parsed {
        final String type;
        final List<Row> rows = new ArrayList<>();
        final List<String> errors = new ArrayList<>();
        final List<String> warnings = new ArrayList<>();
        final Set<String> compare = new LinkedHashSet<>();
        int errorCount, warningCount;
        Parsed(String type) { this.type = type; }
        boolean ok() { return errorCount == 0; }
        void error(String s) { if (errorCount++ < MAX_MESSAGES) errors.add(s); }
        void warn(String s) { if (warningCount++ < MAX_MESSAGES) warnings.add(s); }
    }

    static final class Plan {
        final Parsed parsed;
        final List<Row> added = new ArrayList<>(), changed = new ArrayList<>(), unchanged = new ArrayList<>(), conflicts = new ArrayList<>();
        final List<String> notes = new ArrayList<>();
        final List<String> missing = new ArrayList<>();
        Plan(Parsed p) { this.parsed = p; }
        /** Changed rows whose only difference is the source reference (no physical field differs). */
        int sourceOnly() { int n = 0; for (Row r : changed) if (SOURCE_ONLY.equals(r.changed)) n++; return n; }
    }

    static String normHeader(String h) {
        return h.trim().toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("[\\s\\-]+", "_");
    }

    static String normKey(String s) { return Wiring.upper(s).replaceAll("\\s+", " "); }

    /**
     * Identity of a conductor: its designation ("1-W.JH012", "LA1305.001"). A bare core label
     * ("Резерв", "3") is qualified by the cable so reserves of different cables never collide.
     */
    static String wireKey(String cable, String core) {
        String c = normKey(cable), k = normKey(core);
        if (k.isEmpty()) return c;
        if (c.isEmpty() || k.contains(c)) return k;
        return c + " / " + k;
    }

    /** Verification status: ok / check / nosrc; blank -> check (imported data is unverified until confirmed). */
    static String parseVerify(String raw) {
        String v = Wiring.upper(raw);
        if (v.isEmpty()) return V_CHECK;
        if (v.equals("OWNER_VERIFIED_OMEGA")) return V_OK; // owner checked the line against «Омега»
        if (v.equals("OK") || v.equals("ДА") || v.startsWith("ПОДТВ") || v.startsWith("СВЕРЕН") || v.startsWith("ДОСТОВЕР")) return V_OK;
        if (v.equals("CHECK") || v.startsWith("УТОЧН") || v.startsWith("ТРЕБУЕТ") || v.startsWith("СВЕРИТЬ") || v.equals("?")) return V_CHECK;
        if (v.equals("NOSRC") || v.startsWith("НЕТ ИСТ") || v.startsWith("НЕТ_ИСТ")) return V_NOSRC;
        return null;
    }

    static String verifyLabel(String v) {
        if (V_OK.equals(v)) return "verified";
        if (V_NOSRC.equals(v)) return "no source";
        return "needs verification";
    }

    static Boolean parseBool(String raw) {
        String v = Wiring.upper(raw);
        if (v.isEmpty()) return null;
        if (v.equals("1") || v.equals("ДА") || v.equals("TRUE") || v.equals("YES") || v.equals("+") || v.equals("Х") || v.equals("X")) return true;
        if (v.equals("0") || v.equals("НЕТ") || v.equals("FALSE") || v.equals("NO") || v.equals("-") || v.equals("—")) return false;
        return null;
    }

    /** Normalized decimal text ("1,5" -> "1.5"); "" for blank or dash; throws for garbage. */
    static String decimal(String raw, String what) {
        String s = raw == null ? "" : raw.trim().replace(String.valueOf((char) 0xA0), "").replace(" ", "");
        if (s.isEmpty() || s.equals("-") || s.equals("—")) return "";
        s = s.replace(',', '.');
        double d;
        try { d = Double.parseDouble(s); } catch (NumberFormatException e) { throw new IllegalArgumentException(what + " is not a number: “" + raw + "”"); }
        if (!Double.isFinite(d) || d < 0) throw new IllegalArgumentException(what + " must be non-negative and finite: “" + raw + "”");
        return fmt(d);
    }

    static String fmt(double d) {
        if (d == Math.rint(d) && Math.abs(d) < 1e12) return String.valueOf((long) d);
        String s = String.format(Locale.ROOT, "%.6f", d);
        s = s.replaceAll("0+$", "");
        return s.endsWith(".") ? s.substring(0, s.length() - 1) : s;
    }

    private static Map<String, Integer> columns(List<String> header, Map<String, String[]> spec, Parsed out) {
        Map<String, Integer> byHeader = new HashMap<>();
        Map<String, String> recognized = new HashMap<>();
        for (Map.Entry<String, String[]> column : spec.entrySet())
            for (String alias : column.getValue()) recognized.put(normHeader(alias),column.getKey());
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < header.size(); i++) {
            String h = normHeader(header.get(i));
            String field = recognized.get(h);
            if (field != null && !seen.add(field))
                out.error("Duplicate column “" + header.get(i).trim() + "”. Keep only one column per field.");
            if (!h.isEmpty() && !byHeader.containsKey(h)) byHeader.put(h, i);
        }
        Map<String, Integer> result = new HashMap<>();
        Set<Integer> used = new HashSet<>();
        for (Map.Entry<String, String[]> e : spec.entrySet()) {
            for (String alias : e.getValue()) {
                Integer idx = byHeader.get(normHeader(alias));
                if (idx != null && !used.contains(idx)) { result.put(e.getKey(), idx); used.add(idx); break; }
            }
        }
        for (int i = 0; i < header.size(); i++) {
            if (!used.contains(i) && !header.get(i).trim().isEmpty() && !TypePackage.STAGE_COLUMNS.contains(header.get(i).trim()))
                out.warn("Column «" + header.get(i).trim() + "» is not used by the app");
        }
        return result;
    }

    private static void comparePresent(Parsed out, List<String> content, Map<String, Integer> cols) {
        for (String f : content) if (cols.containsKey(f)) out.compare.add(f);
        if (cols.containsKey("verify")) out.compare.add("verify");
        if (cols.containsKey("source_ref")) out.compare.add("source_ref");
    }

    private static String cell(List<String> row, Map<String, Integer> cols, String field) {
        Integer i = cols.get(field);
        if (i == null || i >= row.size()) return "";
        return row.get(i).trim();
    }

    private static boolean onlyField(List<String> row, Map<String, Integer> cols, String field) {
        Integer idx = cols.get(field);
        if (idx == null || idx >= row.size() || row.get(idx).trim().isEmpty()) return false;
        for (int i = 0; i < row.size(); i++) if (i != idx && !row.get(i).trim().isEmpty()) return false;
        return true;
    }

    private static List<List<String>> table(String text, Parsed out) {
        List<List<String>> rows;
        try { rows = Csv.parse(text); } catch (IllegalArgumentException e) { out.error(e.getMessage()); return null; }
        if (rows.size() < 2) { out.error("The file must contain a header and at least one data row."); return null; }
        return rows;
    }

    private static void assignKeys(Parsed out, String prefix, String what) {
        Map<String, Integer> seen = new HashMap<>();
        Set<String> assigned = new HashSet<>();
        Map<String, List<Integer>> lines = new LinkedHashMap<>();
        for (Row r : out.rows) {
            String base = prefix + r.key;
            int n = seen.containsKey(base) ? seen.get(base) + 1 : 1;
            seen.put(base, n);
            r.key = n == 1 ? base : base + "#" + n;
            if (!assigned.add(r.key))
                out.error("Line " + r.line + ": duplicate key " + r.key + ". Check the source rows and their identifiers.");
            List<Integer> l = lines.get(base);
            if (l == null) lines.put(base, l = new ArrayList<>());
            l.add(r.line);
        }
        for (Map.Entry<String, List<Integer>> e : lines.entrySet()) {
            if (e.getValue().size() > 1)
                out.warn("Repeated " + what + " " + e.getKey().substring(prefix.length()).replace('|', ' ').trim()
                        + " (lines " + join(e.getValue()) + ") — treated as separate records");
        }
    }

    static String join(List<?> values) {
        StringBuilder b = new StringBuilder();
        for (Object o : values) { if (b.length() > 0) b.append(", "); b.append(o); }
        return b.toString();
    }

    /** Bill of materials. Empty assembly -> defaultAssembly (the open node) or an error. */
    static Parsed parseParts(String text, String defaultAssembly) {
        Parsed out = new Parsed(PARTS);
        List<List<String>> rows = table(text, out);
        if (rows == null) return out;
        Map<String, Integer> cols = columns(rows.get(0), PART_COLS, out);
        if (!cols.containsKey("name")) { out.error("Required column missing: name."); return out; }
        if (!cols.containsKey("required")) { out.error("Required column missing: required."); return out; }
        comparePresent(out, PART_CONTENT, cols);
        for (int i = 1; i < rows.size(); i++) {
            List<String> line = rows.get(i);
            Row r = new Row(i + 1);
            try {
                String assembly = cell(line, cols, "assembly");
                if (assembly.isEmpty()) assembly = defaultAssembly == null ? "" : defaultAssembly.trim();
                if (assembly.isEmpty()) throw new IllegalArgumentException("Missing assembly. Fill in the assembly column or open an assembly first.");
                String name = cell(line, cols, "name");
                if (name.isEmpty()) throw new IllegalArgumentException("empty name");
                String qty = decimal(cell(line, cols, "required"), "Required quantity");
                if (qty.isEmpty()) throw new IllegalArgumentException("Missing required quantity. Check the source document.");
                String verify = parseVerify(cell(line, cols, "verify"));
                if (verify == null) throw new IllegalArgumentException("Verification must be ok, check or nosrc.");
                Boolean pass = parseBool(cell(line, cols, "passport"));
                if (!cell(line, cols, "passport").isEmpty() && pass == null) throw new IllegalArgumentException("Use 1/0 or yes/no for the passport field.");
                String unit = cell(line, cols, "unit");
                r.f.put("assembly", assembly);
                r.f.put("parent", cell(line, cols, "parent"));
                r.f.put("pos", cell(line, cols, "pos"));
                r.f.put("designation", cell(line, cols, "designation"));
                r.f.put("name", name);
                r.f.put("part_type", cell(line, cols, "part_type"));
                r.f.put("unit", unit.isEmpty() ? "pcs" : unit);
                r.f.put("required", qty);
                r.f.put("passport", Boolean.TRUE.equals(pass) ? "1" : "0");
                r.f.put("note", cell(line, cols, "note"));
                r.f.put("verify", verify);
                r.f.put("source_ref", cell(line, cols, "source_ref"));
                String pos = normKey(r.get("pos")), des = normKey(r.get("designation"));
                r.key = normKey(assembly) + "|" + pos + "|" + des + (pos.isEmpty() && des.isEmpty() ? "|" + normKey(name) : "");
                out.rows.add(r);
            } catch (IllegalArgumentException e) {
                out.error("Line " + (i + 1) + ": " + e.getMessage());
            }
        }
        assignKeys(out, "P|", "position");
        return out;
    }

    /** Connection table. A row containing only the harness value starts a harness group. */
    static Parsed parseWires(String text) { return parseWires(text,false); }
    /** Trusted built-in Excel rows have explicit identities even for repeated unnamed screens. */
    static Parsed parseExcelBaseline(String text) { return parseWires(text,true); }
    private static Parsed parseWires(String text,boolean excelBaseline) {
        return parseWires(text,excelBaseline,java.util.Collections.emptyMap());
    }
    /** A report may contain an original factory notation which is not valid as a new user entry.
     * Permit it only on the same row of this cabinet and only if unchanged. */
    static Parsed parseWires(String text, Map<String,Map<String,String>> existing) {
        return parseWires(text,false,existing);
    }
    private static Parsed parseWires(String text,boolean excelBaseline,Map<String,Map<String,String>> existing) {
        Parsed out = new Parsed(WIRES);
        List<List<String>> rows = table(text, out);
        if (rows == null) return out;
        Map<String, Integer> cols = columns(rows.get(0), WIRE_COLS, out);
        if (!cols.containsKey("core") && !cols.containsKey("cable")) { out.error("Provide a core or cable column."); return out; }
        comparePresent(out, WIRE_CONTENT, cols);
        out.compare.add("kind"); // derived from the core text when the column is absent
        String harness = "";
        Map<String, List<Integer>> pins = new LinkedHashMap<>();
        Set<String> excelKeys=new HashSet<>();
        for (int i = 1; i < rows.size(); i++) {
            List<String> line = rows.get(i);
            if (onlyField(line, cols, "harness")) { harness = cell(line, cols, "harness"); continue; }
            if (line.size() != rows.get(0).size()) {
                out.error("Line " + (i + 1) + ": found " + line.size() + " fields, but the header has " + rows.get(0).size() + ". Check the separators.");
                continue;
            }
            Row r = new Row(i + 1);
            try {
                String core = cell(line, cols, "core"), cable = cell(line, cols, "cable");
                String key=FactoryRevision.csvKey(cell(line,cols,"source_key"));
                Map<String,String> prior=null;
                if (FactoryRevision.rowKey(key)) {
                    prior=existing.get(key);
                    if (prior==null) prior=existing.get(key.substring(2));
                }
                boolean sameCore=prior!=null && core.equals(prior.get("core")) && cable.equals(prior.get("cable"));
                if (core.isEmpty() && cable.isEmpty() && !sameCore) throw new IllegalArgumentException("no cable or conductor specified");
                String from = cell(line, cols, "from_point"), to = cell(line, cols, "to_point");
                String rawKind = cell(line, cols, "kind");
                if (Wiring.parseKind(rawKind) == null) throw new IllegalArgumentException("Unknown kind. Use normal, screen, reserve, open or pe.");
                String kind = Wiring.detectKind(rawKind, core, from, to);
                if (!Wiring.needsSleeve(kind) && !Wiring.isRealPoint(from) && !Wiring.isRealPoint(to)
                        && !(sameCore && from.equals(prior.get("from_point")) && to.equals(prior.get("to_point"))))
                    throw new IllegalArgumentException("Specify at least one endpoint for this connection.");
                String verify = parseVerify(cell(line, cols, "verify"));
                if (verify == null) throw new IllegalArgumentException("Verification must be ok, check or nosrc.");
                String h = cell(line, cols, "harness");
                r.f.put("harness", h.isEmpty() ? harness : h);
                r.f.put("cable", cable);
                r.f.put("core", core);
                r.f.put("from_place", cell(line, cols, "from_place"));
                r.f.put("from_point", from);
                r.f.put("from_pin", cell(line, cols, "from_pin"));
                r.f.put("termin_a", cell(line, cols, "termin_a"));
                r.f.put("to_place", cell(line, cols, "to_place"));
                r.f.put("to_point", to);
                r.f.put("to_pin", cell(line, cols, "to_pin"));
                r.f.put("termin_b", cell(line, cols, "termin_b"));
                r.f.put("cable_mark", cell(line, cols, "cable_mark"));
                for (String field : new String[]{"section","length"}) {
                    String value=cell(line,cols,field);
                    r.f.put(field, prior!=null && value.equals(prior.get(field)) ? value
                            : decimal(value, "section".equals(field) ? "section" : "length"));
                }
                r.f.put("article", cell(line, cols, "article"));
                r.f.put("note", cell(line, cols, "note"));
                r.f.put("kind", kind);
                r.f.put("verify", verify);
                r.f.put("source_ref", cell(line, cols, "source_ref"));
                if(excelBaseline || key.startsWith("W|REV1|EXCEL|")) {
                    if(!key.matches("W\\|REV1\\|EXCEL\\|[^|]+\\|[0-9]+"))throw new IllegalArgumentException("Missing or invalid source row identifier.");
                    if(!excelKeys.add(key))throw new IllegalArgumentException("Duplicate source row identifier.");
                    r.key=key.substring(2);
                } else if (!key.isEmpty()) {
                    // a package names each row's key: it stays when the cable or the core of the row is corrected
                    if (!key.startsWith("W|") || key.length() < 3) throw new IllegalArgumentException("source_key must start with W|.");
                    if (!excelKeys.add(key)) throw new IllegalArgumentException("repeated " + key);
                    r.key = key.substring(2);
                } else r.key = wireKey(cable, core);
                out.rows.add(r);
                addPin(pins, from, r.get("from_pin"), r.line);
                addPin(pins, to, r.get("to_pin"), r.line);
            } catch (IllegalArgumentException e) {
                out.error("Line " + (i + 1) + ": " + e.getMessage());
            }
        }
        for (Map.Entry<String, List<Integer>> e : pins.entrySet())
            if (e.getValue().size() > 1)
                out.warn("Contact " + e.getKey() + " appears in " + e.getValue().size() + " rows (" + join(e.getValue()) + ") — check that this is a permissible multi-conductor connection");
        assignKeys(out, "W|", "symbol");
        return out;
    }

    private static void addPin(Map<String, List<Integer>> pins, String point, String pin, int line) {
        if (!Wiring.isRealPoint(point) || pin == null || pin.trim().isEmpty()) return;
        String k = Wiring.normPos(point) + " : " + Wiring.upper(pin);
        List<Integer> l = pins.get(k);
        if (l == null) pins.put(k, l = new ArrayList<>());
        l.add(line);
    }

    /** Technological passport positions (only positions provided by the source document). */
    static Parsed parsePassport(String text) {
        Parsed out = new Parsed(PASSPORT);
        List<List<String>> rows = table(text, out);
        if (rows == null) return out;
        Map<String, Integer> cols = columns(rows.get(0), PASS_COLS, out);
        if (!cols.containsKey("name") && !cols.containsKey("designation")) { out.error("Provide a name or designation column."); return out; }
        if (!cols.containsKey("qty") && !cols.containsKey("positions")) { out.error("Provide a qty or positions column."); return out; }
        comparePresent(out, PASS_CONTENT, cols);
        if (cols.containsKey("positions")) out.compare.add("qty");
        if (!cols.containsKey("name") && cols.containsKey("designation")) out.compare.remove("name");
        Map<String, List<Integer>> usedPositions = new LinkedHashMap<>();
        for (int i = 1; i < rows.size(); i++) {
            List<String> line = rows.get(i);
            Row r = new Row(i + 1);
            try {
                String des = cell(line, cols, "designation"), name = cell(line, cols, "name");
                if (des.isEmpty() && name.isEmpty()) throw new IllegalArgumentException("Provide a designation or name.");
                List<String> positions = Wiring.splitPositions(cell(line, cols, "positions"));
                String qty = decimal(cell(line, cols, "qty"), "Quantity");
                if (qty.isEmpty() && !positions.isEmpty()) qty = String.valueOf(positions.size());
                if (qty.isEmpty()) throw new IllegalArgumentException("no quantity specified");
                double q = Double.parseDouble(qty);
                if (!positions.isEmpty() && q != positions.size())
                    out.warn("Line " + (i + 1) + ": positions " + positions.size() + " (" + join(positions) + "), quantity " + qty + ". Check the source document.");
                for (String pos : positions) {
                    List<Integer> l = usedPositions.get(pos);
                    if (l == null) usedPositions.put(pos, l = new ArrayList<>());
                    l.add(i + 1);
                }
                String rawSerial = cell(line, cols, "serial_mode");
                Boolean serial = parseBool(rawSerial);
                if (!rawSerial.isEmpty() && serial == null) throw new IllegalArgumentException("Use 1/0 or yes/no to specify whether a serial number is required.");
                String verify = parseVerify(cell(line, cols, "verify"));
                if (verify == null) throw new IllegalArgumentException("Verification must be ok, check or nosrc.");
                String unit = cell(line, cols, "unit");
                r.f.put("no", cell(line, cols, "no"));
                r.f.put("designation", des);
                r.f.put("name", name.isEmpty() ? des : name);
                r.f.put("unit", unit.isEmpty() ? "pcs" : unit);
                r.f.put("qty", qty);
                r.f.put("serial_mode", Boolean.FALSE.equals(serial) ? "0" : "1");
                r.f.put("positions", join(positions));
                r.f.put("verify", verify);
                r.f.put("source_ref", cell(line, cols, "source_ref"));
                r.key = normKey(r.get("no")) + "|" + normKey(des.isEmpty() ? name : des);
                out.rows.add(r);
            } catch (IllegalArgumentException e) {
                out.error("Line " + (i + 1) + ": " + e.getMessage());
            }
        }
        for (Map.Entry<String, List<Integer>> e : usedPositions.entrySet())
            if (e.getValue().size() > 1) out.warn("Position " + e.getKey() + " appears in multiple passport entries (lines " + join(e.getValue()) + ")");
        assignKeys(out, "S|", "passport position");
        return out;
    }

    static boolean sameValue(String field, String a, String b) {
        String x = a == null ? "" : a.trim(), y = b == null ? "" : b.trim();
        if (NUMERIC.contains(field)) {
            try {
                if (x.isEmpty() || y.isEmpty()) return x.isEmpty() && y.isEmpty();
                return Math.abs(Double.parseDouble(x.replace(',', '.')) - Double.parseDouble(y.replace(',', '.'))) < 1e-9;
            } catch (NumberFormatException e) { return x.equals(y); }
        }
        return x.equals(y);
    }

    static final String EXCEL_KEY = "W|REV1|EXCEL|";
    private static boolean positionalWire(String key) {
        return key.startsWith(EXCEL_KEY) || FactoryRevision.rowKey(key);
    }
    static final Set<String> SOURCE_ONLY = java.util.Collections.singleton("source_ref");

    /** Physical conductor named by a wire row: cable + core designation. */
    static String conductor(Map<String, String> f) { return wireKey(f.get("cable") == null ? "" : f.get("cable"), f.get("core") == null ? "" : f.get("core")); }
    /** Same for a file row; a column absent from the file keeps the stored value. */
    private static String conductor(Parsed parsed, Row r, Map<String, String> old) {
        Map<String, String> f = new HashMap<>(r.f);
        for (String c : new String[]{"cable", "core"}) if (!parsed.compare.contains(c) && old != null) f.put(c, old.get(c));
        return conductor(f);
    }

    /**
     * Dry run against the records already stored for this cabinet (key -> stored field values).
     * An Excel row key is a sheet row number, not a conductor: when a new edition puts another conductor on the
     * same row (inserted or reordered rows) the row is a conflict and is never applied, so marks and field checks
     * never move to another physical wire. A conductor designation repeated among the stored and file rows cannot be matched safely
     * either when its ends change.
     */
    static Plan plan(Parsed parsed, Map<String, Map<String, String>> existing) {
        Plan plan = new Plan(parsed);
        Set<String> inFile = new HashSet<>();
        boolean wires = WIRES.equals(parsed.type);
        Set<String> ambiguous=new HashSet<>();
        if (wires) for (Row r:parsed.rows) {
            if (!FactoryRevision.rowKey(r.key)) continue;
            String full=FactoryRevision.csvKey(r.key), legacy=full.substring(2);
            if(existing.containsKey(full) && existing.containsKey(legacy)) ambiguous.add(full);
            r.key=existing.containsKey(legacy) && !ambiguous.contains(full)?legacy:full;
        }
        // Excel row keys per conductor, over the stored rows AND the file: «Экран»/«Резерв» rows share one name
        Map<String, Set<String>> keysOf = new HashMap<>();
        if (wires) {
            for (Map.Entry<String, Map<String, String>> e : existing.entrySet())
                if (positionalWire(e.getKey())) keysOf.computeIfAbsent(conductor(e.getValue()), k -> new HashSet<>()).add(e.getKey());
            for (Row r : parsed.rows)
                if (positionalWire(r.key)) keysOf.computeIfAbsent(conductor(parsed, r, existing.get(r.key)), k -> new HashSet<>()).add(r.key);
        }
        for (Row r : parsed.rows) {
            inFile.add(r.key);
            r.changed.clear();
            if (ambiguous.contains(r.key)) {
                inFile.add(r.key.substring(2));
                conflict(plan,r,"two cabinet records share the same source row");
                continue;
            }
            Map<String, String> old = existing.get(r.key);
            if (old == null) { plan.added.add(r); continue; }
            for (String f : parsed.compare) if (!sameValue(f, old.get(f), r.get(f))) r.changed.add(f);
            if (r.changed.isEmpty()) { plan.unchanged.add(r); continue; }
            if (wires && positionalWire(r.key)) {
                String was = conductor(old), now = conductor(parsed, r, old);
                if (!was.equals(now)) { conflict(plan, r, "this row now identifies a different conductor: «" + was + "» → «" + now + "» (lines inserted or moved)"); continue; }
                if (keysOf.get(now).size() > 1 && (intersects(r.changed, END_A) || intersects(r.changed, END_B))) {
                    conflict(plan, r, "conductor «" + now + "» appears more than once and its endpoints changed; the row cannot be matched reliably"); continue;
                }
            }
            plan.changed.add(r);
            if (plan.notes.size() < MAX_MESSAGES) {
                StringBuilder b = new StringBuilder("Line ").append(r.line).append(", ").append(r.key.substring(2).replace('|', ' ').trim()).append(": ");
                int n = 0;
                for (String f : r.changed) {
                    if (n++ > 0) b.append("; ");
                    String label = LABELS.containsKey(f) ? LABELS.get(f) : f;
                    b.append(label).append(" «").append(old.get(f) == null ? "" : old.get(f)).append("» → «").append(r.get(f)).append("»");
                }
                if (WIRES.equals(parsed.type)) {
                    if (intersects(r.changed, END_A)) b.append(" (start mark to be removed)");
                    if (intersects(r.changed, END_B)) b.append(" (end mark to be removed)");
                    b.append(new SleeveTransfer(old,k->r.changed.contains(k)?r.get(k):old.get(k)).notice());
                }
                if (SOURCE_ONLY.equals(r.changed)) b.append(" (source reference only; marks and checks retained)");
                plan.notes.add(b.toString());
            }
        }
        if (wires) {
            // a conductor whose stored row vanished from the file or now holds another conductor has moved (shifted
            // rows, renamed sheet): it shows up under a new row number, and adding it would duplicate it
            Set<String> moved = new HashSet<>();
            for (Row c : plan.conflicts) moved.add(conductor(existing.get(c.key)));
            for (Map.Entry<String, Map<String, String>> e : existing.entrySet())
                if (positionalWire(e.getKey()) && !inFile.contains(e.getKey())) moved.add(conductor(e.getValue()));
            for (java.util.Iterator<Row> it = plan.added.iterator(); it.hasNext(); ) {
                Row r = it.next();
                if (!positionalWire(r.key) || !moved.contains(conductor(r.f))) continue;
                it.remove();
                conflict(plan, r, "conductor «" + conductor(r.f) + "» already exists under a different row identifier and will not be added again");
            }
        }
        for (String k : existing.keySet()) if (!inFile.contains(k)) plan.missing.add(k.substring(2).replace('|', ' ').trim());
        return plan;
    }

    private static void conflict(Plan plan, Row r, String why) {
        plan.conflicts.add(r);
        if (plan.notes.size() < MAX_MESSAGES)
            plan.notes.add("Line " + r.line + " (" + r.key.substring(2).replace('|', ' ').trim() + "): " + why + ". Skipped. Check the source document.");
    }

    static boolean intersects(Set<String> a, Set<String> b) {
        for (String x : a) if (b.contains(x)) return true;
        return false;
    }
}
