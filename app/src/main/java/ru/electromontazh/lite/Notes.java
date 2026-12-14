package ru.electromontazh.lite;

import android.app.Dialog;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import static ru.electromontazh.lite.MainActivity.*;

/**
 * Handwritten notes to an object of the cabinet: drawn with the stylus (or a finger) on white paper, kept as a PNG
 * in the photo folder, so a full backup carries them like inspection photos. A note never changes marks or data.
 */
final class Notes {
    private Notes() { }

    /** «Заметки» block of an object card: the newest notes first, a tap opens one, one large button writes a new one. */
    static void render(MainActivity a, String object) {
        long total=a.db.noteCount(a.cabinet,object);
        LinearLayout c=a.card(a.content);
        c.addView(a.text(total==0?"Notes":"Notes · "+total,15,INK,true));
        CabinetGuard target=new CabinetGuard(a);
        Runnable write=()->{ if (target.current(a)) open(a,object); };
        android.widget.Button b = a.button("Write a note by hand", write, false);
        int size=a.dp(MoreScreen.gloves(a)?64:56);
        b.setMinHeight(size); b.setMinimumHeight(size);
        LinearLayout.LayoutParams p=a.lp(); p.topMargin=a.dp(8); c.addView(b,p);
        if (total==0) return;
        LinearLayout page=a.col();
        c.addView(page,a.lp());
        String key=target.identity+"|"+object;
        if (!key.equals(a.inkList)) { a.inkList=key; a.inkOffset=0; }
        page(a,target,page,object,total,a.inkOffset>=total?0:a.inkOffset);
    }

    private static final int PAGE=8;

    /** Keep a bounded set of previews in memory on a cabinet with a long shift history. */
    private static void page(MainActivity a,CabinetGuard target,LinearLayout c,String object,long total,int start) {
        a.inkOffset=start;
        List<ContentValues> list=a.db.rows("object_notes","cabinet_id=? AND object=?",
                new String[]{""+a.cabinet,object},"id DESC",start+","+PAGE);
        c.removeAllViews();
        SimpleDateFormat t=new SimpleDateFormat("dd.MM.yyyy HH:mm",Locale.ROOT);
        if (total>PAGE) {
            a.label(c,"Notes "+(start+1)+"–"+(start+list.size())+" of "+total);
            LinearLayout nav=new ActionRow(a);
            if (start>0) a.rowButton(nav,"More new",()->{
                if (target.current(a)) page(a,target,c,object,total,start-PAGE);
            },false);
            if (start+PAGE<total) a.rowButton(nav,"Early",()->{
                if (target.current(a)) page(a,target,c,object,total,start+PAGE);
            },false);
            c.addView(nav,a.lp());
        }
        for (ContentValues n:list) {
            String when = t.format(new Date(n.getAsLong("at")));
            ImageView img = new ImageView(a);
            img.setAdjustViewBounds(true); img.setScaleType(ImageView.ScaleType.FIT_START);
            Bitmap image=decode(a,s(n,"photo"),Math.min(480,a.dp(200)));
            Runnable open=()->{ if (target.current(a)) show(a,n,when); };
            if (image==null) a.btn(c,"Handwritten note · image not available",open,false);
            else {
                img.setImageBitmap(image);
                img.setContentDescription("A handwritten note from "+when+". Press to open");
                img.setOnClickListener(v->open.run());
                LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,a.dp(120)); p.topMargin=a.dp(6);
                c.addView(img,p);
            }
            c.addView(a.text(when, 12, SUB, false));
        }
    }

    /** Full-screen paper; buttons are 56 dp so a stylus or a gloved finger hits them. */
    static void open(MainActivity a,String object) { InkEditor.open(a,object); }

    /** Used by a direct, synchronous import. The live editor guards its own save across rotations. */
    static long save(MainActivity a, String object, byte[] png) throws IOException {
        Photos.Stored s = Photos.store(new ByteArrayInputStream(png), a.photoDir());
        if (!"image/png".equals(s.mime)) throw new IOException("Note should be P/78");
        return a.db.addNote(a.cabinet, object, s.path);
    }

    private static void show(MainActivity a,ContentValues note,String when) {
        CabinetGuard target=new CabinetGuard(a);
        String expected=CabinetGuard.fingerprint(note);
        Dialog dialog=new Dialog(a,android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen);
        LinearLayout form=a.col(); form.setBackgroundColor(BG); form.setFitsSystemWindows(true);
        form.addView(a.text("  Note · "+s(note,"object")+" · "+when,15,INK,true),a.lp());
        Bitmap picture=decode(a,s(note,"photo"),Math.min(3072,Math.max(a.getResources().getDisplayMetrics().heightPixels,
                a.getResources().getDisplayMetrics().widthPixels)));
        if (picture==null) form.addView(a.text("Image missing or damaged. Check full backup.",
                16,WARN,true),new LinearLayout.LayoutParams(-1,0,1));
        else {
            ImageView image=new ImageView(a);
            image.setImageBitmap(picture); image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setContentDescription("Note from "+when);
            form.addView(image,new LinearLayout.LayoutParams(-1,0,1));
        }
        LinearLayout row=a.row(); row.setPadding(a.dp(8),a.dp(8),a.dp(8),a.dp(8));
        a.rowButton(row,"Remove Note",()->a.confirm("Remove Note?",
                "The note will disappear from the card. The installation marks will be retained.","Remove",()->{
                    if (!target.apply(a,()->{
                        CabinetGuard.sameRow(a.db,"object_notes",Db.id(note),a.cabinet,expected);
                        a.db.deleteNote(Db.id(note));
                    })) return;
                    dialog.dismiss();
                    a.render();
                }),false);
        a.rowButton(row,"Close",dialog::dismiss,true);
        form.addView(row,a.lp());
        dialog.setContentView(form);
        dialog.setOnDismissListener(d->{ if (a.noteViewer==dialog) a.noteViewer=null; });
        a.noteViewer=dialog;
        dialog.show();
    }

    private static Bitmap decode(MainActivity a,String path,int bound) {
        try { return PhotoAttachment.preview(a.photoDir(),path,bound); }
        catch (IOException | RuntimeException e) { return null; }
    }

    /** Keep one writing pointer. A resting palm must never complete, move or undo the pen stroke. */
    static final class Pad extends View {
        final InkPage page;
        private final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float density;
        private int pointer=-1;

        Pad(Context c) { this(c,new InkPage()); }
        Pad(Context c,InkPage page) {
            super(c);
            this.page=page;
            density=c.getResources().getDisplayMetrics().density;
            ink.setColor(Color.BLACK); ink.setStyle(Paint.Style.STROKE);
            ink.setStrokeCap(Paint.Cap.ROUND); ink.setStrokeJoin(Paint.Join.ROUND);
            setBackgroundColor(Color.WHITE);
        }

        boolean isEmpty() { return page.empty(); }
        void clear() { pointer=-1; page.clear(); invalidate(); }
        void undo() { pointer=-1; page.undo(); invalidate(); }

        @Override protected void onSizeChanged(int w,int h,int oldW,int oldH) { page.fit(w,h); }

        @Override public boolean onTouchEvent(MotionEvent event) {
            int action=event.getActionMasked();
            int index=event.getActionIndex();
            if (action==MotionEvent.ACTION_DOWN || action==MotionEvent.ACTION_POINTER_DOWN) {
                int tool=event.getToolType(index);
                boolean pen=tool==MotionEvent.TOOL_TYPE_STYLUS;
                if (!pen && page.penSeen && tool==MotionEvent.TOOL_TYPE_FINGER)
                    return action!=MotionEvent.ACTION_DOWN;
                if (action==MotionEvent.ACTION_POINTER_DOWN && pointer>=0) {
                    if (!pen || page.penSeen) return true;
                    page.undo(); // the palm arrived before the stylus
                }
                page.penSeen|=pen;
                pointer=event.getPointerId(index);
                page.start(event.getX(index),event.getY(index),
                        density*(pen?1.5f+2.5f*Math.min(1f,event.getPressure(index)):3f));
                if (getParent()!=null) getParent().requestDisallowInterceptTouchEvent(true);
            } else if (action==MotionEvent.ACTION_CANCEL) {
                if (pointer>=0) page.undo();
                pointer=-1;
            } else {
                if (pointer<0) return false;
                int active=event.findPointerIndex(pointer);
                if (active<0) return false;
                if (action==MotionEvent.ACTION_POINTER_UP && index!=active) return true;
                for (int h=0;h<event.getHistorySize();h++)
                    page.point(event.getHistoricalX(active,h),event.getHistoricalY(active,h));
                page.point(event.getX(active),event.getY(active));
                if (action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_POINTER_UP) pointer=-1;
            }
            invalidate();
            return true;
        }

        @Override protected void onDraw(Canvas c) { super.onDraw(c); page.draw(c,ink); }
        byte[] png() { return page.png(ink); }
    }
}
