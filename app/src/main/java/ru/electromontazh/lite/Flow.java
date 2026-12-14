package ru.electromontazh.lite;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/**
 * Children left to right, wrapping onto the next row when the width runs out: state badges stay readable at any width
 * and font scale instead of squeezing the text beside them (owner task 26.10.2026, п. 7).
 */
final class Flow extends ViewGroup {
    Flow(Context c) { super(c); }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int max = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
        boolean bounded = MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED;
        int x = 0, y = 0, rowH = 0, widest = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (v.getVisibility() == GONE) continue;
            // padding and the child's margins come off the width once: a badge wider than a row still fits inside it
            measureChildWithMargins(v, widthSpec, 0, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), 0);
            MarginLayoutParams p = (MarginLayoutParams) v.getLayoutParams();
            int w = v.getMeasuredWidth() + p.leftMargin + p.rightMargin, h = v.getMeasuredHeight() + p.topMargin + p.bottomMargin;
            if (bounded && x > 0 && x + w > max) { y += rowH; x = 0; rowH = 0; }
            x += w; rowH = Math.max(rowH, h); widest = Math.max(widest, x);
        }
        int width = bounded && MeasureSpec.getMode(widthSpec) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(widthSpec) : widest + getPaddingLeft() + getPaddingRight();
        setMeasuredDimension(width, resolveSize(y + rowH + getPaddingTop() + getPaddingBottom(), heightSpec));
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int max = r - l - getPaddingRight(), x = getPaddingLeft(), y = getPaddingTop(), rowH = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (v.getVisibility() == GONE) continue;
            MarginLayoutParams p = (MarginLayoutParams) v.getLayoutParams();
            int w = v.getMeasuredWidth() + p.leftMargin + p.rightMargin, h = v.getMeasuredHeight() + p.topMargin + p.bottomMargin;
            if (x > getPaddingLeft() && x + w > max) { y += rowH; x = getPaddingLeft(); rowH = 0; }
            v.layout(x + p.leftMargin, y + p.topMargin, x + p.leftMargin + v.getMeasuredWidth(), y + p.topMargin + v.getMeasuredHeight());
            x += w; rowH = Math.max(rowH, h);
        }
    }

    @Override protected LayoutParams generateDefaultLayoutParams() { return new MarginLayoutParams(-2, -2); }
    @Override public LayoutParams generateLayoutParams(android.util.AttributeSet attrs) { return new MarginLayoutParams(getContext(), attrs); }
    @Override protected LayoutParams generateLayoutParams(LayoutParams p) { return new MarginLayoutParams(p); }
    @Override protected boolean checkLayoutParams(LayoutParams p) { return p instanceof MarginLayoutParams; }
}
