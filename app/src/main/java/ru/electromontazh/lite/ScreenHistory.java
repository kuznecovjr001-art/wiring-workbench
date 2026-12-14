package ru.electromontazh.lite;

import android.os.Bundle;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** The back stack contains a snapshot of model visibility for each trip to a contact and back. */
final class ScreenHistory {
    private ScreenHistory() {}
    private static final String TRAIL="compressedTrail";
    private static final int INLINE=96*1024;
    private static final int MAX_BYTES=16*1024*1024;

    static void save(MainActivity a,Bundle state) {
        if (a.navigation.isEmpty()) return;
        try {
            ByteArrayOutputStream buffer=new ByteArrayOutputStream();
            try (GZIPOutputStream stream=new GZIPOutputStream(buffer)) {
                for (MainActivity.Place place:a.navigation) {
                    JSONArray entry=new JSONArray().put(place.encode());
                    if (place.model!=null) entry.put(pack(place.model));
                    stream.write(entry.toString().getBytes(StandardCharsets.UTF_8));
                    stream.write('\n');
                }
            }
            putBytes(a,state,TRAIL,buffer.toByteArray());
        } catch (IOException | JSONException e) {
            a.toast("Could not save the history of the transitions.");
        }
    }

    static void restore(MainActivity a,Bundle state) {
        List<MainActivity.Place> pending=new ArrayList<>();
        try {
            byte[] data=bytes(a,state,TRAIL);
            if (data==null) {
                // Activity state from a previous build.
                ArrayList<String> history=state.getStringArrayList("navigation");
                if (history!=null) for (int i=0;i<history.size();i++) {
                    MainActivity.Place p=MainActivity.Place.decode(history.get(i));
                    if (p==null) continue;
                    p.model=state.getBundle("previousModel"+i);
                    pending.add(p);
                }
            } else try (GZIPInputStream in=new GZIPInputStream(new ByteArrayInputStream(data))) {
                java.io.BufferedReader reader=new java.io.BufferedReader(
                        new java.io.InputStreamReader(in,StandardCharsets.UTF_8));
                for (String line;(line=reader.readLine())!=null;) {
                    JSONArray entry=new JSONArray(line);
                    MainActivity.Place p=MainActivity.Place.decode(entry.getString(0));
                    if (p==null) throw new IOException("Unknown place");
                    if (entry.length()>1) p.model=unpack(entry.getJSONObject(1));
                    pending.add(p);
                }
            }
            a.navigation.addAll(pending);
        } catch (IOException | JSONException e) {
            a.toast("The history of crossings is not available. The last screen is open.");
        }
    }

    /** Preserve Bundle primitive types. The model contains only strings, numbers, booleans and search state. */
    private static JSONObject pack(Bundle model) throws JSONException {
        JSONObject out=new JSONObject();
        for (String key:model.keySet()) {
            Object value=model.get(key);
            if (value==null) continue;
            if (value instanceof Bundle nested) out.put("o"+key,pack(nested));
            else if (value instanceof Boolean) out.put("b"+key,value);
            else if (value instanceof Integer) out.put("i"+key,value);
            else if (value instanceof Float) out.put("f"+key,value);
            else if (value instanceof Long) out.put("l"+key,value);
            else out.put("s"+key,value.toString());
        }
        return out;
    }

    private static Bundle unpack(JSONObject object) throws JSONException {
        Bundle model=new Bundle();
        for (java.util.Iterator<String> keys=object.keys();keys.hasNext();) {
            String name=keys.next();
            String key=name.substring(1);
            switch (name.charAt(0)) {
                case 'o' -> model.putBundle(key,unpack(object.getJSONObject(name)));
                case 'b' -> model.putBoolean(key,object.getBoolean(name));
                case 'i' -> model.putInt(key,object.getInt(name));
                case 'f' -> model.putFloat(key,(float)object.getDouble(name));
                case 'l' -> model.putLong(key,object.getLong(name));
                case 's' -> model.putString(key,object.getString(name));
                default -> throw new JSONException("Unknown model state");
            }
        }
        return model;
    }

    /** Keep very large, disposable UI snapshots in the app cache. Never spill into a user backup or Downloads. */
    static void putBytes(MainActivity a,Bundle state,String key,byte[] bytes) throws IOException {
        if (bytes.length<=INLINE) {
            state.putByteArray(key,bytes);
            return;
        }
        if (bytes.length>MAX_BYTES) throw new IOException("Snapshot too large");
        File dir=a.getCacheDir();
        File[] files=dir.listFiles((d,name)->name.startsWith("shift-") && name.endsWith(".state"));
        if (files!=null) for (File old:files)
            if (old.lastModified()<System.currentTimeMillis()-7L*86400000) old.delete();
        String hash=UdxModelRepository.sha256(bytes);
        File file=new File(dir,"shift-"+hash+".state");
        if (!file.isFile() || file.length()!=bytes.length
                || !hash.equals(UdxModelRepository.sha256(Files.readAllBytes(file.toPath())))) {
            File tmp=File.createTempFile("shift-",".partial",dir);
            try {
                Files.write(tmp.toPath(),bytes);
                Files.move(tmp.toPath(),file.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } finally { tmp.delete(); }
        }
        state.putString(key+"File",hash);
    }

    static byte[] bytes(MainActivity a,Bundle state,String key) throws IOException {
        String hash=state.getString(key+"File");
        if (hash==null) return state.getByteArray(key);
        if (!hash.matches("[a-f0-9]{64}")) throw new IOException("Unexpected cache key");
        File file=new File(a.getCacheDir(),"shift-"+hash+".state");
        if (!file.isFile() || file.length()>MAX_BYTES) throw new IOException("Missing snapshot");
        byte[] bytes=Files.readAllBytes(file.toPath());
        if (!hash.equals(UdxModelRepository.sha256(bytes))) throw new IOException("Stale snapshot");
        return bytes;
    }
}
