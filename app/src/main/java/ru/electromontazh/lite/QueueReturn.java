package ru.electromontazh.lite;

import android.content.ContentValues;
import android.widget.LinearLayout;
import org.json.JSONArray;
import org.json.JSONException;
import java.nio.charset.StandardCharsets;

/** One local shortcut per cabinet. Navigation only, never an installation mark. */
final class QueueReturn {
    private QueueReturn() {}

    private static String key(MainActivity a) {
        return OwnerPreferences.key(a,"queue.",a.cabinet);
    }

    private static String stamp(MainActivity a,ContentValues w) {
        JSONArray fields=new JSONArray().put(a.shownCabinetIdentity);
        for (String field:new String[]{"source_key","harness","cable","core","kind","from_point","from_place",
                "from_pin","to_point","to_place","to_pin","termin_a","termin_b"})
            fields.put(Db.s(w,field));
        return Photos.hex(Photos.sha().digest(fields.toString().getBytes(StandardCharsets.UTF_8)));
    }

    static void remember(MainActivity a,ContentValues row) {
        if (row==null) {
            Theme.prefs(a).edit().remove(key(a)).apply();
            return;
        }
        if (a.cabinet<0 || a.wireQuery.length()>256 || a.wireScope.length()>512) return;
        JSONArray data=new JSONArray().put(Db.id(row)).put(stamp(a,row)).put(a.wireScope).put(a.wireQuery)
                .put(a.wireOpen).put(a.wireProblems)
                .put(WireByWireScreen.mask(a.wireScope,row)).put(WireByWireScreen.hasSleeve(a.wireScope,row));
        Theme.prefs(a).edit().putString(key(a),data.toString()).apply();
    }

    static void show(MainActivity a,LinearLayout parent) {
        String saved=Theme.prefs(a).getString(key(a),"");
        if (saved.isEmpty()) return;
        try {
            JSONArray data=new JSONArray(saved);
            long id=data.getLong(0);
            String expected=data.getString(1), scope=data.getString(2), query=data.getString(3);
            boolean onlyOpen=data.getBoolean(4), problems=data.getBoolean(5);
            int mask=data.getInt(6);
            boolean sleeves=data.getBoolean(7);
            ContentValues row=a.db.one("wires",id);
            if (!matches(a,row,expected,mask,sleeves)) return;
            if (problems && !stillVisible(a,scope,id,query,true)) return;
            String name=WiresScreen.designation(row);
            StringBuilder address=new StringBuilder();
            for (boolean from:new boolean[]{true,false}) {
                if (!Wiring.isRealPoint(Db.s(row,from?"from_point":"to_point"))) continue;
                if (address.length()>0) address.append(" → ");
                address.append(WiresScreen.endText(row,from));
            }
            if (address.length()==0) address.append(Wiring.kindLabel(Db.s(row,"kind")));
            CabinetGuard guard=new CabinetGuard(a);
            a.item(parent,R.drawable.ic_plug_on,"Return to conductor · "+name,address.toString(),()->{
                if (!guard.current(a) || !matches(a,a.db.one("wires",id),expected,mask,sleeves)
                        || !stillVisible(a,scope,id,query,problems)) {
                    if (guard.current(a) && saved.equals(Theme.prefs(a).getString(key(a),"")))
                        Theme.prefs(a).edit().remove(key(a)).apply();
                    a.toast("The connection has changed. Open the line again.");
                    a.render();
                    return;
                }
                a.wireScope=scope;
                a.wireQuery=query;
                a.wireCurrent=id;
                a.wireOpen=onlyOpen;
                a.wireProblems=problems;
                WireByWireScreen.returnTo=WireByWireScreen.advancedAt=-1;
                a.push("wire");
            });
        } catch (JSONException bad) { Theme.prefs(a).edit().remove(key(a)).apply(); }
    }

    /** Membership can change without changing the address, e.g. after resolving a report. */
    private static boolean stillVisible(MainActivity a,String scope,long id,String query,boolean problems) {
        Layout.Result layout=scope.startsWith("panel:") ?
                Layout.resolve(a.db,a.cabinet,Equipment.build(a.db,a.cabinet)):null;
        for (ContentValues row:WireByWireScreen.scoped(a,scope,layout,new java.util.HashMap<>())) {
            if (Db.id(row)!=id) continue;
            if (!WiresScreen.searchMatches(row,query) || WireByWireScreen.done(scope,row)) return false;
            if (!problems) return true;
            a.wireFlags=a.db.wireFlags(a,a.cabinet);
            return WireByWireScreen.problem(a,row);
        }
        return false;
    }

    private static boolean matches(MainActivity a,ContentValues row,String expected,int mask,boolean sleeves) {
        return row!=null && Long.valueOf(a.cabinet).equals(row.getAsLong("cabinet_id"))
                && !WireByWireScreen.doneHere(row,mask,sleeves) && stamp(a,row).equals(expected);
    }
}
