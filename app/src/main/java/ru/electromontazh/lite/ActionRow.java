package ru.electromontazh.lite;

import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Keep equal touch areas when the words fit. Stack inside a narrow panel or at large font sizes. */
final class ActionRow extends LinearLayout {
    private final int gap;

    ActionRow(MainActivity owner) {
        super(owner);
        gap=owner.dp(6);
        setGravity(Gravity.CENTER_VERTICAL);
    }

    private boolean fits(int width) {
        int count=0;
        for (int i=0;i<getChildCount();i++) if (getChildAt(i).getVisibility()!=GONE) count++;
        if (count<=1) return true;
        int cell=(width-getPaddingLeft()-getPaddingRight()-(count-1)*gap)/count;
        for (int i=0;i<getChildCount();i++) {
            View v=getChildAt(i);
            if (!(v instanceof TextView text) || v.getVisibility()==GONE) continue;
            int space=cell-text.getCompoundPaddingLeft()-text.getCompoundPaddingRight();
            String label=text.getText().toString();
            if (text.getPaint().measureText(label)>space*1.95f) return false;
            for (String word:label.split("\\s+"))
                if (text.getPaint().measureText(word)>space) return false;
        }
        return true;
    }

    @Override protected void onMeasure(int widthSpec,int heightSpec) {
        boolean stack=MeasureSpec.getMode(widthSpec)!=MeasureSpec.UNSPECIFIED && !fits(MeasureSpec.getSize(widthSpec));
        int requested=stack?VERTICAL:HORIZONTAL;
        if (getOrientation()!=requested) setOrientation(requested);
        boolean first=true;
        for (int i=0;i<getChildCount();i++) {
            View child=getChildAt(i);
            if (child.getVisibility()==GONE) continue;
            LayoutParams p=(LayoutParams)child.getLayoutParams();
            p.width=stack?LayoutParams.MATCH_PARENT:0;
            p.height=stack?LayoutParams.WRAP_CONTENT:LayoutParams.MATCH_PARENT;
            p.weight=stack?0f:1f;
            p.setMargins(stack || first?0:gap,stack && !first?gap:0,0,0);
            first=false;
        }
        super.onMeasure(widthSpec,heightSpec);
    }
}
