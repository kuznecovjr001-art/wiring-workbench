package ru.electromontazh.lite;

import android.app.Dialog;
import android.content.ContentValues;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

/** A draft belongs to a particular cabinet and object until its author explicitly saves it. */
final class InkEditor {
    private static final String STATE="noteDraft";
    private static final int INLINE=96*1024;
    private final MainActivity a;
    private final CabinetGuard target;
    private final String object,expected;
    private final Dialog dialog;
    private final Notes.Pad pad;
    private File cache;

    private static String version(MainActivity a,String object) {
        long id=a.db.findNode(a.cabinet,object);
        ContentValues node=id<0?null:a.db.one("assemblies",id);
        return CabinetGuard.fingerprint(node)+"|"+a.db.objectLabel(a.cabinet,object);
    }

    static void open(MainActivity a,String object) {
        if (a.inkEditor==null) new InkEditor(a,object,new InkPage(),null);
    }

    private InkEditor(MainActivity a,String object,InkPage page,File cache) {
        this.a=a;
        this.object=object;
        this.cache=cache;
        target=new CabinetGuard(a);
        expected=version(a,object);
        dialog=new Dialog(a,android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen) {
            @Override public void onBackPressed() { cancelDraft(); }
        };
        dialog.setCanceledOnTouchOutside(false);
        LinearLayout form=a.col();
        form.setFitsSystemWindows(true);
        form.setBackgroundColor(MainActivity.BG);
        LinearLayout top=a.row();
        top.setPadding(a.dp(6),a.dp(4),a.dp(8),a.dp(4));
        top.addView(a.icon(R.drawable.ic_back,"Cancel",v->cancelDraft()),new LinearLayout.LayoutParams(a.dp(48),a.dp(48)));
        top.addView(a.text("  Note · "+object,17,MainActivity.INK,true),a.weight());
        form.addView(top,a.lp());
        pad=new Notes.Pad(a,page);
        pad.setContentDescription("Note sheet "+object+". Write with a stylus or a finger");
        form.addView(pad,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout actions=a.row();
        actions.setPadding(a.dp(8),a.dp(6),a.dp(8),a.dp(6));
        int size=a.dp(MoreScreen.gloves(a)?64:56);
        actions.addView(a.icon(R.drawable.ic_undo,"Last touch · cancel",v->pad.undo()),
                new LinearLayout.LayoutParams(size,size));
        Button clear=a.button("Clear",()->{
            if (!pad.isEmpty()) a.confirm("Clear Sheet?","All the barbs of this note will be removed.","Clear",pad::clear);
        },false);
        a.rowButton(actions,clear);
        a.rowButton(actions,a.button("Save",this::save,true));
        form.addView(actions,a.lp());
        dialog.setContentView(form);
        dialog.setOnDismissListener(d->{
            if (a.inkEditor==this) a.inkEditor=null;
            removeCache();
        });
        a.inkEditor=this;
        dialog.show();
    }

    private void cancelDraft() {
        if (pad.isEmpty()) dialog.dismiss();
        else a.confirm("Close without saving?","The striches will not be added to the entry "+object+".",
                "Do not save",dialog::dismiss);
    }

    private void save() {
        if (a.inkEditor!=this || !dialog.isShowing()) return;
        if (pad.isEmpty()) { a.toast("The sheet is empty."); return; }
        if (!target.current(a)) { a.toast("Another cabinet was selected."); return; }
        try {
            Photos.Stored file=Photos.store(new ByteArrayInputStream(pad.png()),a.photoDir());
            if (!target.apply(a,()->{
                if (!expected.equals(version(a,object)))
                    throw new IllegalStateException("Position changed. Note not recorded.");
                a.db.addNote(a.cabinet,object,file.path);
            })) return;
            dialog.dismiss();
            a.inkOffset=0;
            a.render();
        } catch (IOException | IllegalStateException e) { a.alert("Note not saved",e.getMessage()); }
    }

    private void removeCache() {
        if (cache!=null && cache.isFile() && !cache.delete()) cache.deleteOnExit();
        cache=null;
    }

    // Retained data has no references to the activity, dialog, views or database.
    static final class Draft {
        final String identity,object,version;
        final InkPage page;
        final File cache;
        Draft(InkEditor editor) {
            identity=editor.target.identity; object=editor.object; version=editor.expected;
            page=editor.pad.page; cache=editor.cache;
        }
    }

    void saveState(Bundle out) {
        if (!dialog.isShowing()) return;
        Bundle d=new Bundle();
        d.putString("identity",target.identity);
        d.putString("object",object);
        d.putString("version",expected);
        try {
            byte[] data=pad.page.encode();
            if (data.length<=INLINE) {
                d.putByteArray("ink",data);
                removeCache();
            } else {
                // Keep a large drawing out of the system's activity-state transaction.
                File next=File.createTempFile("ink-",".draft",a.getCacheDir());
                Files.write(next.toPath(),data);
                removeCache();
                cache=next;
                d.putString("file",next.getName());
            }
            out.putBundle(STATE,d);
        } catch (IOException e) { a.toast("Not enough room for a draft note."); }
    }

    static void restore(MainActivity a,Bundle state) {
        if (a.cabinet<0) return;
        if (a.getLastNonConfigurationInstance() instanceof Draft d) {
            if (d.identity.equals(a.shownCabinetIdentity) && d.version.equals(version(a,d.object)))
                new InkEditor(a,d.object,d.page,d.cache);
            return;
        }
        Bundle d=state==null?null:state.getBundle(STATE);
        if (d==null || !d.getString("identity","").equals(a.shownCabinetIdentity)) return;
        String object=d.getString("object","");
        if (object.isEmpty() || !version(a,object).equals(d.getString("version"))) return;
        try {
            byte[] data=d.getByteArray("ink");
            File cache=null;
            if (data==null) {
                String name=d.getString("file","");
                if (!name.matches("ink-[a-zA-Z0-9-]+[.]draft")) return;
                cache=new File(a.getCacheDir(),name);
                if (cache.length()>12*1024*1024) throw new IOException("Too big a draft.");
                data=Files.readAllBytes(cache.toPath());
            }
            new InkEditor(a,object,InkPage.decode(data),cache);
        } catch (IOException e) { a.toast("Could not return the draft. Saved notes have not changed."); }
    }

    void close() {
        dialog.setOnDismissListener(null);
        dialog.dismiss();
        if (a.isFinishing()) removeCache();
        a.inkEditor=null;
    }
}
