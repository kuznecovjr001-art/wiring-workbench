package ru.electromontazh.lite;

import android.content.ContentValues;
import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** A length from the earlier wagon 03 table is valid only for the same physical wire. */
final class FactoryLengths {
    private static final String[] IDENTITY={"core","harness","section","cable_mark","from_place","from_point",
            "from_pin","to_place","to_point","to_pin"};
    private static Map<String,ImportModel.Row> earlier;
    private FactoryLengths() {}

    static String previous(Context app,ContentValues wire) {
        String key=FactoryRevision.csvKey(Db.s(wire,"source_key"));
        if(!key.startsWith("W|t9-v03") || !"0".equals(Db.s(wire,"length"))) return "";
        key=key.replaceFirst("^W\\|t9-v03-r[0-9a-f]{12}\\|","W|t9-v03|");
        if(!key.startsWith("W|t9-v03|"))return "";
        ImportModel.Row original=rows(app).get(key);
        if(original==null)return "";
        for(String field:IDENTITY) if(!original.get(field).equals(Db.s(wire,field)))return "";
        return original.get("previous_length");
    }

    private static synchronized Map<String,ImportModel.Row> rows(Context app) {
        if(earlier!=null)return earlier;
        try {
            byte[] csv=read(app,"factory/t9-v03.csv");
            JSONObject proof=new JSONObject(new String(read(app,"factory/lengths-t9-v03.json"),StandardCharsets.UTF_8));
            if(!Photos.hex(Photos.sha().digest(csv)).equalsIgnoreCase(proof.getString("table_sha256")))
                throw new IllegalStateException("Other version of the wagon table 03");
            JSONObject lengths=proof.getJSONObject("rows");
            Map<String,ImportModel.Row> result=new HashMap<>();
            for(ImportModel.Row row:FactoryRevision.parse(new String(csv,StandardCharsets.UTF_8)).rows) {
                JSONArray previous=lengths.optJSONArray(row.key);
                if(previous==null || !"0".equals(row.get("length")))continue;
                row.f.put("previous_length",previous.getString(0));
                result.put(row.key,row);
            }
            earlier=result;
        } catch(Exception error) {
            android.util.Log.w("FactoryLengths","Could not verify the length of the previous TEQ",error);
            earlier=Collections.emptyMap();
        }
        return earlier;
    }

    private static byte[] read(Context app,String name) throws java.io.IOException {
        try(InputStream in=app.getAssets().open(name); ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            byte[] buffer=new byte[8192];
            for(int n;(n=in.read(buffer))!=-1;)out.write(buffer,0,n);
            return out.toByteArray();
        }
    }
}
