package org.wiringworkbench.android;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class Db extends SQLiteOpenHelper {
    Db(Context context) { super(context, "wiring.db", null, 5); }
    @Override public void onConfigure(SQLiteDatabase db) { db.setForeignKeyConstraintsEnabled(true); }
    @Override public void onCreate(SQLiteDatabase d) {
        d.execSQL("CREATE TABLE cabinets (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, digest TEXT UNIQUE NOT NULL, source_sha TEXT NOT NULL DEFAULT '')");
        d.execSQL("INSERT INTO cabinets(name,digest) VALUES ('', '')");
        d.execSQL("CREATE TABLE wires (id INTEGER PRIMARY KEY AUTOINCREMENT, cabinet_id INTEGER NOT NULL REFERENCES cabinets(id) ON DELETE CASCADE, cable TEXT NOT NULL DEFAULT '', core TEXT NOT NULL DEFAULT '', from_point TEXT NOT NULL DEFAULT '', from_pin TEXT NOT NULL DEFAULT '', to_point TEXT NOT NULL DEFAULT '', to_pin TEXT NOT NULL DEFAULT '', termin_a TEXT NOT NULL DEFAULT '', termin_b TEXT NOT NULL DEFAULT '', cable_mark TEXT NOT NULL DEFAULT '', section TEXT NOT NULL DEFAULT '', length TEXT NOT NULL DEFAULT '', kind TEXT NOT NULL DEFAULT 'normal', done_a INTEGER NOT NULL DEFAULT 0, done_b INTEGER NOT NULL DEFAULT 0, sleeve_done INTEGER NOT NULL DEFAULT 0, article TEXT NOT NULL DEFAULT '', harness TEXT NOT NULL DEFAULT '', from_place TEXT NOT NULL DEFAULT '', to_place TEXT NOT NULL DEFAULT '', source_ref TEXT NOT NULL DEFAULT '', note TEXT NOT NULL DEFAULT '', verify TEXT NOT NULL DEFAULT '', source_key TEXT NOT NULL DEFAULT '')");
        d.execSQL("CREATE TABLE print_jobs (id INTEGER PRIMARY KEY AUTOINCREMENT, cabinet_id INTEGER NOT NULL REFERENCES cabinets(id) ON DELETE CASCADE, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, status TEXT NOT NULL DEFAULT 'draft', transport TEXT NOT NULL DEFAULT 'csv', template TEXT NOT NULL DEFAULT 'core', material TEXT NOT NULL DEFAULT '', diameter REAL NOT NULL DEFAULT 0, label_length REAL NOT NULL DEFAULT 0, cut_mode TEXT NOT NULL DEFAULT 'full', copies INTEGER NOT NULL DEFAULT 1, diameter_checked INTEGER NOT NULL DEFAULT 0, note TEXT NOT NULL DEFAULT '')");
        d.execSQL("CREATE TABLE print_items (id INTEGER PRIMARY KEY AUTOINCREMENT, job_id INTEGER NOT NULL REFERENCES print_jobs(id) ON DELETE CASCADE, wire_id INTEGER REFERENCES wires(id) ON DELETE SET NULL, side TEXT NOT NULL, text TEXT NOT NULL, sort_order INTEGER NOT NULL DEFAULT 0, status TEXT NOT NULL DEFAULT 'pending', snapshot_json TEXT NOT NULL DEFAULT '{}', UNIQUE(job_id,wire_id,side))");
        d.execSQL("CREATE INDEX wires_cab ON wires(cabinet_id)");
        d.execSQL("CREATE INDEX jobs_cab ON print_jobs(cabinet_id)");
        addFieldRecords(d);
        addPreviousLength(d);
        addSecondSleeve(d);
        addSerial(d);
    }
    private static void addSerial(SQLiteDatabase d) {
        d.execSQL("ALTER TABLE cabinets ADD COLUMN serial TEXT NOT NULL DEFAULT ''");
    }
    private static void addSecondSleeve(SQLiteDatabase d) {
        // A legacy check covers one end only. Do not copy it to the other end.
        d.execSQL("ALTER TABLE wires ADD COLUMN sleeve_b_done INTEGER NOT NULL DEFAULT 0");
    }
    private static void addPreviousLength(SQLiteDatabase d) {
        d.execSQL("ALTER TABLE wires ADD COLUMN previous_length TEXT");
    }
    @Override public void onUpgrade(SQLiteDatabase d, int oldVersion, int newVersion) {
        if (oldVersion<1 || newVersion!=5) throw new IllegalStateException("Unknown database version.");
        if (oldVersion<2) addFieldRecords(d);
        if (oldVersion<3) addPreviousLength(d);
        if (oldVersion<4) addSecondSleeve(d);
        if (oldVersion<5) addSerial(d);
    }
    private static void addFieldRecords(SQLiteDatabase d) {
        d.execSQL("ALTER TABLE wires ADD COLUMN measured_m TEXT NOT NULL DEFAULT ''");
        d.execSQL("ALTER TABLE wires ADD COLUMN field_note TEXT NOT NULL DEFAULT ''");
        d.execSQL("CREATE TABLE endpoint_notes (cabinet_id INTEGER NOT NULL REFERENCES cabinets(id) ON DELETE CASCADE,"
                +" point TEXT NOT NULL, note TEXT NOT NULL, PRIMARY KEY (cabinet_id, point))");
    }
    // A window can retain its address index while another activity writes through a different helper.
    // The database and all writers live in this app process. Lost caches need no persistent counter.
    private static final java.util.concurrent.atomic.AtomicLong changes=new java.util.concurrent.atomic.AtomicLong();
    long dataVersion() { return changes.get(); }
    void recordsChanged() { changes.incrementAndGet(); }

    /** Compare the displayed state while holding the same write lock as notes and table changes. */
    boolean changeMark(long cabinet,long wire,String field,boolean was,long expectedVersion) {
        if (!ConnectionTable.isMark(field)) throw new IllegalArgumentException("Unknown completion mark.");
        SQLiteDatabase sql=getWritableDatabase();
        sql.beginTransaction();
        try {
            if (dataVersion()!=expectedVersion) return false;
            ContentValues values=new ContentValues();
            values.put(field,was?0:1);
            if (sql.update("wires",values,"id=? AND cabinet_id=? AND "+field+"=?",
                    new String[]{Long.toString(wire),Long.toString(cabinet),was?"1":"0"})!=1) return false;
            sql.setTransactionSuccessful();
        } finally { sql.endTransaction(); }
        recordsChanged();
        return true;
    }

    Map<String,String> pointNotes(long cabinet) {
        Map<String,String> notes=new LinkedHashMap<>();
        try (Cursor c=getReadableDatabase().query("endpoint_notes",new String[]{"point","note"},"cabinet_id=?",
                new String[]{String.valueOf(cabinet)},null,null,"point")) {
            while (c.moveToNext()) notes.put(c.getString(0),c.getString(1));
        }
        return notes;
    }
    void setPointNote(long cabinet,String point,String note) {
        SQLiteDatabase db=getWritableDatabase();
        if (note.isEmpty()) {
            if (db.delete("endpoint_notes","cabinet_id=? AND point=?",new String[]{String.valueOf(cabinet),point})>0)
                recordsChanged();
            return;
        }
        ContentValues values=new ContentValues();
        values.put("cabinet_id",cabinet); values.put("point",point); values.put("note",note);
        db.replaceOrThrow("endpoint_notes",null,values);
        recordsChanged();
    }
    boolean updatePointNote(long cabinet,String point,String previous,String next) {
        SQLiteDatabase sql=getWritableDatabase();
        sql.beginTransaction();
        try {
            String current=pointNotes(cabinet).getOrDefault(point,"");
            if (!current.equals(previous) && !current.equals(next)) return false;
            setPointNote(cabinet,point,next);
            sql.setTransactionSuccessful();
            return true;
        } finally { sql.endTransaction(); }
    }
    List<ContentValues> wires(long cabinet) {
        List<ContentValues> wires=rows("wires", "cabinet_id=?", new String[]{String.valueOf(cabinet)}, "id", null);
        FactoryTables.restoreLengths(wires);
        return wires;
    }
    List<ContentValues> endpointRows(long cabinet) {
        String[] fields={"id","from_point","from_place","to_point","to_place","done_a","done_b","field_note","kind","from_pin","to_pin","sleeve_done","sleeve_b_done"};
        List<ContentValues> result=new ArrayList<>();
        try(Cursor c=getReadableDatabase().query("wires",fields,"cabinet_id=?",
                new String[]{String.valueOf(cabinet)},null,null,"id")) {
            while(c.moveToNext())result.add(row(c));
        }
        return result;
    }

    List<ContentValues> endpointWires(long cabinet,List<Long> ids) {
        List<ContentValues> result=new ArrayList<>();
        for(int start=0;start<ids.size();start+=500) {
            int count=Math.min(500,ids.size()-start);
            String[] args=new String[count+1];
            args[0]=String.valueOf(cabinet);
            for(int i=0;i<count;i++)args[i+1]=String.valueOf(ids.get(start+i));
            String placeholders=String.join(",",java.util.Collections.nCopies(count,"?"));
            result.addAll(rows("wires","cabinet_id=? AND id IN ("+placeholders+")",args,"id",null));
        }
        FactoryTables.restoreLengths(result);
        return result;
    }
    String previousLength(ContentValues cabinet,ContentValues wire) { return s(wire,"previous_length"); }
    static String fmt(double v) { return ImportModel.fmt(v); }
    void update(String table, long id, ContentValues cv) {
        int count=getWritableDatabase().update(table, cv, "id=?", new String[]{String.valueOf(id)});
        if (count!=0 && "wires".equals(table)) recordsChanged();
    }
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
        List<ContentValues> a = rows(table, "id=?", new String[]{String.valueOf(id)}, null, null);
        return a.isEmpty() ? null : a.get(0);
    }
    List<ContentValues> rows(String table, String where, String[] args, String order, String limit) {
        List<ContentValues> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query(table, null, where, args, null, null, order, limit)) {
            while (c.moveToNext()) list.add(row(c));
        }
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
        // Earlier portable tables stored the Russian operation name verbatim.
        if (v.containsKey("kind")) {
            String kind=Wiring.parseKind(s(v,"kind"));
            if (kind!=null && !kind.isEmpty()) v.put("kind",kind);
        }
        return v;
    }
    static String s(ContentValues v, String k) { String x = v == null ? null : v.getAsString(k); return x == null ? "" : x; }
    static double d(ContentValues v, String k) { Double x = v == null ? null : v.getAsDouble(k); return x == null ? 0 : x; }
    static boolean b(ContentValues v, String k) { Long x = v == null ? null : v.getAsLong(k); return x != null && x != 0; }
    String activeTitle(long id) {
        ContentValues cabinet=one("cabinets",id);
        String title=title(cabinet),digest=s(cabinet,"digest");
        if (digest.isEmpty()) return title;
        String[] args={s(cabinet,"name"),s(cabinet,"serial"),Long.toString(id)};
        try (Cursor c=getReadableDatabase().rawQuery(
                "SELECT 1 FROM cabinets WHERE name=? AND serial=? AND id<>? LIMIT 1",args)) {
            if (c.moveToFirst()) return digest.substring(0,Math.min(8,digest.length()))+" · "+title;
        }
        return title;
    }

    static String title(ContentValues cabinet) {
        String serial=s(cabinet,"serial");
        return (serial.isEmpty()?"":"№ "+serial+" · ")+s(cabinet,"name");
    }
    static long id(ContentValues v) { return v.getAsLong("id"); }
}
