package ru.electromontazh.lite;

import android.content.ContentValues;
import android.os.Bundle;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.AbstractSet;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import org.json.JSONArray;

/** The selection before a job exists. Frozen print jobs and the history of delivery are independent. */
final class MarkerDraft extends AbstractSet<String> {
    private static final int DIGEST=16, ENTRY=Long.BYTES+DIGEST;
    private final MainActivity owner;
    private final Map<String,byte[]> choices=new LinkedHashMap<>();
    private int removed;
    private String cabinet="";

    MarkerDraft(MainActivity a) { owner=a; }
    @Override public int size() { return choices.size(); }
    @Override public boolean contains(Object key) { return choices.containsKey(key); }
    @Override public Iterator<String> iterator() { return choices.keySet().iterator(); }
    @Override public boolean remove(Object key) { return choices.remove(key)!=null; }
    @Override public void clear() { choices.clear(); removed=0; cabinet=""; }

    @Override public boolean add(String key) {
        Printing.Selection end=Printing.Selection.parse(key);
        return add(owner.db.one("wires",end.wire),end.side,key);
    }

    boolean add(ContentValues wire,String side,String key) {
        return add(wire,side,key,Printing.scheme(owner,owner.cabinet));
    }

    boolean add(ContentValues wire,String side,String key,String scheme) {
        if (choices.containsKey(key)) return false;
        if (choices.isEmpty()) cabinet=DisplayedMark.cabinetId(owner.db.one("cabinets",owner.cabinet));
        choices.put(key,signature(wire,side,scheme));
        return true;
    }

    private byte[] signature(ContentValues row,String side,String template) {
        if (row==null || !Long.valueOf(owner.cabinet).equals(row.getAsLong("cabinet_id"))
                || !Printing.hasEnd(row,side)) return new byte[0];
        boolean from=Printing.SIDE_A.equals(side);
        JSONArray fields=new JSONArray().put(side);
        for (String key:new String[]{"harness","cable","core","kind",from?"from_place":"to_place",
                from?"from_point":"to_point",from?"from_pin":"to_pin",from?"termin_a":"termin_b"})
            fields.put(Db.s(row,key));
        // Some schemes include the far end. Its correction can also change the text on this marker.
        fields.put(Printing.labelText(row,side,template));
        return Arrays.copyOf(Photos.sha().digest(fields.toString().getBytes(StandardCharsets.UTF_8)),DIGEST);
    }

    boolean reconcile() {
        if (choices.isEmpty()) return true;
        if (cabinet.isEmpty() || !cabinet.equals(DisplayedMark.cabinetId(owner.db.one("cabinets",owner.cabinet)))) {
            removed+=size();
            choices.clear();
            return false;
        }
        Map<Long,ContentValues> wires=new HashMap<>();
        for (ContentValues row:owner.db.wires(owner.cabinet)) wires.put(Db.id(row),row);
        String scheme=Printing.scheme(owner,owner.cabinet);
        int previous=size();
        choices.entrySet().removeIf(entry->{
            Printing.Selection end=Printing.Selection.parse(entry.getKey());
            return entry.getValue().length!=DIGEST ||
                    !Arrays.equals(entry.getValue(),signature(wires.get(end.wire),end.side,scheme));
        });
        removed+=previous-size();
        return previous==size();
    }

    void review() {
        reconcile();
        if (removed==0) return;
        owner.label(owner.content,"Addresses or text changed: "+removed+". Check the markers.");
        removed=0;
    }

    void save(Bundle state) {
        if (choices.isEmpty()) return;
        // A compact snapshot avoids a large Bundle for a cabinet with thousands of wire ends.
        ByteBuffer data=ByteBuffer.allocate(ENTRY*choices.size());
        for (Map.Entry<String,byte[]> choice:choices.entrySet()) {
            if (choice.getValue().length!=DIGEST) continue;
            Printing.Selection end=Printing.Selection.parse(choice.getKey());
            data.putLong(Printing.SIDE_A.equals(end.side)?end.wire:-end.wire).put(choice.getValue());
        }
        state.putString("selectedIn",cabinet);
        try {
            ScreenHistory.putBytes(owner,state,"selectedEnds",Arrays.copyOf(data.array(),data.position()));
        } catch (java.io.IOException e) {
            owner.toast("There is not enough room to keep the marker selection.");
        }
    }

    void restore(Bundle state) {
        byte[] raw;
        try { raw=ScreenHistory.bytes(owner,state,"selectedEnds"); }
        catch (java.io.IOException e) {
            owner.toast("Could not return the list of markers. Select the appropriate ends again.");
            return;
        }
        if (raw==null || raw.length%ENTRY!=0) return;
        cabinet=state.getString("selectedIn","");
        ByteBuffer data=ByteBuffer.wrap(raw);
        while (data.hasRemaining()) {
            long id=data.getLong();
            byte[] fingerprint=new byte[DIGEST];
            data.get(fingerprint);
            choices.put(Math.abs(id)+":"+(id>0?Printing.SIDE_A:Printing.SIDE_B),fingerprint);
        }
        reconcile();
    }
}
