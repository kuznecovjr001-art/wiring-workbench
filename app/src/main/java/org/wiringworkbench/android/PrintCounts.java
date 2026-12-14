package org.wiringworkbench.android;

import android.database.Cursor;
import java.util.HashMap;
import java.util.Map;

final class PrintCounts {
    private PrintCounts() {}
    static boolean hasWires(Db db,long cabinet) {
        try(Cursor row=db.getReadableDatabase().rawQuery("SELECT 1 FROM wires WHERE cabinet_id=? LIMIT 1",
                new String[]{Long.toString(cabinet)})) { return row.moveToFirst(); }
    }
    static Map<Long,Integer> forCabinet(Db db,long cabinet) {
        Map<Long,Integer> counts=new HashMap<>();
        try(Cursor rows=db.getReadableDatabase().rawQuery("SELECT i.job_id,COUNT(*) FROM print_jobs j "
                +"JOIN print_items i ON i.job_id=j.id WHERE j.cabinet_id=? GROUP BY i.job_id",
                new String[]{Long.toString(cabinet)})) {
            while(rows.moveToNext()) counts.put(rows.getLong(0),rows.getInt(1));
        }
        return counts;
    }
}
