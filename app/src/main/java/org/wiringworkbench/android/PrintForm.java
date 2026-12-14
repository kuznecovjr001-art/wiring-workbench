package org.wiringworkbench.android;

import android.content.ContentValues;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/** UI state belongs to one draft and one version of its saved settings. */
final class PrintForm {
    private static final int PAGE=60;
    private long job=-1;
    private int first;
    private Bundle pending;
    private Supplier<Bundle> capture;
    private java.util.function.BooleanSupplier modified;
    private Runnable refresh;

    static String length(ContentValues job) {
        double value=Db.d(job,"label_length");
        return value==0 ? "length from text" : "length "+Db.fmt(value)+" mm";
    }

    static String output(ContentValues job) {
        String state=Db.s(job,"status");
        if (Printing.ACTIVE.contains(state) || Printing.CANCELLED.equals(state)) return "";
        String channel=Db.s(job,"transport");
        if (Printing.USB_T1000.equals(channel)) return " · USB · T-1000";
        if (Printing.CSV_FILE.equals(channel)) return " · CSV file";
        return " · transfer method unavailable";
    }

    void begin(long id) {
        if (id<0 || job!=id) {
            first=0;
            pending=null;
            job=id;
        } else if (capture!=null) pending=capture.get();
        capture=null;
        modified=null;
        refresh=null;
    }

    void save(Bundle state) {
        if (job<0) return;
        state.putLong("printFormId",job);
        state.putInt("printFirst",first);
        Bundle fields=capture==null?pending:capture.get();
        if (fields!=null) state.putBundle("printInputs",fields);
    }

    void load(Bundle state) {
        job=state.getLong("printFormId",-1);
        first=state.getInt("printFirst",0);
        pending=state.getBundle("printInputs");
    }

    void saved() { pending=null; capture=null; }

    /** The user's own marker edit changes the job timestamp, but not the draft form. */
    void markerSaved(ContentValues changed) {
        if (capture!=null) {
            pending=capture.get();
            pending.putParcelable("expected",new ContentValues(changed));
            capture=null;
        }
    }

    void bind(MainActivity a,ContentValues shown,Spinner kind,EditText diameter,EditText length,EditText copies,
              Spinner cut,Spinner template,CheckBox checked) {
        // Android's automatic view restoration knows only the view ID and would overwrite a newer quantity.
        for (View field:new View[]{kind,diameter,length,copies,cut,template,checked}) field.setSaveEnabled(false);
        int material=kind.getSelectedItemPosition(),mode=cut.getSelectedItemPosition(),scheme=template.getSelectedItemPosition();
        String originalDiameter=diameter.getText().toString(),originalLength=length.getText().toString(),
                originalCopies=copies.getText().toString();
        boolean verified=checked.isChecked();
        modified=()->kind.getSelectedItemPosition()!=material || cut.getSelectedItemPosition()!=mode
                || template.getSelectedItemPosition()!=scheme || verified!=checked.isChecked()
                || !originalDiameter.contentEquals(diameter.getText()) || !originalLength.contentEquals(length.getText())
                || !originalCopies.contentEquals(copies.getText());
        if (pending!=null) {
            Bundle fields=pending;
            pending=null;
            if (shown.equals(fields.getParcelable("expected"))) {
                kind.setSelection(fields.getInt("kind"));
                diameter.setText(fields.getString("diameter"));
                length.setText(fields.getString("length"));
                copies.setText(fields.getString("copies"));
                cut.setSelection(fields.getInt("cut"));
                template.setSelection(fields.getInt("template"));
                checked.setChecked(fields.getBoolean("checked"));
            } else a.toast("The job changed. Check the current parameters.");
        }
        watchInputs(kind,diameter,length,copies,cut,template,checked);
        ContentValues expected=new ContentValues(shown);
        capture=()->{
            Bundle b=new Bundle();
            b.putParcelable("expected",expected);
            b.putInt("kind",kind.getSelectedItemPosition());
            b.putString("diameter",diameter.getText().toString());
            b.putString("length",length.getText().toString());
            b.putString("copies",copies.getText().toString());
            b.putInt("cut",cut.getSelectedItemPosition());
            b.putInt("template",template.getSelectedItemPosition());
            b.putBoolean("checked",checked.isChecked());
            return b;
        };
    }

    // Bind after restoration. Changing copies or rotating leaves a valid diameter check in place.
    private void watchInputs(Spinner kind,EditText diameter,EditText length,EditText copies,
                             Spinner cut,Spinner template,CheckBox checked) {
        android.text.TextWatcher text=new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            @Override public void onTextChanged(CharSequence s,int start,int before,int count) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                if (s==diameter.getText()) checked.setChecked(false);
                refreshReview();
            }
        };
        for (EditText field:new EditText[]{diameter,length,copies}) field.addTextChangedListener(text);
        checked.setOnCheckedChangeListener((view,on)->refreshReview());
        android.widget.AdapterView.OnItemSelectedListener pick=new android.widget.AdapterView.OnItemSelectedListener() {
            private int previous=kind.getSelectedItemPosition();
            private void changed() {
                int position=kind.getSelectedItemPosition();
                if (previous!=position) checked.setChecked(false);
                previous=position;
                refreshReview();
            }
            @Override public void onItemSelected(android.widget.AdapterView<?> parent,View view,int position,long id) { changed(); }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) { changed(); }
        };
        for (Spinner field:new Spinner[]{kind,cut,template}) field.setOnItemSelectedListener(pick);
    }

    private void refreshReview() {
        if (refresh!=null) refresh.run();
    }

    /** Validation reads a saved job. Never present its verdict as a check of the unsaved inputs. */
    void review(MainActivity a,Printing.Check check) {
        boolean details=!check.errors.isEmpty() || !check.warnings.isEmpty();
        if (!details && modified==null) return;
        LinearLayout panel=a.card(a.content);
        LinearLayout results=a.col();
        if (details) {
            results.addView(a.text(check.ok() ? "Checks passed" : "Changes needed",15,
                    check.ok() ? MainActivity.OK : MainActivity.WARN,true));
            for (String e:check.errors) results.addView(a.text("• "+e,14,MainActivity.WARN,false));
            for (String w:check.warnings) results.addView(a.text("• "+w,13,MainActivity.SUB,false));
            panel.addView(results,a.lp());
        }
        if (modified==null) return;
        View hint=a.text("Parameters changed. Select Save parameters to refresh checks and preview.",
                14,MainActivity.INK,false);
        panel.addView(hint,a.lp());
        refresh=()->{
            boolean dirty=modified.getAsBoolean();
            hint.setVisibility(dirty?View.VISIBLE:View.GONE);
            results.setVisibility(dirty?View.GONE:View.VISIBLE);
            panel.setVisibility(details || dirty ? View.VISIBLE : View.GONE);
        };
        refreshReview();
    }

    void preview(MainActivity a,int size,BiConsumer<LinearLayout,Integer> draw) {
        first=Math.min(Math.max(0,first),Math.max(0,size-1)/PAGE*PAGE);
        LinearLayout host=a.col();
        a.content.addView(host,a.lp());
        display(a,host,size,draw);
    }

    private void display(MainActivity a,LinearLayout host,int size,BiConsumer<LinearLayout,Integer> draw) {
        host.removeAllViews();
        int end=Math.min(first+PAGE,size);
        if (size>PAGE) {
            a.label(host,(first+1==end?"Marker "+end:"Markers "+(first+1)+"–"+end)+" of "+size);
            if (first>0) turn(a,host,first-PAGE,size,draw);
            if (end<size) turn(a,host,end,size,draw);
        }
        for (int i=first;i<end;i++) draw.accept(host,i);
        if (end<size) turn(a,host,end,size,draw);
    }

    private void turn(MainActivity a,LinearLayout host,int to,int size,BiConsumer<LinearLayout,Integer> draw) {
        int end=Math.min(to+PAGE,size);
        String label=to+1==end ? "Show marker no. "+end : "Show markers no. "+(to+1)+"–"+end;
        a.btn(host,label,()->{
            first=to;
            display(a,host,size,draw);
            host.post(()->host.requestRectangleOnScreen(new Rect(0,0,host.getWidth(),a.dp(88)),true));
        },false);
    }
}
