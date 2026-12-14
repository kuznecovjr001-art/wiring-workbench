package ru.electromontazh.lite;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Small progress charts of the cabinet's main screen, drawn on the canvas (no chart library): the ring of the stage in
 * work, the strip of the eight KD stages and the marks of today by hour. Colour is state only: steel = in work,
 * green = done, the signal-red frame = the current stage. Every number is also in words next to the chart.
 */
final class Charts {
    private Charts() {}

    /** Grows 0 → 1 once when shown; the system animation scale applies («remove animations» shows the end at once). */
    private static void grow(View v, float[] k) {
        ValueAnimator g = ValueAnimator.ofFloat(0f, 1f); g.setDuration(600);
        g.setInterpolator(new android.view.animation.DecelerateInterpolator(2f));
        g.addUpdateListener(x -> { k[0] = (float) x.getAnimatedValue(); v.invalidate(); });
        k[0] = MainActivity.motion() ? 0f : 1f;
        if (MainActivity.motion()) v.post(g::start);
    }

    /** Ring of {@code done} of {@code total} with the percentage in the middle. */
    static View ring(MainActivity a, int done, int total, String percent) {
        float d = a.getResources().getDisplayMetrics().density, f = total <= 0 ? 0 : Math.min(1f, (float) done / total);
        boolean full = total > 0 && done >= total;
        float[] k = {1f};
        Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
        for (Paint p : new Paint[]{track, arc}) { p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(9 * d); p.setStrokeCap(Paint.Cap.ROUND); }
        track.setColor(Theme.TRACK); arc.setColor(full ? Theme.OK : Theme.STEEL);
        text.setColor(full ? Theme.OK : Theme.INK); text.setTypeface(Theme.bold); text.setTextAlign(Paint.Align.CENTER); text.setTextSize(19 * d);
        RectF box = new RectF();
        View v = new View(a) {
            @Override protected void onDraw(Canvas c) {
                float s = Math.min(getWidth(), getHeight()), pad = 6 * d;
                box.set(pad, pad, s - pad, s - pad);
                c.drawArc(box, 0, 360, false, track);
                if (f > 0) c.drawArc(box, -90, 360 * f * k[0], false, arc);
                c.drawText(percent, s / 2, s / 2 - (text.descent() + text.ascent()) / 2, text);
            }
        };
        v.setContentDescription("Assembly progress " + percent);
        grow(v, k);
        return v;
    }

    /** Named stages keep a touch target and their exact counts at any font size. */
    static LinearLayout stages(MainActivity a,int[] done,int[] total,int current,java.util.function.IntConsumer open) {
        float width=(a.bodyWidth()-32)/Math.max(1f,a.getResources().getConfiguration().fontScale);
        int columns=width>=930?4:width>=646?3:width>=350?2:1;
        LinearLayout grid=a.col(), row=null;
        for (int i=0;i<done.length;i++) {
            if (i%columns==0) {
                row=a.row();
                LinearLayout.LayoutParams line=a.lp();
                if (i>0) line.topMargin=a.dp(8);
                grid.addView(row,line);
            }
            int stage=i+1;
            boolean ready=total[i]>0 && done[i]>=total[i], active=stage==current;
            String title=DeskScreen.stageTitle(a,stage);
            String count=total[i]==0?"No operations":done[i]+" of "+total[i];
            LinearLayout cell=a.col();
            cell.setPadding(a.dp(12),a.dp(10),a.dp(12),a.dp(10));
            cell.setMinimumHeight(a.dp(68));
            var background=a.outlined(ready?Theme.OK_BG:MainActivity.CARD,ready?Theme.OK_LINE:Theme.LINE,12);
            if (active) background.setStroke(a.dp(2),Theme.ACCENT);
            cell.setBackground(a.press(background,12));
            TextView name=a.text(title,15,ready?Theme.OK:Theme.INK,true);
            name.setGravity(Gravity.CENTER_VERTICAL);
            cell.addView(name,new LinearLayout.LayoutParams(-1,-2,1));
            String status=ready?"✓ Noted":active && done[i]==0?"Next":active?"Work":"";
            a.space(cell,4);
            cell.addView(a.text((status.isEmpty()?"":status+" · ")+count,13,ready?Theme.OK:Theme.SUB,false));
            if (total[i]>0) {
                a.space(cell,6);
                cell.addView(a.bar(done[i],total[i],ready?Theme.OK:active?Theme.ACCENT:Theme.STEEL),a.lp());
            }
            cell.setContentDescription("Stage "+title+", "+status+" "+count);
            cell.setFocusable(true);
            cell.setOnClickListener(v->open.accept(stage));
            MainActivity.tactile(cell);
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,-1,1);
            if (i%columns>0) params.leftMargin=a.dp(8);
            row.addView(cell,params);
        }
        return grid;
    }

    /** Marks of today per hour as bars (the current hour in ink); hour labels under every other bar. */
    static View hours(MainActivity a, int[] perHour, int firstHour) {
        float d = a.getResources().getDisplayMetrics().density;
        int max = 1; for (int n : perHour) max = Math.max(max, n);
        int top = max;
        float[] k = {1f};
        Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG), label = new Paint(Paint.ANTI_ALIAS_FLAG);
        label.setColor(Theme.HINT); label.setTypeface(Theme.mono); label.setTextSize(10 * d); label.setTextAlign(Paint.Align.CENTER);
        RectF r = new RectF();
        View v = new View(a) {
            @Override protected void onDraw(Canvas c) {
                int n = perHour.length; float gap = 5 * d, w = (getWidth() - gap * (n - 1)) / n, base = getHeight() - 14 * d;
                for (int i = 0; i < n; i++) {
                    float x = i * (w + gap), h = (base - 2 * d) * perHour[i] / top * k[0];
                    bar.setColor(i == n - 1 ? Theme.INK : Theme.STEEL); bar.setAlpha(i == n - 1 ? 255 : 150);
                    r.set(x, base - Math.max(h, perHour[i] > 0 ? 2 * d : 0), x + w, base); c.drawRoundRect(r, 3 * d, 3 * d, bar);
                    if (i % 2 == 0) c.drawText(String.format(java.util.Locale.ROOT, "%02d", (firstHour + i) % 24), x + w / 2, getHeight() - 2 * d, label);
                }
            }
        };
        StringBuilder sb = new StringBuilder("Hourmarks:");
        for (int i = 0; i < perHour.length; i++) if (perHour[i] > 0) sb.append(' ').append((firstHour + i) % 24).append(" a/ — ").append(perHour[i]).append(';');
        v.setContentDescription(sb.toString());
        grow(v, k);
        return v;
    }
}
