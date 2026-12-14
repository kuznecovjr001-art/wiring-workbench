package ru.electromontazh.lite;

import android.app.AlertDialog;
import android.content.ContentValues;
import android.os.Bundle;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Arrays;
import org.json.JSONException;

import static ru.electromontazh.lite.MainActivity.*;

/** One unsaved journal entry. Saving it never edits the displayed specifications. */
final class RemarkEditor {
    private static final String STATE="openRemark";
    private final MainActivity a;
    private final CabinetGuard target;
    private final String object,name,quantity,expected;
    private final ContentValues wire;
    private final String[] kinds;
    private String kind;
    private final AlertDialog dialog;
    private final EditText actual,note;
    private final CheckBox photo;
    private final ScrollView scroll;
    private final LinearLayout chips;
    private final TextView table;

    static void wire(MainActivity a,ContentValues wire) {
        new RemarkEditor(a,wire,"","","",null);
    }

    static void position(MainActivity a,String object,String name,String quantity) {
        new RemarkEditor(a,null,object,name,quantity,null);
    }

    // A checkmark on the opposite end can change while the dialog is open. An address or
    // a table value used in the report cannot change underneath the operator's comment.
    private static String wireVersion(ContentValues row) {
        if (row==null) return "";
        ContentValues data=new ContentValues();
        for (String column:new String[]{"id","cabinet_id","source_key","harness","core","cable","kind",
                "from_point","from_pin","from_place","to_point","to_pin","to_place","length","section",
                "cable_mark","termin_a","termin_b"}) data.put(column,Db.s(row,column));
        return CabinetGuard.fingerprint(data);
    }

    private static String objectVersion(MainActivity a,String code) {
        return a.db.findNode(a.cabinet,code)+"|"+a.db.objectLabel(a.cabinet,code);
    }

    private RemarkEditor(MainActivity a,ContentValues wire,String object,String name,String quantity,Bundle draft) {
        this.a=a;
        target=new CabinetGuard(a);
        this.wire=wire;
        this.object=object;
        this.name=name;
        this.quantity=quantity;
        expected=wire==null?objectVersion(a,object):wireVersion(wire);
        kinds=wire==null?WiresScreen.OBJECT_KINDS:WiresScreen.REMARK_KINDS;
        kind=draft==null?kinds[0]:draft.getString("kind",kinds[0]);
        if (!Arrays.asList(kinds).contains(kind)) kind=kinds[0];
        LinearLayout form=a.form();
        chips=a.col();
        table=a.text("",14,SUB,false);
        form.addView(chips,a.lp());
        a.space(form,6);
        form.addView(table);
        choices();
        actual=a.field(form,"In fact",draft==null?"":draft.getString("actual",""),false,false);
        note=a.field(form,"Commentary",draft==null?"":draft.getString("note",""),false,true);
        photo=new CheckBox(a);
        photo.setText("Select photo after saving");
        photo.setTextColor(INK);
        photo.setTextSize(15);
        photo.setMinHeight(a.dp(52));
        photo.setChecked(draft!=null && draft.getBoolean("photo"));
        form.addView(photo,a.lp());
        a.label(form,wire==null?"Save the note to the activity log."
                :"Save the note to the activity log.");
        scroll=a.scroll(form);
        String label=wire!=null?WiresScreen.designation(wire):object.startsWith("BOM|")?name:object;
        dialog=a.sheet(new AlertDialog.Builder(a).setTitle("Note · "+label)
                .setView(scroll).setNegativeButton("Cancel",null).setPositiveButton("Save",null));
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->save());
        dialog.setOnDismissListener(d->{ if(a.remarkEditor==this) a.remarkEditor=null; });
        a.remarkEditor=this;
        if (draft!=null) {
            actual.setSelection(Math.min(actual.length(),draft.getInt("cursorActual",0)));
            note.setSelection(Math.min(note.length(),draft.getInt("cursorNote",0)));
            if (draft.getBoolean("noteFocus")) note.requestFocus();
            else if (draft.getBoolean("actualFocus")) actual.requestFocus();
            scroll.post(()->scroll.scrollTo(0,draft.getInt("y",0)));
        }
    }

    private String reference() {
        if (wire!=null) return WiresScreen.tableValue(wire,kind);
        if ("Wrong part".equals(kind)) return name;
        return "Quantity".equals(kind)?quantity:"";
    }

    private void choices() {
        chips.removeAllViews();
        String[][] options=new String[kinds.length][];
        for (int i=0;i<kinds.length;i++) options[i]=new String[]{kinds[i],kinds[i]};
        chips.addView(a.chips(options,kind,k->{ kind=k; choices(); }));
        String value=reference();
        table.setText(value.trim().isEmpty()?"":(wire==null?"Composition: ":"Table: ")+value);
    }

    private void save() {
        if (a.remarkEditor!=this || !dialog.isShowing()) return;
        String text=WiresScreen.remarkText(kind,reference(),str(actual),str(note));
        if (text.isEmpty()) { actual.setError("Enter an observed value or comment"); return; }
        if (text.length()>FieldRecords.MAX_NOTE) { note.setError("Cut down the comment"); return; }
        long[] saved={-1};
        try {
            target.write(a,()->{
                String current=wire==null?objectVersion(a,object):wireVersion(a.db.one("wires",Db.id(wire)));
                if (!expected.equals(current))
                    throw new IllegalStateException("Data changed. Copy text and open position again.");
                try {
                    saved[0]=wire==null?a.db.saveObjectReport(a.cabinet,object,name,text)
                            :a.db.saveErrorReport(a.cabinet,Db.id(wire),text);
                } catch (JSONException e) {
                    throw new IllegalStateException("Could not save position.");
                }
            });
        } catch (IllegalStateException | IllegalArgumentException e) {
            note.setError(e.getMessage());
            return;
        } catch (android.database.sqlite.SQLiteException e) {
            note.setError("Comment not saved. Check the empty space.");
            return;
        }
        close();
        a.render();
        if (photo.isChecked()) {
            a.photoForReport=saved[0];
            MoreScreen.openImage(a);
        } else a.done("Comment retained","Note № "+saved[0]+" · in the journal of comments");
    }

    void saveState(Bundle state,boolean bounded) {
        if (!dialog.isShowing()) return;
        if (bounded && actual.length()+note.length()+object.length()+name.length()+quantity.length()
                +target.identity.length()+expected.length()>48000) return;
        Bundle d=new Bundle();
        d.putString("identity",target.identity);
        d.putLong("wire",wire==null?-1:Db.id(wire));
        d.putString("expected",expected);
        d.putString("object",object);
        d.putString("name",name);
        d.putString("quantity",quantity);
        d.putString("kind",kind);
        d.putString("actual",actual.getText().toString());
        d.putString("note",note.getText().toString());
        d.putBoolean("photo",photo.isChecked());
        d.putBoolean("noteFocus",note.hasFocus());
        d.putBoolean("actualFocus",actual.hasFocus());
        d.putInt("cursorActual",Math.max(0,actual.getSelectionStart()));
        d.putInt("cursorNote",Math.max(0,note.getSelectionStart()));
        d.putInt("y",scroll.getScrollY());
        state.putBundle(STATE,d);
    }

    static void restore(MainActivity a,Bundle state) {
        Bundle d=state==null?null:state.getBundle(STATE);
        if (d==null && a.getLastNonConfigurationInstance() instanceof Bundle last)
            d=last.getBundle(STATE);
        if (d==null || a.cabinet<0 || !d.getString("identity","").equals(a.shownCabinetIdentity)) return;
        String code=d.getString("object","");
        long id=d.getLong("wire",-1);
        ContentValues row=id<0?null:a.db.one("wires",id);
        String now=id<0?objectVersion(a,code):wireVersion(row);
        if (!now.equals(d.getString("expected"))) {
            a.toast("Position changed. Comment not recorded.");
            return;
        }
        new RemarkEditor(a,row,code,d.getString("name",""),d.getString("quantity",""),d);
    }

    void close() {
        dialog.setOnDismissListener(null);
        dialog.dismiss();
        if (a.remarkEditor==this) a.remarkEditor=null;
    }
}
