package ru.electromontazh.lite;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Field-level engineering verification of one physical wire row (UX-01 / ENG-05 / GATE 5): eight parameters are
 * checked separately, each with its own append-only history in {@code field_checks}. Pure rules, no Android: the
 * screen and the database only store and show what these functions decide.
 *
 * <p>Invariants: nothing here ever writes {@code wires} or {@code mark_log}; MATCH is never derived from typing, only
 * a confirmed action against ONE documented (or explicitly adjudicated) value; two source versions stay visible;
 * a changed source turns an old result into REVIEW_REQUIRED without deleting it; pin case is never folded.
 */
final class FieldCheck {
    private FieldCheck() { }

    // ------------------------------------------------------------------ fields

    /** key, label, wire column(s), issue field names (sheet_conflict), wire end (A/B or "" for the whole row). */
    static final class Field {
        final String key, label, side; final String[] columns, issueFields; final boolean needsMethod;
        Field(String key, String label, String side, String[] columns, String[] issueFields, boolean needsMethod) {
            this.key = key; this.label = label; this.side = side; this.columns = columns; this.issueFields = issueFields; this.needsMethod = needsMethod;
        }
    }

    static final String CABLE_BRAND = "cable_brand", LENGTH = "length", SECTION = "section", TERM_FROM = "termination_from",
            TERM_TO = "termination_to", MARKING = "marking", FROM_ADDRESS = "from_address", TO_ADDRESS = "to_address";

    static final Field[] FIELDS = {
            new Field(CABLE_BRAND, "Cable type", "", new String[]{"cable_mark"}, new String[]{"mark"}, false),
            new Field(LENGTH, "Time of preparation", "", new String[]{"length"}, new String[]{"length"}, true),
            new Field(SECTION, "Section, mm2", "", new String[]{"section"}, new String[]{"section"}, true),
            new Field(TERM_FROM, "End of \"Where From»", "A", new String[]{"termin_a"}, new String[]{"from_term"}, false),
            new Field(TERM_TO, "The End of Where»", "B", new String[]{"termin_b"}, new String[]{"to_term"}, false),
            new Field(MARKING, "Wiring marking", "", new String[]{"core"}, new String[0], false),
            new Field(FROM_ADDRESS, "Address: \"From where»", "A", new String[]{"from_point", "from_pin"}, new String[]{"from_device", "from_pin"}, true),
            new Field(TO_ADDRESS, "Address: \"Where to»", "B", new String[]{"to_point", "to_pin"}, new String[]{"to_device", "to_pin"}, true),
    };

    static Field field(String key) {
        for (Field f : FIELDS) if (f.key.equals(key)) return f;
        throw new IllegalArgumentException("unknown field " + key);
    }

    // ------------------------------------------------------------------ statuses

    /** Stored event statuses (the CHECK constraint of field_checks). REVIEW_REQUIRED and UNCHECKED are derived only. */
    static final String DEFERRED = "deferred", MATCH = "match", MISMATCH = "mismatch", NOT_APPLICABLE = "not_applicable", ADJUDICATED = "adjudicated";
    static final String UNCHECKED = "unchecked", REVIEW_REQUIRED = "review_required";
    static final String[] STORED = {DEFERRED, MATCH, MISMATCH, NOT_APPLICABLE, ADJUDICATED};

    /** Source state of the documented value, independent of any inspection. */
    static final String SRC_IMPORTED = "IMPORTED_UNVERIFIED", SRC_CONFLICT = "SOURCE_CONFLICT", SRC_UNKNOWN = "UNKNOWN", SRC_ADJUDICATED = "ADJUDICATED";

    static String label(String status) {
        switch (status) {
            case MATCH: return "SHE SAYS";
            case MISMATCH: return "EXCESS";
            case DEFERRED: return "RELEVANT";
            case NOT_APPLICABLE: return "NOT APPLICABLE";
            case REVIEW_REQUIRED: return "REVISION";
            case ADJUDICATED: return "Decision on regulations";
            default: return "NOT EXPECTED";
        }
    }

    static String sourceLabel(String source) {
        switch (source) {
            case SRC_CONFLICT: return "the springs are scattered";
            case SRC_UNKNOWN: return "no standard";
            case SRC_ADJUDICATED: return "the rule is chosen by decision";
            default: return "documentary information not verified";
        }
    }

    /** Length types are different physical quantities and never compared with each other. */
    static final String[][] LENGTH_KINDS = {{"cut_blank", "Pre-set pre-set"}, {"installed_route", "On the route"}, {"other", "Other (specify in commentary))"}};
    static final String[][] VIEW_SIDES = {{"wire", "On the wire side"}, {"mating", "On the interface side"}};
    /** How the fact was observed; the list only names observation, it never implies a tolerance or a test limit. */
    static final String[] METHODS = {"Visually, on product marking", "Label/ maker &apos; s passport", "Measurement with roll", "On box marking", "Other (in commentary))"};

    // ------------------------------------------------------------------ documented variants

    /** One documented value with its exact place in the source (file + sheet + row). Raw text is never rewritten. */
    static final class Variant {
        final String value, source;
        Variant(String value, String source) { this.value = value == null ? "" : value; this.source = source == null ? "" : source; }
        @Override public String toString() { return value + " ⟂ " + source; }
    }

    /** Documented value of a field taken from the wire row exactly as imported. */
    static String docValue(Field f, Map<String, String> wire) {
        if (LENGTH.equals(f.key) && !FactoryRevision.hasLengthUnit(get(wire, "source_ref"))) return "";
        if (f.columns.length == 2) {
            String point = get(wire, f.columns[0]), pin = get(wire, f.columns[1]);
            return point.isEmpty() && pin.isEmpty() ? "" : point + ":" + pin;
        }
        return get(wire, f.columns[0]);
    }

    /**
     * All documented variants: the wire row (main sheet) first, then each other sheet that disagrees, from the QA
     * sheet_conflict issues. {@code conflicts} holds raw issue maps: issue id, field values of version a / b, sources.
     */
    static List<Variant> variants(Field f, Map<String, String> wire, List<SheetConflict> conflicts) {
        List<Variant> out = new ArrayList<>();
        out.add(new Variant(docValue(f, wire), get(wire, "source_ref")));
        for (SheetConflict c : conflicts) {
            if (!c.touches(f)) continue;
            String other = c.otherValue(f, wire);
            if (other == null) continue;
            out.add(new Variant(other, c.otherSource + " (" + c.issueId + ")"));
        }
        return out;
    }

    /** A sheet_conflict ISSUE resolved to the wire row it belongs to. */
    static final class SheetConflict {
        final String issueId, mainSource, otherSource; final Map<String, String> main, other;
        SheetConflict(String issueId, String mainSource, Map<String, String> main, String otherSource, Map<String, String> other) {
            this.issueId = issueId; this.mainSource = mainSource; this.main = main; this.otherSource = otherSource; this.other = other;
        }
        boolean touches(Field f) { for (String k : f.issueFields) if (other.containsKey(k)) return true; return false; }
        /** The other sheet's version in the same notation as the wire row; unchanged parts come from the wire row. */
        String otherValue(Field f, Map<String, String> wire) {
            if (f.columns.length == 2) {
                String device = other.containsKey(f.issueFields[0]) ? other.get(f.issueFields[0]) : get(wire, f.columns[0]);
                String pin = other.containsKey(f.issueFields[1]) ? other.get(f.issueFields[1]) : get(wire, f.columns[1]);
                return device.isEmpty() && pin.isEmpty() ? "" : device + ":" + pin;
            }
            return other.get(f.issueFields[0]);
        }
    }

    private static final java.util.regex.Pattern SHEET_ROW = java.util.regex.Pattern.compile("#(sheet:[^;#]+;row:[0-9]+)");

    /**
     * «sheet:Все. для длин;row:295» of a source reference — the join key between QA issues and wires. Extra
     * qualifiers («;duplicate_row:372» of the merged 2-W.JH015 duplicate) and the file name spelling are ignored.
     */
    static String sheetRow(String sourceRef) {
        if (sourceRef == null) return "";
        java.util.regex.Matcher m = SHEET_ROW.matcher(sourceRef);
        return m.find() ? m.group(1).trim() : "";
    }

    /** Distinct documented values after notation-only normalization (decimal comma, spaces). Case is significant. */
    static List<String> distinct(Field f, List<Variant> variants) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Variant v : variants) out.putIfAbsent(normalize(f, v.value), v.value);
        return new ArrayList<>(out.values());
    }

    static String sourceState(Field f, List<Variant> variants, String adjudicated) {
        if (adjudicated != null) return SRC_ADJUDICATED;
        List<String> d = distinct(f, variants);
        if (d.size() > 1) return SRC_CONFLICT;
        return isUnknown(f, d.isEmpty() ? "" : d.get(0)) ? SRC_UNKNOWN : SRC_IMPORTED;
    }

    /** Empty, «-» and, for length, «0» mean «not given» — never a measured zero (FIELD-02, GND.002). */
    static boolean isUnknown(Field f, String value) {
        String v = value == null ? "" : value.trim();
        if (v.isEmpty() || v.equals("-") || v.equals("—") || v.equals(":")) return true;
        if (LENGTH.equals(f.key)) { BigDecimal d = decimal(v); return d == null || d.signum() == 0; }
        return false;
    }

    /** Snapshot of what the document said when a result was recorded; a different snapshot later = REVIEW_REQUIRED. */
    static String snapshot(Field f, List<Variant> variants) {
        List<String> parts = new ArrayList<>();
        for (Variant v : variants) parts.add(normalize(f, v.value) + "@" + v.source);
        Collections.sort(parts);
        return String.join(" | ", parts);
    }

    /** Wire identity appended to a snapshot from schema 13 on; snapshots stored before carry none. */
    static final String WIRE = " ‖ wire:";

    /** Snapshot plus the wire identity (cable / core): a check of another physical wire never carries over. */
    static String snapshot(Field f, List<Variant> variants, String wire) {
        return snapshot(f, variants) + WIRE + (wire == null ? "" : wire.trim().replaceAll("\\s+", " "));
    }

    /**
     * Document identity by file name (D6): alias or member name -> SHA-256 from model/sources.json. A name listed
     * under two different hashes is ambiguous and resolves to nothing, like an unknown name.
     */
    static final class Sources {
        static final Sources NONE = new Sources();
        final Map<String, String> sha = new java.util.HashMap<>(); final java.util.Set<String> ambiguous = new java.util.TreeSet<>();
        void add(String name, String sha256) {
            if (name == null || sha256 == null || name.trim().isEmpty()) return;
            String was = sha.putIfAbsent(name.trim(), sha256);
            if (was != null && !was.equals(sha256)) ambiguous.add(name.trim());
        }
        String sha(String file) { return file == null || ambiguous.contains(file.trim()) ? null : sha.get(file.trim()); }
    }

    private static final java.util.regex.Pattern COMMENT = java.util.regex.Pattern.compile("\\s*\\([^)]*\\)\\s*$");

    /** «file#locator (ISSUE-…)» with the file replaced by its SHA-256 when the registry resolves it; otherwise as is. */
    static String document(String source, Sources src) {
        java.util.regex.Matcher m = COMMENT.matcher(source);
        int end = m.find() ? m.start() : source.length(), h = source.indexOf('#');
        if (h < 0 || h > end) h = end;
        String sha = src.sha(source.substring(0, h));
        return sha == null ? source : "sha256:" + sha + source.substring(h);
    }

    /**
     * Same documented basis (D6): identical text, or the same values at the same sheet/row of the same document hash
     * for the same wire. A snapshot stored before the wire identity existed is compared without it.
     */
    static boolean sameDocument(String recorded, String current, Sources src) {
        if (recorded.equals(current)) return true;
        int r = recorded.indexOf(WIRE), c = current.indexOf(WIRE);
        if (r >= 0 && (c < 0 || !recorded.substring(r).equals(current.substring(c)))) return false;
        return canonical(r < 0 ? recorded : recorded.substring(0, r), src).equals(canonical(c < 0 ? current : current.substring(0, c), src));
    }

    private static List<String> canonical(String snapshot, Sources src) {
        List<String> out = new ArrayList<>();
        for (String part : snapshot.split(" \\| ", -1)) {
            int at = part.indexOf('@');
            out.add(at < 0 ? part : part.substring(0, at + 1) + document(part.substring(at + 1), src));
        }
        Collections.sort(out);
        return out;
    }

    static String normalize(Field f, String value) {
        String v = value == null ? "" : value.trim().replaceAll("\\s+", " ");
        if (LENGTH.equals(f.key) || SECTION.equals(f.key)) {
            BigDecimal d = decimal(v);
            return d == null ? v : d.stripTrailingZeros().toPlainString();
        }
        return v;
    }

    static BigDecimal decimal(String v) {
        if (v == null) return null;
        String t = v.trim().replace(',', '.');
        if (!t.matches("[0-9]+(\\.[0-9]+)?")) return null;
        return new BigDecimal(t);
    }

    /** Metres from the source → millimetres for storage; null when not a plain number. */
    static Long metresToMm(String metres) {
        BigDecimal d = decimal(metres);
        if (d == null) return null;
        BigDecimal mm = d.multiply(BigDecimal.valueOf(1000));
        try { return mm.longValueExact(); } catch (ArithmeticException e) { return null; }
    }

    /** User input with a unit → millimetres. Accepts «500», «500 мм», «0,5 м», «50 см». Null = not a length. */
    static Long parseLengthMm(String input, String unit) {
        if (input == null) return null;
        String t = input.trim().toLowerCase(Locale.ROOT).replace(" ", "");
        String u = unit == null ? "mm" : unit;
        if (t.endsWith("mm")) { u = "mm"; t = t.substring(0, t.length() - 2); }
        else if (t.endsWith("see")) { u = "cm"; t = t.substring(0, t.length() - 2); }
        else if (t.endsWith("m")) { u = "m"; t = t.substring(0, t.length() - 1); }
        BigDecimal d = decimal(t);
        if (d == null) return null;
        BigDecimal k = "m".equals(u) ? BigDecimal.valueOf(1000) : "cm".equals(u) ? BigDecimal.TEN : BigDecimal.ONE;
        try { return d.multiply(k).setScale(0, java.math.RoundingMode.UNNECESSARY).longValueExact(); } catch (ArithmeticException e) { return null; }
    }

    // ------------------------------------------------------------------ the MATCH gate

    /** What the inspector entered; nothing here is inferred. */
    static final class Fact {
        String actual = "", lengthKind = "", method = "", viewSide = "", comment = "", inspector = "";
    }

    /**
     * Null when «Совпадает» may be pressed; otherwise the reason it is locked (shown on the disabled button).
     * The normative value is the single documented value, or the adjudicated one when sources disagree.
     */
    static String matchBlocked(Field f, List<Variant> variants, String adjudicated, List<String> openIssues, Fact fact) {
        String source = sourceState(f, variants, adjudicated);
        if (SRC_UNKNOWN.equals(source)) return "There's no point in the source - comparing with nothing.";
        if (SRC_CONFLICT.equals(source)) return "Sources differ — first, the rule-making decision";
        if (adjudicated == null && openIssues != null && !openIssues.isEmpty()) return "The significance is in question (" + String.join(", ", openIssues) + ") — I need a solution";
        if (fact == null || fact.inspector.trim().isEmpty()) return "Please specify the implementing entity";
        if (fact.actual.trim().isEmpty()) return "Enter the actual value";
        if (f.needsMethod && fact.method.trim().isEmpty()) return "Please specify method";
        if ((FROM_ADDRESS.equals(f.key) || TO_ADDRESS.equals(f.key)) && fact.viewSide.trim().isEmpty()) return "Show the view side of the breakup";
        String norm = adjudicated != null ? adjudicated : distinct(f, variants).get(0);
        if (LENGTH.equals(f.key)) {
            if (!"cut_blank".equals(fact.lengthKind)) return "The other type of length is not comparable to the design.";
            Long doc = metresToMm(norm), act = parseLengthMm(fact.actual, "mm");
            if (act == null) return "Length: number with unit (mm, cm or m))";
            // No tolerance is documented: only an exact value matches; anything else is a MISMATCH for a person to judge.
            if (doc == null || !doc.equals(act)) return "Fact is different from the rule (unspecified) — the difference";
            return null;
        }
        if (!normalize(f, fact.actual).equals(normalize(f, norm))) return "The fact is different from the document — the difference";
        return null;
    }

    /** Validates a non-MATCH event; null = may be saved. */
    static String saveBlocked(String status, Fact fact) {
        if (fact == null || fact.inspector.trim().isEmpty()) return "Please specify the implementing entity";
        if (NOT_APPLICABLE.equals(status) && fact.comment.trim().isEmpty()) return "Please indicate why not";
        if (MISMATCH.equals(status) && fact.actual.trim().isEmpty() && fact.comment.trim().isEmpty()) return "Describe the fact or cause of the discrepancy";
        if (ADJUDICATED.equals(status) && (fact.actual.trim().isEmpty() || fact.comment.trim().isEmpty())) return "Decision: selected value and base";
        return null;
    }

    // ------------------------------------------------------------------ current state from the journal

    /** One stored event, as read back from field_checks (oldest first). */
    static final class Event {
        final long id; final String status, docSnapshot, actual;
        Event(long id, String status, String docSnapshot, String actual) { this.id = id; this.status = status; this.docSnapshot = docSnapshot; this.actual = actual; }
    }

    /** Current inspection state of one field. The history is never shortened. */
    static final class State {
        String status = UNCHECKED; Event last; String adjudicated; Event decision; boolean stale;
    }

    static State state(List<Event> events, String currentSnapshot) { return state(events, currentSnapshot, Sources.NONE); }

    static State state(List<Event> events, String currentSnapshot, Sources src) {
        State s = new State();
        for (Event e : events) {
            if (ADJUDICATED.equals(e.status)) { s.decision = e; continue; }
            s.last = e;
        }
        if (s.decision != null && sameDocument(s.decision.docSnapshot, currentSnapshot, src)) s.adjudicated = s.decision.actual;
        if (s.last == null) return s;
        s.stale = !sameDocument(s.last.docSnapshot, currentSnapshot, src);
        s.status = s.stale ? REVIEW_REQUIRED : s.last.status;
        return s;
    }

    // ------------------------------------------------------------------ progress (separate from montage)

    /** Verified share of applicable field checks; UNCHECKED/DEFERRED/REVIEW_REQUIRED stay in the denominator. */
    static final class Progress {
        int applicable, verified, mismatch, deferred, review, unknownSource;
        void add(String status, String source) {
            if (SRC_UNKNOWN.equals(source) && !NOT_APPLICABLE.equals(status) && !MISMATCH.equals(status)) { unknownSource++; return; }
            applicable++;
            if (MATCH.equals(status) || NOT_APPLICABLE.equals(status)) verified++;
            else if (MISMATCH.equals(status)) mismatch++;
            else if (DEFERRED.equals(status)) deferred++;
            else if (REVIEW_REQUIRED.equals(status)) review++;
        }
        /** Floor; -1 = nothing applicable (never shown as 100 %). */
        int percent() { return applicable == 0 ? -1 : (int) (100L * verified / applicable); }
    }

    static String get(Map<String, String> m, String k) { String v = m == null ? null : m.get(k); return v == null ? "" : v; }
}
