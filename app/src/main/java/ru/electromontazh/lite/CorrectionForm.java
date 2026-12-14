package ru.electromontazh.lite;

import android.app.AlertDialog;
import android.content.ContentValues;
import android.os.Bundle;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;

/** Retain what was typed, but never silently apply it to a new row, cabinet, or serial-number list. */
final class CorrectionForm {
    enum Kind {
        VALUES("wires"), WIRE("wires"), PART("parts"), PASSPORT("passport_items");
        final String table;
        Kind(String table) { this.table=table; }
    }

    private static final String STATE="correctionForm";
    private final MainActivity owner;
    private final CabinetGuard guard;
    private final Kind kind;
    private final long row,assembly;
    private final String version;
    private final List<View> inputs=new ArrayList<>();
    private AlertDialog dialog;
    private ScrollView scroll;

    CorrectionForm(MainActivity a,Kind kind,ContentValues initial) {
        this.kind=kind;
        owner=a;
        guard=new CabinetGuard(a);
        row=initial==null?-1:Db.id(initial);
        assembly=kind==Kind.PART && row<0?a.node:-1;
        version=snapshot(initial);
    }

    private String snapshot(ContentValues item) {
        Db db=owner.db;
        StringBuilder text=new StringBuilder(CabinetGuard.fingerprint(item));
        if (assembly>=0) text.append(CabinetGuard.fingerprint(db.one("assemblies",assembly)));
        if (row>=0) {
            if (kind==Kind.PASSPORT) appendNumbers(text,db,row);
            if (kind==Kind.PART)
                for (ContentValues linked:db.rows("passport_items","part_id=?",new String[]{""+row},"id",null)) {
                    text.append(CabinetGuard.fingerprint(linked));
                    appendNumbers(text,db,Db.id(linked));
                }
        }
        return text.toString();
    }

    private static void appendNumbers(StringBuilder text,Db db,long id) {
        for (ContentValues entry:db.serials(id)) text.append(CabinetGuard.fingerprint(entry));
    }

    boolean apply(Runnable update) {
        return guard.apply(owner,()->{
            ContentValues current=row<0?null:owner.db.one(kind.table,row);
            if (row>=0 && !belongs(current,owner.cabinet)
                    || assembly>=0 && (owner.node!=assembly || !belongs(owner.db.one("assemblies",assembly),owner.cabinet))
                    || kind==Kind.PART && row<0 && assembly<0 || !version.equals(snapshot(current)))
                throw new IllegalStateException("Data changed. Open the record again.");
            update.run();
        });
    }

    private static boolean belongs(ContentValues row,long id) {
        return row!=null && Long.valueOf(id).equals(row.getAsLong("cabinet_id"));
    }

    void show(AlertDialog dlg,LinearLayout form) {
        dialog=dlg;
        scroll=(ScrollView)form.getParent();
        for (int i=0;i<form.getChildCount();i++) {
            View v=form.getChildAt(i);
            if (v instanceof EditText || v instanceof CheckBox || v instanceof Spinner) {
                if (!(v instanceof EditText)) v.setMinimumHeight(owner.dp(MoreScreen.gloves(owner)?64:52));
                inputs.add(v);
            }
        }
        owner.correction=this;
        dialog.setOnDismissListener(d->{ if (owner.correction==this) owner.correction=null; });
        owner.sheet(dialog);
    }

    void save(Bundle state) {
        if (!dialog.isShowing()) return;
        Bundle d=new Bundle();
        d.putString("identity",guard.identity);
        d.putString("kind",kind.name());
        d.putLong("id",row);
        d.putLong("assembly",assembly);
        d.putString("stamp",version);
        d.putInt("y",scroll.getScrollY());
        JSONArray values=new JSONArray();
        for (int i=0;i<inputs.size();i++) {
            View input=inputs.get(i);
            if (input instanceof EditText field) {
                values.put(field.getText().toString());
                if (field.hasFocus()) {
                    d.putInt("focus",i);
                    d.putInt("cursor",Math.max(0,field.getSelectionStart()));
                }
            } else if (input instanceof CheckBox check) values.put(check.isChecked());
            else if (input instanceof Spinner choice) values.put(choice.getSelectedItemPosition());
        }
        try {
            ScreenHistory.putBytes(owner,d,"values",values.toString().getBytes(StandardCharsets.UTF_8));
            state.putBundle(STATE,d);
        } catch (java.io.IOException e) { owner.toast("Could not save the draft of the correction."); }
    }

    static void restore(MainActivity a,Bundle state) {
        Bundle d=state==null?null:state.getBundle(STATE);
        if (d==null || a.cabinet<0 || !d.getString("identity","").equals(a.shownCabinetIdentity)) return;
        try {
            Kind kind=Kind.valueOf(d.getString("kind",""));
            long id=d.getLong("id");
            ContentValues row=id<0?null:a.db.one(kind.table,id);
            if (id>=0 && !belongs(row,a.cabinet)) return;
            CorrectionForm check=new CorrectionForm(a,kind,row);
            if (check.assembly!=d.getLong("assembly") || !check.version.equals(d.getString("stamp"))) {
                a.toast("The recording changed. The old draft was not used.");
                return;
            }
            byte[] data=ScreenHistory.bytes(a,d,"values");
            if (data==null) return;
            JSONArray values=new JSONArray(new String(data,StandardCharsets.UTF_8));
            switch (kind) {
                case VALUES -> WiresScreen.editParams(a,row);
                case WIRE -> WiresScreen.editWire(a,row);
                case PART -> MontageScreen.editPart(a,row);
                case PASSPORT -> PassportScreen.editPassportItem(a,row);
            }
            a.correction.populate(values,d);
        } catch (java.io.IOException | org.json.JSONException | IllegalArgumentException e) {
            if (a.correction!=null) a.correction.close();
            a.toast("The black guy is not available.");
        }
    }

    private void populate(JSONArray values,Bundle d) throws org.json.JSONException {
        if (inputs.size()!=values.length()) throw new org.json.JSONException("Form changed");
        for (int i=0;i<inputs.size();i++) {
            View input=inputs.get(i);
            if (input instanceof EditText field) {
                field.setText(values.getString(i));
                if (i==d.getInt("focus",-1)) {
                    field.requestFocus();
                    field.setSelection(Math.min(field.length(),d.getInt("cursor")));
                }
            } else if (input instanceof CheckBox check) check.setChecked(values.getBoolean(i));
            else if (input instanceof Spinner choice) choice.setSelection(values.getInt(i));
        }
        scroll.post(()->scroll.scrollTo(0,d.getInt("y")));
    }

    void close() {
        dialog.setOnDismissListener(null);
        dialog.dismiss();
        owner.correction=null;
    }
}
