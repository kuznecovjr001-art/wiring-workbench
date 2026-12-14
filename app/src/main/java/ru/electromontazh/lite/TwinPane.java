package ru.electromontazh.lite;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;

/** Keep the model visible while the fitter reads an insert or the next contact. */
final class TwinPane {
    final LinearLayout controls;
    private final MainActivity owner;
    private final ScrollView scroll;
    private final View model;
    private final boolean split;

    static TwinPane attach(MainActivity a,LinearLayout box,boolean available,boolean connector) {
        return new TwinPane(a,box,available,connector);
    }

    private TwinPane(MainActivity a,LinearLayout box,boolean available,boolean connector) {
        owner=a;
        scroll=a.scroller;
        model=box;
        box.setTag("cabinet3d-viewport");
        float font=a.getResources().getConfiguration().fontScale;
        int width=a.bodyWidth(),height=a.windowDp(false);
        split=available && width>=Math.max(635,Math.min(800,520*font))
                && a.windowDp(true)>height && scroll.getParent()==a.root;
        if (split) {
            int at=a.root.indexOfChild(scroll);
            ViewGroup.LayoutParams place=scroll.getLayoutParams();
            a.root.removeView(scroll);
            LinearLayout panes=a.row(),viewer=a.col();
            panes.setGravity(Gravity.TOP);
            viewer.setPadding(a.dp(12),a.dp(12),a.dp(4),a.dp(12));
            viewer.addView(box,new LinearLayout.LayoutParams(-1,0,1));
            int panel=Math.min(Math.round(width*.53f),Math.max(320,Math.round(416*font)));
            panes.addView(viewer,new LinearLayout.LayoutParams(0,-1,1));
            panes.addView(scroll,new LinearLayout.LayoutParams(a.dp(panel),-1));
            a.content.setPadding(a.dp(12),a.dp(12),a.dp(12),a.dp(22));
            a.root.addView(panes,at,place);
            controls=a.shortWindow() || height<520*font?a.content:viewer;
        } else {
            int wanted=connector?Math.min(385,Math.round(height*.34f)):Math.min(460,Math.round(height*.43f));
            a.content.addView(box,new LinearLayout.LayoutParams(-1,available?a.dp(Math.max(180,wanted)):-2));
            controls=a.content;
        }
    }

    void reveal(View details) {
        scroll.post(()->{
            if (owner.isDestroyed() || owner.scroller!=scroll || details.getParent()!=owner.content) return;
            int y=split?details.getTop():model.getTop();
            if (!split) {
                int bottom=details.getTop()+Math.min(details.getHeight(),owner.dp(174));
                y=Math.max(y,Math.min(model.getTop()+model.getHeight()/3,bottom-scroll.getHeight()+owner.dp(12)));
            }
            scroll.scrollTo(0,Math.max(0,y-owner.dp(6)));
        });
    }
}
