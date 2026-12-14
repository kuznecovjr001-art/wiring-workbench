package ru.electromontazh.lite;

import android.app.AlertDialog;
import android.content.ContentValues;
import android.database.sqlite.SQLiteException;
import android.os.Bundle;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** The item card and the whole passport use one editor and a single atomic save. */
final class SerialEditor {
    private static final String STATE="serialEditor";
    private final long item;
    private final String identity;
    private final int instance;
    private final int first;
    private final List<String> before;
    private final List<EditText> fields=new ArrayList<>();
    private final List<CheckBox> absent=new ArrayList<>();
    private final AlertDialog dialog;
    private final ScrollView scroll;

    static void open(MainActivity a, ContentValues row,int instance,Runnable after) {
        if (a.serialEditor==null) a.serialEditor=new SerialEditor(a,row,instance,after,null);
    }

    private SerialEditor(MainActivity a,ContentValues row,int instance,Runnable after,Bundle state) {
        this.item=Db.id(row);
        this.identity=PassportSerials.identity(a.db,row);
        this.instance=instance;
        first=instance==0?1:instance;
        int n=instance==0?Db.instances(row):1;
        before=PassportSerials.numbers(a.db,item,first,n);
        LinearLayout form=a.form();
        a.label(form,Db.s(row,"name"));
        ArrayList<String> original=state==null?null:state.getStringArrayList("before");
        ArrayList<String> typed=state==null?null:state.getStringArrayList("typed");
        boolean[] checks=state==null?null:state.getBooleanArray("absent");
        for (int i=0;i<n;i++) {
            String label=Db.instanceLabel(row,first+i);
            if (instance!=0) label="Serial number · "+label;
            else if (Db.s(row,"positions").trim().isEmpty()) label=n==1?"Serial number":"Copy "+(i+1);
            String value=before.get(i);
            boolean missing=value==null;
            String text=missing?"":value;
            if (typed!=null && checks!=null && original!=null && i<typed.size() && typed.get(i)!=null && i<checks.length && i<original.size()) {
                String entered=checks[i]?null:typed.get(i).trim();
                if (!Objects.equals(entered,original.get(i)) || checks[i] && !typed.get(i).isEmpty()) {
                    text=typed.get(i);
                    missing=checks[i];
                    before.set(i,original.get(i));
                }
            }
            EditText field=a.field(form,label,text,false,false);
            CheckBox check=new CheckBox(a);
            check.setText("This copy doesn't have a factory number.");
            check.setMinHeight(a.dp(48));
            check.setChecked(missing);
            field.setEnabled(!missing);
            check.setOnCheckedChangeListener((v,checked)->field.setEnabled(!checked));
            form.addView(check);
            a.space(form,8);
            fields.add(field);
            absent.add(check);
        }
        TextView error=a.text("",15,Theme.WARN,true);
        error.setVisibility(View.GONE);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        form.addView(error);
        scroll=a.scroll(form);
        dialog=a.sheet(new AlertDialog.Builder(a).setTitle(instance==0?"Plant numbers":"Serial number")
                .setView(scroll).setNegativeButton("Cancel",null).setPositiveButton("Save",null));
        dialog.setOnDismissListener(ignored->{ if (a.serialEditor==this) a.serialEditor=null; });
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            List<String> entered=new ArrayList<>();
            for (int i=0;i<n;i++) entered.add(absent.get(i).isChecked()?null:MainActivity.str(fields.get(i)));
            try {
                PassportSerials.save(a.db,a.cabinet,item,identity,first,before,entered);
            } catch (IllegalStateException | SQLiteException failure) {
                error.setText(failure instanceof SQLiteException?"Could not write the numbers. Check the empty space.":failure.getMessage());
                error.setVisibility(View.VISIBLE);
                scroll.post(()->scroll.fullScroll(View.FOCUS_DOWN));
                return;
            }
            dialog.dismiss();
            after.run();
        });
        if (state!=null) {
            int index=state.getInt("focus",-1);
            if (index>=0 && index<fields.size()) {
                EditText focus=fields.get(index);
                focus.requestFocus();
                focus.setSelection(Math.max(0,Math.min(focus.length(),state.getInt("cursor"))));
            }
            scroll.post(()->scroll.scrollTo(0,state.getInt("y")));
        }
    }

    void saveState(Bundle out) {
        if (dialog.isShowing()) snapshot(out,true);
    }

    Bundle retained() {
        Bundle state=new Bundle();
        if (dialog.isShowing()) snapshot(state,false);
        return state;
    }

    private void snapshot(Bundle out,boolean bounded) {
        Bundle draft=new Bundle();
        draft.putLong("item",item);
        draft.putString("identity",identity);
        draft.putInt("instance",instance);
        draft.putInt("y",scroll.getScrollY());
        // Unedited serials can be long and stale. Reload them from SQLite on recreation.
        ArrayList<String> originals=new ArrayList<>(),text=new ArrayList<>();
        boolean[] checks=new boolean[fields.size()];
        int size=identity.length();
        for (int i=0;i<fields.size();i++) {
            EditText field=fields.get(i);
            if (field.hasFocus()) { draft.putInt("focus",i); draft.putInt("cursor",field.getSelectionStart()); }
            checks[i]=absent.get(i).isChecked();
            String value=field.getText().toString();
            boolean changed=!Objects.equals(checks[i]?null:value.trim(),before.get(i))
                    || (checks[i] && !value.isEmpty());
            text.add(changed?value:null);
            originals.add(changed?before.get(i):null);
            if (changed) size+=value.length()+(before.get(i)==null?0:before.get(i).length());
        }
        if (bounded && size>48000) return;
        draft.putStringArrayList("before",originals);
        draft.putStringArrayList("typed",text);
        draft.putBooleanArray("absent",checks);
        out.putBundle(STATE,draft);
    }

    static void restore(MainActivity a,Bundle state) {
        Bundle draft=state==null?null:state.getBundle(STATE);
        if (draft==null && a.getLastNonConfigurationInstance() instanceof Bundle)
            draft=((Bundle)a.getLastNonConfigurationInstance()).getBundle(STATE);
        if (draft==null) return;
        ContentValues row=a.db.one("passport_items",draft.getLong("item"));
        if (row==null || !Long.valueOf(a.cabinet).equals(row.getAsLong("cabinet_id"))
                || !PassportSerials.identity(a.db,row).equals(draft.getString("identity"))) return;
        a.serialEditor=new SerialEditor(a,row,draft.getInt("instance"),a::render,draft);
    }

    void close() {
        dialog.setOnDismissListener(null);
        dialog.dismiss();
    }
}
