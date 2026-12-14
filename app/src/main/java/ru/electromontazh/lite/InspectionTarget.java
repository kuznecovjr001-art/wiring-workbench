package ru.electromontazh.lite;

import android.content.ContentValues;

import java.util.List;
import java.util.function.LongSupplier;

/** Binds a check to what was displayed, including the last decision about this specific item. */
final class InspectionTarget {
    static final String STALE="The reconciliations have changed. Open the record again.";
    final String type,key,code,contact,document,source;
    final Long wire;
    private final String wireVersion,previousVersion;
    private final CabinetGuard cabinet;

    private InspectionTarget(MainActivity a,String type,String key,ContentValues w,String code,String contact,
                             String document,String source,ContentValues previous) {
        this.type=type;
        this.key=key;
        this.code=code;
        this.contact=contact;
        this.document=document;
        this.source=source;
        wire=w==null ? null : Db.id(w);
        wireVersion=CabinetGuard.fingerprint(w);
        previousVersion=CabinetGuard.fingerprint(previous);
        cabinet=new CabinetGuard(a);
    }

    static InspectionTarget end(MainActivity a,String code,VerifyScreen.End e,ContentValues last) {
        return new InspectionTarget(a,"end",e.key,e.wire,code,e.pin,VerifyScreen.doc(e),Db.s(e.wire,"source_ref"),last);
    }

    static InspectionTarget issue(MainActivity a,String id,String object,String doc,String source,ContentValues last) {
        return new InspectionTarget(a,"issue",id,null,object,id,doc,source,last);
    }

    static InspectionTarget plugs(MainActivity a,String code,String side,int spec,ContentValues previous) {
        return new InspectionTarget(a,"plug",side,null,code,"",Integer.toString(spec),"",previous);
    }

    static InspectionTarget field(MainActivity a,ContentValues w,FieldVerifyScreen.Row r) {
        ContentValues previous=r.history.isEmpty()?null:r.history.get(r.history.size()-1);
        return new InspectionTarget(a,"field",r.field.key,w,Db.wireKey(w),"",r.snapshot,
                String.join(",",r.open),previous);
    }

    private ContentValues latest(MainActivity a) {
        String table,where,first;
        switch (type) {
            case "field":
                var events=a.db.rows("field_checks","cabinet_id=? AND wire_id=? AND wire_key=? AND field=?",
                        new String[]{""+a.cabinet,""+wire,code,key},"id DESC","1");
                return events.isEmpty()?null:events.get(0);
            case "plug":
                table="plug_checks"; where="connector=? AND side=?"; first=code;
                break;
            default:
                table="inspections"; where="target=? AND target_key=?"; first=type;
        }
        List<ContentValues> rows=a.db.rows(table,"cabinet_id=? AND "+where,new String[]{""+a.cabinet,first,key},"id DESC","1");
        return rows.isEmpty()?null:rows.get(0);
    }

    private void verify(MainActivity a) {
        if (wire!=null) CabinetGuard.sameRow(a.db,"wires",wire,a.cabinet,wireVersion);
        if (!previousVersion.equals(CabinetGuard.fingerprint(latest(a)))) throw new IllegalStateException(STALE);
    }

    boolean available(MainActivity a) {
        try {
            if (cabinet.current(a)) {
                verify(a);
                return true;
            }
        } catch (IllegalStateException ignored) { }
        a.toast(STALE);
        return false;
    }

    long save(MainActivity a,LongSupplier insert) {
        long[] added={-1};
        boolean saved=cabinet.apply(a,()->{
            verify(a);
            added[0]=insert.getAsLong();
        });
        return saved?added[0]:-1;
    }

    long inspect(MainActivity a,String status,String actual,String comment,String inspector) {
        return save(a,()->a.db.addInspection(a.cabinet,type,key,wire,code,contact,status,document,actual,comment,"",inspector,source));
    }

    /** The bundle only needs a digest. The reference values are always read again from this cabinet. */
    String fingerprint() {
        ContentValues v=new ContentValues();
        v.put("identity",cabinet.identity);
        v.put("type",type); v.put("key",key); v.put("code",code); v.put("contact",contact);
        v.put("doc",document); v.put("source",source);
        v.put("wire",wireVersion); v.put("previous",previousVersion);
        return CabinetGuard.fingerprint(v);
    }
}
