package org.wiringworkbench.android;

import android.app.AlertDialog;
import android.content.ContentValues;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.text.InputType;
import android.text.method.DigitsKeyListener;
import android.widget.EditText;
import android.widget.LinearLayout;
import java.math.BigDecimal;
import java.util.Map;
import java.util.function.Consumer;

final class FieldRecords {
    static final String EXPORT_LABEL="Export panel measurements";
    static final String REMOVE_NOTICE="This wire has a measurement or note. Save it and clear the record before removing the wire.";
    // Bound a single field before saving it in a row the Android cursor cannot read back.
    static final int MAX_NOTE=131072;
    private static final String LONG_NOTE="The note is too long. Shorten it before saving.";
    private FieldRecords() {}
    static boolean hasRecord(ContentValues wire) {
        return !Db.s(wire,"measured_m").isEmpty() || !Db.s(wire,"field_note").isEmpty();
    }

    static String length(String value) {
        String text=value.trim();
        if (text.isEmpty()) return "";
        if (text.length()>4096 || !text.matches("[0-9]+(?:[.,][0-9]{1,3})?")) return null;
        BigDecimal metres=new BigDecimal(text.replace(',','.'));
        return metres.signum()>0?metres.stripTrailingZeros().toPlainString().replace('.',','):null;
    }

    /** The dialog owns the input until the operator explicitly saves it. No pending values go into SQLite. */
    static final class Draft {
        final AlertDialog dialog;
        final EditText measure,note;
        final long cabinet,wire;
        final String identity,point;
        String originalMeasure,originalNote;
        Draft(MainActivity a,AlertDialog dialog,EditText measure,EditText note,ContentValues row,String point) {
            this.dialog=dialog;
            this.measure=measure;
            this.note=note;
            this.cabinet=a.cabinet;
            this.wire=row==null?-1:Db.id(row);
            this.identity=identity(a,row);
            this.point=point;
            originalNote=note.getText().toString();
            originalMeasure=measure==null?"":measure.getText().toString();
            a.fieldDraft=this;
            dialog.setOnDismissListener(ignored->{if (a.fieldDraft==this) a.fieldDraft=null;});
        }
        Bundle snapshot() {
            if (!dialog.isShowing()) return null;
            Bundle out=new Bundle();
            out.putLong("cabinet",cabinet); out.putLong("wire",wire);
            out.putString("identity",identity); out.putString("point",point);
            if (measure!=null) out.putString("measurement",measure.getText().toString());
            out.putString("originalNote",originalNote);
            out.putString("originalMeasure",originalMeasure);
            out.putString("note",note.getText().toString());
            return out;
        }
    }

    private static final String[] ADDRESS={"source_key","core","cable","from_place","from_point","from_pin",
            "to_place","to_point","to_pin","kind"};

    private static String identity(MainActivity a,ContentValues row) {
        return identity(a.db,a.cabinet,row);
    }

    private static String identity(Db db,long cabinet,ContentValues row) {
        ContentValues cab=db.one("cabinets",cabinet);
        org.json.JSONArray parts=new org.json.JSONArray();
        for (String key:new String[]{"instance_uuid","revision_code","package_sha256","digest","serial","created_at"}) parts.put(Db.s(cab,key));
        if (row!=null) for (String key:ADDRESS) parts.put(Db.s(row,key));
        return parts.toString();
    }

    static Bundle snapshot(MainActivity a) {
        return a.fieldDraft==null?null:a.fieldDraft.snapshot();
    }

    static void retain(MainActivity a,Bundle state) {
        Bundle draft=snapshot(a);
        // Long imported notes travel with the activity during rotation, outside the system's parcel.
        if (draft!=null && draft.getString("note","").length()+draft.getString("measurement","").length()
                +draft.getString("identity","").length()+draft.getString("point","").length()
                +draft.getString("originalNote","").length()+draft.getString("originalMeasure","").length()<48000)
            state.putBundle("workingRecord",draft);
    }

    static void restore(MainActivity a,Bundle state,Runnable refresh,Consumer<String> reopenPoint,Runnable reopenMarkers) {
        if (state==null || !a.mayOperate()) return;
        Bundle saved=state.getBundle("workingRecord");
        if (saved==null && a.getLastNonConfigurationInstance() instanceof Bundle)
            saved=(Bundle)a.getLastNonConfigurationInstance();
        if (saved==null || saved.getLong("cabinet",-1)!=a.cabinet) return;
        long wire=saved.getLong("wire",-1);
        ContentValues row=wire<0?null:a.db.one("wires",wire);
        if (wire>=0 && (row==null || !Long.valueOf(a.cabinet).equals(row.getAsLong("cabinet_id")))) return;
        if (!identity(a,row).equals(saved.getString("identity"))) return;
        if (row!=null) editWire(a,row,refresh);
        else if (saved.getString("point")!=null && reopenPoint!=null) reopenPoint.accept(saved.getString("point"));
        else if (reopenMarkers!=null) reopenMarkers.run();
        Draft editor=a.fieldDraft;
        if (editor==null) return;
        // The freshly opened editor already contains the latest values. Only restore
        // edited fields, keeping their original baseline for the optimistic write.
        String entered=saved.getString("measurement",""), original=saved.getString("originalMeasure","");
        if (editor.measure!=null && !entered.equals(original)) {
            editor.measure.setText(entered);
            editor.originalMeasure=original;
            row.put("measured_m",original);
        }
        entered=saved.getString("note","");
        original=saved.getString("originalNote","");
        if (!entered.equals(original)) {
            editor.note.setText(entered);
            editor.originalNote=original;
            if (row!=null) row.put("field_note",original);
        }
        editor.note.setSelection(editor.note.length());
    }

    static void dismiss(MainActivity a) {
        Draft draft=a.fieldDraft;
        a.fieldDraft=null;
        if (draft!=null && draft.dialog.isShowing()) draft.dialog.dismiss();
    }

    static void editWire(MainActivity a,ContentValues wire,Runnable refresh) {
        long cabinet=a.cabinet;
        LinearLayout form=a.form();
        EditText measure=a.field(form,"Measured length, m",Db.s(wire,"measured_m"),true,false);
        measure.setKeyListener(DigitsKeyListener.getInstance("0123456789,."));
        measure.setRawInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);
        EditText note=a.field(form,"Note",Db.s(wire,"field_note"),false,true);
        AlertDialog dialog=showForm(a,"Measurement and note · "+WiresScreen.designation(wire),form);
        Draft editor=new Draft(a,dialog,measure,note,wire,null);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view->{
            if (!a.mayOperate() || a.cabinet!=cabinet) {
                dialog.dismiss();
                a.render();
                return;
            }
            try {
                if (MainActivity.str(note).length()>MAX_NOTE) { note.setError(LONG_NOTE); return; }
                if (!saveWire(a.db,cabinet,wire,MainActivity.str(measure),MainActivity.str(note),editor.identity)) {
                    note.setError("The connection or record changed. Copy your entry and reopen the conductor.");
                    return;
                }
                dialog.dismiss();
                refresh.run();
            } catch (IllegalArgumentException error) {
                measure.setError(error.getMessage());
            } catch (android.database.sqlite.SQLiteException error) {
                note.setError("Could not save the record.");
            }
        });
    }

    static boolean saveWire(Db db,long cabinet,ContentValues wire,String rawLength,String note) {
        return saveWire(db,cabinet,wire,rawLength,note,null);
    }

    private static boolean saveWire(Db db,long cabinet,ContentValues wire,String rawLength,String note,String expected) {
        if (note.trim().length()>MAX_NOTE) throw new IllegalArgumentException(LONG_NOTE);
        String measured=length(rawLength);
        if (measured==null) throw new IllegalArgumentException("Enter a length above zero with up to three decimal places.");
        ContentValues update=new ContentValues();
        SQLiteDatabase sql=db.getWritableDatabase();
        sql.beginTransaction();
        try {
            ContentValues current=db.one("wires",Db.id(wire));
            if (current==null || !Long.valueOf(cabinet).equals(current.getAsLong("cabinet_id"))) return false;
            if (expected!=null && !expected.equals(identity(db,cabinet,current))) return false;
            for (String key:ADDRESS) if (!Db.s(current,key).equals(Db.s(wire,key))) return false;
            if (!merge(update,"measured_m",measured,wire,current) || !merge(update,"field_note",note.trim(),wire,current))
                return false;
            if (sql.update("wires",update,"cabinet_id=? AND id=?",
                    new String[]{String.valueOf(cabinet),String.valueOf(Db.id(wire))})!=1) return false;
            sql.setTransactionSuccessful();
        } finally { sql.endTransaction(); }
        wire.putAll(update);
        return true;
    }

    private static boolean merge(ContentValues result,String key,String mine,ContentValues previous,ContentValues current) {
        String base=Db.s(previous,key), latest=Db.s(current,key);
        if (mine.equals(base)) mine=latest;
        else if (!latest.equals(base) && !mine.equals(latest)) return false;
        result.put(key,mine);
        return true;
    }

    static void editNote(MainActivity a,String point,String title,String value,java.util.function.BiConsumer<String,String> save) {
        long cabinet=a.cabinet;
        LinearLayout form=a.form();
        EditText note=a.field(form,"Note",value,false,true);
        AlertDialog dialog=showForm(a,title,form);
        Draft editor=new Draft(a,dialog,null,note,null,point);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view->{
            if (!a.mayOperate() || a.cabinet!=cabinet) {
                dialog.dismiss();
                a.render();
                return;
            }
            try {
                if (MainActivity.str(note).length()>MAX_NOTE) { note.setError(LONG_NOTE); return; }
                if (!editor.identity.equals(identity(a,null)))
                    throw new IllegalStateException("The panel changed. Copy your entry and reopen the location.");
                save.accept(editor.originalNote,MainActivity.str(note));
                dialog.dismiss();
            } catch (IllegalStateException error) {
                note.setError(error.getMessage());
            } catch (android.database.sqlite.SQLiteException error) {
                note.setError("Could not save the record.");
            }
        });
    }

    private static AlertDialog showForm(MainActivity a,String title,LinearLayout form) {
        form.setFocusableInTouchMode(true);
        form.requestFocus();
        return a.sheet(new AlertDialog.Builder(a).setTitle(title).setView(a.scroll(form))
                .setNegativeButton("Cancel",null).setPositiveButton("Save",null));
    }

    static String freeEnd(ContentValues wire,boolean from) {
        String side=from?"from":"to";
        String point=Db.s(wire,side+"_point").trim(), pin=Db.s(wire,side+"_pin").trim();
        if (point.isEmpty()) return pin.isEmpty()?"— unlisted":pin;
        return pin.isEmpty() || point.equalsIgnoreCase(pin) ? point : point+" : "+pin;
    }

    /** Repeated labels such as reserve must be distinguishable before marking a free end. */
    static String sourceLabel(ContentValues wire) {
        String harness=Db.s(wire,"harness").trim();
        String source=Db.s(wire,"source_ref").trim().split("\\n",2)[0];
        if (source.isEmpty()) source=Db.s(wire,"source_key").trim();
        if (source.isEmpty() && wire.containsKey("id")) source="App record no. "+Db.id(wire);
        return (harness.isEmpty()?"":"Harness "+harness+(source.isEmpty()?"":"\n"))+source;
    }

    /** In a displayed address DEVICE:PIN +PLACE belongs to one end. Starting with a place still
     * supports the existing whole-wire query "+local REMOTE:PIN". */
    static int addressEnds(ContentValues w,String query) {
        if (query.indexOf(':')<0 || query.indexOf('+')<0) return 3;
        String[] parts=Wiring.upper(query).replaceAll("\\s*:\\s*",":").split("\\s+");
        int found=0;
        for (int i=0;i<parts.length;i++) {
            String contact=Wiring.normPos(parts[i]);
            if (contact.indexOf(':')<1) continue;
            String place=i+1<parts.length && parts[i+1].startsWith("+") ? parts[i+1] : "";
            if (place.length()<2) continue;
            int ends=0;
            for (String side:new String[]{"from","to"}) {
                String device=Wiring.normPos(Db.s(w,side+"_point")), pin=Wiring.upper(Db.s(w,side+"_pin"));
                String key=pin.isEmpty()?device:device+":"+pin;
                if (contact.equals(key) && Wiring.normPos(place).equals(Wiring.normPos(Db.s(w,side+"_place"))))
                    ends|=side.equals("from")?1:2;
            }
            if (ends==0) return 0;
            found|=ends;
        }
        return found==0?3:found;
    }

    static String withPlace(ContentValues wire,boolean from,String contact) {
        String place=Db.s(wire,from?"from_place":"to_place").trim();
        return place.isEmpty()?contact:contact+" · "+place;
    }

    static String csv(Db db,long cabinet,Map<String,String> pointNotes) {
        return csv(db,db.one("cabinets",cabinet),db.wires(cabinet),pointNotes);
    }

    static String csv(Db db,ContentValues current,java.util.List<ContentValues> wires,Map<String,String> pointNotes) {
        String serial=Db.s(current,"serial");
        String name=safeCell(Db.s(current,"name")+(serial.isEmpty()?"":" № "+serial));
        StringBuilder report=new StringBuilder("\uFEFF").append(Csv.row("Panel","Location","Conductor","From","To",
                "Table length","Table length unit","Measured length, m","Note","Source","Row key","Reference length, m"));
        for (ContentValues wire:wires) {
            String measure=Db.s(wire,"measured_m"), note=Db.s(wire,"field_note");
            if (measure.isEmpty() && note.isEmpty()) continue;
            String length=Db.s(wire,wire.containsKey("raw_length")?"raw_length":"length");
            String source=Db.s(wire,"source_ref");
            String unit=length.matches("[0-9]+(?:[.,][0-9]+)?") && !source.contains("\nЕдиница длины в ТЭ не указана.")?"m":"";
            report.append(Csv.row(name,"",safeCell(WiresScreen.designation(wire)),safeCell(WiresScreen.endText(wire,true)),
                    safeCell(WiresScreen.endText(wire,false)),safeCell(length),unit,safeCell(measure),safeCell(note),
                    safeCell(source),safeCell(Db.s(wire,"source_key")),safeCell(db.previousLength(current,wire))));
        }
        for (Map.Entry<String,String> point:pointNotes.entrySet()) {
            report.append(Csv.row(name,safeCell(point.getKey()),"","","","","","",safeCell(point.getValue()),"","",""));
        }
        return report.toString();
    }

    private static String safeCell(String value) {
        String text=value.trim();
        return !text.isEmpty() && "=+-@".indexOf(text.charAt(0))>=0?"'"+value:value;
    }
}
