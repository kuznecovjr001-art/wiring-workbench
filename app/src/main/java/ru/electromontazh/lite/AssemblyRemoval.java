package ru.electromontazh.lite;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteException;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

/** Deleting one assembly cascades to its children and parts. Name-based shop records do not cascade. */
final class AssemblyRemoval {
    private static final String CHANGED="The hub or its composition has changed. Check the composition again.";
    private final String name;
    private final long root;
    private final TreeMap<String,String> rows=new TreeMap<>();
    private int children,parts;

    static void confirm(MainActivity a,CabinetGuard cabinet,ContentValues shown) {
        try {
            if (!cabinet.current(a)) throw new IllegalStateException(CHANGED);
            AssemblyRemoval before=new AssemblyRemoval(a,shown);
            String summary="Intake Node — "+before.children+", positions of the composition — "+before.parts
                    +". The connections will remain in the table. Delete cannot be cancelled.";
            a.confirm("Remove Node «"+before.name+"»?",summary,"Remove",()->{
                if (!cabinet.current(a)) { a.toast(CHANGED); return; }
                if (!MoreScreen.autoBackup(a,"before-delete",true)) return;
                if (!cabinet.apply(a,()->{
                    AssemblyRemoval now=new AssemblyRemoval(a,shown);
                    if (!before.rows.equals(now.rows)) throw new IllegalStateException(CHANGED);
                    a.db.delete("assemblies",before.root);
                })) return;
                Long parent=shown.getAsLong("parent_id");
                a.node=parent==null?-1:parent;
                a.render();
            });
        } catch (IllegalStateException e) {
            a.alert("The hub is saved.",e.getMessage());
        } catch (SQLiteException e) {
            a.alert("The hub is saved.","Could not check the composition. Repeat after opening the cabinet.");
        }
    }

    private AssemblyRemoval(MainActivity a,ContentValues shown) {
        Db db=a.db;
        long cabinet=a.cabinet;
        root=Db.id(shown);
        name=Db.s(shown,"name");
        CabinetGuard.sameRow(db,"assemblies",root,cabinet,CabinetGuard.fingerprint(shown));
        CabinetProfile route=CabinetWork.route(db,cabinet);
        Set<Long> nodes=new HashSet<>(),items=new HashSet<>();
        Set<String> history=records(db,cabinet);
        List<ContentValues> all=db.rows("assemblies","cabinet_id=?",new String[]{""+cabinet},"id",null);
        for (ContentValues n:Db.subtree(all,root)) {
            String code=Db.s(n,"name");
            if (route!=null && route.keeps(code))
                throw new IllegalStateException("Assembly «"+code+"» it would return without a composition if it was reopened.");
            if (Db.b(n,"checked_done") || history.contains(ImportModel.normKey(code))) protectedRow(code);
            nodes.add(Db.id(n));
            rows.put("node"+Db.id(n),CabinetGuard.fingerprint(n));
        }
        if (!nodes.contains(root)) throw new IllegalStateException(CHANGED);
        children=nodes.size()-1;
        for (ContentValues p:db.rows("parts","cabinet_id=?",new String[]{""+cabinet},"id",null)) {
            if (!nodes.contains(p.getAsLong("assembly_id"))) continue;
            if (Db.d(p,"received")>0 || Db.d(p,"mounted")>0 || !Db.s(p,"serials").isEmpty()
                    || history.contains(ImportModel.normKey(CabinetWork.partCode(route,p)))) protectedRow(Db.s(p,"name"));
            items.add(Db.id(p));
            rows.put("part"+Db.id(p),CabinetGuard.fingerprint(p));
        }
        parts=items.size();
        if (parts>0) try (Cursor c=db.getReadableDatabase().rawQuery(
                "SELECT part_id FROM passport_items WHERE part_id IS NOT NULL",null)) {
            while (c.moveToNext()) if (items.contains(c.getLong(0)))
                throw new IllegalStateException("The passport is attached to the convoy.");
        }
        // An older restored file may contain a valid SQLite foreign key pointing across cabinets.
        try (Cursor c=db.getReadableDatabase().rawQuery(
                "SELECT parent_id FROM assemblies WHERE cabinet_id<>? AND parent_id IS NOT NULL "
                +"UNION ALL SELECT assembly_id FROM parts WHERE cabinet_id<>?",
                new String[]{""+cabinet,""+cabinet})) {
            while (c.moveToNext()) if (nodes.contains(c.getLong(0)))
                throw new IllegalStateException("Contact with another cabinet detected. Check the original copy.");
        }
    }

    private static void protectedRow(String code) {
        throw new IllegalStateException("By the position «"+code+"» there are records, records or logs. "
                +"The removal will break the connection to these data.");
    }

    /** Includes cleared marks that still have an undo entry, notes and closed remarks. */
    private static Set<String> records(Db db,long cabinet) {
        Set<String> out=new HashSet<>();
        String id=""+cabinet;
        try (Cursor c=db.getReadableDatabase().rawQuery(
                "SELECT object_code FROM object_marks WHERE cabinet_id=? "
                +"UNION SELECT object_code FROM mark_log WHERE cabinet_id=? AND object_code<>'' "
                +"UNION SELECT object FROM object_notes WHERE cabinet_id=?",
                new String[]{id,id,id})) {
            while (c.moveToNext()) out.add(ImportModel.normKey(c.getString(0)));
        }
        for (ContentValues row:db.rows("error_reports","cabinet_id=? AND wire_id IS NULL",new String[]{id},null,null)) {
            String code=Db.reportObject(row);
            if (!code.isEmpty()) out.add(ImportModel.normKey(code));
        }
        return out;
    }

    static void checkName(Db db,long cabinet,String name) {
        if (records(db,cabinet).contains(ImportModel.normKey(name)))
            throw new IllegalArgumentException("For «"+name+"» there are already some marks or records. Please select another designation.");
    }
}
