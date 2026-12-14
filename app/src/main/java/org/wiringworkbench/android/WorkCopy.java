package org.wiringworkbench.android;

import android.content.ContentValues;
import android.util.JsonReader;
import android.util.JsonToken;
import android.util.JsonWriter;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Portable work for one physical cabinet. No database IDs, printer jobs or activation data. */
final class WorkCopy {
    private static final String SCHEMA="electromontazh-wiring-work-v1";
    private WorkCopy() {}

    static String number(String input) {
        String s=input.trim();
        if (s.length()>48 || !s.matches("[\\p{L}\\p{N}][\\p{L}\\p{N} ./_()-]*"))
            throw new IllegalArgumentException("Enter a number up to 48 characters, starting with a letter or digit.");
        return s;
    }

    private static String hash(String data) { return BundledAssets.sha256(data.getBytes(StandardCharsets.UTF_8)); }

    static String encode(String name,String serial,String source,List<ContentValues> rows,Map<String,String> notes,boolean blank) {
        if (rows.isEmpty() || rows.size()>ConnectionTable.MAX_ROWS || !source.matches("[a-fA-F0-9]{64}"))
            throw new IllegalArgumentException("Choose a connection table with at least one row.");
        StringWriter buffer=new StringWriter();
        try (JsonWriter out=new JsonWriter(buffer)) {
            out.beginObject();
            out.name("schema").value(SCHEMA);
            out.name("name").value(name);
            out.name("serial").value(serial);
            out.name("source").value(source);
            out.name("columns").beginArray();
            for(String[] field:ConnectionTable.FIELDS) out.value(field[0]);
            out.endArray();
            out.name("rows").beginArray();
            for(ContentValues row:rows) {
                if (blank && ConnectionTable.unknown(row))
                    throw new IllegalArgumentException("The table contains an unknown operation. Check the original table.");
                out.beginArray().value(row.containsKey("raw_length"));
                for(String[] field:ConnectionTable.FIELDS) {
                    String key=field[0];
                    if (ConnectionTable.isMark(key)) out.value(!blank && Db.b(row,key)?"1":"0");
                    else if (blank && ("measured_m".equals(key) || "field_note".equals(key))) out.value("");
                    else if ("length".equals(key) && row.containsKey("raw_length")) out.value(Db.s(row,"raw_length"));
                    else out.value(Db.s(row,key));
                }
                out.endArray();
                if (buffer.getBuffer().length()>MoreScreen.MAX_FILE_BYTES) throw tooLarge();
            }
            out.endArray();
            out.name("points").beginArray();
            if (!blank) for (Map.Entry<String,String> point:notes.entrySet()) {
                out.beginArray().value(point.getKey()).value(point.getValue()).endArray();
                if (buffer.getBuffer().length()>MoreScreen.MAX_FILE_BYTES) throw tooLarge();
            }
            out.endArray().endObject();
        } catch (IOException e) { throw new IllegalStateException("Could not prepare the copy.",e); }
        String payload=buffer.toString();
        // Keep the checksum outside the payload. This catches truncation and accidental edits, not authorship.
        String result="{\"sha256\":\""+hash(payload)+"\",\"table\":"+payload+"}";
        if (result.getBytes(StandardCharsets.UTF_8).length>MoreScreen.MAX_FILE_BYTES) throw tooLarge();
        return result;
    }

    private static IllegalArgumentException tooLarge() {
        return new IllegalArgumentException("The copy exceeds 8 MB. Export measurements separately as CSV.");
    }
    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Could not read the work copy. Choose an original Wiring Workbench JSON file.");
    }
    private static String string(JsonReader reader) throws IOException {
        require(reader.peek()==JsonToken.STRING);
        return reader.nextString();
    }

    static ConnectionTable decode(byte[] bytes,String json) {
        if (bytes.length>MoreScreen.MAX_FILE_BYTES) throw tooLarge();
        String prefix="{\"sha256\":\"",separator="\",\"table\":";
        int end=prefix.length()+64;
        require(json.startsWith(prefix) && json.startsWith(separator,end) && json.endsWith("}"));
        String payload=json.substring(end+separator.length(),json.length()-1);
        if (!hash(payload).equals(json.substring(prefix.length(),end)))
            throw new IllegalArgumentException("The copy changed or was only partially written. Choose another file.");
        List<List<String>> cells=new ArrayList<>();
        Set<Integer> previous=new HashSet<>();
        Map<String,String> points=new LinkedHashMap<>();
        String name,serial,source;
        // Read a bounded number of string cells instead of building a second JSON object tree.
        try (JsonReader in=new JsonReader(new StringReader(payload))) {
            in.beginObject();
            require(in.nextName().equals("schema") && SCHEMA.equals(string(in)));
            require(in.nextName().equals("name"));
            name=string(in);
            require(in.nextName().equals("serial"));
            serial=string(in);
            if (!serial.isEmpty()) serial=number(serial);
            require(in.nextName().equals("source"));
            source=string(in);
            require(source.matches("[a-fA-F0-9]{64}"));
            require(in.nextName().equals("columns"));
            in.beginArray();
            List<String> columns=new ArrayList<>();
            for(String[] field:ConnectionTable.FIELDS) {
                require(field[0].equals(string(in)));
                columns.add(field[0]);
            }
            in.endArray();
            cells.add(columns);
            require(in.nextName().equals("rows"));
            in.beginArray();
            while(in.hasNext()) {
                require(cells.size()<=ConnectionTable.MAX_ROWS);
                in.beginArray();
                if (in.nextBoolean()) previous.add(cells.size());
                List<String> row=new ArrayList<>(columns.size());
                for(int i=0;i<columns.size();i++) row.add(string(in));
                cells.add(row);
                in.endArray();
            }
            in.endArray();
            require(in.nextName().equals("points"));
            in.beginArray();
            while(in.hasNext()) {
                in.beginArray();
                String key=string(in),note=string(in);
                require(!key.isEmpty() && points.size()<4*ConnectionTable.MAX_ROWS && points.put(key,note)==null);
                in.endArray();
            }
            in.endArray();
            in.endObject();
            require(in.peek()==JsonToken.END_DOCUMENT);
        } catch (IOException | IllegalStateException e) {
            throw new IllegalArgumentException("The work copy is damaged or uses another format.",e);
        }
        return ConnectionTable.parse(bytes,name,source,serial,cells,points,previous,true);
    }
}
