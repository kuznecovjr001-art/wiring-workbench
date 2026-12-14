package org.wiringworkbench.android;

import android.content.ContentValues;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** One reversible change in the current connection list. No activity or view is retained. */
final class MarkAction {
    final long cabinet, wire, version;
    final String field, title;
    final boolean on;

    MarkAction(long cabinet,ContentValues w,String field,boolean on,long version) {
        this.cabinet=cabinet;
        this.wire=Db.id(w);
        this.field=field;
        this.on=on;
        this.version=version;
        this.title=describe(w,field);
    }

    static String describe(ContentValues w,String field) {
        String where;
        if ("done_a".equals(field) || "done_b".equals(field))
            where=WiresScreen.endText(w,"done_a".equals(field));
        else {
            where=Wiring.OPEN.equals(Db.s(w,"kind"))?"Open end":"Sleeve";
            if (MainActivity.state(w).needSleeve2) where+="sleeve_b_done".equals(field)?" · destination":" · origin";
        }
        return WiresScreen.designation(w)+" · "+where;
    }

    LinearLayout bar(MainActivity a,Runnable undo) {
        LinearLayout row=a.row();
        row.setPadding(a.dp(12),a.dp(2),a.dp(8),a.dp(2));
        row.setBackgroundColor(Theme.SURFACE);
        String label=(on?"Marked · ":"Cleared · ")+title;
        TextView summary=a.text(label,14,Theme.INK,true);
        summary.setMaxLines(2);
        summary.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(summary,a.weight());
        Button cancel=a.button("Undo",undo,false);
        cancel.setContentDescription("Undo · "+label);
        cancel.setSingleLine(true);
        cancel.setPadding(a.dp(10),a.dp(4),a.dp(10),a.dp(4));
        cancel.setMinHeight(a.dp(48));
        row.addView(cancel,new LinearLayout.LayoutParams(-2,-2));
        return row;
    }

    /** Ignore a second touch at the same spot when a completed row has just disappeared. */
    static final class Touch {
        private long release=-1,previous=-1;
        private float x,y,previousX,previousY;
        void observe(MotionEvent event) {
            if (event.getActionMasked()!=MotionEvent.ACTION_UP) return;
            release=event.getEventTime();
            x=event.getRawX();
            y=event.getRawY();
        }
        boolean duplicate(MainActivity a) {
            if (previous<0 || release<0 || release==previous) return false;
            long elapsed=release-previous;
            return elapsed>=0 && elapsed<=ViewConfiguration.getDoubleTapTimeout()
                    && Math.hypot(x-previousX,y-previousY)<=ViewConfiguration.get(a).getScaledDoubleTapSlop();
        }
        void committed(boolean moved) {
            previous=moved?release:-1;
            previousX=x;
            previousY=y;
        }
    }
}
