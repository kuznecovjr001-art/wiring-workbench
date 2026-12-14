package ru.electromontazh.lite;

import android.content.ContentValues;
import android.database.sqlite.SQLiteDatabase;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Cambric (wire marker) print jobs. A job freezes the label texts and source rows at creation,
 * keeps its own status and NEVER changes montage marks: "printed" is not "connected".
 * Transport outcome is explicit; an unknown result is never retried automatically.
 */
final class Printing {
    private Printing() {}

    static final String DRAFT = "draft", VALIDATED = "validated", QUEUED = "queued", SENT = "sent",
            CONFIRMED = "confirmed", FAILED = "failed", UNKNOWN = "unknown", CANCELLED = "cancelled";
    /** Jobs that still own their items: the same wire end is not added to a second active job. */
    static final List<String> ACTIVE = Arrays.asList(DRAFT, VALIDATED, QUEUED);
    static final String SIDE_A = "A", SIDE_B = "B";
    static final String SORT_TABLE = "table", SORT_CABLE = "cable", SORT_ALPHA = "alphabet";
    static final String[][] SORT_MODES = {{SORT_TABLE, "Connection table order"}, {SORT_CABLE, "Cables"}, {SORT_ALPHA, "Alphabetical"}};
    static final String T_CORE = "core", T_CORE_HERE = "core_here", T_CORE_OTHER = "core_other", T_ADDRESS = "address", T_FULL = "full_address";
    /**
     * Marking schemes of a wire end (GOST 2.709 circuit/wire numbers, GOST 2.710 designations, IEC 61666 / 62491
     * identification of terminals and cores): the wire number alike on both ends, the address «own terminal / far
     * terminal», or the full address — wire number and both terminals on two lines. Text comes from the connection table.
     */
    static final String[][] TEMPLATES = {{T_ADDRESS, "Address: this contact / opposite contact"}, {T_FULL, "Full address: wire and both contacts (two lines)"},
            {T_CORE, "Wire number (same at both ends)"}, {T_CORE_HERE, "Conductor + this contact"}, {T_CORE_OTHER, "Conductor → opposite contact"}};

    /** The cabinet's marking scheme: new jobs start with it; changing a job's scheme makes it the cabinet's. */
    static String scheme(android.content.Context c, long cabinet) { return Theme.prefs(c).getString(OwnerPreferences.schemeKey(c, cabinet), T_ADDRESS); }
    static void setScheme(android.content.Context c, long cabinet, String template) { Theme.prefs(c).edit().putString(OwnerPreferences.schemeKey(c, cabinet), template).apply(); }

    /** Cyrillic letters that print exactly like Latin ones; a designation made of them only looks right. */
    private static final String LOOKALIKE_CYR = "АВЕКМНОРСТХаеорсух", LOOKALIKE_LAT = "ABEKMHOPCTXaeopcyx";

    /**
     * The first designation that is not pure Latin where GOST 2.710 wants Latin, or null: a token mixing scripts
     * («UD.Х077»), or a designation-like token of look-alike Cyrillic letters with a digit («С1», «ХТ036»). Tokens are
     * split at spaces, address separators, «:» and «_», so a plain-language label («Шпилька М6:PE_Корпус») passes:
     * a Cyrillic word right before a token marks it as words, not a designation.
     */
    static String mixedScript(String text) {
        String prev = "";
        for (String t : text.split("[\\s/→|:_]+")) {
            boolean latin = false, cyr = false, digit = false, look = true;
            for (int i = 0; i < t.length(); i++) {
                char ch = t.charAt(i);
                Character.UnicodeScript s = Character.UnicodeScript.of(ch);
                if (s == Character.UnicodeScript.LATIN) latin = true;
                else if (s == Character.UnicodeScript.CYRILLIC) { cyr = true; if (LOOKALIKE_CYR.indexOf(ch) < 0) look = false; }
                else if (Character.isDigit(ch)) digit = true;
            }
            if (latin && cyr) return t;
            boolean afterWord = prev.length() >= 3 && prev.chars().allMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.CYRILLIC);
            if (cyr && !latin && digit && look && !afterWord) return t;
            prev = t;
        }
        return null;
    }

    /** What the text looks like on the sleeve: look-alike Cyrillic as Latin, case ignored — «С1» and «C1» are one marker to the eye. */
    static String skeleton(String text) {
        StringBuilder b = new StringBuilder(text.trim());
        for (int i = 0; i < b.length(); i++) { int k = LOOKALIKE_CYR.indexOf(b.charAt(i)); if (k >= 0) b.setCharAt(i, LOOKALIKE_LAT.charAt(k)); }
        return b.toString().toUpperCase(java.util.Locale.ROOT);
    }

    static final String[][] CUT_MODES = {{"half", "Half cut between markers, full cut at end"}, {"full", "Full cut after every marker"}, {"none", "No cutting"}};
    static final String[] MATERIALS = {"Heat-shrink tubing", "PVC tubing", "Other stock (specify in notes)"};
    // Older versions left the CSV default in the database even for USB jobs.
    static final String CSV = "csv", CSV_FILE = "csv-file", USB_T1000 = "usb-t1000";

    static String statusLabel(String status) {
        switch (status) {
            case DRAFT: return "Draft";
            case VALIDATED: return "Checked";
            case QUEUED: return "Queued";
            case SENT: return "Transferred (unconfirmed)";
            case CONFIRMED: return "Printed (confirmed)";
            case FAILED: return "Not printed";
            case UNKNOWN: return "Result unknown";
            case CANCELLED: return "Canceled";
            default: return status;
        }
    }

    /** Allowed lifecycle moves; anything else is a programming or replay error. */
    static boolean canMove(String from, String to) {
        switch (from) {
            case DRAFT: return VALIDATED.equals(to) || CANCELLED.equals(to);
            case VALIDATED: return QUEUED.equals(to) || DRAFT.equals(to) || CANCELLED.equals(to);
            case QUEUED: return SENT.equals(to) || DRAFT.equals(to) || CANCELLED.equals(to);
            case SENT: return CONFIRMED.equals(to) || FAILED.equals(to) || UNKNOWN.equals(to);
            case UNKNOWN: return CONFIRMED.equals(to) || FAILED.equals(to);
            default: return false;
        }
    }

    static String label(String[][] options, String code) {
        for (String[] o : options) if (o[0].equals(code)) return o[1];
        return code;
    }

    /** Marker text from the source row only; no contact or core is synthesized. */
    static String labelText(ContentValues wire, String side, String template) {
        boolean a = SIDE_A.equals(side);
        String core = Db.designation(wire);
        String here = Wiring.isRealPoint(Db.s(wire, a ? "from_point" : "to_point")) ? Db.endText(wire, a).replace(" : ", ":") : "";
        String other = Wiring.isRealPoint(Db.s(wire, a ? "to_point" : "from_point")) ? Db.endText(wire, !a).replace(" : ", ":") : "";
        if (T_ADDRESS.equals(template) && !here.isEmpty()) return other.isEmpty() ? here : here + " / " + other;
        if (T_FULL.equals(template) && !here.isEmpty()) return core + "\n" + here + (other.isEmpty() ? "" : "→" + other);
        if (T_CORE_HERE.equals(template) && !here.isEmpty()) return core + " " + here;
        if (T_CORE_OTHER.equals(template) && !other.isEmpty()) return core + " → " + other;
        return core;
    }

    /** One selectable end: only real points get a marker, special rows have no fabricated end. */
    static boolean hasEnd(ContentValues wire, String side) {
        return Wiring.isRealPoint(Db.s(wire, SIDE_A.equals(side) ? "from_point" : "to_point"));
    }

    static final class Selection {
        final long wire; final String side;
        Selection(long wire, String side) { this.wire = wire; this.side = side; }
        String key() { return wire + ":" + side; }
        static Selection parse(String key) { int i = key.indexOf(':'); return new Selection(Long.parseLong(key.substring(0, i)), key.substring(i + 1)); }
    }

    static final class Created { long job = -1; int added, skipped; }

    /**
     * New draft job in connection-table order (row, then A before B). An end already owned by
     * another active job is skipped, so double taps and replays never print twice.
     */
    static Created createJob(Db db, long cabinet, List<Selection> selection, String template) throws JSONException {
        Created result = new Created();
        SQLiteDatabase d = db.getWritableDatabase();
        d.beginTransaction();
        try {
            // A new job also skips ends already sent or of unknown outcome: printing them again is an explicit reprint.
            Set<String> busy = activeKeys(db, cabinet, true);
            List<Object[]> rows = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (Selection s : selection) {
                ContentValues wire = db.one("wires", s.wire);
                if (wire == null || wire.getAsLong("cabinet_id") != cabinet) throw new IllegalArgumentException("Connection from another panel");
                if (!hasEnd(wire, s.side)) throw new IllegalArgumentException("Wire " + Db.designation(wire) + " has no end " + s.side);
                if (busy.contains(s.key()) || !seen.add(s.key())) { result.skipped++; continue; }
                rows.add(new Object[]{wire, s.side});
            }
            if (rows.isEmpty()) return result;
            Collections.sort(rows, (x, y) -> {
                int c = Long.compare(sourceOrder((ContentValues) x[0]), sourceOrder((ContentValues) y[0]));
                if (c == 0) c = Long.compare(Db.id((ContentValues) x[0]), Db.id((ContentValues) y[0]));
                return c != 0 ? c : ((String) x[1]).compareTo((String) y[1]);
            });
            long now = System.currentTimeMillis();
            ContentValues job = new ContentValues();
            job.put("cabinet_id", cabinet); job.put("created_at", now); job.put("updated_at", now);
            job.put("status", DRAFT); job.put("transport", CSV); job.put("template", template);
            job.put("cut_mode", "half"); // owner 26.10.2026: half cut between sleeves, full cut after the pack
            result.job = d.insertOrThrow("print_jobs", null, job);
            int order = 0;
            for (Object[] row : rows) {
                ContentValues wire = (ContentValues) row[0];
                ContentValues item = new ContentValues();
                item.put("job_id", result.job); item.put("wire_id", Db.id(wire)); item.put("side", (String) row[1]);
                item.put("text", labelText(wire, (String) row[1], template)); item.put("sort_order", ++order);
                item.put("snapshot_json", snapshot(wire).toString());
                d.insertOrThrow("print_items", null, item);
                result.added++;
            }
            d.setTransactionSuccessful();
        } finally { d.endTransaction(); }
        return result;
    }

    /** Reprint chosen items of a finished/sent job as a NEW job from their frozen texts. */
    static Created reprint(Db db, long job, List<Long> itemIds) {
        Created result = new Created();
        SQLiteDatabase d = db.getWritableDatabase();
        d.beginTransaction();
        try {
            ContentValues source = db.one("print_jobs", job);
            if (source == null) throw new IllegalArgumentException("Job not found");
            if (ACTIVE.contains(Db.s(source, "status"))) throw new IllegalStateException("The job is still editable. Edit it before creating another.");
            long cabinet = source.getAsLong("cabinet_id");
            Set<String> busy = activeKeys(db, cabinet, false);
            long now = System.currentTimeMillis();
            ContentValues copy = new ContentValues(source);
            copy.remove("id"); copy.put("created_at", now); copy.put("updated_at", now); copy.put("status", DRAFT); copy.put("transport",CSV);
            copy.put("note", "Repeat of job no. " + job);
            result.job = d.insertOrThrow("print_jobs", null, copy);
            int order = 0;
            for (ContentValues item : items(db, job)) {
                if (!itemIds.contains(Db.id(item))) continue;
                String key = PrintGuard.key(item);
                if (busy.contains(key)) { result.skipped++; continue; }
                ContentValues next = new ContentValues(item);
                next.put("snapshot_json",PrintGuard.repeatedSnapshot(item));
                next.remove("id"); next.put("job_id", result.job); next.put("status", "pending"); next.put("sort_order", ++order);
                d.insertOrThrow("print_items", null, next);
                result.added++;
            }
            if (result.added == 0) throw new IllegalStateException("Select at least one marker to repeat.");
            d.setTransactionSuccessful();
        } finally { d.endTransaction(); }
        return result;
    }

    private static Set<String> activeKeys(Db db, long cabinet, boolean withSent) {
        Set<String> out = new HashSet<>();
        for (ContentValues job : jobs(db, cabinet)) {
            String status = Db.s(job, "status");
            if (!ACTIVE.contains(status) && !(withSent && (SENT.equals(status) || UNKNOWN.equals(status)))) continue;
            PrintGuard.activeKeys(db,job,out);
        }
        return out;
    }

    static JSONObject snapshot(ContentValues wire) throws JSONException {
        JSONObject o = new JSONObject();
        for (String k : new String[]{"cable", "core", "from_point", "from_pin", "to_point", "to_pin", "termin_a", "termin_b", "section", "kind", "verify", "source_key", "source_ref"})
            o.put(k, Db.s(wire, k));
        o.put("table_order", sourceOrder(wire));
        o.put("table_wire", Db.id(wire));
        return o;
    }

    static List<ContentValues> jobs(Db db, long cabinet) { return db.rows("print_jobs", "cabinet_id=?", new String[]{"" + cabinet}, "id DESC", null); }
    static List<ContentValues> items(Db db, long job) { return db.rows("print_items", "job_id=?", new String[]{"" + job}, "sort_order,id", null); }

    /** Persist one order for the preview, CSV and USB. Source rows and frozen texts stay untouched. */
    static void sortItems(Db db, long job, String mode) {
        if (!SORT_TABLE.equals(mode) && !SORT_CABLE.equals(mode) && !SORT_ALPHA.equals(mode))
            throw new IllegalArgumentException("Unknown Marker Order");
        SQLiteDatabase d = db.getWritableDatabase();
        d.beginTransaction();
        try {
            updateJob(db, job, new ContentValues());
            List<ContentValues> rows = items(db, job);
            java.util.Map<Long, JSONObject> snapshots = new java.util.HashMap<>();
            for (ContentValues row : rows) {
                JSONObject snapshot;
                try { snapshot = new JSONObject(Db.s(row, "snapshot_json")); }
                catch (JSONException e) { snapshot = new JSONObject(); }
                snapshots.put(Db.id(row), snapshot);
            }
            java.text.Collator alphabet = java.text.Collator.getInstance(new Locale("ru"));
            alphabet.setStrength(java.text.Collator.PRIMARY);
            Collections.sort(rows, (a, b) -> {
                JSONObject sa = snapshots.get(Db.id(a)), sb = snapshots.get(Db.id(b));
                int c = 0;
                if (SORT_CABLE.equals(mode)) {
                    c = Wiring.natCompare(Wiring.cableOf(sa.optString("cable"), sa.optString("core")),
                            Wiring.cableOf(sb.optString("cable"), sb.optString("core")));
                    if (c == 0) c = Wiring.natCompare(sa.optString("core"), sb.optString("core"));
                } else if (SORT_ALPHA.equals(mode)) c = alphabet.compare(Db.s(a, "text"), Db.s(b, "text"));
                if (c == 0) c = Long.compare(tableOrder(a, sa), tableOrder(b, sb));
                if (c == 0) c = Long.compare(wireOrder(a, sa), wireOrder(b, sb));
                if (c == 0) c = Db.s(a, "side").compareTo(Db.s(b, "side"));
                return c != 0 ? c : Long.compare(Db.id(a), Db.id(b));
            });
            int order = 0;
            for (ContentValues row : rows) db.set("print_items", Db.id(row), "sort_order", ++order);
            d.setTransactionSuccessful();
        } finally { d.endTransaction(); }
    }

    private static long tableOrder(ContentValues item, JSONObject snapshot) {
        Long wire = item.getAsLong("wire_id");
        return snapshot.optLong("table_order", wire == null ? Long.MAX_VALUE : wire);
    }

    private static long sourceOrder(ContentValues wire) {
        Long row = wire.getAsLong("source_row");
        return row != null && row > 0 ? row : Db.id(wire);
    }

    private static long wireOrder(ContentValues item, JSONObject snapshot) {
        Long wire = item.getAsLong("wire_id");
        return snapshot.optLong("table_wire", wire == null ? Db.id(item) : wire);
    }

    /** Material, template and copies are editable only before the job is passed to a transport. */
    static void updateJob(Db db, long job, ContentValues values) {
        SQLiteDatabase sql=db.getWritableDatabase();
        sql.beginTransaction();
        try {
            updateDraft(db,job,new ContentValues(values));
            sql.setTransactionSuccessful();
        } finally { sql.endTransaction(); }
    }

    private static void updateDraft(Db db,long job,ContentValues values) {
        ContentValues previous=db.one("print_jobs",job);
        String status = Db.s(previous, "status");
        if (!DRAFT.equals(status) && !VALIDATED.equals(status)) throw new IllegalStateException("The job has been transferred. Create a repeat for the selected markers.");
        PrintGuard.checkConsumable(previous,values);
        values.put("status", DRAFT); values.put("updated_at",PrintGuard.changedAt(previous));
        db.update("print_jobs", job, values);
        if (values.containsKey("template")) {
            for (ContentValues item : items(db, job)) {
                // the job is frozen at creation: a new template re-reads the snapshot, never the wire edited since
                ContentValues row = new ContentValues();
                try { JSONObject o = new JSONObject(Db.s(item, "snapshot_json")); for (java.util.Iterator<String> k = o.keys(); k.hasNext(); ) { String key = k.next(); row.put(key, o.optString(key)); } }
                catch (JSONException e) { throw new IllegalStateException("Could not read the marker's source record.", e); }
                if (row.size() > 0 && !row.containsKey("manual") && !row.containsKey("text_override")) db.set("print_items", Db.id(item), "text", labelText(row, Db.s(item, "side"), values.getAsString("template")));
            }
        }
    }

    /** Edit just the displayed draft item, not the source wire or the job's other settings. */
    static ContentValues editMarker(Db db, ContentValues job, ContentValues item, String cabinetKey, String input) {
        return PrintGuard.current(db, job, () -> {
            long id = Db.id(job);
            if (!DRAFT.equals(Db.s(job, "status")) || !"pending".equals(Db.s(item, "status")))
                throw new IllegalStateException("Only a pending marker in a draft can be edited.");
            if (!Long.valueOf(id).equals(item.getAsLong("job_id"))
                    || !item.equals(db.one("print_items", Db.id(item)))
                    || !DisplayedMark.cabinetId(db.one("cabinets", job.getAsLong("cabinet_id"))).equals(cabinetKey))
                throw new IllegalStateException("The marker changed. Reopen the job and check the preview.");

            // No-op saves must never convert a generated label into a custom override.
            if (input.equals(Db.s(item, "text"))) return new ContentValues(job);
            String text = input.replace("\r\n", "\n").replace('\r', '\n').trim();
            if (text.isEmpty() || text.length() > 256 || text.split("\n", -1).length > T1000Job.MAX_LINES)
                throw new IllegalArgumentException("Enter one to three lines, up to 256 characters.");
            for (int i = 0; i < text.length(); i++)
                if (text.charAt(i) != '\n' && Character.isISOControl(text.charAt(i)))
                    throw new IllegalArgumentException("Remove tabs and control characters from the marker.");
            if (text.equals(Db.s(item, "text"))) return new ContentValues(job);
            ContentValues edit = new ContentValues();
            edit.put("text", text);
            try {
                JSONObject snapshot = new JSONObject(Db.s(item, "snapshot_json"));
                if (!snapshot.optBoolean("manual")) snapshot.put("text_override", true);
                edit.put("snapshot_json", snapshot.toString());
            } catch (JSONException bad) {
                throw new IllegalStateException("Could not read the marker's source record.", bad);
            }
            db.update("print_items", Db.id(item), edit);
            db.set("print_jobs", id, "updated_at", PrintGuard.changedAt(job));
            return db.one("print_jobs", id);
        });
    }

    static void move(Db db, long job, String to) {
        move(db,job,to,null);
    }

    static void handoff(Db db,long job,boolean file) {
        move(db,job,SENT,file?CSV_FILE:USB_T1000);
    }

    private static void move(Db db,long job,String to,String output) {
        SQLiteDatabase d = db.getWritableDatabase();
        d.beginTransaction();
        try {
            ContentValues previous=db.one("print_jobs",job);
            String from=Db.s(previous,"status");
            if (!canMove(from, to)) throw new IllegalStateException("Cannot move the job from “" + statusLabel(from) + "” to “" + statusLabel(to) + "»");
            ContentValues cv = new ContentValues(); cv.put("status", to); cv.put("updated_at",PrintGuard.changedAt(previous));
            if (output!=null) cv.put("transport",output);
            if (d.update("print_jobs",cv,"id=?",new String[]{Long.toString(job)})!=1)
                throw new IllegalStateException("Could not save the job status.");
            String item = SENT.equals(to) ? "sent" : CONFIRMED.equals(to) ? "confirmed" : FAILED.equals(to) ? "failed" : UNKNOWN.equals(to) ? "unknown" : null;
            if (item != null) { ContentValues iv = new ContentValues(); iv.put("status", item); d.update("print_items", iv, "job_id=?", new String[]{"" + job}); }
            d.setTransactionSuccessful();
        } finally { d.endTransaction(); }
    }

    static final class Check {
        final List<String> errors = new ArrayList<>(), warnings = new ArrayList<>();
        boolean ok() { return errors.isEmpty(); }
    }

    /**
     * Wire section (mm²) and tube diameter (mm) are different quantities: a diameter numerically equal
     * to a section is accepted only after the operator confirms it against the consumable's own label.
     */
    static Check validate(Db db, long job) {
        Check c = new Check();
        ContentValues j = db.one("print_jobs", job);
        List<ContentValues> items = items(db, job);
        if (items.isEmpty()) c.errors.add("No markers selected");
        if (Db.s(j, "material").isEmpty()) c.errors.add("Choose the stock actually loaded.");
        double diameter = Db.d(j, "diameter"), length = Db.d(j, "label_length");
        if (diameter <= 0 || diameter > 100) c.errors.add("Enter the diameter printed on the stock, in mm.");
        if (length < 0 || length > 500 || (length > 0 && length < 8)) c.errors.add("Marker length: 0 to fit text, or 8 to 500 mm.");
        long copies = j.getAsLong("copies");
        if (copies < 1 || copies > 20) c.errors.add("Enter 1 to 20 copies.");
        Set<String> sections = new HashSet<>();
        java.util.Map<String, Set<Long>> sameText = new java.util.HashMap<>();
        for (ContentValues item : items) {
            String text = Db.s(item, "text");
            if (text.trim().isEmpty()) c.errors.add("Empty text for marker no. " + Db.s(item, "sort_order"));
            String mixed = mixedScript(text);
            if (mixed != null) c.warnings.add("Marker no. " + Db.s(item, "sort_order") + ": “" + mixed + "” mixes Latin and Cyrillic letters. Check the text before printing");
            Long w = item.getAsLong("wire_id");
            if (w != null) sameText.computeIfAbsent(skeleton(text), k -> new HashSet<>()).add(w);
            try { if ("check".equals(new JSONObject(Db.s(item, "snapshot_json")).optString("verify"))) c.warnings.add("Marker “" + text.replace('\n', ' ') + "”: check this connection against the source drawing."); } catch (JSONException ignored) { }
            if (item.getAsLong("wire_id") == null && !PrintGuard.manual(item)) c.warnings.add("Marker “" + Db.s(item, "text") + "”: the connection was removed. Its saved text will be printed.");
            try { sections.add(new JSONObject(Db.s(item, "snapshot_json")).optString("section").replace(',', '.').trim()); } catch (JSONException ignored) { }
        }
        // the same text already given to another wire in another (not cancelled) job of this cabinet: two parallel
        // wires between the same terminals would get identical sleeves from separate jobs
        for (ContentValues other : jobs(db, j.getAsLong("cabinet_id"))) {
            if (Db.id(other) == job || CANCELLED.equals(Db.s(other, "status"))) continue;
            for (ContentValues it : items(db, Db.id(other))) {
                Set<Long> here = sameText.get(skeleton(Db.s(it, "text")));
                Long w = it.getAsLong("wire_id");
                if (here != null && w != null && !here.contains(w))
                    c.warnings.add("Text “" + Db.s(it, "text").replace('\n', ' ') + "” already appears in job no. " + Db.id(other) + " for another wire");
            }
        }
        for (java.util.Map.Entry<String, Set<Long>> e : sameText.entrySet())
            if (!e.getKey().isEmpty() && e.getValue().size() > 1) c.warnings.add("The same text “" + e.getKey().replace('\n', ' ') + "” is used on different conductors (" + e.getValue().size() + ")");
        if (diameter > 0 && !Db.b(j, "diameter_checked")) {
            for (String s : sections) {
                try {
                    if (!s.isEmpty() && Math.abs(Double.parseDouble(s) - diameter) < 1e-9) {
                        c.errors.add("Diameter " + ImportModel.fmt(diameter) + " mm matches the wire cross-section " + s + " mm². Check the diameter printed on the stock.");
                        break;
                    }
                } catch (NumberFormatException ignored) { }
            }
        }
        if (!"none".equals(Db.s(j, "cut_mode"))) c.warnings.add("Check the T-1000 cutter setting at the printer before printing.");
        return c;
    }

    /** Validates and queues in one step; a failed check leaves the job a draft. */
    static Check queue(Db db, long job) {
        SQLiteDatabase sql=db.getWritableDatabase();
        sql.beginTransaction();
        try {
            Check c=validate(db,job);
            if (!c.ok()) return c;
            String status=Db.s(db.one("print_jobs",job),"status");
            if (DRAFT.equals(status)) move(db,job,VALIDATED);
            move(db,job,QUEUED);
            sql.setTransactionSuccessful();
            return c;
        } finally { sql.endTransaction(); }
    }

    /** Universal UTF-8 table for manual import into the operator's own labelling software. */
    static String csv(Db db, long job) {
        ContentValues j = db.one("print_jobs", job);
        StringBuilder out = new StringBuilder(String.valueOf((char) 0xFEFF));
        out.append(Csv.row("№", "Marker text", "Conductor / wire", "End", "This contact", "Opposite contact",
                "Stock", "Diameter, mm", "Marker length, mm", "Cutting", "Copies", "Source row"));
        for (ContentValues item : items(db, job)) {
            JSONObject s;
            try { s = new JSONObject(Db.s(item, "snapshot_json")); } catch (JSONException e) { s = new JSONObject(); }
            boolean a = SIDE_A.equals(Db.s(item, "side"));
            String here = point(s, a), other = point(s, !a);
            out.append(Csv.row(Db.s(item, "sort_order"), Db.s(item, "text"), s.optString("core").isEmpty() ? s.optString("cable") : s.optString("core"),
                    Db.s(item, "side"), here, other, Db.s(j, "material"), ImportModel.fmt(Db.d(j, "diameter")), ImportModel.fmt(Db.d(j, "label_length")),
                    label(CUT_MODES, Db.s(j, "cut_mode")), Db.s(j, "copies"), s.optString("source_ref")));
        }
        return out.toString();
    }

    static String point(JSONObject s, boolean a) {
        String p = Wiring.normPos(s.optString(a ? "from_point" : "to_point")), pin = s.optString(a ? "from_pin" : "to_pin");
        return p.isEmpty() ? "" : p + (pin.isEmpty() ? "" : ":" + pin);
    }

    /** Output routes. Direct USB stays disabled until the protocol passes the owner's physical test. */
    static String transportState(String transport, boolean usbHost) {
        if (CSV.equals(transport) || CSV_FILE.equals(transport)) return "";
        if (!usbHost) return "This device does not support USB Host (OTG).";
        if (!T1000Protocol.VERIFIED) return "Direct printing is unavailable until the T-1000 protocol is verified on the printer.";
        return "";
    }

    static String summary(ContentValues job, int count) {
        return String.format(Locale.ROOT, "No. %d · %s · %d markers", Db.id(job), statusLabel(Db.s(job, "status")), count);
    }
}
