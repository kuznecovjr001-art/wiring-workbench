package ru.electromontazh.lite;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Detect incomplete or changed local copies. This checksum is not a signature. */
final class BackupIntegrity {
    private static final String KEY="table_sha256";
    private BackupIntegrity() {}

    static void seal(JSONObject root) throws JSONException {
        JSONObject sums=new JSONObject();
        for (String table:Db.TABLES) sums.put(table,checksum(root.getJSONArray(table)));
        root.put(KEY,sums);
    }

    static void check(JSONObject root,String[] tables) throws JSONException {
        // Older copies did not include digests. Their rows are still checked against the SQLite schema.
        if (!root.has(KEY)) return;
        JSONObject sums=root.getJSONObject(KEY);
        for (String table:tables) {
            if (!checksum(root.getJSONArray(table)).equals(sums.optString(table,"")))
                throw new JSONException("The data in the copies have changed or not been fully recorded. Please select another copy.");
        }
    }

    static void requireColumns(JSONObject row,Set<String> columns,int version) throws JSONException {
        if (version!=Db.VERSION) return;
        if (row.isNull("id")) throw new JSONException("There's no record number in the copy.");
        for (String key:columns) if (!row.has(key))
            throw new JSONException("A field is missing in the copy «"+key+"». Select another copy.");
    }

    // Hash database values without depending on JSON indentation, object key order, or the spelling of 1.0.
    private static String checksum(JSONArray rows) throws JSONException {
        MessageDigest sha;
        try { sha=MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
        List<String> keys=new ArrayList<>();
        if (rows.length()!=0) {
            for (Iterator<String> it=rows.getJSONObject(0).keys();it.hasNext();) keys.add(it.next());
            Collections.sort(keys);
            for (String key:keys) write(sha,key);
        }
        for (int i=0;i<rows.length();i++) {
            JSONObject row=rows.getJSONObject(i);
            if (row.length()!=keys.size()) throw new JSONException("In-complete line.");
            sha.update((byte)'R');
            for (String key:keys) {
                Object value=row.get(key);
                if (value==JSONObject.NULL) sha.update((byte)'N');
                else if (value instanceof Number) {
                    sha.update((byte)'D');
                    write(sha,value instanceof Double || value instanceof Float
                            ? new BigDecimal(value.toString()).stripTrailingZeros().toPlainString():value.toString());
                } else if (value instanceof String) {
                    sha.update((byte)'T');
                    write(sha,(String)value);
                } else throw new JSONException("Unknown type of data in copies.");
            }
        }
        return android.util.Base64.encodeToString(sha.digest(),android.util.Base64.NO_WRAP);
    }

    private static void write(MessageDigest sha,String s) {
        byte[] bytes=s.getBytes(StandardCharsets.UTF_8);
        for (int shift=24;shift>=0;shift-=8) sha.update((byte)(bytes.length>>>shift));
        sha.update(bytes);
    }
}
