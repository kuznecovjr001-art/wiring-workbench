package org.wiringworkbench.android;

import android.content.ContentValues;
import android.database.sqlite.SQLiteDatabase;
import java.util.List;
import java.util.Map;

/** One consistent read, with no storage provider calls or serialization under the database lock. */
final class TableSnapshot {
    private final ContentValues cabinet;
    private final List<ContentValues> wires;
    private final Map<String,String> notes;

    private TableSnapshot(Db db,long id) {
        cabinet=db.one("cabinets",id);
        if (cabinet==null) throw new IllegalArgumentException("Select the table again.");
        wires=db.wires(id);
        notes=db.pointNotes(id);
    }

    static TableSnapshot read(Db db,long id) {
        SQLiteDatabase sql=db.getWritableDatabase();
        sql.beginTransactionNonExclusive();
        try {
            TableSnapshot result=new TableSnapshot(db,id);
            sql.setTransactionSuccessful();
            return result;
        } finally { sql.endTransaction(); }
    }

    private String sourceSha() {
        String source=Db.s(cabinet,"source_sha");
        return source.isEmpty()?Db.s(cabinet,"digest"):source;
    }

    String html(boolean includeRecords) {
        return ConnectionTable.backup(Db.s(cabinet,"name"),wires,includeRecords?notes:null,sourceSha(),Db.s(cabinet,"serial"));
    }

    String copy() {
        return WorkCopy.encode(Db.s(cabinet,"name"),Db.s(cabinet,"serial"),sourceSha(),wires,notes,false);
    }

    ConnectionTable newCabinet(String serial) {
        String json=WorkCopy.encode(Db.s(cabinet,"name"),WorkCopy.number(serial),sourceSha(),wires,
                java.util.Collections.emptyMap(),true);
        ConnectionTable table=WorkCopy.decode(json.getBytes(java.nio.charset.StandardCharsets.UTF_8),json);
        table.fresh=true;
        return table;
    }

    String report(Db db) { return FieldRecords.csv(db,cabinet,wires,notes); }
}
