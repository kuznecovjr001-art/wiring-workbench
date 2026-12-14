package ru.electromontazh.lite;

import android.content.ContentValues;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.TreeSet;

/** A dialog can outlive a restore, and a restored database can reuse every numeric ID. */
final class CabinetGuard {
    private final long cabinet;
    final String identity;

    CabinetGuard(MainActivity a) {
        cabinet=a.cabinet;
        identity=a.shownCabinetIdentity!=null ? a.shownCabinetIdentity
                : DisplayedMark.cabinetId(a.db.one("cabinets",cabinet));
    }

    boolean current(MainActivity a) {
        return !a.isFinishing() && !a.isDestroyed() && a.cabinet==cabinet && !identity.isEmpty()
                && identity.equals(DisplayedMark.cabinetId(a.db.one("cabinets",cabinet)));
    }

    void write(MainActivity a,Runnable update) {
        SQLiteDatabase sql=a.db.getWritableDatabase();
        sql.beginTransaction();
        try {
            if (!current(a)) throw new IllegalStateException("The cabinet data has changed. Open the record again.");
            update.run();
            sql.setTransactionSuccessful();
        } finally { sql.endTransaction(); }
    }

    boolean apply(MainActivity a,Runnable update) {
        try {
            write(a,update);
            return true;
        } catch (IllegalStateException | IllegalArgumentException e) {
            a.toast(e.getMessage());
        } catch (SQLiteException e) {
            a.toast("Could not save change. Check the space.");
        }
        return false;
    }

    static String fingerprint(ContentValues row) {
        if (row==null) return "";
        JSONArray fields=new JSONArray();
        for (String key:new TreeSet<>(row.keySet())) {
            if (!key.startsWith("_")) fields.put(key).put(Db.s(row,key));
        }
        return Photos.hex(Photos.sha().digest(fields.toString().getBytes(StandardCharsets.UTF_8)));
    }

    static void sameRow(Db db,String table,long id,long cabinet,String shown) {
        ContentValues row=db.one(table,id);
        if (row==null || !Long.valueOf(cabinet).equals(row.getAsLong("cabinet_id"))
                || !fingerprint(row).equals(shown))
            throw new IllegalStateException("The recording has changed. Open it again.");
    }

    /** Called under write(). Only the selected assembly and its own history may move. */
    void editAssembly(MainActivity a,ContentValues shown,String name,String hint,String prefixes) {
        if (name.isEmpty()) throw new IllegalArgumentException("Enter name");
        long id=Db.id(shown);
        Db db=a.db;
        sameRow(db,"assemblies",id,cabinet,fingerprint(shown));
        String old=Db.s(shown,"name");
        if (!name.equals(old)) {
            CabinetProfile route=CabinetWork.route(db,cabinet);
            if (route!=null && route.keeps(old))
                throw new IllegalArgumentException("The node is assigned to the CD of this performance");
            if (!ImportModel.normKey(old).equals(ImportModel.normKey(name))) AssemblyRemoval.checkName(db,cabinet,name);
            long other=db.findNode(cabinet,name);
            if (other>=0 && other!=id) throw new IllegalArgumentException("That's the name already in this cabinet.");
            SQLiteDatabase sql=db.getWritableDatabase();
            if (!db.rows("object_marks","cabinet_id=? AND object_code=?",new String[]{""+cabinet,name},null,"1").isEmpty()
                    || !Db.moveObject(sql,cabinet,old,name,true))
                throw new IllegalArgumentException("The position with this name already has a mark.");
            // Keep the original snapshot intact. Only the current navigation target follows the name.
            for (ContentValues report:db.rows("error_reports","cabinet_id=? AND wire_id IS NULL",
                    new String[]{""+cabinet},null,null)) {
                if (!old.equals(Db.reportObject(report))) continue;
                try {
                    JSONObject snapshot=new JSONObject(Db.s(report,"snapshot_json"));
                    snapshot.put("current_object",name);
                    db.set("error_reports",Db.id(report),"snapshot_json",snapshot.toString());
                } catch (JSONException e) {
                    throw new IllegalStateException("Could not move the comment to the position");
                }
            }
        }
        ContentValues values=new ContentValues();
        values.put("name",name);
        values.put("hint",hint);
        values.put("match_prefixes",prefixes);
        db.update("assemblies",id,values);
    }
}
