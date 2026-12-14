package ru.electromontazh.lite;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/** Pen coordinates live on the sheet, independent of the current window or its orientation. */
final class InkPage {
    private static final class Stroke {
        final Path path=new Path();
        final float width;
        float[] points=new float[32];
        int length;
        Stroke(float width) { this.width=width; }
        void line(float x,float y) {
            if (length==0) path.moveTo(x,y);
            else {
                if (points[length-2]==x && points[length-1]==y) return;
                path.lineTo(x,y);
            }
            if (length==points.length) points=Arrays.copyOf(points,points.length*2);
            points[length++]=x;
            points[length++]=y;
        }
    }

    private final ArrayList<Stroke> strokes=new ArrayList<>();
    private float left,top,right=1,bottom=1;
    private float scale=1,dx,dy;
    private int width=1,height=1;
    boolean penSeen;

    boolean empty() { return strokes.isEmpty(); }
    void clear() { strokes.clear(); fit(width,height); }
    void undo() {
        if (!empty()) strokes.remove(strokes.size()-1);
        if (empty()) fit(width,height);
    }

    void fit(int w,int h) {
        width=Math.max(1,w);
        height=Math.max(1,h);
        if (empty()) { left=top=0; right=width; bottom=height; }
        scale=Math.min(width/(right-left),height/(bottom-top));
        dx=(width-(right-left)*scale)/2-left*scale;
        dy=(height-(bottom-top)*scale)/2-top*scale;
    }

    void start(float x,float y,float weight) {
        strokes.add(new Stroke(weight/scale));
        point(x,y);
    }

    void point(float x,float y) {
        if (empty()) return;
        float u=(Math.max(0,Math.min(width,x))-dx)/scale;
        float v=(Math.max(0,Math.min(height,y))-dy)/scale;
        strokes.get(strokes.size()-1).line(u,v);
        // A newly exposed margin is available for writing. Do not rescale during a stroke.
        left=Math.min(left,u); top=Math.min(top,v);
        right=Math.max(right,u); bottom=Math.max(bottom,v);
    }

    void draw(Canvas canvas,Paint pen) {
        int saved=canvas.save();
        canvas.translate(dx,dy);
        canvas.scale(scale,scale);
        drawStrokes(canvas,pen);
        canvas.restoreToCount(saved);
    }

    private void drawStrokes(Canvas canvas,Paint pen) {
        for (Stroke line:strokes) {
            pen.setStrokeWidth(line.width);
            if (line.length==2) canvas.drawPoint(line.points[0],line.points[1],pen);
            else canvas.drawPath(line.path,pen);
        }
    }

    /** Export the full paper, including strokes made before the window changed size. */
    byte[] png(Paint pen) {
        float w=right-left,h=bottom-top;
        float factor=Math.min(1,Math.min(4096/Math.max(w,h),(float)Math.sqrt(5_000_000d/(w*h))));
        Bitmap b=Bitmap.createBitmap(Math.max(1,(int)Math.ceil(w*factor)),Math.max(1,(int)Math.ceil(h*factor)),
                Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas=new Canvas(b);
            canvas.drawColor(Color.WHITE);
            canvas.scale(factor,factor);
            canvas.translate(-left,-top);
            drawStrokes(canvas,pen);
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            if (!b.compress(Bitmap.CompressFormat.PNG,100,out))
                throw new IllegalStateException("Could not create a note image.");
            return out.toByteArray();
        } finally { b.recycle(); }
    }

    byte[] encode() throws IOException {
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        try (DataOutputStream out=new DataOutputStream(new DeflaterOutputStream(data))) {
            out.writeBoolean(penSeen);
            out.writeFloat(left); out.writeFloat(top); out.writeFloat(right); out.writeFloat(bottom);
            out.writeInt(strokes.size());
            for (Stroke line:strokes) {
                out.writeFloat(line.width);
                out.writeInt(line.length);
                for (int i=0;i<line.length;i++) out.writeFloat(line.points[i]);
            }
        }
        return data.toByteArray();
    }

    static InkPage decode(byte[] data) throws IOException {
        InkPage page=new InkPage();
        try (DataInputStream in=new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(data)))) {
            page.penSeen=in.readBoolean();
            page.left=in.readFloat(); page.top=in.readFloat();
            page.right=in.readFloat(); page.bottom=in.readFloat();
            int strokes=in.readInt(),remaining=2_000_000;
            if (!(page.right>page.left && page.bottom>page.top) || strokes<0 || strokes>100_000)
                throw new IOException("Blackberries damaged.");
            for (int i=0;i<strokes;i++) {
                Stroke line=new Stroke(in.readFloat());
                int length=in.readInt();
                if (length<2 || length%2!=0 || length>remaining) throw new IOException("Blackberries damaged.");
                remaining-=length;
                for (int j=0;j<length;j+=2) line.line(in.readFloat(),in.readFloat());
                page.strokes.add(line);
            }
        }
        return page;
    }
}
