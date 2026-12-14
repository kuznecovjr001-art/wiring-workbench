package org.wiringworkbench.android;

import android.content.ContentValues;
import android.content.Context;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

final class FactoryTables {
    private FactoryTables() {}

    static JSONArray types(Context context) throws Exception {
        return new JSONObject(new String(BundledAssets.read(context,"examples/index.json"),StandardCharsets.UTF_8)).getJSONArray("types");
    }
    static byte[] bytes(Context context,JSONObject revision) throws Exception {
        byte[] data=BundledAssets.read(context,revision.getString("wires"));
        if(!BundledAssets.sha256(data).equalsIgnoreCase(revision.getString("sha256")))
            throw new IllegalStateException("The example table checksum did not match.");
        return data;
    }

    /** Show the reference length from a portable copy while keeping the entered value. */
    static void restoreLengths(List<ContentValues> wires) {
        if (wires.isEmpty())return;
        // An imported copy keeps the working value in SQLite. Recreate only the display value.
        for (ContentValues wire:wires) {
            if (wire.getAsString("previous_length")==null) continue;
            wire.put("raw_length",Db.s(wire,"length"));
            wire.put("length",Db.s(wire,"previous_length"));
        }

    }
}
