package org.wiringworkbench.android;

import android.content.ContentValues;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

final class EndpointIndex {
    static final int UD_CONNECTOR=ConnectionOrder.UD_CONNECTOR, CONNECTOR=ConnectionOrder.CONNECTOR;
    static final int TERMINAL=ConnectionOrder.TERMINAL, EQUIPMENT=ConnectionOrder.EQUIPMENT;

    static final class Entry {
        final String key, label;
        final int group;
        final List<Long> wireIds=new java.util.ArrayList<>();
        int contacts, connected, pendingFinishes, unknownOperations;
        boolean attention,hasWireNote;
        Entry(String key,String label) {
            this.key=key; this.label=label;
            group=ConnectionOrder.group(key.split(" · ",2)[0]);
        }
        boolean complete() { return contacts>0 && connected==contacts && pendingFinishes==0 && unknownOperations==0; }
        void addContact(boolean done,boolean note) {
            contacts++;
            if (done) connected++;
            hasWireNote|=note;
            attention|=note;
        }
    }
    private EndpointIndex() {}
    private static String designation(String raw) {
        int pin=raw.indexOf(':');
        return (pin<0?raw:raw.substring(0,pin)).trim();
    }
    static String key(String raw) {
        String point=Wiring.normPos(designation(raw));
        return Wiring.isRealPoint(point)?point:"";
    }
    // Keep old keys for unambiguous devices. A place is part of the address only
    // when the same designation occurs at several locations in this revision.
    private static String qualified(String device, String place) {
        return device+" · "+org.json.JSONObject.quote(place);
    }
    private static String place(ContentValues wire, String side) {
        return Db.s(wire,side+"_place").trim();
    }
    private static boolean matches(ContentValues wire,String side,String selected) {
        String device=key(Db.s(wire,side+"_point"));
        return !device.isEmpty() && (selected.equals(device) || selected.equals(qualified(device,place(wire,side))));
    }
    static boolean unassigned(ContentValues wire) {
        return key(Db.s(wire,"from_point")).isEmpty() && key(Db.s(wire,"to_point")).isEmpty();
    }
    static int ends(ContentValues wire,String key) {
        if (key.isEmpty()) return 0;
        return (matches(wire,"from",key)?1:0) | (matches(wire,"to",key)?2:0);
    }
    private static Entry find(Map<String,Entry> entries,ContentValues wire,String side) {
        String device=key(Db.s(wire,side+"_point"));
        Entry entry=entries.get(device);
        return entry!=null ? entry : entries.get(qualified(device,place(wire,side)));
    }
    static void updateMark(Map<String,Entry> entries,ContentValues wire,String operation,boolean connected) {
        if (entries==null) return;
        int delta=connected?1:-1;
        if ("sleeve_done".equals(operation) || "sleeve_b_done".equals(operation)) {
            ConnectionProgress progress=new ConnectionProgress(wire,0);
            if ("sleeve_done".equals(operation) ? !progress.needSleeve : !progress.needSleeve2) return;
            Entry from=find(entries,wire,"from"), to=find(entries,wire,"to");
            if (from!=null) from.pendingFinishes-=delta;
            if (to!=null && to!=from) to.pendingFinishes-=delta;
        } else {
            Entry entry=find(entries,wire,"done_a".equals(operation)?"from":"to");
            if (entry!=null) entry.connected+=delta;
        }
    }
    static String base(String point) {
        int split=point.indexOf(" · ");
        return split<0?point:point.substring(0,split);
    }
    static Map<String,Entry> build(List<ContentValues> wires) {
        Map<String,Entry> entries=new TreeMap<>(((java.util.Comparator<String>) Wiring::natCompare).thenComparing(java.util.Comparator.naturalOrder()));
        Map<String,String> places=new java.util.HashMap<>();
        java.util.Set<String> multiple=new java.util.HashSet<>();
        String[] sides={"from","to"};
        for (ContentValues wire:wires) for (String side:sides) {
            String device=key(Db.s(wire,side+"_point"));
            if (device.isEmpty()) continue;
            String place=place(wire,side);
            String first=places.putIfAbsent(device,place);
            if (first!=null && !first.equals(place)) multiple.add(device);
        }
        for (ContentValues wire:wires) {
            Long id=wire.getAsLong("id");
            String first="";
            for (String side:sides) {
                String raw=Db.s(wire,side+"_point"), device=key(raw);
                if (device.isEmpty()) continue;
                String point=multiple.contains(device)?qualified(device,place(wire,side)):device;
                String where=place(wire,side);
                String label=designation(raw);
                if (multiple.contains(device)) label+=" · "+(where.isEmpty()?"(no location)":where);
                Entry entry=entries.get(point);
                if (entry==null) {
                    entry=new Entry(point,label);
                    entries.put(point,entry);
                }
                entry.addContact(Db.b(wire,side.equals("from")?"done_a":"done_b"),!Db.s(wire,"field_note").isEmpty());
                // A jumper has two contacts but only one finishing operation per location.
                if (!first.equals(point)) {
                    if (id!=null) entry.wireIds.add(id);
                    if (ConnectionTable.unknown(wire)) entry.unknownOperations++;
                    if (!Db.b(wire,"sleeve_done") && new ConnectionProgress(wire,0).needSleeve) entry.pendingFinishes++;
                }
                first=point;
            }
        }
        return entries;
    }
}
