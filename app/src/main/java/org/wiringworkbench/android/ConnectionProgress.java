package org.wiringworkbench.android;

import android.content.ContentValues;

/** Same operations as the owner's Q7/Q9. Decide free ends on the full row before filtering by location. */
final class ConnectionProgress {
    final boolean needA, needB, needSleeve, needSleeve2, doneA, doneB, sleeve, sleeve2;

    ConnectionProgress(ContentValues wire,int ends) {
        String kind=Db.s(wire,"kind");
        boolean known=!ConnectionTable.unknown(wire);
        boolean a=known && Wiring.isRealPoint(Db.s(wire,"from_point"));
        boolean b=known && Wiring.isRealPoint(Db.s(wire,"to_point"));
        String freePin=Db.s(wire,a?"to_pin":"from_pin");
        boolean openScreen=Wiring.SCREEN.equals(kind) && a!=b && Wiring.isMarker(freePin)
                && Wiring.normPos(freePin).startsWith("ОТКР");
        needA=a && (ends==0 || (ends&1)!=0);
        needB=b && (ends==0 || (ends&2)!=0);
        needSleeve=known && (Wiring.needsSleeve(kind) || openScreen);
        needSleeve2=needSleeve && !a && !b;
        doneA=Db.b(wire,"done_a");
        doneB=Db.b(wire,"done_b");
        sleeve=Db.b(wire,"sleeve_done");
        sleeve2=Db.b(wire,"sleeve_b_done");
    }

    int required() { return (needA?1:0)+(needB?1:0)+(needSleeve?1:0)+(needSleeve2?1:0); }
    int done() { return (needA && doneA?1:0)+(needB && doneB?1:0)+(needSleeve && sleeve?1:0)+(needSleeve2 && sleeve2?1:0); }
    boolean complete() { return required()>0 && required()==done(); }
}
