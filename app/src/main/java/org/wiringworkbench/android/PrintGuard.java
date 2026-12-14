package org.wiringworkbench.android;

import android.content.ContentValues;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONException;
import org.json.JSONObject;

/** Stable repeat identity and a single, revalidated handoff from the queue to either output. */
final class PrintGuard {
    private PrintGuard() {}

    private static long origin(ContentValues item) {
        try {
            return new JSONObject(Db.s(item,"snapshot_json")).optLong("repeat_origin",Db.id(item));
        } catch (JSONException bad) { throw new IllegalStateException("Could not read the marker's source record.",bad); }
    }

    static String key(ContentValues item) {
        Long wire=item.getAsLong("wire_id");
        return (wire==null?"item-"+origin(item):wire.toString())+":"+Db.s(item,"side");
    }

    /** Legacy repeat jobs copied the snapshot verbatim. Recover their possible source lines without
     * rewriting history. Equal manual texts in unrelated jobs must never block each other. */
    static void activeKeys(Db db,ContentValues job,java.util.Set<String> out) {
        final String prefix="Repeat of job no. ";
        java.util.Set<List<String>> legacy=null;
        while (job!=null) {
            String note=Db.s(job,"note");
            boolean repeat=note.startsWith(prefix);
            java.util.Set<List<String>> parents=new java.util.HashSet<>();
            for (ContentValues item:Printing.items(db,Db.id(job))) {
                if (legacy==null) out.add(key(item));
                if (item.getAsLong("wire_id")!=null || legacy==null && !repeat) continue;
                List<String> identity=java.util.Arrays.asList(Db.s(item,"side"),Db.s(item,"text"),Db.s(item,"snapshot_json"));
                if (legacy!=null) {
                    if (!legacy.contains(identity)) continue;
                    out.add(key(item));
                }
                if (repeat && origin(item)==Db.id(item)) parents.add(identity);
            }
            if (parents.isEmpty()) return;
            long previous;
            try { previous=Long.parseLong(note.substring(prefix.length())); }
            catch (NumberFormatException ignored) { return; }
            if (previous<=0 || previous>=Db.id(job)) return;
            ContentValues source=db.one("print_jobs",previous);
            if (source==null || !Db.s(job,"cabinet_id").equals(Db.s(source,"cabinet_id"))) return;
            job=source;
            legacy=parents;
        }
    }

    static String repeatedSnapshot(ContentValues item) {
        try {
            return new JSONObject(Db.s(item,"snapshot_json")).put("repeat_origin",origin(item)).toString();
        } catch (JSONException bad) { throw new IllegalStateException("Could not read the marker's source record.",bad); }
    }

    static boolean manual(ContentValues item) {
        try { return new JSONObject(Db.s(item,"snapshot_json")).optBoolean("manual"); }
        catch (JSONException bad) { return false; }
    }

    static void checkConsumable(ContentValues previous,ContentValues update) {
        if (update.containsKey("diameter_checked")) return;
        boolean different=update.containsKey("diameter") && Db.d(previous,"diameter")!=Db.d(update,"diameter");
        if (different || (update.containsKey("material") && !Db.s(previous,"material").equals(Db.s(update,"material"))))
            update.put("diameter_checked",0);
    }

    /** Even two edits in the same millisecond, or a wall-clock correction, produce distinct job versions. */
    static long changedAt(ContentValues job) {
        long previous=job.getAsLong("updated_at");
        if (previous==Long.MAX_VALUE) throw new IllegalStateException("Check the job time.");
        return Math.max(System.currentTimeMillis(),previous+1);
    }

    static <T> T current(Db db,ContentValues displayed,java.util.function.Supplier<T> action) {
        SQLiteDatabase sql=db.getWritableDatabase();
        sql.beginTransaction();
        try {
            if (!displayed.equals(db.one("print_jobs",Db.id(displayed))))
                throw new IllegalStateException("The job changed. Reopen it and check the parameters.");
            T result=action.get();
            sql.setTransactionSuccessful();
            return result;
        } finally { sql.endTransaction(); }
    }

    static void update(Db db,ContentValues displayed,ContentValues values) {
        long id=Db.id(displayed);
        ContentValues fresh=current(db,displayed,()->{
            Printing.updateJob(db,id,values);
            return db.one("print_jobs",id);
        });
        displayed.clear();
        displayed.putAll(fresh);
    }

    static void transition(MainActivity a,ContentValues expected,String to) {
        long id=Db.id(expected);
        try {
            current(a.db,expected,()->{ Printing.move(a.db,id,to); return null; });
        } catch (IllegalStateException|android.database.sqlite.SQLiteException e) {
            a.alert("Status unchanged","Check the current job status in the queue.");
        }
        a.render();
    }

    /** Only the digest enters the saved activity state, regardless of the run size. */
    static byte[] digest(Db db,long id) {
        return digest(db.one("print_jobs",id),Printing.csv(db,id).getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] digest(ContentValues job,byte[] csv) {
        try {
            MessageDigest hash=MessageDigest.getInstance("SHA-256");
            for (String key:new String[]{"id","cabinet_id","created_at","updated_at","template","status"}) {
                hash.update(Db.s(job,key).getBytes(StandardCharsets.UTF_8));
                hash.update((byte)0);
            }
            return hash.digest(csv);
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private static final class Document {
        final byte[] expectedDigest;
        byte[] bytes;
        Document(byte[] expectedDigest) { this.expectedDigest=expectedDigest; }
    }

    static boolean claim(MainActivity a,ContentValues expected,List<String> texts) {
        return claim(a,expected,texts,null);
    }

    /** Validate and reserve exactly the selected output before the provider or printer sees any data. */
    private static boolean claim(MainActivity a,ContentValues expected,List<String> texts,Document csv) {
        long id=Db.id(expected);
        String changed="The job changed. Open the queue and review it again.";
        String reason=null;
        try {
            SQLiteDatabase sql=a.db.getWritableDatabase();
            sql.beginTransaction();
            try {
                ContentValues current=a.db.one("print_jobs",id);
                if (!expected.equals(current) || !Printing.QUEUED.equals(Db.s(current,"status"))) {
                    reason=changed;
                } else {
                    Printing.Check check=Printing.validate(a.db,id);
                    if (!check.ok()) reason=android.text.TextUtils.join("\n",check.errors);
                    if (reason==null && csv!=null) {
                        csv.bytes=Printing.csv(a.db,id).getBytes(StandardCharsets.UTF_8);
                        if (!MessageDigest.isEqual(csv.expectedDigest,digest(current,csv.bytes))) reason=changed;
                    } else if (reason==null) {
                        List<String> now=new ArrayList<>();
                        for (ContentValues item:Printing.items(a.db,id)) now.add(Db.s(item,"text"));
                        if (!now.equals(texts)) reason=changed;
                    }
                }
                if (reason==null) Printing.handoff(a.db,id,csv!=null);
                sql.setTransactionSuccessful();
            } finally { sql.endTransaction(); }
        } catch (IllegalStateException|android.database.sqlite.SQLiteException e) {
            reason="Could not save the status. Check the queue and available storage.";
        }
        if (reason==null) return true;
        a.render();
        a.alert("Job was not transferred",reason);
        return false;
    }

    static boolean export(MainActivity a,Uri target,ContentValues expected,byte[] expectedDigest) throws IOException {
        long id=Db.id(expected);
        Document csv=new Document(expectedDigest);
        if (!claim(a,expected,null,csv)) return false;
        try (OutputStream out=a.getContentResolver().openOutputStream(target,"wt")) {
            if (out==null) throw new IOException("Could not create the file.");
            out.write(csv.bytes);
            out.flush();
        } catch (IOException|RuntimeException error) {
            if (Printing.SENT.equals(Db.s(a.db.one("print_jobs",id),"status"))) Printing.move(a.db,id,Printing.UNKNOWN);
            a.render();
            throw new IOException("The file may be incomplete. Check it before printing again.",error);
        }
        return true;
    }
}
