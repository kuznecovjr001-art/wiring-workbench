package ru.electromontazh.lite;

import android.app.AlertDialog;
import android.content.ContentValues;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.RadioGroup;
import android.widget.ScrollView;

/** Unsaved inspector input. Reopen the current document before returning the text to its controls. */
final class InspectionDraft {
    private static final String STATE="inspectionDraft";
    private final InspectionTarget target;
    private final boolean decision;
    private final AlertDialog dialog;
    private final ScrollView scroll;
    private final View[] inputs;

    InspectionDraft(MainActivity a,InspectionTarget target,boolean decision,AlertDialog dialog,ScrollView scroll,View... inputs) {
        this.target=target;
        this.decision=decision;
        this.dialog=dialog;
        this.scroll=scroll;
        this.inputs=inputs;
        a.inspectionDraft=this;
        dialog.setOnDismissListener(d->{ if (a.inspectionDraft==this) a.inspectionDraft=null; });
    }

    void close() { dialog.dismiss(); }

    void save(Bundle state,boolean bounded) {
        if (!dialog.isShowing()) return;
        Bundle d=new Bundle();
        d.putString("identity",target.fingerprint());
        d.putString("type",target.type);
        d.putString("key",target.key);
        d.putString("code",target.code);
        d.putLong("wire",target.wire==null?-1:target.wire);
        d.putBoolean("decision",decision);
        d.putInt("scroll",scroll.getScrollY());
        int count=target.key.length()+target.code.length();
        for (int i=0;i<inputs.length;i++) {
            if (inputs[i] instanceof EditText edit) {
                count+=edit.length();
                if (bounded && count>48000) return;
                d.putString("text"+i,edit.getText().toString());
                d.putInt("start"+i,edit.getSelectionStart());
                d.putInt("end"+i,edit.getSelectionEnd());
                if (edit.hasFocus()) d.putInt("focus",i);
            } else if (inputs[i] instanceof RadioGroup group) {
                d.putInt("radio"+i,group.indexOfChild(group.findViewById(group.getCheckedRadioButtonId())));
            }
        }
        state.putBundle(STATE,d);
    }

    private void populate(Bundle d) {
        for (int i=0;i<inputs.length;i++) {
            if (inputs[i] instanceof EditText edit) {
                edit.setText(d.getString("text"+i,""));
                int start=Math.max(0,Math.min(edit.length(),d.getInt("start"+i)));
                int end=Math.max(0,Math.min(edit.length(),d.getInt("end"+i)));
                edit.setSelection(start,end);
                if (d.getInt("focus",-1)==i) edit.requestFocus();
            } else if (inputs[i] instanceof RadioGroup group) {
                int index=d.getInt("radio"+i,-1);
                if (index>=0 && index<group.getChildCount()) group.check(group.getChildAt(index).getId());
            }
        }
        scroll.post(()->{ if (dialog.isShowing()) scroll.scrollTo(0,d.getInt("scroll")); });
    }

    static void restore(MainActivity a,Bundle state) {
        Bundle d=state==null ? null : state.getBundle(STATE);
        if (d==null && a.getLastNonConfigurationInstance() instanceof Bundle last) d=last.getBundle(STATE);
        if (d==null) return;
        if ("field".equals(d.getString("type"))) {
            ContentValues w=a.db.one("wires",d.getLong("wire"));
            if (w!=null && Long.valueOf(a.cabinet).equals(w.getAsLong("cabinet_id"))) {
                for (FieldVerifyScreen.Row r:FieldVerifyScreen.rows(a,w)) {
                    if (!r.field.key.equals(d.getString("key"))) continue;
                    InspectionTarget t=InspectionTarget.field(a,w,r);
                    if (!t.fingerprint().equals(d.getString("identity"))) break;
                    if (d.getBoolean("decision")) FieldVerifyScreen.adjudicate(a,w,r);
                    else FieldVerifyScreen.dialog(a,w,r);
                    break;
                }
            }
        } else VerifyScreen.reopen(a,d);
        InspectionDraft restored=a.inspectionDraft;
        if (restored!=null && restored.target.fingerprint().equals(d.getString("identity"))) restored.populate(d);
        else {
            if (restored!=null) restored.close();
            a.toast(InspectionTarget.STALE);
        }
    }
}
