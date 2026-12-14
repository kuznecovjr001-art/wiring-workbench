package ru.electromontazh.lite;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.Map;
import java.util.HashMap;
import java.nio.charset.StandardCharsets;

/** Database IDs may be reused by an imported database. Never reuse another cabinet's settings. */
final class OwnerPreferences {
    private OwnerPreferences() {}

    static String key(Context context, String prefix, long cabinet) {
        String old = prefix + cabinet;
        if (!(context instanceof MainActivity)) return old;
        Db db = ((MainActivity) context).db;
        String uuid = Db.s(db.one("cabinets", cabinet), "instance_uuid");
        if (uuid.isEmpty()) return old;
        return prefix + "uuid." + uuid;
    }

    static String schemeKey(Context context, long cabinet) {
        String old = "marking_scheme_" + cabinet;
        String current = key(context, "marking_scheme_", cabinet);
        SharedPreferences p = Theme.prefs(context);
        if (!old.equals(current) && p.contains(old)) {
            SharedPreferences.Editor editor = p.edit().remove(old);
            if (!p.contains(current)) editor.putString(current, p.getString(old, Printing.T_ADDRESS));
            editor.apply();
        }
        return current;
    }

    static void loadSkipped(Context context, long cabinet, Set<Long> out) {
        out.clear();
        SharedPreferences p = Theme.prefs(context);
        String old = "skipped." + cabinet, current = key(context, "skipped.", cabinet);
        boolean legacy = !p.contains(current) && p.contains(old);
        Set<String> stored = p.getStringSet(legacy ? old : current, Collections.emptySet());
        if (stored.isEmpty()) return;
        if (legacy || current.equals(old)) {
            for (String id : stored) {
                try { out.add(Long.parseLong(id)); } catch (NumberFormatException ignored) { }
            }
            if (!current.equals(old)) saveSkipped((MainActivity) context, cabinet, out);
            return;
        }
        MainActivity a=(MainActivity)context;
        Set<String> migrated=new HashSet<>();
        visit(a,cabinet,(id,key,previous)->{
            if (stored.contains(key) || stored.contains(previous)) {
                out.add(id);
                migrated.add(key);
            }
        });
        if (stored.stream().anyMatch(key->key.startsWith("row:") || key.startsWith("id:")))
            p.edit().putStringSet(current,migrated).apply();
    }

    static void saveSkipped(MainActivity a, long cabinet, Set<Long> ids) {
        Set<String> keys = new HashSet<>();
        if (!ids.isEmpty()) visit(a,cabinet,(id,key,previous)->{ if (ids.contains(id)) keys.add(key); });
        Theme.prefs(a).edit().remove("skipped." + cabinet)
                .putStringSet(key(a, "skipped.", cabinet), keys).apply();
    }

    private interface WireVisitor { void visit(long id,String key,String previous); }

    /** Source keys can change on revision. Match a unique physical connection, never just a reused row id. */
    private static void visit(MainActivity a,long cabinet,WireVisitor visitor) {
        Map<Long,String> signatures=new HashMap<>(), previous=new HashMap<>();
        Set<String> seen=new HashSet<>(), repeated=new HashSet<>();
        try (Cursor rows=a.db.getReadableDatabase().rawQuery(
                "SELECT id,source_key,harness,cable,core,kind,from_point,from_place,from_pin,to_point,to_place,to_pin"
                        +" FROM wires WHERE cabinet_id=?",new String[]{Long.toString(cabinet)})) {
            while (rows.moveToNext()) {
                long id=rows.getLong(0);
                String source=rows.getString(1);
                previous.put(id,source==null || source.isEmpty()?"id:"+id:"row:"+source);
                org.json.JSONArray fields=new org.json.JSONArray();
                for(int i=2;i<rows.getColumnCount();i++) fields.put(rows.getString(i));
                String value=fields.toString();
                if (!seen.add(value)) repeated.add(value);
                signatures.put(id,value);
            }
        }
        java.security.MessageDigest digest=Photos.sha();
        for (Map.Entry<Long,String> row:signatures.entrySet()) {
            String value=row.getValue(), old=previous.get(row.getKey());
            if (repeated.contains(value)) value+=old;
            visitor.visit(row.getKey(),"end:"+Photos.hex(digest.digest(value.getBytes(StandardCharsets.UTF_8))),old);
        }
    }

    /** Legacy IDs have no safe binding after an external restore. Keep already migrated UUID settings. */
    static void afterRestore(Context context) {
        SharedPreferences p = Theme.prefs(context);
        SharedPreferences.Editor editor = p.edit();
        for (String name : p.getAll().keySet())
            if (name.matches("(marking_scheme_|skipped\\.)[0-9]+")) editor.remove(name);
        editor.apply();
    }
}
