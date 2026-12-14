package org.wiringworkbench.android;

import android.app.AlertDialog;
import android.content.ContentValues;
import android.database.sqlite.SQLiteException;
import android.os.Bundle;
import android.widget.EditText;
import android.widget.LinearLayout;
import org.json.JSONException;

/** Keep a draft marker separate from the other unsaved settings on the same form. */
final class MarkerEditor {
    private final long cabinet,job,item;
    private final String original;
    private final ContentValues expected;
    private final EditText input;
    private final AlertDialog dialog;

    static void open(MainActivity a,ContentValues job,ContentValues item) {
        if (a.markerEditor==null && a.mayOperate())
            a.markerEditor=new MarkerEditor(a,job,item,null);
    }

    private MarkerEditor(MainActivity a,ContentValues shown,ContentValues row,Bundle state) {
        this.cabinet=a.cabinet;
        expected=new ContentValues(shown);
        job=Db.id(expected);
        item=Db.id(row);
        original=state==null?Db.s(row,"text"):state.getString("original","");
        LinearLayout form=a.form();
        input=a.field(form,"Sleeve text",state==null?original:state.getString("text",""),false,true);
        dialog=a.sheet(new AlertDialog.Builder(a).setTitle("Marker text").setView(a.scroll(form))
                .setNegativeButton("Cancel",null).setPositiveButton("Save",null));
        if (state!=null) {
            input.requestFocus();
            input.setSelection(Math.max(0,Math.min(input.length(),state.getInt("cursor"))));
        }
        dialog.setOnDismissListener(ignored->{ if (a.markerEditor==this) a.markerEditor=null; });
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if (!a.mayOperate() || a.cabinet!=cabinet || a.printJob!=job || !"printJob".equals(a.page)) {
                dialog.dismiss();
                a.render();
                return;
            }
            try {
                ContentValues changed=Printing.editMarker(a.db,job,item,MainActivity.str(input),original,expected);
                a.printForm.markerSaved(changed);
            } catch (IllegalStateException | IllegalArgumentException e) {
                input.setError(e.getMessage());
                return;
            } catch (JSONException | SQLiteException e) {
                input.setError("Could not save the marker. Check the job and available storage.");
                return;
            }
            dialog.dismiss();
            a.render();
        });
    }

    Bundle snapshot() {
        if (!dialog.isShowing()) return null;
        Bundle state=new Bundle();
        state.putLong("cabinet",cabinet);
        state.putLong("job",job);
        state.putLong("item",item);
        state.putParcelable("expected",expected);
        state.putString("original",original);
        state.putString("text",input.getText().toString());
        state.putInt("cursor",input.getSelectionStart());
        return state;
    }

    static void restore(MainActivity a,Bundle state) {
        if (state==null || a.markerEditor!=null || !a.mayOperate() || !"printJob".equals(a.page)
                || a.cabinet!=state.getLong("cabinet",-1) || a.printJob!=state.getLong("job",-1)) return;
        ContentValues item=a.db.one("print_items",state.getLong("item",-1));
        ContentValues expected=state.getParcelable("expected");
        if (expected!=null && Db.id(expected)==a.printJob && item!=null && Long.valueOf(a.printJob).equals(item.getAsLong("job_id"))
                && Printing.DRAFT.equals(Db.s(a.db.one("print_jobs",a.printJob),"status")))
            a.markerEditor=new MarkerEditor(a,expected,item,state);
    }

    void close() {
        dialog.setOnDismissListener(null);
        dialog.dismiss();
    }
}
