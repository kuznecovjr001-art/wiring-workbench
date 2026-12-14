package ru.electromontazh.lite;

import android.content.ContentValues;
import android.database.sqlite.SQLiteDatabase;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.HashSet;
import java.util.ArrayList;

/** Keep a number or an explicit absence attached to the same equipment position during import. */
final class PassportSerials {
    private PassportSerials() {}

    /** A changed source key is an addition. Check the resulting passport, including rows omitted from the CSV. */
    static void validatePositions(Db db,long cabinet) {
        HashSet<String> seen=new HashSet<>();
        for (ContentValues item:db.rows("passport_items","cabinet_id=?",new String[]{Long.toString(cabinet)},null,null))
            for (String code:Wiring.splitPositions(Db.s(item,"positions")))
                if (!seen.add(code)) throw new IllegalStateException("The passport repeats position "+code+
                        ". Check the old and new lines.");
    }

    /** The most specific position wins. An unresolved tie must never expose an arbitrary serial. */
    static Object[] find(List<ContentValues> items,String device) {
        Object[] result=null;
        int best=-1;
        for (ContentValues item:items) {
            List<String> pos=Wiring.splitPositions(Db.s(item,"positions"));
            for (int i=0;i<pos.size();i++) {
                String code=pos.get(i);
                if (!Wiring.matchesPrefix(device,code)) continue;
                int score=code.endsWith("*") ? 2*(code.length()-1) : 2*code.length()+1;
                if (score>best) {
                    result=new Object[]{item,i+1};
                    best=score;
                } else if (score==best) result=null;
            }
        }
        return result;
    }

    static void insert(Db db,ContentValues values) {
        SQLiteDatabase sql=db.getWritableDatabase();
        sql.beginTransaction();
        try {
            db.insert("passport_items",values);
            validatePositions(db,values.getAsLong("cabinet_id"));
            sql.setTransactionSuccessful();
        } finally { sql.endTransaction(); }
    }

    /** Null is a confirmed absence. An empty value is an instance awaiting a number. */
    static List<String> numbers(Db db,long item,int first,int count) {
        Map<Integer,String> saved=new HashMap<>();
        for (ContentValues row:db.serials(item))
            saved.put(row.getAsInteger("inst"),Db.b(row,"absent")?null:Db.s(row,"value"));
        List<String> result=new ArrayList<>();
        for (int i=0;i<count;i++) result.add(saved.getOrDefault(first+i,""));
        return result;
    }

    static String identity(Db db,ContentValues item) {
        if (item==null) return "";
        ContentValues cab=db.one("cabinets",item.getAsLong("cabinet_id"));
        if (cab==null) return "";
        org.json.JSONArray result=new org.json.JSONArray();
        result.put(DisplayedMark.cabinetId(cab));
        for (String field:new String[]{"id","source_key","designation","no","positions","qty","serial_mode"})
            result.put(Db.s(item,field));
        return result.toString();
    }

    static void save(Db db,long cabinet,long item,String identity,int first,List<String> before,List<String> entered) {
        SQLiteDatabase sql=db.getWritableDatabase();
        sql.beginTransaction();
        try {
            ContentValues row=db.one("passport_items",item);
            if (row==null || !Long.valueOf(cabinet).equals(row.getAsLong("cabinet_id"))
                    || !identity.equals(identity(db,row)) || first<1 || before.size()!=entered.size()
                    || first+entered.size()-1>Db.instances(row))
                throw new IllegalStateException("The passport positions have changed. Copy the input and open the position again.");
            List<String> current=numbers(db,item,first,entered.size());
            for (int i=0;i<entered.size();i++) {
                String value=entered.get(i);
                if (java.util.Objects.equals(before.get(i),value) || java.util.Objects.equals(current.get(i),value))
                    continue;
                if (!java.util.Objects.equals(current.get(i),before.get(i)))
                    throw new IllegalStateException("Changed number for "+Db.instanceLabel(row,first+i)
                            +". Copy the entry and check the entry.");
                if (value!=null && value.length()>4096) throw new IllegalStateException("Too long a number.");
                db.saveSerial(item,first+i,value==null?"":value,value==null);
            }
            sql.setTransactionSuccessful();
        } finally { sql.endTransaction(); }
    }

    static void remap(Db db,long item,ContentValues changed) {
        if (!changed.containsKey("positions") && !changed.containsKey("qty") && !changed.containsKey("serial_mode")) return;
        List<ContentValues> serials=db.serials(item);
        if (serials.isEmpty()) return;
        ContentValues old=db.one("passport_items",item);
        ContentValues next=new ContentValues(old);
        next.putAll(changed);
        List<String> before=Wiring.splitPositions(Db.s(old,"positions"));
        List<String> after=Wiring.splitPositions(Db.s(next,"positions"));
        boolean moved=!before.equals(after);
        List<ContentValues> keep=new ArrayList<>();
        HashSet<Integer> used=new HashSet<>();
        for (ContentValues serial:serials) {
            if (Db.s(serial,"value").isEmpty() && !Db.b(serial,"absent")) continue;
            int inst=serial.getAsInteger("inst");
            if (inst<1 || inst>Db.instances(old) || (!Db.b(next,"serial_mode") && Db.b(old,"serial_mode")))
                throw conflict(old);
            if (moved) {
                if (inst>before.size()) throw conflict(old);
                String code=before.get(inst-1);
                int index=after.indexOf(code);
                if (index<0 || index!=after.lastIndexOf(code) || before.indexOf(code)!=before.lastIndexOf(code))
                    throw conflict(old);
                inst=index+1;
            }
            if (inst>Db.instances(next) || !used.add(inst)) throw conflict(old);
            ContentValues row=new ContentValues(serial);
            row.put("inst",inst);
            keep.add(row);
        }
        // Replace the set together, preserving ids even when two positions swap. The caller owns the transaction.
        if (moved) {
            SQLiteDatabase sql=db.getWritableDatabase();
            if (!sql.inTransaction()) throw new IllegalStateException("No passport change transaction");
            sql.delete("serials","item_id=?",new String[]{Long.toString(item)});
            for (ContentValues row:keep) sql.insertOrThrow("serials",null,row);
        }
    }

    private static IllegalStateException conflict(ContentValues item) {
        return new IllegalStateException("Equipment passport, " + Db.s(item,"designation")
                + ". You can't clearly move the factory number. Check the positions and the number.");
    }
}
