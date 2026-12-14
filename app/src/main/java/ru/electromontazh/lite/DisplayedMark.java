package ru.electromontazh.lite;

import android.content.ContentValues;
import android.database.sqlite.SQLiteException;

/** Match the exact displayed connection again, inside the write transaction. */
final class DisplayedMark {
    private static final String[] CONTACT={"source_key","harness","cable","core","kind",
            "from_point","from_place","from_pin","termin_a","to_point","to_place","to_pin","termin_b"};
    private DisplayedMark() {}

    // Before instance UUIDs, a restored database could reuse every numeric ID.
    static String cabinetId(ContentValues cabinet) {
        if (cabinet==null) return "";
        org.json.JSONArray keys=new org.json.JSONArray();
        for (String field:new String[]{"id","instance_uuid","serial","created_at","package_sha256","revision_code"})
            keys.put(Db.s(cabinet,field));
        return keys.toString();
    }

    static boolean matches(ContentValues shown,ContentValues now,long cabinet,String field,boolean on) {
        if (now==null || !Long.valueOf(cabinet).equals(now.getAsLong("cabinet_id"))
                || !Long.valueOf(cabinet).equals(shown.getAsLong("cabinet_id"))
                || Db.id(shown)!=Db.id(now) || Db.b(shown,field)==on || Db.b(now,field)==on) return false;
        for (String key:CONTACT) if (!Db.s(shown,key).equals(Db.s(now,key))) return false;
        return true;
    }

    static boolean save(MainActivity a, ContentValues shown, String field, boolean on,String shownCabinet) {
        try {
            if (a.db.markWire(a.cabinet,Db.id(shown),field,on,shown,shownCabinet)) return true;
            a.toast("The connection has changed. Check the address and marks.");
        } catch (SQLiteException e) {
            a.toast("Could not save the mark. Check the empty space.");
        } catch (IllegalArgumentException e) {
            a.toast("Check the purpose of this end in the table.");
        }
        // Replace the stale list as a whole; a row's normal callback only refreshes its previous snapshot.
        a.handler.post(()->{ if (!a.isDestroyed() && !a.isFinishing()) a.render(); });
        return false;
    }
}
