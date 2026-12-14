package ru.electromontazh.lite;

import android.app.AlertDialog;
import android.content.ContentValues;
import android.net.Uri;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.ZipInputStream;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/** Compare the work being replaced, even if a revision reset marks or two tablets disagree about the time. */
final class RestoreReview {
    private RestoreReview() {}

    private static final String WORK="installation marks", RECORDS="measurements and observations",
            INSPECTIONS="engineering checks", SERIALS="equipment serial numbers", DECISIONS="acceptance history";

    private static final class State {
        final Map<String,Map<String,String>> sections=new LinkedHashMap<>();
        long last;

        void keep(String group,String key,String columns,Function<String,String> read) {
            JSONArray values=new JSONArray();
            for (String field:columns.split(" ")) {
                String s=read.apply(field);
                if (field.equals("photo")) s=new File(s).getName();
                if (field.equals("received") || field.equals("mounted"))
                    s=new BigDecimal(s.isEmpty()?"0":s).stripTrailingZeros().toPlainString();
                values.put(s);
            }
            String signature=UdxModelRepository.sha256(values.toString().getBytes(StandardCharsets.UTF_8));
            sections.computeIfAbsent(group,k->new HashMap<>()).put(key,signature);
        }
    }

    private static final String[] TABLES={"passport_items","serials","wires","parts","object_marks","mark_log",
            "error_reports","object_notes","inspections","field_checks","plug_checks","acceptances"};

    private final Map<Long,Long> passport=new HashMap<>();
    private final Map<Long,State> cabinets=new HashMap<>();

    private static boolean value(Function<String,String> read,String name) {
        String s=read.apply(name);
        return !s.isEmpty() && !"0".equals(s) && !"0.0".equals(s);
    }

    private void add(String table,long id,long cabinet,long item,long at,Function<String,String> read) {
        if ("passport_items".equals(table)) { passport.put(id,cabinet); return; }
        if ("serials".equals(table)) cabinet=passport.getOrDefault(item,-1L);
        State data=cabinets.computeIfAbsent(cabinet,k->new State());
        String key=table+id;
        switch (table) {
            case "wires":
                String row="source_key cable core from_point from_pin from_place to_point to_pin to_place kind ";
                if (value(read,"done_a") || value(read,"done_b") || value(read,"sleeve_done") || value(read,"sleeve_b_done"))
                    data.keep(WORK,key,row+"done_a done_b sleeve_done sleeve_b_done",read);
                if (!read.apply("measured_m").isEmpty() || !read.apply("field_note").isEmpty())
                    data.keep(RECORDS,key,row+"measured_m field_note",read);
                break;
            case "parts":
                if (value(read,"received") || value(read,"mounted") || !read.apply("serials").isEmpty())
                    data.keep(WORK,key,"source_key designation pos received mounted serials",read);
                break;
            case "object_marks":
                if (value(read,"installed")) data.keep(WORK,key,"object_code installed",read);
                break;
            case "mark_log":
                data.last=Math.max(data.last,at);
                data.keep(WORK,key,"at actor wire_id object_code field old_value new_value undone undo_of label",read);
                break;
            case "serials":
                data.keep(SERIALS,key,"item_id inst value absent",read);
                break;
            case "error_reports":
                data.keep(RECORDS,key,"wire_id created_at resolved_at actor note snapshot_json photo photo_mime",read);
                break;
            case "object_notes":
                data.keep("handwritten notes",key,"object at photo photo_mime",read);
                break;
            case "acceptances":
                data.keep(DECISIONS,key,"at actor action note snapshot",read);
                break;
            case "inspections":
                data.keep(INSPECTIONS,key,"at inspector wire_id target target_key object_code contact status "
                        +"doc_value actual_value comment photo source_version",read);
                break;
            case "plug_checks":
                data.keep(INSPECTIONS,key,"at inspector connector side actual_qty positions comment",read);
                break;
            case "field_checks":
                data.keep(INSPECTIONS,key,"at inspector wire_id wire_key field status doc_snapshot doc_value "
                        +"actual_value actual_mm length_kind method view_side comment photo photo_mime source_version",read);
                break;
        }
    }

    private static long number(ContentValues row,String field) {
        Long n=row.getAsLong(field);
        return n==null?0:n;
    }

    static List<String> differences(Db db,JSONObject backup) throws JSONException {
        Map<String,Long> ids=new HashMap<>();
        JSONArray cabinets=backup.optJSONArray("cabinets");
        for (int i=0;cabinets!=null && i<cabinets.length();i++) {
            JSONObject c=cabinets.getJSONObject(i);
            String uuid=c.optString("instance_uuid","");
            if (!uuid.isEmpty()) ids.put(uuid,c.getLong("id"));
        }
        RestoreReview here=new RestoreReview(),copy=new RestoreReview();
        for (String table:TABLES) {
            JSONArray rows=backup.optJSONArray(table);
            for (int i=0;rows!=null && i<rows.length();i++) {
                JSONObject row=rows.getJSONObject(i);
                copy.add(table,row.getLong("id"),row.optLong("cabinet_id"),row.optLong("item_id"),row.optLong("at"),
                        k->row.isNull(k)?"":row.optString(k,""));
            }
            String filter=switch(table) {
                case "wires" -> "done_a<>0 OR done_b<>0 OR sleeve_done<>0 OR sleeve_b_done<>0 OR measured_m<>'' OR field_note<>''";
                case "parts" -> "received<>0 OR mounted<>0 OR serials<>''";
                default -> null;
            };
            for (ContentValues row:db.rows(table,filter,null,null,null))
                here.add(table,Db.id(row),number(row,"cabinet_id"),number(row,"item_id"),number(row,"at"),k->Db.s(row,k));
        }
        List<String> warnings=new ArrayList<>();
        SimpleDateFormat date=new SimpleDateFormat("dd.MM HH:mm",Locale.ROOT);
        for (ContentValues c:db.cabinets()) {
            String name=Db.s(c,"name")+(Db.s(c,"serial").isEmpty()?"":" · serial "+Db.s(c,"serial"));
            Long other=ids.get(Db.s(c,"instance_uuid"));
            if (other==null) { warnings.add(name+" — not in this backup; will be removed"); continue; }
            State a=here.cabinets.getOrDefault(Db.id(c),new State());
            State b=copy.cabinets.getOrDefault(other,new State());
            java.util.Set<String> groups=new java.util.LinkedHashSet<>(a.sections.keySet());
            groups.addAll(b.sections.keySet());
            groups.removeIf(group->java.util.Objects.equals(a.sections.get(group),b.sections.get(group)));
            if (groups.isEmpty()) continue;
            String detail=a.last>b.last?" · latest local mark: "+date.format(new Date(a.last))
                    +", in backup: "+(b.last==0?"no marks":date.format(new Date(b.last))):"";
            warnings.add(name+" — "+String.join(", ",groups)+detail);
        }
        return warnings;
    }

    static String message(Db db,JSONObject backup) throws JSONException {
        List<String> differences=differences(db,backup);
        String changed=differences.isEmpty()?"":"\n\nLocal records that differ from this backup:\n"
                +String.join("\n",differences)+"\nConfirm that this is the intended backup before proceeding.";
        return db.describeRestore(backup)+changed
                +"\n\nRestoring replaces all local cabinet records. It does not merge them. Existing records are backed up on this device before replacement.";
    }

    /** Retain the checked preview across a rotation, never the activity, stream or ZIP attachments. */
    record Preview(String file,String notice,String rows,Uri archive) {
        void show(MainActivity a) {
            AlertDialog dialog=new AlertDialog.Builder(a).setTitle("Restore from “"+file+"”?")
                    .setMessage(notice).setNegativeButton("Cancel",null)
                    .setPositiveButton("Restore",(d,w)->{
                        a.restoreReview=null;
                        MoreScreen.restoreConfirmed(a,()->restore(a));
                    }).create();
            a.restoreReview=this;
            a.restoreDialog=dialog;
            dialog.setOnDismissListener(d->{
                if (a.restoreDialog==dialog) { a.restoreReview=null; a.restoreDialog=null; }
            });
            a.sheet(dialog);
        }

        private Db.RestoreResult restore(MainActivity a) throws Exception {
            if (archive==null) return a.db.restoreJsonWithTypes(rows,a.photoDir());
            try (InputStream in=a.getContentResolver().openInputStream(archive)) {
                if (in==null) throw new IOException("Unable to reopen archive");
                return a.db.restoreZipWithTypes(in,a.photoDir(),rows);
            }
        }
    }

    /** One stream for the preview. The restore compares the ZIP with these exact checked rows. */
    static Preview read(MainActivity a,Uri uri) throws Exception {
        String file=MoreScreen.fileName(a,uri);
        InputStream input=a.getContentResolver().openInputStream(uri);
        if (input==null) throw new IOException("Could not open backup");
        String json;
        boolean zip;
        try (BufferedInputStream in=new BufferedInputStream(input)) {
            in.mark(4);
            zip=in.read()=='P' && in.read()=='K' && in.read()==3 && in.read()==4;
            in.reset();
            if (zip) {
                try (ZipInputStream archive=new ZipInputStream(in)) { json=Db.zipRows(archive); }
            } else {
                ByteArrayOutputStream out=new ByteArrayOutputStream();
                byte[] buffer=new byte[32768];
                for (int n;(n=in.read(buffer))!=-1;) {
                    if (out.size()+n>Db.MAX_ROWS_BYTES) throw new IOException("File exceeds "+(Db.MAX_ROWS_BYTES>>20)+" MB");
                    out.write(buffer,0,n);
                }
                json=Csv.decode(out.toByteArray());
            }
        }
        JSONObject root=zip?Db.checkBackup(json):Db.requireStandalone(json);
        return new Preview(file,message(a.db,root),json,zip?uri:null);
    }
}
