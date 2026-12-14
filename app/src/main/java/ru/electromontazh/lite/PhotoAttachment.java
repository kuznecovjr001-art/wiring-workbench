package ru.electromontazh.lite;

import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.widget.ImageView;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;

/** Binds a system photo picker to one cabinet, journal entry and contact, even across rotation. */
final class PhotoAttachment {
    private static final String REPORT="error_reports", FIELD="field_checks", CHECK="inspections";
    private static final String STALE="The recording has changed. Select the photo from the right entry again.";
    private final String table;
    private final long id;
    private final String key;

    private PhotoAttachment(MainActivity a) {
        table=a.photoForReport>=0 ? REPORT : a.photoForField>=0 ? FIELD : CHECK;
        id=REPORT.equals(table) ? a.photoForReport : FIELD.equals(table) ? a.photoForField : a.photoFor;
        key=a.photoKey;
    }

    static void clear(MainActivity a) {
        a.photoForReport=a.photoForField=a.photoFor=-1;
        a.photoKey=null;
    }

    static boolean prepare(MainActivity a) {
        int count=(a.photoForReport>=0?1:0)+(a.photoForField>=0?1:0)+(a.photoFor>=0?1:0);
        if (count==1 && new CabinetGuard(a).current(a)) {
            PhotoAttachment request=new PhotoAttachment(a);
            a.photoKey=request.currentKey(a);
            if (a.photoKey!=null) return true;
        }
        clear(a);
        a.toast(STALE);
        return false;
    }

    private String currentKey(MainActivity a) {
        ContentValues entry=a.db.one(table,id);
        String cabinet=DisplayedMark.cabinetId(a.db.one("cabinets",a.cabinet));
        if (cabinet.isEmpty() || entry==null || !Long.valueOf(a.cabinet).equals(entry.getAsLong("cabinet_id"))) return null;
        Long wire=entry.getAsLong("wire_id");
        ContentValues row=wire==null?null:a.db.one("wires",wire);
        if (wire!=null && (row==null || !Long.valueOf(a.cabinet).equals(row.getAsLong("cabinet_id")))) return null;
        // A verification photo appends an event. Never replay a superseded decision as the newest status.
        if (!REPORT.equals(table)) {
            String[] fields=FIELD.equals(table)?new String[]{"wire_key","field"}:new String[]{"target","target_key"};
            if (!a.db.rows(table,"cabinet_id=? AND id>? AND "+fields[0]+"=? AND "+fields[1]+"=?",
                    new String[]{""+a.cabinet,""+id,Db.s(entry,fields[0]),Db.s(entry,fields[1])},null,"1").isEmpty())
                return null;
        }
        return cabinet+table+CabinetGuard.fingerprint(entry)+CabinetGuard.fingerprint(row);
    }

    static void picked(MainActivity a,Uri uri) {
        PhotoAttachment request=new PhotoAttachment(a);
        clear(a);
        if (request.key==null || !request.key.equals(request.currentKey(a))) {
            a.toast(STALE);
            return;
        }
        ContentResolver source=a.getApplicationContext().getContentResolver();
        File folder=a.photoDir();
        a.background("I keep the photos…","Photo not saved",()->{
            try (InputStream in=source.openInputStream(uri)) {
                // Decode a bounded thumbnail before committing the file or replacing the old link.
                return Photos.store(in,folder,tmp->decode(tmp,256).recycle());
            }
        },request::attach);
    }

    private void attach(MainActivity a,Photos.Stored file) {
        if (!new CabinetGuard(a).apply(a,()->{
            if (!key.equals(currentKey(a))) throw new IllegalStateException(STALE);
            ContentValues row=a.db.one(table,id);
            switch (table) {
                case REPORT:
                    a.db.setReportPhoto(a.cabinet,id,file.path,file.mime);
                    break;
                case FIELD:
                    row.remove("id");
                    row.remove("at");
                    row.put("photo",file.path);
                    row.put("photo_mime",file.mime);
                    String text=Db.s(row,"comment");
                    row.put("comment",(text.isEmpty()?"":text+" · ")+"photo to record #"+id);
                    a.db.addFieldCheck(row);
                    break;
                case CHECK:
                    a.db.addInspection(a.cabinet,Db.s(row,"target"),Db.s(row,"target_key"),row.getAsLong("wire_id"),
                            Db.s(row,"object_code"),Db.s(row,"contact"),Db.s(row,"status"),Db.s(row,"doc_value"),
                            Db.s(row,"actual_value"),"photo to record #"+id+" · "+file.mime,file.path,
                            Db.s(row,"inspector"),Db.s(row,"source_version"));
                    break;
            }
        })) return;
        a.toast(REPORT.equals(table)?"Photo added to comment № "+id:"Photo retained in annex");
        if (a.root!=null) a.render();
    }

    static Bitmap preview(File folder,String path) throws IOException {
        return preview(folder,path,1536);
    }

    static Bitmap preview(File folder,String path,int bound) throws IOException {
        File file=new File(path).getCanonicalFile();
        if (!folder.getCanonicalFile().equals(file.getParentFile()) || !Photos.safeName(file.getName()))
            throw new IOException("Photo not in application folder");
        Photos.check(file);
        return decode(file,bound);
    }

    private static Bitmap decode(File file,int bound) throws IOException {
        BitmapFactory.Options options=new BitmapFactory.Options();
        options.inJustDecodeBounds=true;
        BitmapFactory.decodeFile(file.getPath(),options);
        if (options.outWidth<=0 || options.outHeight<=0) throw new IOException("Select another photo");
        options.inJustDecodeBounds=false;
        options.inSampleSize=1;
        while (Math.max(options.outWidth,options.outHeight)/options.inSampleSize>Math.max(1,bound))
            options.inSampleSize*=2;
        Bitmap image=BitmapFactory.decodeFile(file.getPath(),options);
        if (image==null) throw new IOException("Could not open the photo on this device");
        return image;
    }

    static void open(MainActivity a,long number,String path) {
        File folder=a.photoDir();
        String cabinet=new CabinetGuard(a).identity;
        a.background("I'm opening a photo…","Photo not open",()->preview(folder,path),(current,image)->{
            ContentValues report=current.db.one(REPORT,number);
            if (!cabinet.equals(DisplayedMark.cabinetId(current.db.one("cabinets",current.cabinet)))
                    || report==null || !Long.valueOf(current.cabinet).equals(report.getAsLong("cabinet_id"))
                    || !path.equals(Db.s(report,"photo"))) { current.toast(STALE); return; }
            ImageView photo=new ImageView(current);
            photo.setImageBitmap(image);
            photo.setAdjustViewBounds(true);
            photo.setContentDescription("Photo of the comment № "+number);
            current.sheet(new AlertDialog.Builder(current).setTitle("Note № "+number)
                    .setView(photo).setNegativeButton("Close",null));
        });
    }
}
