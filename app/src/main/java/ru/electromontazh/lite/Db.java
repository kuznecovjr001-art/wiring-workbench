package ru.electromontazh.lite;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Offline storage. Every cabinet is an independent manufactured instance:
 * its parts, connection marks and passport serial numbers never mix with another cabinet.
 */
final class Db extends SQLiteOpenHelper {
    static final String NAME = "electromontazh_v1.db";
    static final int VERSION = 19;
    static final String INTERNAL_PREFIXES = "JH,DC,HD,JB", GROUND_PREFIXES = "UD.XT062,Корпус,Шпилька";
    static final String FORMAT = "electromontazh-lite";
    /** Parent tables first: restore inserts in this order and deletes in reverse. */
    static final String[] TABLES = {"cabinets", "assemblies", "parts", "wires", "passport_items", "serials", "imports", "object_marks", "error_reports", "print_jobs", "print_items", "mark_log", "equipment_placements", "layout_log", "document_exports", "inspections", "plug_checks", "field_checks", "data_corrections", "object_notes", "acceptances"};
    static final String[] TABLES_V15 = {"cabinets", "assemblies", "parts", "wires", "passport_items", "serials", "imports", "object_marks", "error_reports", "print_jobs", "print_items", "mark_log", "equipment_placements", "layout_log", "document_exports", "inspections", "plug_checks", "field_checks", "data_corrections", "object_notes"};
    static final String[] TABLES_V14 = {"cabinets", "assemblies", "parts", "wires", "passport_items", "serials", "imports", "object_marks", "error_reports", "print_jobs", "print_items", "mark_log", "equipment_placements", "layout_log", "document_exports", "inspections", "plug_checks", "field_checks", "data_corrections"};
    static final String[] TABLES_V12 = {"cabinets", "assemblies", "parts", "wires", "passport_items", "serials", "imports", "object_marks", "error_reports", "print_jobs", "print_items", "mark_log", "equipment_placements", "layout_log", "document_exports", "inspections", "plug_checks", "field_checks"};
    private static final String[] TABLES_V11 = {"cabinets", "assemblies", "parts", "wires", "passport_items", "serials", "imports", "object_marks", "error_reports", "print_jobs", "print_items", "mark_log", "equipment_placements", "layout_log", "document_exports", "inspections", "plug_checks"};
    private static final String[] TABLES_V10 = {"cabinets", "assemblies", "parts", "wires", "passport_items", "serials", "imports", "object_marks", "error_reports", "print_jobs", "print_items", "mark_log", "equipment_placements", "layout_log", "document_exports"};
    private static final String[] TABLES_V8 = {"cabinets", "assemblies", "parts", "wires", "passport_items", "serials", "imports", "object_marks", "error_reports", "print_jobs", "print_items", "mark_log", "equipment_placements", "layout_log"};
    private static final String[] TABLES_V7 = {"cabinets", "assemblies", "parts", "wires", "passport_items", "serials", "imports", "object_marks", "error_reports", "print_jobs", "print_items", "mark_log"};
    private static final String[] TABLES_V6 = {"cabinets", "assemblies", "parts", "wires", "passport_items", "serials", "imports", "object_marks", "error_reports", "print_jobs", "print_items"};
    private static final String[] TABLES_V5 = {"cabinets", "assemblies", "parts", "wires", "passport_items", "serials", "imports", "object_marks", "error_reports"};
    private static final String[] TABLES_V4 = {"cabinets", "assemblies", "parts", "wires", "passport_items", "serials", "imports"};
    private static final String[] TABLES_V1 = {"cabinets", "assemblies", "parts", "wires"};
    private static final double EPS = 0.000001;

    final String appVersion;
    private WorkSnapshot workSnapshot;
    /** Scoped to one UI render: no cached user state survives a tap, import or restore. */
    private static final class WorkSnapshot {
        final long cabinet;
        final boolean excel;
        final String type;
        final List<ContentValues> nodes, parts, wires;
        final Map<Long,ContentValues> nodeById=new HashMap<>();
        final Map<String,ContentValues> nodeByCode=new HashMap<>(), partByCode=new HashMap<>();
        /** The cabinet's route, read once per render (CabinetWork.route). */
        final CabinetProfile profile;
        final Map<String,Boolean> installed=new HashMap<>();
        final Map<Long,String> codes=new HashMap<>();
        /** Read on first use during the render: equipment names ask for it once per position (audit 21.10, render profile). */
        List<ContentValues> passport;
        WorkSnapshot(Db db,long cabinet) {
            this.cabinet=cabinet;
            type=s(db.one("cabinets",cabinet),"type_code");
            nodes=db.rows("assemblies","cabinet_id=?",new String[]{""+cabinet},"sort_order,id",null);
            parts=db.rows("parts","cabinet_id=?",new String[]{""+cabinet},"assembly_id,id",null);
            wires=db.rows("wires","cabinet_id=?",new String[]{""+cabinet},"id",null);
            boolean usesExcel=false;for(ContentValues wire:wires)if(s(wire,"source_key").startsWith("W|REV1|EXCEL|"))usesExcel=true;excel=usesExcel;
            for(ContentValues node:nodes){nodeById.put(id(node),node);nodeByCode.put(ImportModel.normKey(s(node,"name")),node);}
            profile=CabinetProfile.of(db.app,db,cabinet);
            for(ContentValues part:parts) {
                String key=s(part,"source_key");String code=profile==null?null:profile.synonym(part);
                if(code==null)code="BOM|"+(key.isEmpty()?"id:"+id(part):key);
                codes.put(id(part),code);partByCode.put(code,part);
            }
            for(ContentValues mark:db.rows("object_marks","cabinet_id=?",new String[]{""+cabinet},null,null))installed.put(s(mark,"object_code"),b(mark,"installed"));
        }
    }
    void beginWorkSnapshot(long cabinet) {workSnapshot=null;if(cabinet>=0)workSnapshot=new WorkSnapshot(this,cabinet);}
    void endWorkSnapshot(){workSnapshot=null;}
    boolean hasWorkSnapshot(long cabinet){return workSnapshot!=null&&workSnapshot.cabinet==cabinet;}
    /** The route read with the work snapshot of this cabinet; only while {@link #hasWorkSnapshot} holds. */
    CabinetProfile snapshotProfile(){return workSnapshot.profile;}
    String cachedPartCode(long cabinet,ContentValues part) {
        return workSnapshot!=null&&workSnapshot.cabinet==cabinet?workSnapshot.codes.get(id(part)):null;
    }

    /**
     * Before the helper opens the base (audit 07.11.2026, С7). A base of an older schema is first copied file for file
     * into the autocopy folder (the JSON autocopy is made only after the migration). A base of a NEWER schema — an older
     * APK installed over a newer one — is not touched: returns the words for the fitter; null when the app may open it.
     */
    static String prepare(Context ctx) {
        java.io.File f = ctx.getDatabasePath(NAME);
        if (!f.exists()) return null;
        int v;
        try (SQLiteDatabase d = SQLiteDatabase.openDatabase(f.getPath(), null, SQLiteDatabase.OPEN_READWRITE)) {
            v = d.getVersion();
            if (v > 0 && v < VERSION) try (Cursor c = d.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null)) {
                if (!c.moveToFirst() || c.getInt(0) != 0)
                    return "Database busy. Close the app and retry the update.";
            } // the whole base in one file
        } catch (RuntimeException e) { return "Could not check the database. Keep your original data and restart the app."; }
        if (v > VERSION) return "This database needs a newer app (schema " + v + ", supported up to " + VERSION + ").\n\n"
                + "No data was changed. Install a compatible version of Electromontazh to continue.";
        if (v > 0 && v < VERSION) {
            java.io.File dir = new java.io.File(ctx.getFilesDir(), "autobackup");
            String failure = "Update stopped: could not back up the database. Free up space and restart the app.";
            if (!dir.isDirectory() && !dir.mkdirs()) return failure;
            java.io.File copy = new java.io.File(dir, "db-v" + v + "-before-v" + VERSION + "-" + System.currentTimeMillis() + ".db");
            try {
                java.nio.file.Files.copy(f.toPath(), copy.toPath());
                if (copy.length() == 0 || copy.length() != f.length()) return failure;
            } catch (java.io.IOException e) {
                android.util.Log.w("Db", "no copy before migration", e);
                return failure;
            }
            java.io.File[] old = dir.listFiles((x, n) -> n.startsWith("db-v") && n.endsWith(".db"));
            if (old != null && old.length > 3) { // the last three migrations are enough
                java.util.Arrays.sort(old, (x, y) -> Long.compare(x.lastModified(), y.lastModified()));
                for (int i = 0; i < old.length - 3; i++) if (!old[i].delete()) break;
            }
        }
        return null;
    }

    final Context app;
    Db(Context ctx) { this(ctx, NAME); }
    Db(Context ctx, String name) { super(ctx, name, null, VERSION); app = ctx.getApplicationContext(); String version=""; try {version=ctx.getPackageManager().getPackageInfo(ctx.getPackageName(),0).versionName;}catch(android.content.pm.PackageManager.NameNotFoundException ignored){} appVersion=version; }

    @Override public void onConfigure(SQLiteDatabase db) { db.setForeignKeyConstraintsEnabled(true); }

    @Override public void onCreate(SQLiteDatabase d) {
        createV1(d);
        upgradeTo2(d);
        upgradeTo3(d);
        upgradeTo4(d);
        upgradeTo5(d);
        upgradeTo6(d);
        upgradeTo7(d);
        upgradeTo8(d);
        upgradeTo9(d);
        upgradeTo11(d);
        upgradeTo12(d);
        upgradeTo13(d);
        upgradeTo14(d);
        upgradeTo15(d);
        upgradeTo16(d);
        upgradeTo17(d);
        upgradeTo18(d);
        upgradeTo19(d);
    }

    @Override public void onUpgrade(SQLiteDatabase d, int oldVersion, int newVersion) {
        // Every step keeps user work: only ADD COLUMN / CREATE TABLE and data conversion.
        if (oldVersion < 13) correctionsJournal(d); // an owner correction of an old file (step 10) is journaled too
        if (oldVersion < 2) upgradeTo2(d);
        if (oldVersion < 3) upgradeTo3(d);
        if (oldVersion < 4) upgradeTo4(d);
        if (oldVersion < 5) upgradeTo5(d);
        if (oldVersion < 6) upgradeTo6(d);
        if (oldVersion < 7) upgradeTo7(d);
        if (oldVersion < 8) upgradeTo8(d);
        if (oldVersion < 9) upgradeTo9(d);
        if (oldVersion < 11) upgradeTo11(d);
        if (oldVersion < 12) upgradeTo12(d);
        if (oldVersion < 13) upgradeTo13(d);
        if (oldVersion < 14) upgradeTo14(d);
        if (oldVersion < 15) upgradeTo15(d);
        if (oldVersion < 16) upgradeTo16(d);
        if (oldVersion < 17) upgradeTo17(d);
        if (oldVersion < 18) upgradeTo18(d);
        if (oldVersion < 19) upgradeTo19(d);
    }

    private static void upgradeTo19(SQLiteDatabase d) {
        addColumn(d, "wires", "measured_m", "TEXT NOT NULL DEFAULT ''");
        addColumn(d, "wires", "field_note", "TEXT NOT NULL DEFAULT ''");
    }

    /**
     * Owner task 26.10.2026: the journal says who marked, an undo keeps the undone mark (flag + its own undo row), every
     * physical cabinet gets an id that survives a copy to another tablet, a remark carries a photo and can be closed.
     */
    private static void upgradeTo16(SQLiteDatabase d) {
        // idempotent: older test fixtures and restored files may already carry a column
        addColumn(d, "mark_log", "actor", "TEXT NOT NULL DEFAULT ''");
        addColumn(d, "mark_log", "undone", "INTEGER NOT NULL DEFAULT 0");
        addColumn(d, "mark_log", "undo_of", "INTEGER");
        addColumn(d, "cabinets", "instance_uuid", "TEXT NOT NULL DEFAULT ''");
        d.execSQL("UPDATE cabinets SET instance_uuid=lower(hex(randomblob(16))) WHERE instance_uuid=''");
        // every way a cabinet row appears (new, clone, variant, restore of an older copy) gets its id here, not in Java
        d.execSQL("CREATE TRIGGER IF NOT EXISTS t_cabinet_uuid AFTER INSERT ON cabinets WHEN NEW.instance_uuid='' BEGIN UPDATE cabinets SET instance_uuid=lower(hex(randomblob(16))) WHERE id=NEW.id; END");
        addColumn(d, "error_reports", "actor", "TEXT NOT NULL DEFAULT ''");
        addColumn(d, "error_reports", "photo", "TEXT NOT NULL DEFAULT ''");
        addColumn(d, "error_reports", "photo_mime", "TEXT NOT NULL DEFAULT ''");
        addColumn(d, "error_reports", "resolved_at", "INTEGER NOT NULL DEFAULT 0");
        // acceptance of the whole cabinet: who and when, what it was checked against; a revoke is a row of its own
        d.execSQL("CREATE TABLE IF NOT EXISTS acceptances (id INTEGER PRIMARY KEY AUTOINCREMENT, cabinet_id INTEGER NOT NULL REFERENCES cabinets(id) ON DELETE CASCADE,"
                + " at INTEGER NOT NULL, actor TEXT NOT NULL CHECK(length(trim(actor))>0), action TEXT NOT NULL CHECK(action IN ('accepted','revoked')), note TEXT NOT NULL DEFAULT '', snapshot TEXT NOT NULL DEFAULT '')");
    }

    /** Records an acceptance or its revoke; the caller has checked there is nothing blocking ({@link Acceptance#reasons}). */
    long addAcceptance(long cabinet, boolean accepted, String note, String snapshot) {
        if (actor.trim().isEmpty()) throw new IllegalArgumentException("Select a technician on the cabinet dashboard before recording acceptance.");
        ContentValues cv = new ContentValues();
        cv.put("cabinet_id", cabinet); cv.put("at", System.currentTimeMillis()); cv.put("actor", actor.trim());
        cv.put("action", accepted ? "accepted" : "revoked"); cv.put("note", note == null ? "" : note.trim()); cv.put("snapshot", snapshot == null ? "" : snapshot);
        return insert("acceptances", cv);
    }

    List<ContentValues> acceptances(long cabinet) { return rows("acceptances", "cabinet_id=?", new String[]{"" + cabinet}, "id DESC", null); }

    /** Historical last decision. Only effective while Acceptance.reasons stays empty. */
    boolean accepted(long cabinet) { List<ContentValues> l = acceptances(cabinet); return !l.isEmpty() && "accepted".equals(s(l.get(0), "action")); }

    /** Compare by the physical cabinet's instance id, including journal entries and actual completion flags. */
    List<String> newerWorkHere(String json) throws JSONException {
        return RestoreReview.differences(this,new JSONObject(json));
    }

    /** The second cambric of a reserve with both ends free (owner 26.10.2026, Q7): its own mark, journaled like the first. */
    private static void upgradeTo17(SQLiteDatabase d) {
        addColumn(d, "wires", "sleeve_b_done", "INTEGER NOT NULL DEFAULT 0");
    }

    /** 26355 became a type package like any other (docs/NEXT_TASKS_RU.md, п. 12): its cabinets keep marks and data. */
    private static void upgradeTo18(SQLiteDatabase d) { typeless(d); }

    /**
     * Migration only: before the type packages the app knew one type, so a cabinet of an earlier version without a type
     * code is a 26355 cabinet. Its revision stays as it was; the package takes it by its rows (TypeStore.packageOf).
     */
    static void typeless(SQLiteDatabase d) { d.execSQL("UPDATE cabinets SET type_code='" + OLD_TYPE + "' WHERE type_code=''"); }

    /** The one type and revisions of versions before the type packages; only the migrations name them. */
    private static final String OLD_TYPE = "26355", OLD_EXCEL = "excel-v1", OLD_PHOTO = "photo-v07";

    private static void addColumn(SQLiteDatabase d, String table, String column, String type) {
        if (!columns(d, table).contains(column)) d.execSQL("ALTER TABLE " + table + " ADD COLUMN " + column + " " + type);
    }

    /** Handwritten notes to an object (stylus on the tablet): a PNG in the photo folder, so a full copy carries it. */
    private static void upgradeTo15(SQLiteDatabase d) {
        d.execSQL("CREATE TABLE IF NOT EXISTS object_notes (id INTEGER PRIMARY KEY AUTOINCREMENT, cabinet_id INTEGER NOT NULL REFERENCES cabinets(id) ON DELETE CASCADE,"
                + " object TEXT NOT NULL, at INTEGER NOT NULL, photo TEXT NOT NULL, photo_mime TEXT NOT NULL DEFAULT 'image/png')");
        d.execSQL("CREATE INDEX IF NOT EXISTS i_object_notes ON object_notes(cabinet_id,object,id)");
    }

    long addNote(long cabinet, String object, String photo) {
        ContentValues cv = new ContentValues();
        cv.put("cabinet_id", cabinet); cv.put("object", object); cv.put("at", System.currentTimeMillis()); cv.put("photo", photo);
        return getWritableDatabase().insertOrThrow("object_notes", null, cv);
    }

    long noteCount(long cabinet,String object) {
        return android.database.DatabaseUtils.longForQuery(getReadableDatabase(),
                "SELECT COUNT(*) FROM object_notes WHERE cabinet_id=? AND object=?",new String[]{""+cabinet,object});
    }

    List<ContentValues> notes(long cabinet, String object) { return rows("object_notes", "cabinet_id=? AND object=?", new String[]{"" + cabinet, object}, "id DESC", null); }

    /** Removes the row only: the PNG may be shared by an identical note and stays until the next full copy check. */
    void deleteNote(long id) { delete("object_notes", id); }

    /**
     * Instance variant (D1: revision_code = drawing revision, variant_code = equipment variant) and the append-only
     * journal of data corrections. Nothing is derived from note: an older instance keeps '' (unknown), and no history
     * is invented for changes made before the journal existed (D2).
     */
    private static void upgradeTo13(SQLiteDatabase d) {
        Set<String> cols = columns(d, "cabinets");
        if (!cols.contains("variant_code")) d.execSQL("ALTER TABLE cabinets ADD COLUMN variant_code TEXT NOT NULL DEFAULT ''");
        if (!cols.contains("package_sha256")) d.execSQL("ALTER TABLE cabinets ADD COLUMN package_sha256 TEXT NOT NULL DEFAULT ''");
        correctionsJournal(d);
    }

    /** STEP places of an instance made from a variant package (step_places.csv, checked by SHA256); '' = none. */
    private static void upgradeTo14(SQLiteDatabase d) {
        if (!columns(d, "cabinets").contains("step_places")) d.execSQL("ALTER TABLE cabinets ADD COLUMN step_places TEXT NOT NULL DEFAULT ''");
    }

    /** One event per changed field; old_value is read from the row before the change. Deleted only with its instance or by a restore. */
    private static void correctionsJournal(SQLiteDatabase d) {
        d.execSQL("CREATE TABLE IF NOT EXISTS data_corrections (id INTEGER PRIMARY KEY AUTOINCREMENT, cabinet_id INTEGER NOT NULL REFERENCES cabinets(id) ON DELETE CASCADE,"
                + " at INTEGER NOT NULL, table_name TEXT NOT NULL CHECK(table_name IN ('parts','wires','passport_items')),"
                + " row_key TEXT NOT NULL CHECK(length(row_key)>0), field TEXT NOT NULL CHECK(length(field)>0), old_value TEXT, new_value TEXT,"
                + " reason TEXT NOT NULL, source_id TEXT NOT NULL DEFAULT '', origin TEXT NOT NULL CHECK(origin IN ('owner','import','migration')))");
        d.execSQL("CREATE INDEX IF NOT EXISTS i_data_corrections ON data_corrections(cabinet_id,table_name,row_key,id)");
        d.execSQL("CREATE TRIGGER IF NOT EXISTS data_corrections_append_only BEFORE UPDATE ON data_corrections"
                + " BEGIN SELECT RAISE(ABORT, 'The correction log is append-only'); END");
    }

    private static boolean hasTable(SQLiteDatabase d, String table) {
        try (Cursor c = d.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", new String[]{table})) { return c.moveToFirst(); }
    }

    /** Record of each generated document (form, scope, data checksum); inclusion in the cabinet passport never deletes the item. */

    /**
     * Engineering verification, kept apart from montage marks: an append-only journal of checks of a wire end, a source
     * ISSUE or a plug count. Nothing in it changes wires, parts or marks; the latest event of a target is its status.
     */
    private static void upgradeTo11(SQLiteDatabase d) {
        d.execSQL("CREATE TABLE IF NOT EXISTS inspections (id INTEGER PRIMARY KEY AUTOINCREMENT, cabinet_id INTEGER NOT NULL REFERENCES cabinets(id) ON DELETE CASCADE, at INTEGER NOT NULL,"
                + " target TEXT NOT NULL, target_key TEXT NOT NULL, wire_id INTEGER REFERENCES wires(id) ON DELETE SET NULL, object_code TEXT NOT NULL DEFAULT '', contact TEXT NOT NULL DEFAULT '',"
                + " status TEXT NOT NULL CHECK(status IN ('not_checked','match','mismatch','unverifiable')), doc_value TEXT NOT NULL DEFAULT '', actual_value TEXT NOT NULL DEFAULT '',"
                + " comment TEXT NOT NULL DEFAULT '', photo TEXT NOT NULL DEFAULT '', inspector TEXT NOT NULL DEFAULT '', source_version TEXT NOT NULL DEFAULT '')");
        d.execSQL("CREATE INDEX IF NOT EXISTS i_inspections_target ON inspections(cabinet_id,target,target_key,id)");
        d.execSQL("CREATE TABLE IF NOT EXISTS plug_checks (id INTEGER PRIMARY KEY AUTOINCREMENT, cabinet_id INTEGER NOT NULL REFERENCES cabinets(id) ON DELETE CASCADE, at INTEGER NOT NULL,"
                + " connector TEXT NOT NULL, side TEXT NOT NULL CHECK(side IN ('block','cable')), actual_qty INTEGER NOT NULL CHECK(actual_qty>=0), positions TEXT NOT NULL DEFAULT 'UNKNOWN',"
                + " comment TEXT NOT NULL DEFAULT '', inspector TEXT NOT NULL DEFAULT '')");
        d.execSQL("CREATE INDEX IF NOT EXISTS i_plug_checks ON plug_checks(cabinet_id,connector,side,id)");
    }

    /**
     * Field-level engineering verification (GATE 5): eight parameters of one physical wire row, each with its own
     * append-only history. Separate from {@code inspections} (whole wire end, v11) and from montage marks: nothing here
     * changes wires, marks or the older journal. The latest event of (wire_key, field) is the current result; the
     * documented snapshot stored with it turns that result into «перепроверить» when the source changes.
     */
    private static void upgradeTo12(SQLiteDatabase d) {
        d.execSQL("CREATE TABLE IF NOT EXISTS field_checks (id INTEGER PRIMARY KEY AUTOINCREMENT, cabinet_id INTEGER NOT NULL REFERENCES cabinets(id) ON DELETE CASCADE, at INTEGER NOT NULL,"
                + " wire_id INTEGER REFERENCES wires(id) ON DELETE SET NULL, wire_key TEXT NOT NULL,"
                + " field TEXT NOT NULL CHECK(field IN ('cable_brand','length','section','termination_from','termination_to','marking','from_address','to_address')),"
                + " status TEXT NOT NULL CHECK(status IN ('deferred','match','mismatch','not_applicable','adjudicated')),"
                + " doc_snapshot TEXT NOT NULL DEFAULT '', doc_value TEXT NOT NULL DEFAULT '', actual_value TEXT NOT NULL DEFAULT '', actual_mm INTEGER,"
                + " length_kind TEXT NOT NULL DEFAULT '', method TEXT NOT NULL DEFAULT '', view_side TEXT NOT NULL DEFAULT '', comment TEXT NOT NULL DEFAULT '',"
                + " photo TEXT NOT NULL DEFAULT '', photo_mime TEXT NOT NULL DEFAULT '', inspector TEXT NOT NULL CHECK(length(trim(inspector))>0), source_version TEXT NOT NULL DEFAULT '')");
        d.execSQL("CREATE INDEX IF NOT EXISTS i_field_checks ON field_checks(cabinet_id,wire_key,field,id)");
    }

    // ---------------------------------------------------------------- engineering verification (append-only)
    static final String[] INSPECTION_STATUS = {"not_checked", "match", "mismatch", "unverifiable"};

    long addInspection(long cabinet, String target, String key, Long wire, String object, String contact, String status,
                       String doc, String actual, String comment, String photo, String inspector, String source) {
        ContentValues cv = new ContentValues();
        cv.put("cabinet_id", cabinet); cv.put("at", System.currentTimeMillis()); cv.put("target", target); cv.put("target_key", key);
        if (wire != null) cv.put("wire_id", wire);
        cv.put("object_code", object); cv.put("contact", contact); cv.put("status", status); cv.put("doc_value", doc); cv.put("actual_value", actual);
        cv.put("comment", comment); cv.put("photo", photo); cv.put("inspector", inspector); cv.put("source_version", source);
        return getWritableDatabase().insertOrThrow("inspections", null, cv);
    }

    /** An end check describes a pair. A correction invalidates it even if the old text comes back later. */
    Map<String,Long> inspectedWireChanges(long cabinet) {
        Map<String,Long> times=new HashMap<>();
        try (Cursor c=getReadableDatabase().rawQuery(
                "SELECT row_key,MAX(at) FROM data_corrections WHERE cabinet_id=? AND table_name='wires' "
                +"AND field IN ('source_key','from_point','from_pin','from_place','to_point','to_pin','to_place',"
                +"'kind','cable','core','cable_mark','section','termin_a','termin_b') GROUP BY row_key",
                new String[]{""+cabinet})) {
            while (c.moveToNext()) times.put(c.getString(0),c.getLong(1));
        }
        return times;
    }

    /** Latest journal record per target. The screen also checks it against the current document. */
    Map<String, ContentValues> latestInspections(long cabinet, String target) {
        Map<String, ContentValues> out = new HashMap<>();
        for (ContentValues r : rows("inspections", "cabinet_id=? AND target=?", new String[]{"" + cabinet, target}, "id", null)) out.put(s(r, "target_key"), r);
        return out;
    }

    List<ContentValues> inspections(long cabinet) { return rows("inspections", "cabinet_id=?", new String[]{"" + cabinet}, "id DESC", null); }

    long addPlugCheck(long cabinet, String connector, String side, int qty, String comment, String inspector) {
        ContentValues cv = new ContentValues();
        cv.put("cabinet_id", cabinet); cv.put("at", System.currentTimeMillis()); cv.put("connector", connector); cv.put("side", side);
        cv.put("actual_qty", qty); cv.put("positions", "UNKNOWN"); cv.put("comment", comment); cv.put("inspector", inspector);
        return getWritableDatabase().insertOrThrow("plug_checks", null, cv);
    }

    List<ContentValues> plugChecks(long cabinet) { return rows("plug_checks", "cabinet_id=?", new String[]{"" + cabinet}, "id DESC", null); }

    /** Appends one field-level event; never updates an earlier one. */
    long addFieldCheck(ContentValues event) {
        ContentValues cv = new ContentValues(event);
        cv.put("at", System.currentTimeMillis());
        return getWritableDatabase().insertOrThrow("field_checks", null, cv);
    }

    List<ContentValues> corrections(long cabinet) { return rows("data_corrections", "cabinet_id=?", new String[]{"" + cabinet}, "id", null); }

    /** Field events of one wire row (oldest first) — the history shown under each parameter. */
    List<ContentValues> fieldChecks(long cabinet, String wireKey) {
        return rows("field_checks", "cabinet_id=? AND wire_key=?", new String[]{"" + cabinet, wireKey}, "id", null);
    }

    /** All field events of a cabinet, oldest first, grouped by caller. */
    List<ContentValues> fieldChecks(long cabinet) { return rows("field_checks", "cabinet_id=?", new String[]{"" + cabinet}, "id", null); }

    /** Stable identity of a wire row across re-imports: its source key, else the row id (never the label «Экран»). */
    /** Remarks of the cabinet, only the open ones when {@code open}: one count for the desk, the stages and acceptance. */
    long remarks(long cabinet, boolean open) {
        return android.database.DatabaseUtils.queryNumEntries(getReadableDatabase(), "error_reports",
                open ? "cabinet_id=? AND resolved_at=0" : "cabinet_id=?", new String[]{"" + cabinet});
    }

    /** A connection added by hand: written with its line in the corrections journal, like every other hand change (audit С3). */
    long addWire(long cabinet, ContentValues cv) {
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            ContentValues row = new ContentValues(cv); row.put("cabinet_id", cabinet);
            long id = d.insertOrThrow("wires", null, row);
            journal(d, cabinet, "wires", "id" + id, "core", "", designation(row), "New manual connection", "", "owner");
            d.setTransactionSuccessful();
            return id;
        } finally { d.endTransaction(); }
    }

    /** The wire as the fitter names it: its core, else its cable (data layer: labels, documents and screens share it). */
    static String designation(ContentValues w) { return s(w, "core").isEmpty() ? s(w, "cable") : s(w, "core"); }
    static String endText(ContentValues w, boolean a) {
        String p = s(w, a ? "from_point" : "to_point"), pin = s(w, a ? "from_pin" : "to_pin");
        if (Wiring.isPanelGround(p)) return Wiring.PANEL_GROUND + (pin.isEmpty() ? "" : " (" + pin + ")");
        String n = Wiring.normPos(p);
        // a contact is one code («a1», «17:A», «PE»); words with a space say how the end is made, not which contact
        if (pin.contains(" ")) return (n.isEmpty() ? "—" : n) + " (" + pin + ")";
        return (n.isEmpty() ? "—" : n) + (pin.isEmpty() ? "" : " : " + pin);
    }

    static String wireKey(ContentValues wire) { return s(wire, "source_key").isEmpty() ? "id" + id(wire) : s(wire, "source_key"); }
    String previousLength(ContentValues cabinet,ContentValues wire) {
        if(!"FACTORY-9".equals(s(cabinet,"type_code")) ||
                !FactoryRevision.csvKey(s(wire,"source_key")).startsWith("W|"+s(cabinet,"revision_code")+"|"))return "";
        return FactoryLengths.previous(app,wire);
    }

    /**
     * Deletes a wire only while nothing was done on it: a mark or a journal line would be lost with it (the journal
     * cascades). The deletion itself is journaled with the wire's designation and both ends. Returns why not, or null.
     */
    String deleteWire(long cabinet, long wire) {
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            ContentValues w = one("wires", wire);
            if (w == null || w.getAsLong("cabinet_id") != cabinet) return "This connection does not belong to the current cabinet.";
            if (FieldRecords.hasRecord(w)) return FieldRecords.REMOVE_NOTICE;
            if (Db.state(w).done() > 0) return "Clear the progress marks before removing this conductor.";
            if (android.database.DatabaseUtils.queryNumEntries(d, "mark_log", "wire_id=?", new String[]{"" + wire}) > 0)
                return "Cannot remove this conductor because its progress history would be lost.";
            journal(d, cabinet, "wires", wireKey(w), "row", designation(w) + " · " + endText(w, true) + " → " + endText(w, false), "", "Hand-held", "", "owner");
            d.delete("wires", "id=?", new String[]{"" + wire});
            d.setTransactionSuccessful();
        } finally { d.endTransaction(); }
        return null;
    }

    private static void upgradeTo9(SQLiteDatabase d) {
        d.execSQL("CREATE TABLE document_exports (id INTEGER PRIMARY KEY AUTOINCREMENT, cabinet_id INTEGER NOT NULL REFERENCES cabinets(id) ON DELETE CASCADE, at INTEGER NOT NULL, form TEXT NOT NULL, scope TEXT NOT NULL DEFAULT '', paper TEXT NOT NULL DEFAULT '', format TEXT NOT NULL, pages INTEGER NOT NULL DEFAULT 0, checksum TEXT NOT NULL DEFAULT '', name TEXT NOT NULL DEFAULT '')");
        d.execSQL("CREATE INDEX i_document_exports_cab ON document_exports(cabinet_id,id)");
        boolean has = false;
        try (Cursor c = d.rawQuery("PRAGMA table_info(passport_items)", null)) { while (c.moveToNext()) if ("in_passport".equals(c.getString(1))) has = true; }
        if (!has) d.execSQL("ALTER TABLE passport_items ADD COLUMN in_passport INTEGER NOT NULL DEFAULT 1");
    }

    /**
     * Owner's physical layout of the cabinet map, per instance; never part of the electrical data.
     * x,y: box centre relative to the panel's inner area (0..1), -1 = automatic position on that panel.
     */
    private static void upgradeTo8(SQLiteDatabase d) {
        d.execSQL("CREATE TABLE equipment_placements (id INTEGER PRIMARY KEY AUTOINCREMENT, cabinet_id INTEGER NOT NULL REFERENCES cabinets(id) ON DELETE CASCADE, object_key TEXT NOT NULL, panel_key TEXT NOT NULL DEFAULT '', x REAL NOT NULL DEFAULT -1, y REAL NOT NULL DEFAULT -1, rotation INTEGER NOT NULL DEFAULT 0, icon_scale REAL NOT NULL DEFAULT 1, locked INTEGER NOT NULL DEFAULT 0, source TEXT NOT NULL DEFAULT 'manual', display_name TEXT NOT NULL DEFAULT '', note TEXT NOT NULL DEFAULT '', updated_at INTEGER NOT NULL DEFAULT 0, UNIQUE(cabinet_id,object_key))");
        d.execSQL("CREATE TABLE layout_log (id INTEGER PRIMARY KEY AUTOINCREMENT, cabinet_id INTEGER NOT NULL REFERENCES cabinets(id) ON DELETE CASCADE, at INTEGER NOT NULL, object_key TEXT NOT NULL DEFAULT '', action TEXT NOT NULL, before_json TEXT NOT NULL DEFAULT '[]', after_json TEXT NOT NULL DEFAULT '[]', undone INTEGER NOT NULL DEFAULT 0)");
        d.execSQL("CREATE INDEX i_layout_log_cab ON layout_log(cabinet_id,id)");
    }

    /** Journal of montage marks: today's list and one-tap undo of an accidental tap. */
    private static void upgradeTo7(SQLiteDatabase d) {
        d.execSQL("CREATE TABLE mark_log (id INTEGER PRIMARY KEY AUTOINCREMENT, cabinet_id INTEGER NOT NULL REFERENCES cabinets(id) ON DELETE CASCADE, at INTEGER NOT NULL, wire_id INTEGER REFERENCES wires(id) ON DELETE CASCADE, object_code TEXT NOT NULL DEFAULT '', field TEXT NOT NULL, old_value INTEGER NOT NULL, new_value INTEGER NOT NULL, label TEXT NOT NULL DEFAULT '')");
        d.execSQL("CREATE INDEX i_mark_log_cab ON mark_log(cabinet_id,id)");
    }

    /** Cabinet type + revision frozen per instance; print jobs never touch montage marks. */
    private static void upgradeTo6(SQLiteDatabase d) {
        d.execSQL("ALTER TABLE cabinets ADD COLUMN type_code TEXT NOT NULL DEFAULT ''");
        d.execSQL("ALTER TABLE cabinets ADD COLUMN revision_code TEXT NOT NULL DEFAULT ''");
        d.execSQL("CREATE TABLE print_jobs (id INTEGER PRIMARY KEY AUTOINCREMENT, cabinet_id INTEGER NOT NULL REFERENCES cabinets(id) ON DELETE CASCADE, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, status TEXT NOT NULL DEFAULT 'draft', transport TEXT NOT NULL DEFAULT 'csv', template TEXT NOT NULL DEFAULT 'core', material TEXT NOT NULL DEFAULT '', diameter REAL NOT NULL DEFAULT 0, label_length REAL NOT NULL DEFAULT 0, cut_mode TEXT NOT NULL DEFAULT 'full', copies INTEGER NOT NULL DEFAULT 1, diameter_checked INTEGER NOT NULL DEFAULT 0, note TEXT NOT NULL DEFAULT '')");
        d.execSQL("CREATE TABLE print_items (id INTEGER PRIMARY KEY AUTOINCREMENT, job_id INTEGER NOT NULL REFERENCES print_jobs(id) ON DELETE CASCADE, wire_id INTEGER REFERENCES wires(id) ON DELETE SET NULL, side TEXT NOT NULL, text TEXT NOT NULL, sort_order INTEGER NOT NULL DEFAULT 0, status TEXT NOT NULL DEFAULT 'pending', snapshot_json TEXT NOT NULL DEFAULT '{}', UNIQUE(job_id,wire_id,side))");
        d.execSQL("CREATE INDEX i_print_items_job ON print_items(job_id)");
        backfillTypes(d);
    }

    /** All instances before schema 6 were the 26355 handbook; revision follows the actual wire source. */
    static void backfillTypes(SQLiteDatabase d) {
        d.execSQL("UPDATE cabinets SET type_code='" + OLD_TYPE + "', revision_code=CASE"
                + " WHEN EXISTS(SELECT 1 FROM wires w WHERE w.cabinet_id=cabinets.id AND w.source_key LIKE 'W|REV1|EXCEL|%') THEN '" + OLD_EXCEL + "'"
                + " WHEN EXISTS(SELECT 1 FROM wires w WHERE w.cabinet_id=cabinets.id AND w.source_file LIKE 'reference_v07/%') THEN '" + OLD_PHOTO + "'"
                + " ELSE revision_code END WHERE type_code=''");
    }

    private static void upgradeTo5(SQLiteDatabase d) {
        d.execSQL("CREATE TABLE object_marks (id INTEGER PRIMARY KEY AUTOINCREMENT, cabinet_id INTEGER NOT NULL REFERENCES cabinets(id) ON DELETE CASCADE, object_code TEXT NOT NULL, installed INTEGER NOT NULL DEFAULT 0, UNIQUE(cabinet_id,object_code))");
        d.execSQL("CREATE TABLE error_reports (id INTEGER PRIMARY KEY AUTOINCREMENT, cabinet_id INTEGER NOT NULL REFERENCES cabinets(id) ON DELETE CASCADE, wire_id INTEGER REFERENCES wires(id) ON DELETE SET NULL, created_at INTEGER NOT NULL, note TEXT NOT NULL, snapshot_json TEXT NOT NULL)");
    }

    void setObjectInstalled(long cabinet, String code, boolean installed) {
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            boolean old = objectInstalled(cabinet, code);
            writeObjectMark(cabinet, code, installed);
            if (old != installed) logMark(cabinet, -1, code, "installed", old, installed, objectLabel(cabinet, code));
            d.setTransactionSuccessful();
        } finally { d.endTransaction(); }
    }
    private void writeObjectMark(long cabinet, String code, boolean installed) {
        ContentValues cv = new ContentValues(); cv.put("cabinet_id", cabinet);
        cv.put("object_code", code); cv.put("installed", installed ? 1 : 0);
        getWritableDatabase().insertWithOnConflict("object_marks", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** One end (done_a / done_b) or the sleeve of a wire; every real change is journaled. */
    void markWire(long cabinet, long wire, String field, boolean on) {
        markWire(cabinet,wire,field,on,null,null);
    }

    boolean markWire(long cabinet,long wire,String field,boolean on,ContentValues shown,String shownCabinet) {
        if (!MARKS.contains(field)) throw new IllegalArgumentException(field);
        SQLiteDatabase d=getWritableDatabase();
        d.beginTransaction();
        try {
            ContentValues w=one("wires",wire);
            if (shown!=null && !DisplayedMark.matches(shown,w,cabinet,field,on)) return false;
            if (shownCabinet!=null && !shownCabinet.equals(DisplayedMark.cabinetId(one("cabinets",cabinet))))
                return false;
            if (w==null || w.getAsLong("cabinet_id")!=cabinet)
                throw new IllegalArgumentException("This connection does not belong to the current cabinet.");
            Wiring.State st = state(w);
            // an end without a device in the table has nothing to connect: no mark can say it was done
            if (on && ("done_a".equals(field) && !st.needA || "done_b".equals(field) && !st.needB || "sleeve_done".equals(field) && !st.needSleeve || "sleeve_b_done".equals(field) && !st.needSleeve2))
                throw new IllegalArgumentException("Cannot mark this end: the wiring table lists no device.");
            boolean old=b(w,field);
            if (old==on) { d.setTransactionSuccessful(); return true; }
            set("wires",wire,field,on?1:0);
            String where = field.startsWith("sleeve") ? Wiring.sleeveLabel(s(w, "kind"), "sleeve_b_done".equals(field), st.needSleeve2) : endText(w, "done_a".equals(field));
            logMark(cabinet, wire, "", field, old, on, designation(w) + " · " + where);
            d.setTransactionSuccessful();
            return true;
        } finally { d.endTransaction(); }
    }

    private void logMark(long cabinet, long wire, String code, String field, boolean old, boolean now, String label) {
        ContentValues cv = new ContentValues();
        cv.put("cabinet_id", cabinet); cv.put("at", System.currentTimeMillis());
        if (wire >= 0) cv.put("wire_id", wire); else cv.putNull("wire_id");
        cv.put("object_code", code); cv.put("field", field); cv.put("old_value", old ? 1 : 0); cv.put("new_value", now ? 1 : 0); cv.put("label", label);
        cv.put("actor", actor);
        insert("mark_log", cv);
    }

    /** Who works at this tablet now (local profile «Исполнитель»); written into every mark, undo and remark. */
    String actor = "";

    List<ContentValues> markLog(long cabinet, long since) { return markLog(cabinet, since, 500); }

    List<ContentValues> markLog(long cabinet, long since, int limit) {
        return rows("mark_log", "cabinet_id=? AND at>=?", new String[]{"" + cabinet, "" + since}, "id DESC", "" + limit);
    }

    /** The latest mark that «Отменить» would revert: not undone yet and not an undo itself; null when there is none. */
    ContentValues lastUndoable(long cabinet) {
        List<ContentValues> last = rows("mark_log", "cabinet_id=? AND undone=0 AND undo_of IS NULL", new String[]{"" + cabinet}, "id DESC", "1");
        return last.isEmpty() ? null : last.get(0);
    }

    /** An end field of the wire changed after {@code at} (corrections journal), or the end has no device now. */
    private boolean endChangedSince(long cabinet,long wire,ContentValues entry) {
        long at=entry.getAsLong("at");
        String field=s(entry,"field");
        // An imported journal can come from a tablet whose clock was ahead. Its timestamp alone
        // cannot prove that the local address still matches the one on the operator's button.
        if (at>System.currentTimeMillis()) return true;
        ContentValues w = one("wires", wire);
        if (w == null) return true;
        if (("done_a".equals(field) || "done_b".equals(field))
                && !s(entry,"label").endsWith(" · "+endText(w,"done_a".equals(field)))) return true;
        Wiring.State st = state(w);
        if ("done_a".equals(field) && !st.needA || "done_b".equals(field) && !st.needB || "sleeve_done".equals(field) && !st.needSleeve || "sleeve_b_done".equals(field) && !st.needSleeve2) return true;
        String fields = "done_a".equals(field) ? "'from_place','from_point','from_pin','kind'" : "done_b".equals(field) ? "'to_place','to_point','to_pin','kind'" : "'kind','from_point','to_point','from_pin','to_pin'";
        // A revision can change the row key several times after the last mark. Walk changes backwards
        // in insertion order, switching to the old key precisely at each recorded transfer.
        String key=wireKey(w);
        try (Cursor c=getReadableDatabase().rawQuery(
                "SELECT row_key,field,old_value FROM data_corrections WHERE cabinet_id=? AND table_name='wires'"
                +" AND at>=? AND field IN ('source_key',"+fields+") ORDER BY id DESC",
                new String[]{""+cabinet,""+at})) {
            while (c.moveToNext()) {
                if (!key.equals(c.getString(0))) continue;
                if (!"source_key".equals(c.getString(1))) return true;
                key=c.getString(2);
                if (key==null || key.isEmpty()) return true;
            }
        }
        return false;
    }

    /** Reverts the latest journaled mark of this cabinet; returns its label or null when nothing to undo. */
    String undoLastMark(long cabinet) {
        ContentValues e = lastUndoable(cabinet);
        return e == null ? null : undoMark(cabinet, id(e));
    }

    /**
     * Reverts exactly the mark the fitter saw on the button: a second tap on a stale «Отменить» reverts nothing. The
     * mark stays in the journal flagged undone, and the undo is its own line (who, when) — the history keeps both.
     */
    String undoMark(long cabinet, long entry) {
        return undoMark(cabinet,entry,null);
    }

    /** Saved with the undo strip. A restore may reuse both the cabinet id and the log id. */
    String undoKey(long cabinet,ContentValues entry) {
        if (entry==null) return "";
        return DisplayedMark.cabinetId(one("cabinets",cabinet))+CabinetGuard.fingerprint(entry);
    }

    String undoMark(long cabinet,long entry,String shown) {
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            ContentValues e = lastUndoable(cabinet);
            if (e == null || id(e) != entry) return null;
            if (shown!=null && !shown.equals(undoKey(cabinet,e)))
                throw new IllegalStateException("The cabinet data have changed. Check the last entry in the log.");
            boolean old = b(e, "old_value"), now = b(e, "new_value");
            Long wire = e.getAsLong("wire_id");
            if (wire == null && s(e, "object_code").isEmpty()) throw new IllegalStateException("Cannot undo this mark: the conductor is missing from the current revision.");
            // bringing a mark back onto an end that was readdressed (or lost its device) after the mark would mark an end
            // nobody connected (QA 26.10.2026): refused, the fitter marks the new end himself
            if (wire!=null && (old || s(e,"field").startsWith("sleeve"))
                    && endChangedSince(cabinet,wire,e))
                throw new IllegalStateException("Cannot undo this mark: the endpoint changed. Verify the current contact.");
            if (wire != null) {
                String field=s(e,"field");
                ContentValues row=one("wires",wire);
                if (row==null || !Long.valueOf(cabinet).equals(row.getAsLong("cabinet_id"))
                        || !MARKS.contains(field) || b(row,field)!=now)
                    throw new IllegalStateException("The wire mark has changed. Check the connection and log.");
                set("wires",wire,field,old?1:0);
            }
            else writeObjectMark(cabinet, s(e, "object_code"), old);
            set("mark_log", entry, "undone", 1);
            ContentValues cv = new ContentValues();
            cv.put("cabinet_id", cabinet); cv.put("at", System.currentTimeMillis());
            if (wire != null) cv.put("wire_id", wire); else cv.putNull("wire_id");
            cv.put("object_code", s(e, "object_code")); cv.put("field", s(e, "field")); cv.put("old_value", now ? 1 : 0); cv.put("new_value", old ? 1 : 0);
            cv.put("label", s(e, "label")); cv.put("actor", actor); cv.put("undo_of", entry);
            insert("mark_log", cv);
            d.setTransactionSuccessful();
            return s(e, "label");
        } finally { d.endTransaction(); }
    }

    /** What the fitter reads for a mark: «Поз. 28 · Платик» for a composition row, the designation otherwise. */
    String objectLabel(long cabinet, String code) {
        if (!code.startsWith("BOM|")) return code;
        CabinetProfile route = CabinetWork.route(this, cabinet);
        for (ContentValues part : allParts(cabinet))
            if (CabinetWork.partCode(route, part).equals(code)) return (s(part, "pos").isEmpty() ? "" : "Pos. " + s(part, "pos") + " · ") + s(part, "name");
        return code;
    }

    boolean objectInstalled(long cabinet, String code) {
        if(workSnapshot!=null&&workSnapshot.cabinet==cabinet) {
            Boolean marked=workSnapshot.installed.get(code);if(marked!=null)return marked;
            ContentValues node=workSnapshot.nodeByCode.get(ImportModel.normKey(code)),part=workSnapshot.partByCode.get(code);
            boolean installed=b(node,"checked_done") || part!=null&&mounted(part);
            workSnapshot.installed.put(code,installed);return installed;
        }
        List<ContentValues> marks = rows("object_marks", "cabinet_id=? AND object_code=?", new String[]{"" + cabinet, code}, null, null);
        if (!marks.isEmpty()) return b(marks.get(0), "installed");
        long node = findNode(cabinet, code);
        if (node >= 0 && b(one("assemblies", node), "checked_done")) return true;
        if(code.startsWith("BOM|")) {
            CabinetProfile route=CabinetWork.route(this,cabinet);
            for(ContentValues part:allParts(cabinet))if(CabinetWork.partCode(route,part).equals(code))return mounted(part);
            return false;
        }
        ContentValues own = deviceRow(cabinet, code); // a device and its own composition row are one mark (objects.csv part)
        return own != null && mounted(own);
    }

    long saveErrorReport(long cabinet, long wireId, String note) throws JSONException {
        if (note == null || note.trim().isEmpty()) throw new IllegalArgumentException("Describe the error");
        ContentValues wire = one("wires", wireId);
        if (wire == null || wire.getAsLong("cabinet_id") != cabinet) throw new IllegalArgumentException("This connection does not belong to the current cabinet.");
        JSONObject snapshot = new JSONObject();
        for (String key : wire.keySet()) snapshot.put(key, wire.get(key));
        ContentValues cv = new ContentValues(); cv.put("cabinet_id", cabinet); cv.put("wire_id", wireId);
        cv.put("created_at", System.currentTimeMillis()); cv.put("note", note.trim()); cv.put("snapshot_json", snapshot.toString()); cv.put("actor", actor);
        return insert("error_reports", cv);
    }

    /** A photo to a remark (picked by the system, already copied into the app folder); a full copy carries it. */
    void setReportPhoto(long cabinet, long report, String path, String mime) {
        ContentValues r = one("error_reports", report);
        if (r == null || r.getAsLong("cabinet_id") != cabinet) throw new IllegalArgumentException("This note does not belong to the current cabinet.");
        ContentValues cv = new ContentValues(); cv.put("photo", path); cv.put("photo_mime", mime);
        getWritableDatabase().update("error_reports", cv, "id=?", new String[]{"" + report});
    }

    /** Closes (or reopens) a remark; the remark itself is never deleted. */
    void resolveReport(long cabinet, long report, boolean resolved) {
        ContentValues r = one("error_reports", report);
        if (r == null || r.getAsLong("cabinet_id") != cabinet) throw new IllegalArgumentException("This note does not belong to the current cabinet.");
        set("error_reports", report, "resolved_at", resolved ? System.currentTimeMillis() : 0);
    }

    static final int FLAG_REMARK = 1, FLAG_MISMATCH = 2, FLAG_CHECKED = 4;

    /**
     * What the fitter sees on a wire card besides his marks: an open remark, and the verdict of the field checks by the
     * check screen's own rule (FieldVerifyScreen.flags). Read only; a check never changes a mark (FieldCheck).
     */
    Map<Long, Integer> wireFlags(android.content.Context c, long cabinet) {
        Map<Long, Integer> out = new HashMap<>(FieldVerifyScreen.flags(c, this, cabinet));
        VerifyScreen.flagMismatches(this,cabinet,out);
        for (long w : wiresWithOpenRemarks(cabinet)) out.merge(w, FLAG_REMARK, (x, y) -> x | y);
        return out;
    }

    /** Wires of this cabinet with an open remark: the card shows «Замечание», the wire falls into «Проблемы». */
    Set<Long> wiresWithOpenRemarks(long cabinet) {
        Set<Long> out = new HashSet<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT DISTINCT wire_id FROM error_reports WHERE cabinet_id=? AND resolved_at=0 AND wire_id IS NOT NULL", new String[]{"" + cabinet})) {
            while (c.moveToNext()) out.add(c.getLong(0));
        }
        return out;
    }

    /** A remark on a position of the composition (wrong part, holes…): no wire; the object and its name as shown are kept. */
    long saveObjectReport(long cabinet, String object, String what, String note) throws JSONException {
        if (note == null || note.trim().isEmpty()) throw new IllegalArgumentException("Describe the error");
        if (object == null || object.trim().isEmpty()) throw new IllegalArgumentException("No item specified");
        JSONObject snapshot = new JSONObject(); snapshot.put("object", object.trim()); snapshot.put("name", what == null ? "" : what);
        ContentValues cv = new ContentValues(); cv.put("cabinet_id", cabinet); cv.putNull("wire_id");
        cv.put("created_at", System.currentTimeMillis()); cv.put("note", note.trim()); cv.put("snapshot_json", snapshot.toString()); cv.put("actor", actor);
        return insert("error_reports", cv);
    }

    /**
     * A protective earth conductor: by its kind, core or cable (PE / РЕ), by a grounding point at either end (UD.XT062,
     * the body, the M6 stud) or a GND core — GND.001/002 and «Шпилька М6» are PE (decision of 25.10.2026).
     */
    static boolean pe(ContentValues w) { return pe(w, GROUND_PREFIXES); }

    /** PE by the ground points of a type (route.json {@code ground}). */
    static boolean pe(ContentValues w, String ground) {
        return Wiring.isPe(s(w, "kind"), s(w, "core"), s(w, "cable")) || Wiring.upper(s(w, "core")).startsWith("GND")
                || Wiring.matchesAny(Wiring.normPos(s(w, "from_point")), ground) || Wiring.matchesAny(Wiring.normPos(s(w, "to_point")), ground);
    }

    /** The position a remark is about, "" for a remark on a wire. */
    static String reportObject(ContentValues report) {
        try {
            JSONObject snapshot=new JSONObject(s(report,"snapshot_json"));
            return snapshot.optString("current_object",snapshot.optString("object",""));
        } catch (JSONException e) { return ""; }
    }

    String errorReportJson(long cabinet) throws JSONException {
        ContentValues c = one("cabinets", cabinet);
        if (c == null) throw new IllegalArgumentException("Control cabinet not found");
        JSONObject root = new JSONObject(); root.put("format", "electromontazh-error-report"); root.put("version",1);
        root.put("app_version",appVersion); root.put("cabinet_name",s(c,"name")); root.put("cabinet_serial",s(c,"serial")); root.put("created_at",System.currentTimeMillis());
        JSONArray items = new JSONArray();
        for (ContentValues report : rows("error_reports", "cabinet_id=?", new String[]{"" + cabinet}, "id", null)) {
            JSONObject item = new JSONObject(); item.put("code","ERR-" + id(report)); item.put("note",s(report,"note"));
            item.put("created_at", report.getAsLong("created_at")); item.put(reportObject(report).isEmpty() ? "connection" : "position",new JSONObject(s(report,"snapshot_json"))); items.put(item);
        }
        root.put("errors",items); return root.toString(2);
    }

    /** Default node prefixes: JB is internal equipment; cabinet body and studs are grounding points. */
    private static void upgradeTo4(SQLiteDatabase d) {
        d.execSQL("UPDATE assemblies SET match_prefixes='" + INTERNAL_PREFIXES + "' WHERE match_prefixes='JH,DC,HD'");
        d.execSQL("UPDATE assemblies SET match_prefixes='" + GROUND_PREFIXES + "' WHERE parent_id IS NULL AND name='Заземление' AND match_prefixes='UD.XT062'");
    }

    /** Equipment positions of passport items in the connection table (JH.K01, JH.K02, HD.K04). */
    private static void upgradeTo3(SQLiteDatabase d) {
        d.execSQL("ALTER TABLE passport_items ADD COLUMN positions TEXT NOT NULL DEFAULT ''");
    }

    /** Schema of version 0.1 (kept so that upgrades are exercised exactly as on real devices). */
    static void createV1(SQLiteDatabase d) {
        d.execSQL("CREATE TABLE cabinets (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, serial TEXT NOT NULL DEFAULT '', created_at INTEGER NOT NULL)");
        d.execSQL("CREATE TABLE assemblies (id INTEGER PRIMARY KEY AUTOINCREMENT, cabinet_id INTEGER NOT NULL REFERENCES cabinets(id) ON DELETE CASCADE, parent_id INTEGER REFERENCES assemblies(id) ON DELETE CASCADE, name TEXT NOT NULL, sort_order INTEGER NOT NULL DEFAULT 0, checked_done INTEGER NOT NULL DEFAULT 0)");
        d.execSQL("CREATE INDEX i_assemblies_cab_parent ON assemblies(cabinet_id,parent_id)");
        d.execSQL("CREATE TABLE parts (id INTEGER PRIMARY KEY AUTOINCREMENT, cabinet_id INTEGER NOT NULL REFERENCES cabinets(id) ON DELETE CASCADE, assembly_id INTEGER NOT NULL REFERENCES assemblies(id) ON DELETE CASCADE, pos TEXT NOT NULL DEFAULT '', designation TEXT NOT NULL DEFAULT '', name TEXT NOT NULL, unit TEXT NOT NULL DEFAULT 'pcs', required REAL NOT NULL DEFAULT 1 CHECK(required>=0), received REAL NOT NULL DEFAULT 0 CHECK(received>=0), mounted REAL NOT NULL DEFAULT 0 CHECK(mounted>=0), passport INTEGER NOT NULL DEFAULT 0, serials TEXT NOT NULL DEFAULT '', source_key TEXT NOT NULL DEFAULT '')");
        d.execSQL("CREATE INDEX i_parts_cab_assy ON parts(cabinet_id,assembly_id)");
        d.execSQL("CREATE UNIQUE INDEX i_parts_source ON parts(cabinet_id,source_key) WHERE source_key<>''");
        d.execSQL("CREATE TABLE wires (id INTEGER PRIMARY KEY AUTOINCREMENT, cabinet_id INTEGER NOT NULL REFERENCES cabinets(id) ON DELETE CASCADE, cable TEXT NOT NULL DEFAULT '', core TEXT NOT NULL DEFAULT '', from_point TEXT NOT NULL DEFAULT '', from_pin TEXT NOT NULL DEFAULT '', to_point TEXT NOT NULL DEFAULT '', to_pin TEXT NOT NULL DEFAULT '', termin_a TEXT NOT NULL DEFAULT '', termin_b TEXT NOT NULL DEFAULT '', cable_mark TEXT NOT NULL DEFAULT '', section TEXT NOT NULL DEFAULT '', length TEXT NOT NULL DEFAULT '', kind TEXT NOT NULL DEFAULT 'normal', done_a INTEGER NOT NULL DEFAULT 0, done_b INTEGER NOT NULL DEFAULT 0, sleeve_done INTEGER NOT NULL DEFAULT 0, source_key TEXT NOT NULL DEFAULT '')");
        d.execSQL("CREATE INDEX i_wires_cab ON wires(cabinet_id,cable)");
        d.execSQL("CREATE UNIQUE INDEX i_wires_source ON wires(cabinet_id,source_key) WHERE source_key<>''");
    }

    private static void upgradeTo2(SQLiteDatabase d) {
        d.execSQL("ALTER TABLE cabinets ADD COLUMN note TEXT NOT NULL DEFAULT ''");
        d.execSQL("ALTER TABLE assemblies ADD COLUMN match_prefixes TEXT NOT NULL DEFAULT ''");
        d.execSQL("ALTER TABLE assemblies ADD COLUMN hint TEXT NOT NULL DEFAULT ''");
        for (String t : new String[]{"parts", "wires"}) {
            d.execSQL("ALTER TABLE " + t + " ADD COLUMN note TEXT NOT NULL DEFAULT ''");
            d.execSQL("ALTER TABLE " + t + " ADD COLUMN verify TEXT NOT NULL DEFAULT 'ok'");
            d.execSQL("ALTER TABLE " + t + " ADD COLUMN source_file TEXT NOT NULL DEFAULT ''");
            d.execSQL("ALTER TABLE " + t + " ADD COLUMN source_row INTEGER NOT NULL DEFAULT 0");
            d.execSQL("ALTER TABLE " + t + " ADD COLUMN source_ref TEXT NOT NULL DEFAULT ''");
        }
        d.execSQL("ALTER TABLE parts ADD COLUMN part_type TEXT NOT NULL DEFAULT ''");
        for (String c : new String[]{"harness", "from_place", "to_place", "article"})
            d.execSQL("ALTER TABLE wires ADD COLUMN " + c + " TEXT NOT NULL DEFAULT ''");
        d.execSQL("CREATE TABLE passport_items (id INTEGER PRIMARY KEY AUTOINCREMENT, cabinet_id INTEGER NOT NULL REFERENCES cabinets(id) ON DELETE CASCADE, part_id INTEGER REFERENCES parts(id) ON DELETE SET NULL, no TEXT NOT NULL DEFAULT '', designation TEXT NOT NULL DEFAULT '', name TEXT NOT NULL DEFAULT '', unit TEXT NOT NULL DEFAULT 'pcs', qty REAL NOT NULL DEFAULT 1 CHECK(qty>=0), serial_mode INTEGER NOT NULL DEFAULT 1, installed INTEGER NOT NULL DEFAULT 0, sort_order INTEGER NOT NULL DEFAULT 0, verify TEXT NOT NULL DEFAULT 'ok', source_key TEXT NOT NULL DEFAULT '', source_file TEXT NOT NULL DEFAULT '', source_row INTEGER NOT NULL DEFAULT 0, source_ref TEXT NOT NULL DEFAULT '')");
        d.execSQL("CREATE INDEX i_passport_cab ON passport_items(cabinet_id)");
        d.execSQL("CREATE INDEX i_passport_part ON passport_items(part_id)");
        d.execSQL("CREATE UNIQUE INDEX i_passport_source ON passport_items(cabinet_id,source_key) WHERE source_key<>''");
        d.execSQL("CREATE TABLE serials (id INTEGER PRIMARY KEY AUTOINCREMENT, item_id INTEGER NOT NULL REFERENCES passport_items(id) ON DELETE CASCADE, inst INTEGER NOT NULL, value TEXT NOT NULL DEFAULT '', absent INTEGER NOT NULL DEFAULT 0, UNIQUE(item_id,inst))");
        d.execSQL("CREATE TABLE imports (id INTEGER PRIMARY KEY AUTOINCREMENT, cabinet_id INTEGER NOT NULL REFERENCES cabinets(id) ON DELETE CASCADE, kind TEXT NOT NULL, file_name TEXT NOT NULL DEFAULT '', imported_at INTEGER NOT NULL, rows INTEGER NOT NULL DEFAULT 0, added INTEGER NOT NULL DEFAULT 0, updated INTEGER NOT NULL DEFAULT 0, unchanged INTEGER NOT NULL DEFAULT 0)");
        convertV1Data(d);
    }

    /**
     * Converts data created by 0.1: legacy "P:file:row" keys become stable keys,
     * imported rows get "requires verification", passport flags and serial text become passport items.
     */
    static void convertV1Data(SQLiteDatabase d) {
        d.execSQL("UPDATE parts SET verify='check' WHERE source_key<>''");
        d.execSQL("UPDATE wires SET verify='check' WHERE source_key<>''");
        d.execSQL("UPDATE assemblies SET match_prefixes='UD.XT062' WHERE parent_id IS NULL AND name='Заземление' AND match_prefixes=''");
        d.execSQL("UPDATE assemblies SET match_prefixes='JH,DC,HD' WHERE parent_id IS NULL AND name='Внутреннее оборудование' AND match_prefixes=''");
        Map<String, Integer> seen = new HashMap<>();
        try (Cursor c = d.rawQuery("SELECT p.id,p.cabinet_id,p.source_key,p.pos,p.designation,p.name,a.name FROM parts p JOIN assemblies a ON a.id=p.assembly_id WHERE p.source_key LIKE 'P:%' ORDER BY p.id", null)) {
            while (c.moveToNext()) {
                String pos = ImportModel.normKey(c.getString(3)), des = ImportModel.normKey(c.getString(4));
                String base = "P|" + ImportModel.normKey(c.getString(6)) + "|" + pos + "|" + des + (pos.isEmpty() && des.isEmpty() ? "|" + ImportModel.normKey(c.getString(5)) : "");
                rekey(d, "parts", c.getLong(0), c.getLong(1), c.getString(2), base, seen);
            }
        }
        try (Cursor c = d.rawQuery("SELECT id,cabinet_id,source_key,core,cable FROM wires WHERE source_key LIKE 'W:%' ORDER BY id", null)) {
            while (c.moveToNext()) {
                rekey(d, "wires", c.getLong(0), c.getLong(1), c.getString(2), "W|" + ImportModel.wireKey(c.getString(4), c.getString(3)), seen);
            }
        }
        try (Cursor c = d.rawQuery("SELECT id,cabinet_id,pos,designation,name,unit,required,serials FROM parts WHERE passport=1 ORDER BY id", null)) {
            int order = 0;
            while (c.moveToNext()) {
                ContentValues cv = new ContentValues();
                cv.put("cabinet_id", c.getLong(1)); cv.put("part_id", c.getLong(0));
                cv.put("no", ""); cv.put("designation", c.getString(3)); cv.put("name", c.getString(4));
                cv.put("unit", c.getString(5)); cv.put("qty", c.getDouble(6)); cv.put("sort_order", ++order);
                long item = d.insertOrThrow("passport_items", null, cv);
                int inst = 0;
                for (String s : c.getString(7).split("[\\n,;]")) {
                    String v = s.trim();
                    if (v.isEmpty()) continue;
                    ContentValues sv = new ContentValues();
                    sv.put("item_id", item); sv.put("inst", ++inst);
                    boolean absent = v.equals("-") || v.equals("—") || v.equals("–");
                    sv.put("value", absent ? "" : v); sv.put("absent", absent ? 1 : 0);
                    d.insertOrThrow("serials", null, sv);
                }
            }
        }
    }

    private static void rekey(SQLiteDatabase d, String table, long id, long cabinet, String legacy, String base, Map<String, Integer> seen) {
        String scope = table + "#" + cabinet + "#" + base;
        int n = seen.containsKey(scope) ? seen.get(scope) + 1 : 1;
        seen.put(scope, n);
        ContentValues cv = new ContentValues();
        cv.put("source_key", n == 1 ? base : base + "#" + n);
        String[] parts = legacy.split(":");
        if (parts.length >= 3) {
            cv.put("source_file", legacy.substring(2, legacy.lastIndexOf(':')));
            try { cv.put("source_row", Integer.parseInt(parts[parts.length - 1])); } catch (NumberFormatException ignored) {}
        }
        d.update(table, cv, "id=?", new String[]{"" + id});
    }

    // ---------------------------------------------------------------- generic access

    long insert(String table, ContentValues cv) { return getWritableDatabase().insertOrThrow(table, null, cv); }
    /** Montage progress columns: applied by a manual edit but never journaled as a correction of the documentation. */
    static final Set<String> OPERATIONAL = new HashSet<>(java.util.Arrays.asList("received", "mounted", "installed"));
    private static final Set<String> MARKS = new HashSet<>(java.util.Arrays.asList("done_a", "done_b", "sleeve_done", "sleeve_b_done"));
    /** REAL / INTEGER columns of the edited tables; every other column is compared as text ("01" is not pin "1"). */
    private static final Set<String> NUMBERS = new HashSet<>(java.util.Arrays.asList("required", "received", "mounted", "qty", "serial_mode", "installed", "done_a", "done_b", "sleeve_done", "sleeve_b_done"));

    /**
     * Manual edit of one parts / wires / passport_items row (MontageScreen, WiresScreen, PassportScreen). In one
     * transaction: reads the stored values, updates, and journals each field that really changed (origin=owner, old
     * and new value). A changed wire end clears its mark, a changed type clears the sleeve mark; a cleared mark is
     * journaled too. Any failure rolls back the row and the journal. Returns the number of journal events.
     */
    int editEngineering(String table, long id, ContentValues cv) { return editEngineering(table, id, cv, "Manual edit"); }

    /**
     * Takes back the last hand correction of a wire (the fields of that one save), journaled as «Отмена правки»;
     * marks reset by it are not set back — they are the fitter's to set again. Returns the fields restored, 0 if none.
     */
    int undoLastEdit(long wireId) {
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            ContentValues back = undoValues(wireId);
            int count = back.size()==0 ? 0 : editEngineering("wires", wireId, back, "Undo edit");
            d.setTransactionSuccessful();
            return count;
        } finally { d.endTransaction(); }
    }

    /** Only fields of the latest manual save which still have that exact value can be reversed. */
    private ContentValues undoValues(long wireId) {
        ContentValues back=new ContentValues(), current=one("wires",wireId);
        if (current==null) return back;
        Set<String> seen=new HashSet<>();
        Long last=null;
        for(ContentValues e:edits(wireId)) {
            String f=s(e,"field"), reason=s(e,"reason");
            if ("Undo edit".equals(reason)) break;
            boolean first=seen.add(f);
            if (!"Manual edit".equals(reason)) continue;
            if (last==null) last=e.getAsLong("at");
            if (!last.equals(e.getAsLong("at"))) break;
            if (first && ImportModel.WIRE_CONTENT.contains(f) && s(current,f).equals(s(e,"new_value")))
                back.put(f,e.getAsString("old_value"));
        }
        return back;
    }
    boolean hasEdit(long wireId) { return undoValues(wireId).size()!=0; }

    private static final String COPIED_EDIT="Copied manual edit";
    private static boolean siteEdit(String reason) {
        return "Manual edit".equals(reason) || COPIED_EDIT.equals(reason);
    }
    private static final Map<String, String> ON_SITE = new java.util.LinkedHashMap<>();
    static { ON_SITE.put("length", "length"); ON_SITE.put("section", "section"); ON_SITE.put("cable_mark", "make"); }
    /** Walking backward, each undo cancels its own manual event only. Older provenance survives. */
    private static final class Origin {
        private final Map<String, String> resolved = new LinkedHashMap<>();
        private final Set<String> undone = new HashSet<>();

        void observe(String field, String reason) {
            if (!ON_SITE.containsKey(field) || resolved.containsKey(field)) return;
            if ("Undo edit".equals(reason)) { undone.add(field); return; }
            if (undone.remove(field) && "Manual edit".equals(reason)) return;
            resolved.put(field, reason);
        }

        String label() {
            List<String> fields = new ArrayList<>();
            for (Map.Entry<String, String> e : resolved.entrySet())
                if (siteEdit(e.getValue())) fields.add(ON_SITE.get(e.getKey()));
            return String.join(", ", fields);
        }
    }

    String onSite(ContentValues w) {
        Origin origin = new Origin();
        for (ContentValues e : edits(id(w))) origin.observe(s(e, "field"), s(e, "reason"));
        return origin.label();
    }

    Map<String, String> onSiteByWire(long cabinet) {
        Map<String, Origin> latest = new LinkedHashMap<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT row_key,field,reason FROM data_corrections "
                + "WHERE cabinet_id=? AND table_name='wires' AND field IN ('length','section','cable_mark') "
                + "ORDER BY id DESC", new String[]{"" + cabinet})) {
            while (c.moveToNext()) latest.computeIfAbsent(c.getString(0), key -> new Origin())
                    .observe(c.getString(1), c.getString(2));
        }
        Map<String, String> labels = new HashMap<>();
        latest.forEach((key, origin) -> labels.put(key, origin.label()));
        return labels;
    }

    /** All changes of this wire, including imports and package updates, newest first. */
    private List<ContentValues> edits(long wireId) {
        ContentValues w = one("wires", wireId);
        if (w == null) return new ArrayList<>();
        String key = s(w, "source_key").isEmpty() ? "id" + wireId : s(w, "source_key");
        return rows("data_corrections", "cabinet_id=? AND table_name='wires' AND row_key=?",
                new String[]{"" + w.getAsLong("cabinet_id"), key}, "id DESC", null);
    }

    private int editEngineering(String table, long id, ContentValues cv, String reason) { return editEngineering(table, id, cv, reason, false); }

    /** {@code keepMarks}: the same physical end written correctly (a typo, owner 26.10.2026) — a done mark stays done. */
    private int editEngineering(String table, long id, ContentValues cv, String reason, boolean keepMarks) {
        if (!"parts".equals(table) && !"wires".equals(table) && !"passport_items".equals(table)) throw new IllegalArgumentException(table);
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            Map<String, String> old = new HashMap<>();
            try (Cursor c = d.rawQuery("SELECT * FROM " + table + " WHERE id=?", new String[]{"" + id})) {
                if (!c.moveToFirst()) throw new IllegalStateException("This record was deleted. Reopen this screen.");
                for (int i = 0; i < c.getColumnCount(); i++) old.put(c.getColumnName(i), c.getString(i));
            }
            ContentValues set = new ContentValues(cv);
            for (String mark : MARKS) set.remove(mark); // derived below, never typed
            if ("wires".equals(table)) {
                if (!keepMarks && endChanged(set, old, "from_place", "from_point", "from_pin") && "1".equals(old.get("done_a"))) set.put("done_a", 0);
                if (!keepMarks && endChanged(set, old, "to_place", "to_point", "to_pin") && "1".equals(old.get("done_b"))) set.put("done_b", 0);
                reconcileSleeves(old,set);
            }
            if ("wires".equals(table) && (endChanged(set,old,"from_place","from_point","from_pin")
                    || endChanged(set,old,"to_place","to_point","to_pin")))
                reviewMeasurement(d,old,set);
            if ("passport_items".equals(table)) PassportSerials.remap(this,id,set);
            if (d.update(table, set, "id=?", new String[]{"" + id}) != 1) throw new IllegalStateException("Record not modified");
            if ("passport_items".equals(table) && set.containsKey("positions"))
                PassportSerials.validatePositions(this,Long.parseLong(old.get("cabinet_id")));
            String key = old.get("source_key") == null || old.get("source_key").isEmpty() ? "id" + id : old.get("source_key");
            long cabinet = Long.parseLong(old.get("cabinet_id"));
            long editAt=System.currentTimeMillis();
            if ("wires".equals(table)) {
                try(Cursor q=d.rawQuery("SELECT max(at) FROM data_corrections WHERE cabinet_id=? AND table_name='wires' AND row_key=?",
                        new String[]{""+cabinet,key})) {
                    if(q.moveToFirst()) editAt=Math.max(editAt,q.getLong(0)+1);
                }
            }
            int n = 0;
            for (String f : set.keySet()) {
                if ("measured_m".equals(f) || "field_note".equals(f)) continue;
                String was = old.get(f), now = set.getAsString(f);
                if (OPERATIONAL.contains(f) || sameValue(f, was, now)) continue;
                journal(d, cabinet, table, key, f, was, now, MARKS.contains(f) ? markReason(now,"manually modified end or type") : reason, "", "owner", editAt);
                n++;
            }
            d.setTransactionSuccessful();
            return n;
        } finally { d.endTransaction(); }
    }

    /** Compute the same side mapping for a hand edit, CSV update and re-keyed revision. */
    private static int reconcileSleeves(Map<String,String> old,ContentValues update) {
        SleeveTransfer change=new SleeveTransfer(old,key->update.containsKey(key)?update.getAsString(key):old.get(key));
        if (change.first!="1".equals(old.get("sleeve_done"))) update.put("sleeve_done",change.first?1:0);
        if (change.second!="1".equals(old.get("sleeve_b_done"))) update.put("sleeve_b_done",change.second?1:0);
        return change.removed;
    }

    private static String markReason(String value,String cause) {
        return "1".equals(value)?"The mark is moved from the same free end \"where»":"Mark removed: "+cause;
    }

    /** Keep the original value visible for review without treating it as a measurement of new endpoints. */
    private static void reviewMeasurement(SQLiteDatabase d,Map<String,String> old,ContentValues update) {
        String length=old.get("measured_m");
        if(length==null || length.isEmpty()) return;
        String note=old.get("field_note");
        String label="Contact modified. Check the previous measurement "+length+" m ("
                +old.get("from_point")+":"+old.get("from_pin")+" → "+old.get("to_point")+":"+old.get("to_pin")+").";
        update.put("field_note",(note==null || note.isEmpty() ? "" : note+"\n")+label);
        update.put("measured_m","");
        String key=old.get("source_key");
        journal(d,Long.parseLong(old.get("cabinet_id")),"wires",key==null || key.isEmpty()?"id"+old.get("id"):key,
                "measured_m",length,"",label,"","owner");
    }

    private static boolean endChanged(ContentValues set, Map<String, String> old, String place, String point, String pin) {
        return set.containsKey(place) && !sameValue(place, set.getAsString(place), old.get(place))
                || set.containsKey(point) && !Wiring.normPos(set.getAsString(point)).equals(Wiring.normPos(old.get(point)))
                || set.containsKey(pin) && !set.getAsString(pin).equals(old.get(pin));
    }

    /** Equal text, or the same number spelled differently (1 and 1.0 of a REAL column). */
    private static boolean sameValue(String column, String a, String b) {
        if (a == null || b == null) return a == b;
        if (a.equals(b)) return true;
        if (!NUMBERS.contains(column)) return false;
        try { return Double.parseDouble(a) == Double.parseDouble(b); } catch (NumberFormatException e) { return false; }
    }

    void update(String table, long id, ContentValues cv) { getWritableDatabase().update(table, cv, "id=?", new String[]{String.valueOf(id)}); }
    void set(String table, long id, String col, Object value) {
        ContentValues cv = new ContentValues();
        if (value instanceof Integer) cv.put(col, (Integer) value);
        else if (value instanceof Long) cv.put(col, (Long) value);
        else if (value instanceof Double) cv.put(col, (Double) value);
        else cv.put(col, String.valueOf(value));
        update(table, id, cv);
    }
    void delete(String table, long id) { getWritableDatabase().delete(table, "id=?", new String[]{"" + id}); }
    ContentValues one(String table, long id) {
        if(workSnapshot!=null&&"assemblies".equals(table)&&workSnapshot.nodeById.containsKey(id))return workSnapshot.nodeById.get(id);
        List<ContentValues> a = rows(table, "id=?", new String[]{String.valueOf(id)}, null, null);
        return a.isEmpty() ? null : a.get(0);
    }
    List<ContentValues> rows(String table, String where, String[] args, String order, String limit) {
        List<ContentValues> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query(table, null, where, args, null, null, order, limit)) {
            while (c.moveToNext()) list.add(row(c));
        }
        if ("cabinets".equals(table)) for (ContentValues cabinet : list) FactoryRevision.displayName(cabinet);
        return list;
    }
    private static ContentValues row(Cursor c) {
        ContentValues v = new ContentValues();
        for (int i = 0; i < c.getColumnCount(); i++) {
            String k = c.getColumnName(i);
            switch (c.getType(i)) {
                case Cursor.FIELD_TYPE_INTEGER: v.put(k, c.getLong(i)); break;
                case Cursor.FIELD_TYPE_FLOAT: v.put(k, c.getDouble(i)); break;
                case Cursor.FIELD_TYPE_NULL: v.putNull(k); break;
                default: v.put(k, c.getString(i));
            }
        }
        return v;
    }
    static String s(ContentValues v, String k) { String x = v == null ? null : v.getAsString(k); return x == null ? "" : x; }
    static double d(ContentValues v, String k) { Double x = v == null ? null : v.getAsDouble(k); return x == null ? 0 : x; }
    static boolean b(ContentValues v, String k) { Long x = v == null ? null : v.getAsLong(k); return x != null && x != 0; }
    static long id(ContentValues v) { return v.getAsLong("id"); }

    // ---------------------------------------------------------------- cabinets and nodes

    List<ContentValues> cabinets() { return rows("cabinets", null, null, "id DESC", null); }

    /** New cabinet of the same type: structure, BOM, connections and passport positions without any marks or serials. */
    long cloneCabinet(long source, String name, String serial) {
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            ContentValues cv = new ContentValues();
            ContentValues origin = one("cabinets", source);
            cv.put("name", name); cv.put("serial", serial); cv.put("created_at", System.currentTimeMillis());
            cv.put("type_code", s(origin, "type_code")); cv.put("revision_code", s(origin, "revision_code"));
            cv.put("variant_code", s(origin, "variant_code")); cv.put("package_sha256", s(origin, "package_sha256")); // D3; the journal stays with the source
            cv.put("step_places", s(origin, "step_places")); // same variant, same STEP places
            long id = d.insertOrThrow("cabinets", null, cv);
            Map<Long, Long> nodes = new HashMap<>(), parts = new HashMap<>();
            List<long[]> parents = new ArrayList<>();
            for (ContentValues a : rows("assemblies", "cabinet_id=?", new String[]{"" + source}, "id", null)) {
                long old = id(a);
                a.remove("id"); a.put("cabinet_id", id); a.put("checked_done", 0);
                Long parent = a.getAsLong("parent_id");
                a.putNull("parent_id");
                long copied = d.insertOrThrow("assemblies", null, a);
                nodes.put(old, copied);
                if (parent != null) parents.add(new long[]{copied, parent});
            }
            // A migrated child can predate its parent. Link after ALL nodes exist.
            for (long[] link : parents) {
                Long parent = nodes.get(link[1]);
                if (parent == null) throw new IllegalStateException("This assembly belongs to another cabinet.");
                set("assemblies", link[0], "parent_id", parent);
            }
            for (ContentValues p : rows("parts", "cabinet_id=?", new String[]{"" + source}, "id", null)) {
                long old = id(p);
                p.remove("id"); p.put("cabinet_id", id); p.put("assembly_id", nodes.get(p.getAsLong("assembly_id")));
                p.put("received", 0.0); p.put("mounted", 0.0); p.put("serials", ""); p.put("passport", 0);
                parts.put(old, d.insertOrThrow("parts", null, p));
            }
            Map<String,String> labels=onSiteByWire(source);
            for (ContentValues w : rows("wires", "cabinet_id=?", new String[]{"" + source}, "id", null)) {
                String originalKey=wireKey(w), fields=labels.getOrDefault(originalKey,"");
                w.remove("id"); w.put("cabinet_id", id); w.put("done_a", 0); w.put("done_b", 0); w.put("sleeve_done", 0); w.put("sleeve_b_done", 0);
                w.remove("measured_m"); w.remove("field_note");
                w.put("id",d.insertOrThrow("wires", null, w));
                if (!fields.isEmpty()) for(Map.Entry<String,String> field:ON_SITE.entrySet()) {
                    if(java.util.Arrays.asList(fields.split(", ")).contains(field.getValue()))
                        journal(d,id,"wires",wireKey(w),field.getKey(),null,s(w,field.getKey()),
                                COPIED_EDIT,s(origin,"instance_uuid"),"owner");
                }
            }
            for (ContentValues s : rows("passport_items", "cabinet_id=?", new String[]{"" + source}, "id", null)) {
                s.remove("id"); s.put("cabinet_id", id); s.put("installed", 0);
                Long part = s.getAsLong("part_id");
                if (part != null) s.put("part_id", parts.get(part));
                d.insertOrThrow("passport_items", null, s);
            }
            d.setTransactionSuccessful();
            return id;
        } finally { d.endTransaction(); }
    }

    void deleteCabinet(long id) { delete("cabinets", id); }

    /** Instance of a type: its node tree comes from its package (nodes.csv) or only from the revision's own BOM rows. */
    long createGenericCabinet(String name, String serial, String type, String revision) {
        ContentValues cv = new ContentValues();
        cv.put("name", name); cv.put("serial", serial); cv.put("created_at", System.currentTimeMillis());
        cv.put("type_code", type); cv.put("revision_code", revision);
        return insert("cabinets", cv);
    }

    String typeCode(long cabinet) {
        if (workSnapshot != null && workSnapshot.cabinet == cabinet) return workSnapshot.type;
        return s(one("cabinets", cabinet), "type_code");
    }
    /** The cabinet's type dictates its tree (nodes.csv of its package): see {@link CabinetProfile#dictated}. */
    boolean dictated(long cabinet) { CabinetProfile r = CabinetWork.route(this, cabinet); return r != null && r.dictated(); }

    long addNode(long cabinet, long parent, String name, int order, String match, String hint) {
        ContentValues cv = new ContentValues();
        cv.put("cabinet_id", cabinet);
        if (parent >= 0) cv.put("parent_id", parent); else cv.putNull("parent_id");
        cv.put("name", name); cv.put("sort_order", order); cv.put("match_prefixes", match); cv.put("hint", hint);
        return insert("assemblies", cv);
    }
    /**
     * The cabinet takes what its type's package has and an older cabinet lacks (docs/CABINET_PACKAGE_RU.md, «Шкаф и его
     * пакет»), in this order: nodes under an earlier name get the new one with their marks (renames.csv), the package's
     * nodes are added or placed under their parent, the rows the package adds are loaded, rows under an earlier key and
     * fields before a correction are corrected — each once and in the journal; a later hand edit stands. Nothing is
     * removed and no mark is reset, except a mark the correction itself undoes (a row's kind: its cambric). A second
     * run changes nothing.
     */
    void syncWithPackage(long cabinet, TypePackage.Pkg p) {
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            Map<String, TypePackage.Node> nodes = new HashMap<>();
            for (TypePackage.Node n : p.nodes) nodes.put(ImportModel.normKey(n.name), n);
            for (TypePackage.Rename r : p.renames) {
                if (!"node".equals(r.table)) continue;
                long node = findNode(cabinet, r.old);
                if (node < 0 || findNode(cabinet, r.key) >= 0) continue;
                ContentValues cv = new ContentValues(); cv.put("name", r.key);
                TypePackage.Node n = nodes.get(ImportModel.normKey(r.key));
                if (n != null) cv.put("hint", n.hint);
                update("assemblies", node, cv);
                moveObject(d, cabinet, r.old, r.key, true);
            }
            for (TypePackage.Node n : p.nodes) {
                long node = findNode(cabinet, n.name), parent = n.parent.isEmpty() ? -1 : findNode(cabinet, n.parent);
                if (node < 0) addNode(cabinet, parent, n.name, n.order, n.prefixes, n.hint);
                else if (parent >= 0) placeUnder(cabinet, node, parent);
            }
            Map<String, Map<String, String>> have = existing(cabinet, ImportModel.PARTS);
            Map<String, ImportModel.Row> packaged = new HashMap<>();
            for (ImportModel.Row row : p.parts.rows) packaged.put(row.key, row);
            ImportModel.Parsed add = new ImportModel.Parsed(ImportModel.PARTS);
            for (TypePackage.Rename r : p.renames) if ("parts".equals(r.table) && r.old.isEmpty() && !have.containsKey(r.key)) add.rows.add(packaged.get(r.key));
            if (!add.rows.isEmpty()) applyImport(cabinet, ImportModel.plan(add, have), false, p.fileName + "/parts.csv");
            Set<String> ours = new HashSet<>();
            for (TypePackage.Rename r : p.renames) ours.add(r.old + "|" + r.field + "|" + r.reason); // a field name has no '|'
            for (TypePackage.Rename r : p.renames) {
                if ("parts".equals(r.table) && !r.old.isEmpty()) correctPart(cabinet, r.old, packaged.get(r.key), r.keep, r.reason, p.fileName + "/renames.csv");
                if (!"wires".equals(r.table)) continue;
                ContentValues w = null;
                for (ContentValues x : rows("wires", "cabinet_id=? AND source_key=?", new String[]{"" + cabinet, r.old}, null, null)) w = x;
                if (w == null || !s(w, r.field).equals(r.was)) continue;
                // the field's last journal line is someone's own edit, not a correction of the package: it stands
                try (Cursor c = d.rawQuery("SELECT reason FROM data_corrections WHERE cabinet_id=? AND table_name='wires' AND row_key=? AND field=? ORDER BY id DESC LIMIT 1",
                        new String[]{"" + cabinet, r.old, r.field})) { if (c.moveToFirst() && !ours.contains(r.old + "|" + r.field + "|" + c.getString(0))) continue; }
                ContentValues cv = new ContentValues(); cv.put(r.field, r.now);
                editEngineering("wires", id(w), cv, r.reason, r.keep);
            }
            d.setTransactionSuccessful();
        } finally { d.endTransaction(); }
    }

    /**
     * A mark, its log and the handwritten notes follow an object to its new code. The log moves only with a mark that
     * really moved: a mark the new code already has wins and the old one stays under the old code (audit 25.10.2026).
     * @return false when an old mark could not move
     */
    static boolean moveObject(SQLiteDatabase d, long cabinet, String old, String now, boolean relabel) {
        android.database.sqlite.SQLiteStatement u = d.compileStatement("UPDATE OR IGNORE object_marks SET object_code=? WHERE cabinet_id=? AND object_code=?");
        u.bindString(1, now); u.bindLong(2, cabinet); u.bindString(3, old);
        boolean moved = u.executeUpdateDelete() > 0;
        if (moved) {
            if (relabel) d.execSQL("UPDATE mark_log SET object_code=?, label=? WHERE cabinet_id=? AND object_code=?", new String[]{now, now, "" + cabinet, old});
            else d.execSQL("UPDATE mark_log SET object_code=? WHERE cabinet_id=? AND object_code=?", new String[]{now, "" + cabinet, old});
        }
        d.execSQL("UPDATE object_notes SET object=? WHERE cabinet_id=? AND object=?", new String[]{now, "" + cabinet, old});
        try (Cursor c = d.rawQuery("SELECT 1 FROM object_marks WHERE cabinet_id=? AND object_code=?", new String[]{"" + cabinet, old})) { return moved || !c.moveToFirst(); }
    }

    /** Safely relocate only old root-level model nodes, never reparent a user-created subtree. */
    private void placeUnder(long cabinet, long child, long parent) {
        ContentValues item = one("assemblies", child);
        if (item == null || id(item) == parent || item.getAsLong("cabinet_id") != cabinet) return;
        Long oldParent = item.getAsLong("parent_id");
        if (oldParent == null) set("assemblies", child, "parent_id", parent);
    }

    List<ContentValues> nodes(long cabinet, long parent) {
        if (parent < 0) return rows("assemblies", "cabinet_id=? AND parent_id IS NULL", new String[]{"" + cabinet}, "sort_order,id", null);
        return rows("assemblies", "cabinet_id=? AND parent_id=?", new String[]{"" + cabinet, "" + parent}, "sort_order,id", null);
    }
    List<ContentValues> allNodes(long cabinet) { if(workSnapshot!=null&&workSnapshot.cabinet==cabinet)return workSnapshot.nodes;return rows("assemblies", "cabinet_id=?", new String[]{"" + cabinet}, "sort_order,id", null); }
    long findNode(long cabinet, String name) {
        if(workSnapshot!=null&&workSnapshot.cabinet==cabinet){ContentValues node=workSnapshot.nodeByCode.get(ImportModel.normKey(name));return node==null?-1:id(node);}
        String key = ImportModel.normKey(name);
        for (ContentValues n : allNodes(cabinet)) if (ImportModel.normKey(s(n, "name")).equals(key)) return id(n);
        return -1;
    }
    /** Import target: an existing node with this name, otherwise a new one under parent (created at root if needed). */
    long findOrCreateNode(long cabinet, String name, String parentName) {
        long id = findNode(cabinet, name);
        if (id >= 0) return id;
        long parent = -1;
        if (parentName != null && !parentName.trim().isEmpty()) {
            parent = findNode(cabinet, parentName);
            if (parent < 0) parent = addNode(cabinet, -1, parentName.trim(), 900, "", "");
        }
        return addNode(cabinet, parent, name.trim(), 900, "", "");
    }
    /** Node and all descendants. */
    List<ContentValues> subtree(long cabinet, long node) {
        return subtree(allNodes(cabinet),node);
    }
    static List<ContentValues> subtree(List<ContentValues> all,long node) {
        List<ContentValues> out=new ArrayList<>();
        Map<Long, List<ContentValues>> children = new HashMap<>();
        ContentValues self = null;
        for (ContentValues n : all) {
            if (id(n) == node) self = n;
            Long p = n.getAsLong("parent_id");
            if (p != null) { List<ContentValues> l = children.get(p); if (l == null) children.put(p, l = new ArrayList<>()); l.add(n); }
        }
        if (self == null) return out;
        List<ContentValues> stack = new ArrayList<>();
        Set<Long> visited = new HashSet<>();
        stack.add(self);
        while (!stack.isEmpty()) {
            ContentValues n = stack.remove(stack.size() - 1);
            if (!visited.add(id(n))) continue;
            out.add(n);
            List<ContentValues> l = children.get(id(n));
            if (l != null) stack.addAll(l);
        }
        return out;
    }
    String path(long node) {
        StringBuilder b = new StringBuilder();
        ContentValues n = one("assemblies", node);
        int guard = 0;
        while (n != null && guard++ < 50) {
            b.insert(0, b.length() == 0 ? s(n, "name") : s(n, "name") + " › ");
            Long p = n.getAsLong("parent_id");
            n = p == null ? null : one("assemblies", p);
        }
        return b.toString();
    }

    // ---------------------------------------------------------------- parts

    List<ContentValues> parts(long cabinet, long node) {
        return rows("parts", "cabinet_id=? AND assembly_id=?", new String[]{"" + cabinet, "" + node}, "CAST(pos AS INTEGER),pos,name,id", null);
    }
    List<ContentValues> allParts(long cabinet) { if(workSnapshot!=null&&workSnapshot.cabinet==cabinet)return workSnapshot.parts;return rows("parts", "cabinet_id=?", new String[]{"" + cabinet}, "assembly_id,id", null); }
    /** Object composition references original assembly rows; stock is never duplicated.
     * Catalog links are usable only with ONE exact designation in this cabinet.
     */
    List<ContentValues> partsForObject(long cabinet, String position) {
        long node = findNode(cabinet, position);
        List<ContentValues> out = node < 0 ? new ArrayList<>() : partsIn(cabinet, node);
        ContentValues linked = deviceRow(cabinet, position);
        if (linked != null) {
            for (ContentValues part : out) if (id(part) == id(linked)) return out;
            out.add(linked);
        }
        return out;
    }
    List<ContentValues> partsIn(long cabinet, long node) {
        Set<Long> ids = new HashSet<>();
        for (ContentValues n : subtree(cabinet, node)) ids.add(id(n));
        List<ContentValues> out = new ArrayList<>();
        for (ContentValues p : allParts(cabinet)) if (ids.contains(p.getAsLong("assembly_id"))) out.add(p);
        return out;
    }
    static double shortage(ContentValues p) { return Math.max(0, d(p, "required") - d(p, "received")); }
    static double toMount(ContentValues p) { return Math.max(0, d(p, "required") - d(p, "mounted")); }
    static boolean received(ContentValues p) { return d(p, "received") + EPS >= d(p, "required"); }
    static boolean mounted(ContentValues p) { return d(p, "mounted") + EPS >= d(p, "required"); }

    void setQty(long part, String field, double value) {
        if (!"received".equals(field) && !"mounted".equals(field)) throw new IllegalArgumentException(field);
        if (value < 0 || Double.isNaN(value) || Double.isInfinite(value)) throw new IllegalArgumentException("Enter a finite, non-negative quantity.");
        set("parts", part, field, value);
    }

    // ---------------------------------------------------------------- wires

    List<ContentValues> wires(long cabinet) { if(workSnapshot!=null&&workSnapshot.cabinet==cabinet)return workSnapshot.wires;return rows("wires", "cabinet_id=?", new String[]{"" + cabinet}, "id", null); }

    static Wiring.State state(ContentValues w) {
        return new Wiring.State(s(w, "kind"), s(w, "from_point"), s(w, "to_point"), s(w, "from_pin"), s(w, "to_pin"), b(w, "done_a"), b(w, "done_b"), b(w, "sleeve_done"), b(w, "sleeve_b_done"));
    }

    /** Equipment prefixes of a node: its own name plus configured prefixes. */
    static String prefixes(ContentValues node) {
        String m = s(node, "match_prefixes");
        return s(node, "name") + (m.isEmpty() ? "" : "," + m);
    }

    /** Ends of a wire located in the node subtree: bit 1 = start, bit 2 = end. */
    static int endsIn(ContentValues w, List<String> prefixes) {
        int r = 0;
        for (String p : prefixes) {
            if (Wiring.matchesAny(s(w, "from_point"), p)) r |= 1;
            if (Wiring.matchesAny(s(w, "to_point"), p)) r |= 2;
        }
        return r;
    }
    static List<String> prefixList(List<ContentValues> subtree) {
        List<String> out = new ArrayList<>();
        for (ContentValues n : subtree) out.add(prefixes(n));
        return out;
    }

    /**
     * Wire id -> ends located in the node: bits 1 / 2 = start / end; 4 = a reserve or open core without
     * a real contact, attached through its cable (W.LA007 "Резерв" belongs where W.LA007 is wired).
     */
    static Map<Long, Integer> attached(List<ContentValues> wires, List<String> prefixes) {
        Map<Long, Integer> out = new LinkedHashMap<>();
        Set<String> cables = new HashSet<>();
        for (ContentValues w : wires) {
            int e = endsIn(w, prefixes);
            if (e == 0) continue;
            out.put(id(w), e);
            String c = Wiring.cableOf(s(w, "cable"), s(w, "core"));
            if (!c.isEmpty()) cables.add(ImportModel.normKey(c));
        }
        for (ContentValues w : wires) {
            if (out.containsKey(id(w))) continue;
            Wiring.State st = state(w);
            if (!st.needSleeve || st.needA || st.needB) continue;
            String c = Wiring.cableOf(s(w, "cable"), s(w, "core"));
            if (!c.isEmpty() && cables.contains(ImportModel.normKey(c))) out.put(id(w), 4);
        }
        return out;
    }

    /** All operations at the node (the «из N» of «осталось»): ends located here and the wire's cambrics — one rule (audit В4). */
    static int requiredAt(ContentValues w, int ends) {
        if (ends == 0) return 0;
        Wiring.State st = state(w);
        return ((ends & 1) != 0 && st.needA ? 1 : 0) + ((ends & 2) != 0 && st.needB ? 1 : 0) + st.sleeves();
    }

    /** Remaining operations at the node: only ends located here (UD.X may be done before LA.A01). */
    static int remainingAt(ContentValues w, int ends) {
        if (ends == 0) return 0;
        Wiring.State st = state(w);
        int r = 0;
        if ((ends & 1) != 0 && st.needA && !st.doneA) r++;
        if ((ends & 2) != 0 && st.needB && !st.doneB) r++;
        r += st.sleeves() - st.sleevesDone();
        return r;
    }

    // ---------------------------------------------------------------- passport

    List<ContentValues> passport(long cabinet) {
        if(workSnapshot!=null&&workSnapshot.cabinet==cabinet){if(workSnapshot.passport==null)workSnapshot.passport=rows("passport_items", "cabinet_id=?", new String[]{"" + cabinet}, "sort_order,id", null);return workSnapshot.passport;}
        return rows("passport_items", "cabinet_id=?", new String[]{"" + cabinet}, "sort_order,id", null);
    }
    List<ContentValues> serials(long item) { return rows("serials", "item_id=?", new String[]{"" + item}, "inst", null); }

    /**
     * Passport item and 1-based instance for an equipment position: device "JH.K02" or its connector
     * "JH.K02.X1" -> (relay item, 2). Returns null when no passport item names this position.
     */
    Object[] passportFor(long cabinet, String device) {
        return PassportSerials.find(passport(cabinet),device);
    }

    /** Label of an instance: its position when known ("JH.K02"), otherwise "Экз. 2". */
    static String instanceLabel(ContentValues item, int inst) {
        List<String> pos = Wiring.splitPositions(s(item, "positions"));
        return inst <= pos.size() ? pos.get(inst - 1) : "Exc. " + inst;
    }

    /** Number of individual units that need their own serial number. */
    static int instances(ContentValues item) {
        double q = d(item, "qty");
        if (q >= 1 && Math.abs(q - Math.rint(q)) < EPS) return (int) Math.min(200, Math.rint(q));
        return 1;
    }

    /** {entered, absent, pending} over all instances; serial_mode=0 -> all "not provided". */
    int[] serialCounts(ContentValues item) {
        int n = instances(item);
        if (!b(item, "serial_mode")) return new int[]{0, n, 0};
        int entered = 0, absent = 0;
        for (ContentValues s : serials(id(item))) {
            if (s.getAsInteger("inst") > n) continue;
            if (b(s, "absent")) absent++; else if (!s(s, "value").isEmpty()) entered++;
        }
        return new int[]{entered, absent, n - entered - absent};
    }

    void saveSerial(long item, int inst, String value, boolean absent) {
        ContentValues cv = new ContentValues();
        cv.put("item_id", item); cv.put("inst", inst);
        cv.put("value", absent ? "" : value.trim()); cv.put("absent", absent ? 1 : 0);
        getWritableDatabase().replaceOrThrow("serials",null,cv);
    }

    /**
     * Installed state without double entry: the montage mark «Установлено» of the linked part (object_marks), an old
     * mounted quantity when it was never marked, otherwise the manual mark of the passport line.
     */
    boolean installed(ContentValues item) {
        Long part = item.getAsLong("part_id");
        if (part != null) {
            ContentValues p = one("parts", part);
            if (p != null) {
                long cabinet = p.getAsLong("cabinet_id");
                String code = CabinetWork.partCode(this, cabinet, p);
                // a type with a dictated tree marks every position in «Сборка»: the passport says what the fitter marked
                // there, never the «Смонтировано» number of a form (audit 07.11.2026, С9); a type without one keeps that number
                if (dictated(cabinet) || !rows("object_marks", "cabinet_id=? AND object_code=?", new String[]{"" + cabinet, code}, null, null).isEmpty()) return objectInstalled(cabinet, code);
                return d(p, "mounted") + EPS >= Math.min(d(item, "qty"), d(p, "required"));
            }
        }
        return b(item, "installed");
    }

    /** Links by exact designation, otherwise by a single part whose name contains the designation. */
    long findPartFor(long cabinet, String designation) {
        String des = compact(designation);
        if (des.length() < 3) return -1;
        List<ContentValues> all = allParts(cabinet);
        long exact = -1; int exactCount = 0;
        for (ContentValues p : all) if (compact(s(p, "designation")).equals(des)) { exact = id(p); exactCount++; }
        if (exactCount == 1) return exact;
        if (exactCount > 1) return -1;
        long found = -1; int count = 0;
        for (ContentValues p : all) if (compact(s(p, "name")).contains(des)) { found = id(p); count++; }
        return count == 1 ? found : -1;
    }
    static String compact(String s) {
        String value=Wiring.upper(s);StringBuilder out=new StringBuilder(value.length());
        for(int i=0;i<value.length();i++){char c=value.charAt(i);if(c!=' '&&c!='\t'&&c!='\n'&&c!='\r'&&c!='\f'&&c!='\u000b')out.append(c);}
        return out.toString();
    }

    /** Part flagged "в техпаспорт" from the composition card. */
    void setPartInPassport(long cabinet, ContentValues part, boolean on) {
        List<ContentValues> linked = rows("passport_items", "part_id=?", new String[]{"" + id(part)}, null, null);
        if (on && linked.isEmpty()) {
            ContentValues cv = new ContentValues();
            cv.put("cabinet_id", cabinet); cv.put("part_id", id(part)); cv.put("designation", s(part, "designation"));
            cv.put("name", s(part, "name")); cv.put("unit", s(part, "unit")); cv.put("qty", d(part, "required"));
            cv.put("sort_order", 1000 + passport(cabinet).size());
            insert("passport_items", cv);
        } else if (!on) {
            // a passport line with serial numbers is never dropped by a checkbox: the serials would go with it (cascade)
            for (ContentValues item : linked)
                if (rows("serials", "item_id=?", new String[]{"" + id(item)}, null, "1").isEmpty()) delete("passport_items", id(item));
        }
    }

    boolean isExcelReference(long cabinet) {
        if(workSnapshot!=null&&workSnapshot.cabinet==cabinet)return workSnapshot.excel;
        try(Cursor cursor=getReadableDatabase().rawQuery("SELECT 1 FROM wires WHERE cabinet_id=? AND source_key LIKE 'W|REV1|EXCEL|%' LIMIT 1",new String[]{""+cabinet})) {
            return cursor.moveToFirst();
        }
    }
    /** The composition row the package names for a device (objects.csv part), or null; never guessed by a designation. */
    ContentValues deviceRow(long cabinet,String code) {
        CabinetProfile r=CabinetWork.route(this,cabinet);
        if(r==null)return null;
        String device=r.owner(code);
        for(ContentValues part:allParts(cabinet))if(device.equals(r.synonym(part)))return part;
        return null;
    }

    // ---------------------------------------------------------------- import

    private static String tableOf(String type) {
        return ImportModel.PARTS.equals(type) ? "parts" : ImportModel.WIRES.equals(type) ? "wires" : "passport_items";
    }

    /** Stored values of imported records keyed by stable key; used for the dry run. */
    Map<String, Map<String, String>> existing(long cabinet, String type) {
        Map<String, Map<String, String>> out = new LinkedHashMap<>();
        for (ContentValues r : rows(tableOf(type), "cabinet_id=? AND source_key<>''", new String[]{"" + cabinet}, "id", null)) {
            Map<String, String> m = new HashMap<>();
            for (String k : r.keySet()) {
                Object v = r.get(k);
                m.put(k, v instanceof Double ? ImportModel.fmt((Double) v) : v == null ? "" : String.valueOf(v));
            }
            out.put(s(r, "source_key"), m);
        }
        return out;
    }

    static final class Outcome { int added, updated, unchanged, resetMarks, provenance; }

    /**
     * Applies a validated plan in ONE transaction: new records are added; changed records are
     * updated only when explicitly requested (quantities received/mounted are always kept; an end
     * mark is cleared only when that end's position actually changed). Records absent from the file stay.
     */
    Outcome applyImport(long cabinet, ImportModel.Plan plan, boolean updateChanged, String fileName) {
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            Outcome result = applyImportInTransaction(d, cabinet, plan, updateChanged, fileName);
            d.setTransactionSuccessful();
            return result;
        } finally { d.endTransaction(); }
    }

    /** Check the preview and write under the same lock, including any marks made after the preview. */
    Outcome applyPreview(ImportPreview preview, boolean update) {
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            if (!preview.uuid.equals(s(one("cabinets", preview.cabinet), "instance_uuid"))
                    || !preview.before.equals(existing(preview.cabinet, preview.plan.parsed.type)))
                throw new IllegalStateException("The data changed after the preview. Review the import again.");
            Outcome result = applyImportInTransaction(d, preview.cabinet, preview.plan, update, preview.file);
            d.setTransactionSuccessful();
            return result;
        } finally { d.endTransaction(); }
    }

    /** Safely load BOTH local reference CSV datasets in a single SQLite transaction.
     * If either operation fails, including a source-key conflict, both roll back.
     * Changed existing records are left unchanged; only newly discovered rows are added.
     */
    Outcome[] applyReferenceBundle(long cabinet, ImportModel.Plan partsPlan, ImportModel.Plan wiresPlan) {
        return applyReferenceBundle(cabinet,partsPlan,wiresPlan,"reference_v07/parts.csv","reference_v07/wires.csv",false);
    }
    /** Catalog revision files: an empty instance only, both tables in one transaction. */
    Outcome[] applyRevisionBundle(long cabinet,ImportModel.Plan partsPlan,ImportModel.Plan wiresPlan,String partsFile,String wiresFile) {
        return applyReferenceBundle(cabinet,partsPlan,wiresPlan,partsFile,wiresFile,true);
    }
    private Outcome[] applyReferenceBundle(long cabinet,ImportModel.Plan partsPlan,ImportModel.Plan wiresPlan,String partsFile,String wiresFile,boolean requireEmpty) {
        if (!ImportModel.PARTS.equals(partsPlan.parsed.type)
                || !ImportModel.WIRES.equals(wiresPlan.parsed.type)
                || !partsPlan.parsed.ok() || !wiresPlan.parsed.ok())
            throw new IllegalArgumentException("Incorrect or damaged documentation");
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            // audit 21.10: montage marks on the composition are work too — a new revision must not mix into them
            if(requireEmpty)for(ContentValues p:allParts(cabinet))if(d(p,"mounted")>0)throw new IllegalStateException("This cabinet already has installed parts. Use a separate cabinet for this revision to keep existing progress.");
            if(requireEmpty&&!wires(cabinet).isEmpty())throw new IllegalStateException("This cabinet already has connections. Use a separate cabinet to keep existing progress.");
            Outcome a = applyImportInTransaction(d, cabinet, partsPlan, false, partsFile);
            Outcome b = applyImportInTransaction(d, cabinet, wiresPlan, false, wiresFile);
            d.setTransactionSuccessful();
            return new Outcome[]{a, b};
        } finally { d.endTransaction(); }
    }

    private Outcome applyImportInTransaction(SQLiteDatabase d, long cabinet,
                                             ImportModel.Plan plan, boolean updateChanged, String fileName) {
        if (!plan.parsed.ok()) throw new IllegalStateException("File contains errors");
        if(ImportModel.WIRES.equals(plan.parsed.type)) {
            ContentValues current=one("cabinets",cabinet);
            if(s(current,"type_code").startsWith("FACTORY-")) {
                String revision=s(current,"revision_code");
                for(ImportModel.Row row:plan.parsed.rows) if(FactoryRevision.rowKey(row.key)
                        && !FactoryRevision.csvKey(row.key).startsWith("W|"+revision+"|"))
                    throw new IllegalStateException("This wiring revision differs from the current one. Use a separate cabinet.");
            }
            boolean incomingExcel=false,incomingOther=false;
            for(ImportModel.Row row:plan.parsed.rows)if(row.key.startsWith("W|REV1|EXCEL|"))incomingExcel=true;else incomingOther=true;
            boolean currentExcel=false,currentOther=false;
            for(ContentValues wire:wires(cabinet))if(s(wire,"source_key").startsWith("W|REV1|EXCEL|"))currentExcel=true;else currentOther=true;
            if(incomingExcel&&incomingOther || currentExcel&&incomingOther || currentOther&&incomingExcel)
                throw new IllegalStateException("Different sources of connections cannot be mixed. Create a separate copy for another table; the completed marks remain in the original cabinet.");
        }
        String type = plan.parsed.type, table = tableOf(type);
        Outcome o = new Outcome();
        // a part's mark code depends on its designation being the only one (CabinetWork.partCode): an import may change it
        Map<Long, String> codesBefore = ImportModel.PARTS.equals(type) ? partCodes(cabinet) : null;
            int order = passport(cabinet).size();
            Map<String, Map<String, String>> stored = existing(cabinet, type);
            for (ImportModel.Row r : plan.added) {
                if (stored.containsKey(r.key)) throw new IllegalStateException("The data changed after the preview. Review the import again.");
                ContentValues cv = content(type, r, null);
                cv.put("cabinet_id", cabinet); cv.put("source_key", r.key); cv.put("verify", r.get("verify"));
                cv.put("source_file", fileName); cv.put("source_row", r.line);
                if (ImportModel.PARTS.equals(type)) {
                    cv.put("assembly_id", findOrCreateNode(cabinet, r.get("assembly"), r.get("parent")));
                    cv.put("received", 0.0); cv.put("mounted", 0.0);
                    long part = d.insertOrThrow(table, null, cv);
                    if ("1".equals(r.get("passport"))) setPartInPassport(cabinet, one("parts", part), true);
                } else if (ImportModel.PASSPORT.equals(type)) {
                    cv.put("sort_order", ++order);
                    long part = findPartFor(cabinet, r.get("designation"));
                    if (part >= 0) cv.put("part_id", part);
                    d.insertOrThrow(table, null, cv);
                } else d.insertOrThrow(table, null, cv);
                o.added++;
            }
            o.unchanged = plan.unchanged.size();
            if (updateChanged) {
                for (ImportModel.Row r : plan.changed) {
                    Map<String, String> old = stored.get(r.key);
                    if (old == null) throw new IllegalStateException("The data changed after the preview. Review the import again.");
                    ContentValues cv = content(type, r, r.changed);
                    if (r.changed.contains("verify")) cv.put("verify", r.get("verify"));
                    cv.put("source_file", fileName); cv.put("source_row", r.line);
                    if (ImportModel.WIRES.equals(type)) {
                        if (ImportModel.intersects(r.changed,ImportModel.END_A) || ImportModel.intersects(r.changed,ImportModel.END_B))
                            reviewMeasurement(d,old,cv);
                        if (ImportModel.intersects(r.changed, ImportModel.END_A) && "1".equals(old.get("done_a"))) { cv.put("done_a", 0); o.resetMarks++; }
                        if (ImportModel.intersects(r.changed, ImportModel.END_B) && "1".equals(old.get("done_b"))) { cv.put("done_b", 0); o.resetMarks++; }
                        o.resetMarks+=reconcileSleeves(old,cv);
                    }
                    if (ImportModel.PASSPORT.equals(type))
                        PassportSerials.remap(this,Long.parseLong(old.get("id")),cv);
                    d.update(table, cv, "id=?", new String[]{old.get("id")});
                    for (String f : r.changed) journal(d, cabinet, table, r.key, f, old.get(f), r.get(f), "Re-import", fileName, "import");
                    for (String mark : new String[]{"done_a", "done_b", "sleeve_done", "sleeve_b_done"})
                        if (cv.containsKey(mark)) journal(d,cabinet,table,r.key,mark,old.get(mark),cv.getAsString(mark),
                                markReason(cv.getAsString(mark),"the end or type of the file changed"),fileName,"import");
                    o.updated++;
                    if (ImportModel.SOURCE_ONLY.equals(r.changed)) o.provenance++;
                }
            }
            ContentValues log = new ContentValues();
            log.put("cabinet_id", cabinet); log.put("kind", type); log.put("file_name", fileName);
            log.put("imported_at", System.currentTimeMillis()); log.put("rows", plan.parsed.rows.size());
            log.put("added", o.added); log.put("updated", o.updated); log.put("unchanged", o.unchanged);
            d.insertOrThrow("imports", null, log);
        // «Установлено» follows its part when the import changed the part's code (audit 07.11.2026, С5)
        CabinetProfile route = codesBefore == null ? null : CabinetWork.route(this, cabinet);
        if (codesBefore != null) for (ContentValues p : allParts(cabinet)) {
            String was = codesBefore.get(id(p)), now = CabinetWork.partCode(route, p);
            if (was == null || was.equals(now)) continue;
            if (!moveObject(d, cabinet, was, now, false))
                journal(d, cabinet, "parts", s(p, "source_key"), "mark", was, now, "not moved: the position already has its own mark, the former one was left under the old code", fileName, "import");
        }
        if (ImportModel.PASSPORT.equals(type) && (o.added>0 || o.updated>0))
            PassportSerials.validatePositions(this,cabinet);
        return o;
    }

    /**
     * Rows that a new package revision no longer has: deleted, each journaled with what it was and the marks it carried.
     * The mark history of a removed wire stays in the journal, detached from the row.
     */
    int removeImported(long cabinet, String type, java.util.Collection<String> keys, String file) {
        String table = tableOf(type);
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            int n = 0;
            for (String key : keys) for (ContentValues r : rows(table, "cabinet_id=? AND source_key=?", new String[]{"" + cabinet, key}, null, null)) {
                if (ImportModel.WIRES.equals(type) && FieldRecords.hasRecord(r))
                    throw new IllegalStateException(designation(r)+" · "+FieldRecords.REMOVE_NOTICE);
                String was = TypeStore.label(type, r) + (ImportModel.WIRES.equals(type) ? " · note: " + state(r).done()
                        : ImportModel.PARTS.equals(type) ? " · received " + fmt(d(r, "received")) + ", installed " + fmt(d(r, "mounted")) : "");
                journal(d, cabinet, table, key, "row", was, "", "Not in the new version of the package", file, "import");
                if (ImportModel.WIRES.equals(type)) { ContentValues detach = new ContentValues(); detach.putNull("wire_id"); d.update("mark_log", detach, "wire_id=?", new String[]{"" + id(r)}); }
                d.delete(table, "id=?", new String[]{"" + id(r)});
                n++;
            }
            d.setTransactionSuccessful();
            return n;
        } finally { d.endTransaction(); }
    }

    /**
     * Revision update (TypeStore.plan, «moves»): the same core under the new revision's row key takes that key and the
     * new values; an end mark stays unless that end's contact changed, a cambric mark unless the kind changed. The
     * wire keeps its id, so its mark history stays with it; the key and every changed field go to the journal. Field
     * checks stay in their journal under the old key: they checked the old source's values.
     */
    void moveWire(long cabinet, String oldKey, ImportModel.Row r, String file) {
        SQLiteDatabase d = getWritableDatabase();
        ContentValues w = null;
        for (ContentValues x : rows("wires", "cabinet_id=? AND source_key=?", new String[]{"" + cabinet, oldKey}, null, null)) w = x;
        if (w == null) throw new IllegalStateException("The data changed after the preview. Review the import again.");
        Map<String, String> old = new HashMap<>();
        for (String k : w.keySet()) old.put(k, s(w, k));
        ContentValues cv = content(ImportModel.WIRES, r, null);
        cv.put("source_key", r.key); cv.put("verify", r.get("verify")); cv.put("source_file", file); cv.put("source_row", r.line);
        if (!TypeStore.sameContact(old,r.f,"from") || !TypeStore.sameContact(old,r.f,"to")) reviewMeasurement(d,old,cv);
        if (!TypeStore.sameContact(old, r.f, "from") && b(w, "done_a")) cv.put("done_a", 0);
        if (!TypeStore.sameContact(old, r.f, "to") && b(w, "done_b")) cv.put("done_b", 0);
        reconcileSleeves(old,cv);
        d.update("wires", cv, "id=?", new String[]{"" + id(w)});
        String why = "Other source version: same guide under the new string key";
        journal(d, cabinet, "wires", r.key, "source_key", oldKey, r.key, why, file, "import");
        for (String f : ImportModel.WIRE_CONTENT) if (!ImportModel.sameValue(f, old.get(f), r.get(f))) journal(d, cabinet, "wires", r.key, f, old.get(f), r.get(f), why, file, "import");
        for (String mark : new String[]{"done_a", "done_b", "sleeve_done", "sleeve_b_done"})
            if (cv.containsKey(mark)) journal(d,cabinet,"wires",r.key,mark,old.get(mark),cv.getAsString(mark),
                    markReason(cv.getAsString(mark),"in the new version at the end, another contact or a different type of wire"),file,"import");
    }

    private Map<Long, String> partCodes(long cabinet) {
        Map<Long, String> out = new HashMap<>();
        CabinetProfile route = CabinetWork.route(this, cabinet);
        for (ContentValues p : allParts(cabinet)) out.put(id(p), CabinetWork.partCode(route, p));
        return out;
    }

    /**
     * A composition row corrected by the KD: fields and key from the bundled file, each change journaled with the value
     * it replaces. Montage marks follow the row only when it stays the same item ({@code sameItem}); a row that becomes
     * another item keeps its old mark under the old code. Returns false when the row is absent or already corrected.
     */
    boolean correctPart(long cabinet, String oldKey, ImportModel.Row row, boolean sameItem, String reason, String source) {
        List<ContentValues> found = rows("parts", "cabinet_id=? AND source_key=?", new String[]{"" + cabinet, oldKey}, null, null);
        if (found.isEmpty()) return false;
        if (!oldKey.equals(row.key) && !rows("parts", "cabinet_id=? AND source_key=?", new String[]{"" + cabinet, row.key}, null, null).isEmpty()) return false;
        ContentValues part = found.get(0), cv = content(ImportModel.PARTS, row, null);
        if (s(part, "source_ref").equals(row.get("source_ref"))) return false; // corrected once; later edits of the row stay

        cv.put("verify", row.get("verify"));
        String oldCode = CabinetWork.partCode(this, cabinet, part);
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            ContentValues changed = new ContentValues();
            for (String f : cv.keySet()) {
                String was = f.equals("required") ? fmt(d(part, f)) : s(part, f), now = f.equals("required") ? fmt(cv.getAsDouble(f)) : cv.getAsString(f);
                if (was.equals(now)) continue;
                changed.put(f, cv.getAsString(f));
                journal(d, cabinet, "parts", oldKey, f, was, now, reason, source, "owner");
            }
            if (!oldKey.equals(row.key)) { changed.put("source_key", row.key); journal(d, cabinet, "parts", oldKey, "source_key", oldKey, row.key, reason, source, "owner"); }
            if (changed.size() == 0) { d.setTransactionSuccessful(); return false; }
            if (changed.containsKey("required")) changed.put("required", cv.getAsDouble("required"));
            d.update("parts", changed, "id=?", new String[]{"" + id(part)});
            String newCode = CabinetWork.partCode(this, cabinet, one("parts", id(part)));
            if (sameItem && !newCode.equals(oldCode)) {
                // e.g. the repeated circuit breaker (former pos. 22): its mark cannot move onto a code that has its own
                if (!moveObject(d, cabinet, oldCode, newCode, false))
                    journal(d, cabinet, "parts", oldKey, "mark", oldCode, newCode, "not moved: the position already has its own mark, the former one was left under the old code", source, "owner");
            }
            d.setTransactionSuccessful();
            return true;
        } finally { d.endTransaction(); }
    }

    private static void journal(SQLiteDatabase d, long cabinet, String table, String key, String field, String was, String now, String reason, String file, String origin) {
        journal(d,cabinet,table,key,field,was,now,reason,file,origin,System.currentTimeMillis());
    }
    private static void journal(SQLiteDatabase d, long cabinet, String table, String key, String field,
                                String was, String now, String reason, String file, String origin,long at) {
        ContentValues e = new ContentValues();
        e.put("cabinet_id", cabinet); e.put("at", at); e.put("table_name", table); e.put("row_key", key);
        e.put("field", field); e.put("old_value", was); e.put("new_value", now);
        e.put("reason", reason); e.put("source_id", file); e.put("origin", origin);
        d.insertOrThrow("data_corrections", null, e);
    }

    /** DB columns of an import row (only listed fields when {@code only} is given). */
    private static ContentValues content(String type, ImportModel.Row r, Set<String> only) {
        ContentValues cv = new ContentValues();
        List<String> fields = ImportModel.PARTS.equals(type) ? ImportModel.PART_CONTENT
                : ImportModel.WIRES.equals(type) ? ImportModel.WIRE_CONTENT : ImportModel.PASS_CONTENT;
        for (String f : fields) {
            if (only != null && !only.contains(f)) continue;
            String v = r.get(f);
            if (f.equals("required") || f.equals("qty")) cv.put(f, Double.parseDouble(v));
            else if (f.equals("serial_mode")) cv.put(f, Integer.parseInt(v));
            else cv.put(f, v);
        }
        if (only == null && ImportModel.PARTS.equals(type)) { cv.put("pos", r.get("pos")); cv.put("designation", r.get("designation")); }
        if (only == null || only.contains("source_ref")) cv.put("source_ref", r.get("source_ref")); // a file without the column keeps it
        return cv;
    }

    List<ContentValues> importLog(long cabinet) { return rows("imports", "cabinet_id=?", new String[]{"" + cabinet}, "id DESC", "20"); }

    // ---------------------------------------------------------------- backup

    /** Rows only (automatic local copies); the full copy with photos is {@link #writeBackup}. */
    String backupJson() throws JSONException { return backupRoot().toString(1); }

    private JSONObject backupRoot() throws JSONException {
        SQLiteDatabase d=getReadableDatabase();
        d.beginTransactionNonExclusive();
        try {
            JSONObject snapshot=collectBackupRows();
            d.setTransactionSuccessful();
            return snapshot;
        } finally { d.endTransaction(); }
    }

    private JSONObject collectBackupRows() throws JSONException {
        JSONObject root = new JSONObject();
        root.put("format", FORMAT); root.put("version", VERSION); root.put("created_at", System.currentTimeMillis());
        for (String table : TABLES) {
            JSONArray out = new JSONArray();
            for (ContentValues cv : rows(table, null, null, "id", null)) {
                JSONObject obj = new JSONObject();
                for (String key : cv.keySet()) { Object value = cv.get(key); obj.put(key, value == null ? JSONObject.NULL : value); }
                out.put(obj);
            }
            root.put(table, out);
        }
        BackupIntegrity.seal(root);
        return root;
    }

    /** Entries of a full copy: the rows first, then each evidence photo under its own name (QA-L02). */
    static final String ZIP_ROWS = "backup.json", ZIP_PHOTOS = "photos/";
    /** Limits of a copy being read: rows text and photo count; each photo is capped by {@link Photos#MAX_BYTES}. */
    static final long MAX_ROWS_BYTES = 30L << 20;
    static final int MAX_PHOTOS = 5000; // historical embedded JSON
    static final int MAX_ZIP_PHOTOS = 20000; // streaming ZIP, including pre-existing archives above 5000

    /** What went into a full copy: photos written and evidence that could not be, name → reason. */
    static final class BackupResult { int photos, packages; final List<String> typeWarnings = new ArrayList<>(); final Map<String, String> missing = new LinkedHashMap<>(); }

    /**
     * Full copy as a ZIP streamed to {@code out}: rows with a photo manifest (name, mime, size, SHA-256), then the photo
     * files, so neither export nor import holds the photos in memory (QA-L02). A photo that cannot be included is listed
     * in the copy and in the result — never skipped silently (QA-L03).
     */
    BackupResult writeBackup(java.io.OutputStream out, java.io.File photos) throws java.io.IOException, JSONException {
        BackupResult r = new BackupResult();
        JSONObject root = backupRoot();
        List<TypePackage.Pkg> packages = BackupTypes.capture(app, root);
        r.packages = packages.size();
        JSONArray typeWarnings = root.getJSONArray("type_missing");
        for (int i = 0; i < typeWarnings.length(); i++) r.typeWarnings.add(typeWarnings.getString(i));
        JSONArray manifest = new JSONArray(), missing = new JSONArray();
        List<java.io.File> files = new ArrayList<>();
        for (Map.Entry<String, String> e : photoNames(root).entrySet()) {
            String name = e.getKey();
            java.io.File f = new java.io.File(photos, name);
            try {
                if (!Photos.safeName(name)) throw new java.io.IOException("unacceptable file name");
                if (Photos.unavailable(e.getValue())) throw new java.io.IOException("photo was missing in copies");
                String[] c = Photos.check(f);
                manifest.put(new JSONObject().put("name", name).put("mime", c[1]).put("size", f.length()).put("sha256", c[0]));
                files.add(f);
            } catch (java.io.IOException ex) {
                r.missing.put(name, ex.getMessage());
                missing.put(new JSONObject().put("name", name).put("reason", ex.getMessage()));
            }
        }
        if (files.size() > MAX_ZIP_PHOTOS)
            throw new java.io.IOException("Backup not created. The photo limit is " + MAX_ZIP_PHOTOS + ".");
        root.put("photo_files", manifest); root.put("photo_missing", missing);
        byte[] rows = root.toString(1).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (rows.length > MAX_ROWS_BYTES) throw new java.io.IOException("Backup not created. Record data exceeds " + (MAX_ROWS_BYTES >> 20) + " MB.");
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(out)) {
            zip.putNextEntry(new java.util.zip.ZipEntry(ZIP_ROWS)); zip.write(rows); zip.closeEntry();
            BackupTypes.write(app, packages, zip);
            byte[] buf = new byte[65536];
            for (int i = 0; i < files.size(); i++) {
                java.security.MessageDigest md = Photos.sha();
                String name = manifest.getJSONObject(i).getString("name");
                zip.putNextEntry(new java.util.zip.ZipEntry(ZIP_PHOTOS + name));
                try (java.io.InputStream in = new java.io.FileInputStream(files.get(i))) {
                    for (int n; (n = in.read(buf)) > 0; ) { md.update(buf, 0, n); zip.write(buf, 0, n); }
                }
                zip.closeEntry();
                if (!Photos.hex(md.digest()).equals(manifest.getJSONObject(i).getString("sha256")))
                    throw new java.io.IOException("Photo " + name + " changed while backing up. The backup is incomplete.");
            }
        }
        r.photos = files.size();
        return r;
    }

    /** Evidence photos of both journals: file name → recorded path. */
    private static Map<String, String> photoNames(JSONObject snapshot) throws JSONException {
        Map<String, String> out = new LinkedHashMap<>();
        for (String table : new String[]{"inspections", "field_checks", "object_notes", "error_reports"}) {
            JSONArray entries=snapshot.getJSONArray(table);
            for(int i=0;i<entries.length();i++) {
                JSONObject entry=entries.getJSONObject(i);
                if(entry.isNull("photo"))continue;
                String path=entry.getString("photo");
                if (!path.isEmpty()) {
                    String name=new java.io.File(path).getName();
                    if (!out.containsKey(name) || Photos.unavailable(out.get(name))) out.put(name,path);
                }
            }
        }
        return out;
    }

    /** Rows of a ZIP copy — its first entry, size-capped; nothing is written. */
    static String zipRows(java.util.zip.ZipInputStream zip) throws java.io.IOException {
        java.util.zip.ZipEntry e = zip.getNextEntry();
        if (e == null || !ZIP_ROWS.equals(e.getName())) throw new java.io.IOException("This ZIP is not an Electromontazh backup.");
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        for (int n; (n = zip.read(buf)) > 0; ) {
            if (b.size() + n > MAX_ROWS_BYTES) throw new java.io.IOException("Backup records exceed " + (MAX_ROWS_BYTES >> 20) + " MB");
            b.write(buf, 0, n);
        }
        return b.toString("UTF-8");
    }

    /**
     * Restores a ZIP copy (QA-L02): only photos listed in its manifest are accepted, each streamed to a temporary file
     * under the size cap and checked by SHA-256 before it gets its name; anything unexpected refuses the copy before
     * the database is touched. Returns the photos still absent after restore (QA-L06).
     */
    List<String> restoreZip(java.io.InputStream in, java.io.File photos) throws java.io.IOException, JSONException {
        return restoreZipWithTypes(in, photos).missingPhotos;
    }

    static final class RestoreResult {
        final List<String> missingPhotos, missingTypes;
        RestoreResult(List<String> photos, List<String> types) { missingPhotos = photos; missingTypes = types; }
    }

    RestoreResult restoreZipWithTypes(java.io.InputStream in, java.io.File photos) throws java.io.IOException, JSONException {
        return restoreZipWithTypes(in, photos, null);
    }

    /** The preview fixes the exact rows and manifest. Each attachment is then checked against that manifest. */
    RestoreResult restoreZipWithTypes(java.io.InputStream in, java.io.File photos, String preview) throws java.io.IOException, JSONException {
        try (java.util.zip.ZipInputStream zip = new java.util.zip.ZipInputStream(in)) {
            String actual = zipRows(zip);
            if (preview != null && !preview.equals(actual))
                throw new java.io.IOException("The file changed after the preview. Select the backup again.");
            JSONObject root = checkBackup(actual);
            try (BackupTypes.Restore types = new BackupTypes.Restore(app, root)) {
                JSONArray list = root.optJSONArray("photo_files");
                Map<String, JSONObject> expected = new HashMap<>();
                for (int i = 0; list != null && i < list.length(); i++) {
                    JSONObject p = list.getJSONObject(i);
                    if (!Photos.safeName(p.optString("name")) || expected.put(p.getString("name"), p) != null) throw new JSONException("Invalid backup: duplicate or invalid photo name.");
                }
                if (expected.size() > MAX_ZIP_PHOTOS) throw new JSONException("Backup exceeds the photo limit of " + MAX_ZIP_PHOTOS);
                if (!expected.isEmpty() && !photos.exists() && !photos.mkdirs()) throw new java.io.IOException("Could not create the photo folder.");
                Map<String, String> paths = new HashMap<>();
                for (java.util.zip.ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                    if (e.getName().startsWith(BackupTypes.PREFIX)) {
                        types.read(e.getName().substring(BackupTypes.PREFIX.length()), zip); continue;
                    }
                    String name = e.getName().startsWith(ZIP_PHOTOS) ? e.getName().substring(ZIP_PHOTOS.length()) : "";
                    JSONObject p = expected.get(name);
                    if (p == null || paths.containsKey(name)) throw new JSONException("Invalid backup: unexpected or duplicate file " + e.getName());
                    paths.put(name, savePhoto(zip, p, photos));
                }
                for (String name : expected.keySet()) if (!paths.containsKey(name)) throw new JSONException("Invalid backup: missing photo " + name);
                // Imports take the database lock before TypeStore; use that same order to avoid inversion.
                SQLiteDatabase d = getWritableDatabase();
                d.beginTransactionNonExclusive();
                boolean transactionOpen = true;
                try {
                    synchronized (TypeStore.class) {
                        try {
                            types.publish();
                            List<String> warnings = BackupTypes.missing(app, root);
                            List<String> missing = restoreRows(root, paths, photos);
                            d.setTransactionSuccessful();
                            transactionOpen = false;
                            d.endTransaction(); // commit before releasing the package lock or its compensation
                            types.committed = true;
                            OwnerPreferences.afterRestore(app);
                            return new RestoreResult(missing, warnings);
                        } finally { types.close(); }
                    }
                } finally { if (transactionOpen) d.endTransaction(); }
            }
        }
    }

    private static String savePhoto(java.io.InputStream in, JSONObject p, java.io.File dir) throws java.io.IOException, JSONException {
        String name = p.getString("name");
        long size = p.optLong("size", -1);
        if (size < 0 || size > Photos.MAX_BYTES) throw new JSONException("Invalid backup: unsupported photo size for " + name);
        java.io.File tmp = java.io.File.createTempFile("restore-", ".part", dir);
        try {
            java.security.MessageDigest md = Photos.sha();
            long total = 0; byte[] buf = new byte[65536];
            try (java.io.OutputStream out = new java.io.FileOutputStream(tmp)) {
                for (int n; (n = in.read(buf)) > 0; ) {
                    total += n;
                    if (total > size) throw new JSONException("Invalid backup: photo " + name + " exceeds its declared size.");
                    md.update(buf, 0, n); out.write(buf, 0, n);
                }
            }
            String digest=Photos.hex(md.digest());
            if (total!=size || !digest.equals(p.optString("sha256"))) throw new JSONException("Invalid backup: size or checksum mismatch for photo " + name);
            String[] checked=Photos.check(tmp);
            if (!digest.equals(checked[0])) throw new java.io.IOException("Could not check photo "+name);
            return Photos.install(tmp,dir,name,digest,checked[1]);
        } finally {
            if (tmp.exists() && !tmp.delete()) tmp.deleteOnExit();
        }
    }

    /**
     * Writes the base64 photos of an older JSON copy before its rows are restored. Each file is checked against its SHA-256 and written
     * under its own name only if absent, so a failed restore leaves at most harmless extra files and never overwrites.
     */
    private static Map<String, String> restorePhotos(JSONObject root, java.io.File dir) throws JSONException {
        Map<String, String> out = new HashMap<>();
        JSONArray arr = root.optJSONArray("photos");
        if (arr == null || dir == null) return out;
        if (arr.length()>MAX_PHOTOS) throw new JSONException("The backup contains too many photos.");
        if (!dir.exists() && !dir.mkdirs()) throw new JSONException("Could not create the photo folder.");
        for (int i = 0; i < arr.length(); i++) {
            JSONObject p = arr.getJSONObject(i);
            String name = p.getString("name");
            if (!Photos.safeName(name) || out.containsKey(name)) throw new JSONException("Invalid backup: duplicate or invalid photo name.");
            byte[] b;
            String encoded=p.getString("data");
            if(encoded.length()>4L*((Photos.MAX_BYTES+2L)/3))throw new JSONException("Photo exceeds the size limit: "+name);
            try { b = java.util.Base64.getDecoder().decode(encoded); } catch (IllegalArgumentException e) { throw new JSONException("Invalid backup: invalid photo data for " + name); }
            if(!p.has("size"))p.put("size",b.length);
            try { out.put(name,savePhoto(new java.io.ByteArrayInputStream(b),p,dir)); }
            catch(java.io.IOException e) {throw new JSONException("Could not save photo: "+e.getMessage());}
        }
        return out;
    }

    /** Short description for the confirmation dialog; throws for a foreign or broken file. */
    static String describeBackup(String json) throws JSONException { return describeBackup(checkBackup(json)); }

    private static String describeBackup(JSONObject root) throws JSONException {
        int version = root.optInt("version");
        String types = root.has("type_packages_version")
                ? "\nType packages: " + root.getJSONArray("type_packages").length()
                : "\nType packages not included. Routes and documents may require the original packages.";
        JSONArray absent = root.optJSONArray("type_missing");
        for (int i = 0; absent != null && i < absent.length(); i++) types += "\nMissing type package: " + absent.getString(i);
        return "Backup format " + version + "\nCabinets: " + root.getJSONArray("cabinets").length()
                + " · parts: " + root.getJSONArray("parts").length()
                + " · connections: " + root.getJSONArray("wires").length()
                + (version >= 2 ? " · passport items: " + root.getJSONArray("passport_items").length() : "")
                + (root.has("photo_files") ? " · photos: " + root.getJSONArray("photo_files").length() : root.has("photos") ? " · photos: " + root.getJSONArray("photos").length() : "")
                + (root.optJSONArray("photo_missing") != null && root.getJSONArray("photo_missing").length() > 0
                    ? "\nIncomplete backup · missing photos: " + root.getJSONArray("photo_missing").length() : "") + types;
    }

    /** On this device, before confirmation: exact missing dependencies of a legacy rows-only copy. */
    String describeRestore(String json) throws JSONException { return describeRestore(checkBackup(json)); }

    String describeRestore(JSONObject root) throws JSONException {
        String description=describeBackup(root);
        if (!root.has("type_packages_version")) for (String warning : BackupTypes.missing(app, root))
            description += "\n" + warning;
        return description;
    }

    private static String[] backupTables(int version) { return version == 1 ? TABLES_V1 : version < 5 ? TABLES_V4 : version < 6 ? TABLES_V5 : version < 7 ? TABLES_V6 : version < 8 ? TABLES_V7 : version < 9 ? TABLES_V8 : version < 11 ? TABLES_V10 : version < 12 ? TABLES_V11 : version < 13 ? TABLES_V12 : version < 15 ? TABLES_V14 : version < 16 ? TABLES_V15 : TABLES; }

    static JSONObject checkBackup(String json) throws JSONException {
        JSONObject root = new JSONObject(json);
        int version = root.optInt("version");
        if (!FORMAT.equals(root.optString("format")) || version < 1 || version > VERSION)
            throw new JSONException("This is not a supported Electromontazh backup. It may require a newer app version.");
        for (String table : backupTables(version))
            if (!(root.opt(table) instanceof JSONArray)) throw new JSONException("Missing backup table: " + table);
        BackupIntegrity.check(root,backupTables(version));
        return root;
    }

    /**
     * Replaces the whole database in one transaction. Any error rolls back and the current data stays.
     * Version 1 copies are converted the same way as an app upgrade.
     */
    List<String> restoreJson(String json) throws JSONException { return restoreJson(json, null); }

    /** JSON copy (automatic or older manual one); returns the photos absent after restore (QA-L06). */
    List<String> restoreJson(String json, java.io.File photos) throws JSONException {
        return restoreJsonWithTypes(json, photos).missingPhotos;
    }

    /** backup.json inside a ZIP only describes its attachments. They are stored in other entries. */
    static JSONObject requireStandalone(String json) throws JSONException {
        JSONObject root = checkBackup(json);
        if (root.has("photo_files") || root.has("type_packages_version") || root.has("type_packages")
                || root.has("type_dependencies"))
            throw new JSONException("This file is part of a backup. Select the original ZIP to restore photos and type packages.");
        return root;
    }

    RestoreResult restoreJsonWithTypes(String json, java.io.File photos) throws JSONException {
        JSONObject root = requireStandalone(json);
        BackupTypes.rejectConflicts(app, root);
        List<String> warnings = BackupTypes.missing(app, root);
        RestoreResult result=new RestoreResult(restoreRows(root, restorePhotos(root, photos), photos), warnings);
        OwnerPreferences.afterRestore(app);
        return result;
    }

    /** A portable archive may rely on a local file only when its content hash matches. */
    private static String photoPath(String recorded,Map<String,String> restored,java.io.File photos,boolean portable) {
        String path=restored.get(new java.io.File(recorded).getName());
        if (path!=null && !Photos.unavailable(recorded)) return path;
        return photos==null?recorded:Photos.localReference(recorded,photos,portable);
    }

    private List<String> restoreRows(JSONObject root, Map<String, String> photoPaths, java.io.File photos) throws JSONException {
        int version = root.optInt("version");
        Set<String> missing = new java.util.LinkedHashSet<>();
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            for (int i = TABLES.length - 1; i >= 0; i--) d.delete(TABLES[i], null, null);
            for (String table : backupTables(version)) {
                Set<String> cols = columns(d, table);
                JSONArray arr = root.getJSONArray(table);
                List<long[]> parents = new ArrayList<>();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject item = arr.getJSONObject(i);
                    BackupIntegrity.requireColumns(item,cols,version);
                    ContentValues cv = new ContentValues();
                    Iterator<String> keys = item.keys();
                    while (keys.hasNext()) {
                        String key = keys.next();
                        if (!cols.contains(key)) continue;
                        Object value = item.get(key);
                        if (table.equals("assemblies") && key.equals("parent_id")) {
                            if (value != JSONObject.NULL) parents.add(new long[]{item.getLong("id"), item.getLong("parent_id")});
                            continue;
                        }
                        if (key.equals("photo") && value instanceof String && !((String) value).isEmpty()) {
                            value=photoPath((String)value,photoPaths,photos,root.has("photo_files") || root.has("photos"));
                            if (!new java.io.File((String) value).isFile()) missing.add(new java.io.File((String) value).getName());
                        }
                        if (value == JSONObject.NULL) cv.putNull(key);
                        else if (value instanceof Integer) cv.put(key, (Integer) value);
                        else if (value instanceof Long) cv.put(key, (Long) value);
                        else if (value instanceof Number) cv.put(key, ((Number) value).doubleValue());
                        else if (value instanceof Boolean) cv.put(key, (Boolean) value ? 1 : 0);
                        else cv.put(key, String.valueOf(value));
                    }
                    d.insertOrThrow(table, null, cv);
                }
                for (long[] p : parents) {
                    ContentValues cv = new ContentValues();
                    cv.put("parent_id", p[1]);
                    d.update("assemblies", cv, "id=?", new String[]{"" + p[0]});
                }
            }
            if (version == 1) convertV1Data(d);
            if (version < 6) backfillTypes(d);
            if (version < 18) typeless(d); // a copy of an earlier version: its cabinets without a type are 26355
            try (Cursor c = d.rawQuery("PRAGMA foreign_key_check", null)) {
                if (c.moveToFirst()) throw new JSONException("Invalid backup: broken reference in table " + c.getString(0));
            }
            validateOwnership(d);
            d.setTransactionSuccessful();
        } catch (RuntimeException e) {
            throw new JSONException("Restore failed. Existing data was preserved: " + e.getMessage());
        } finally { d.endTransaction(); }
        return new ArrayList<>(missing);
    }

    private static Set<String> columns(SQLiteDatabase d, String table) {
        Set<String> out = new HashSet<>();
        try (Cursor c = d.rawQuery("PRAGMA table_info(" + table + ")", null)) {
            while (c.moveToNext()) out.add(c.getString(1));
        }
        return out;
    }

    /** Foreign keys alone cannot prevent links between two manufactured instances. */
    private static void validateOwnership(SQLiteDatabase d) throws JSONException {
        String[] checks = {
                "SELECT a.id FROM assemblies a JOIN assemblies p ON p.id=a.parent_id WHERE a.cabinet_id<>p.cabinet_id",
                "SELECT p.id FROM parts p JOIN assemblies a ON a.id=p.assembly_id WHERE p.cabinet_id<>a.cabinet_id",
                "SELECT p.id FROM passport_items p JOIN parts b ON b.id=p.part_id WHERE p.cabinet_id<>b.cabinet_id",
                "SELECT r.id FROM error_reports r JOIN wires w ON w.id=r.wire_id WHERE r.cabinet_id<>w.cabinet_id",
                "SELECT i.id FROM print_items i JOIN print_jobs j ON j.id=i.job_id JOIN wires w ON w.id=i.wire_id WHERE j.cabinet_id<>w.cabinet_id",
                "SELECT l.id FROM mark_log l JOIN wires w ON w.id=l.wire_id WHERE l.cabinet_id<>w.cabinet_id",
                "SELECT f.id FROM field_checks f JOIN wires w ON w.id=f.wire_id WHERE f.cabinet_id<>w.cabinet_id"
        };
        for (String sql : checks) try (Cursor c = d.rawQuery(sql, null)) {
            if (c.moveToFirst()) throw new JSONException("Invalid backup: a record refers to a different cabinet.");
        }
        try(Cursor c=d.rawQuery("SELECT note,snapshot_json FROM error_reports",null)) {
            while(c.moveToNext()) {
                if(c.getString(0).trim().isEmpty())throw new JSONException("Invalid backup: missing discrepancy description.");
                new JSONObject(c.getString(1));
            }
        }
        Map<Long, Long> parents = new HashMap<>();
        try (Cursor c = d.rawQuery("SELECT id,parent_id FROM assemblies", null)) {
            while (c.moveToNext()) if (!c.isNull(1)) parents.put(c.getLong(0), c.getLong(1));
        }
        for (Long start : parents.keySet()) {
            Set<Long> seen = new HashSet<>();
            Long current = start;
            while (current != null) {
                if (!seen.add(current)) throw new JSONException("Invalid backup: circular assembly reference.");
                current = parents.get(current);
            }
        }
    }

    // ---------------------------------------------------------------- summaries

    /** Cabinet-level counters for the list screen. */
    static final class Summary {
        int parts, partsReceived, partsMounted, shortageLines;
        int ends, endsDone, wires, wiresDone, toVerify;
        int serialsNeeded, serialsDone, passportItems;
    }

    Summary summary(long cabinet) {
        Summary s = new Summary();
        for (ContentValues p : allParts(cabinet)) {
            s.parts++;
            if (received(p)) s.partsReceived++; else s.shortageLines++;
            if (mounted(p)) s.partsMounted++;
            if (!"ok".equals(s(p, "verify"))) s.toVerify++;
        }
        for (ContentValues w : wires(cabinet)) {
            Wiring.State st = state(w);
            s.wires++; s.ends += st.required(); s.endsDone += st.done();
            if (st.complete()) s.wiresDone++;
            if (!"ok".equals(s(w, "verify"))) s.toVerify++;
        }
        for (ContentValues item : passport(cabinet)) {
            s.passportItems++;
            int[] c = serialCounts(item);
            s.serialsNeeded += c[0] + c[1] + c[2]; s.serialsDone += c[0] + c[1];
        }
        return s;
    }

    static String fmt(double v) { return ImportModel.fmt(v); }
    static String lower(String s) { return s == null ? "" : s.toLowerCase(Locale.ROOT); }
}
