package org.wiringworkbench.android;
import android.content.ContentValues;
import android.database.sqlite.SQLiteDatabase;

final class ManualMarkers {
    static long create(Db db,long cabinet,String source) {
        String[] marks=source.replace("\r\n","\n").trim().split("\n[ \t]*\n(?:[ \t]*\n)*");
        if (marks.length>500 || source.trim().isEmpty()) throw new IllegalArgumentException("Enter 1 to 500 markers.");
        for (String m:marks) if(m.length()>256 || m.split("\n",-1).length>3) throw new IllegalArgumentException("Up to three lines and 256 characters per marker.");
        SQLiteDatabase sql=db.getWritableDatabase(); sql.beginTransaction();
        try {
            ContentValues job=new ContentValues(); long now=System.currentTimeMillis();
            job.put("cabinet_id",cabinet); job.put("created_at",now); job.put("updated_at",now); job.put("cut_mode","half");
            long id=sql.insertOrThrow("print_jobs",null,job); int order=0;
            for(String mark:marks) {
                ContentValues item=new ContentValues();item.put("job_id",id);item.put("text",mark);item.put("sort_order",++order);item.put("side","A");item.put("snapshot_json","{\"manual\":true}");
                sql.insertOrThrow("print_items",null,item);
            }
            sql.setTransactionSuccessful();return id;
        } finally {sql.endTransaction();}
    }
}
