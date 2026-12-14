package ru.electromontazh.lite;

import android.app.AlertDialog;
import android.content.ContentValues;
import android.os.Bundle;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/** One opening of the model finder. The worker receives a snapshot and cannot write marks or change the camera. */
final class TwinFinder {
    static final String SAVED="cabinetFinder";
    private static final String[][] FILTERS={{"all","All"},{"left","Remaining"},{"notes","Notes"}};
    private final MainActivity a;
    private final long cabinet;
    private final CabinetGuard origin;
    private final CabinetSceneManifest scene;
    private final Function<String,List<CabinetTree.Row>> search;
    private final Consumer<CabinetTree.Row> pick;
    private final AlertDialog dialog;
    private final LinearLayout filters,rows;
    private final ScrollView scroll;
    private final EditText field;
    private final Runnable update=this::refresh;
    private Thread worker;
    private List<TwinWork.Target> targets;
    private String query="",mode="all";
    private boolean failed;

    TwinFinder(MainActivity a,CabinetSceneManifest scene,Function<String,List<CabinetTree.Row>> search,
               Consumer<CabinetTree.Row> pick) {
        this.a=a;
        cabinet=a.cabinet;
        origin=new CabinetGuard(a);
        this.scene=scene;
        this.search=search;
        this.pick=pick;
        LinearLayout form=a.col();
        filters=a.col();
        rows=a.col();
        form.setPadding(a.dp(14),a.dp(8),a.dp(14),a.dp(4));
        field=WiresScreen.searchField(a,"Symbol or name","",q->query=q,update);
        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(256)});
        boolean tight=a.shortWindow() || a.narrowText() || a.windowDp(false)<680;
        field.setContentDescription("Find 3D symbol or name");
        if (tight) {
            LinearLayout input=a.row();
            input.addView(field,a.weight());
            android.widget.Button close=a.button("×",this::close,false);
            close.setContentDescription("Close Search");
            close.setPadding(0,0,0,0);
            close.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,24);
            int size=a.dp(MoreScreen.gloves(a)?56:48);
            LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(size,size);
            cp.leftMargin=a.dp(6);
            input.addView(close,cp);
            form.addView(input,a.lp());
        } else form.addView(field,a.lp());
        a.space(form,6);
        form.addView(filters,a.lp());
        form.addView(rows,a.lp());
        scroll=a.bounded(form,Math.round(a.windowDp(false)*(tight?.85f:.68f)));
        AlertDialog.Builder builder=new AlertDialog.Builder(a).setView(scroll);
        if (!tight) builder.setTitle("Find in 3D").setNegativeButton("Close",null);
        dialog=builder.create();
        dialog.setOnDismissListener(ignored->detach());
    }

    private void detach() {
        a.handler.removeCallbacks(update);
        if (a.pendingSearch==update) a.pendingSearch=null;
        if (worker!=null) worker.interrupt();
        if (a.finder==this) a.finder=null;
    }

    void close() {
        detach();
        dialog.dismiss();
    }

    void save(Bundle saved) {
        if (active()) saved.putBundle(SAVED,selection());
    }

    private Bundle selection() {
        Bundle state=new Bundle();
        state.putString("instance",Db.s(a.db.one("cabinets",cabinet),"instance_uuid"));
        state.putLong("cabinet",cabinet);
        state.putString("model",scene.identity());
        state.putString("mode",mode);
        state.putString("query",field.getText().toString());
        state.putInt("cursor",field.getSelectionEnd());
        return state;
    }

    static boolean sameModel(MainActivity a,CabinetSceneManifest scene,Bundle state) {
        return state.getLong("cabinet",-2)==a.cabinet && scene.identity().equals(state.getString("model"))
                && Db.s(a.db.one("cabinets",a.cabinet),"instance_uuid").equals(state.getString("instance",""));
    }

    void show(Bundle restored) {
        if (restored!=null) {
            if (!sameModel(a,scene,restored)) return;
            mode=restored.getString("mode","all");
            field.setText(restored.getString("query",""));
            int cursor=restored.getInt("cursor",field.length());
            field.setSelection(Math.max(0,Math.min(cursor,field.length())));
            a.handler.removeCallbacks(update);
        }
        if (a.finder!=null) a.finder.close();
        a.finder=this;
        a.sheet(dialog);
        filterButtons();
        refresh();
        field.requestFocus();
        if (dialog.getWindow()!=null) dialog.getWindow().setSoftInputMode(
                (!"all".equals(mode) || a.narrowText() || a.shortWindow() ? WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                        : WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
                        | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    }

    private void filterButtons() {
        filters.removeAllViews();
        if (cabinet<0) return;
        filters.addView(a.chips(FILTERS,mode,next->{
            mode=next;
            if (!"all".equals(next)) {
                InputMethodManager keyboard=a.getSystemService(InputMethodManager.class);
                if (keyboard!=null) keyboard.hideSoftInputFromWindow(field.getWindowToken(),0);
            }
            filterButtons();
            refresh();
        }),a.lp());
    }

    private boolean active() {
        return a.finder==this && dialog.isShowing() && !a.isFinishing() && !a.isDestroyed() && a.cabinet==cabinet;
    }

    private void startIndex() {
        if (worker!=null) return;
        List<String[]> mapping=new ArrayList<>(CabinetScreen.objectNodes(a));
        List<ContentValues> assemblies=a.db.allNodes(cabinet), wires=a.db.wires(cabinet);
        java.util.Set<Long> reports=a.db.wiresWithOpenRemarks(cabinet);
        worker=new Thread(()->{
            try {
                List<TwinWork.Target> result=TwinWork.targets(scene,mapping,assemblies,wires,reports);
                if (!Thread.currentThread().isInterrupted()) a.handler.post(()->{
                    targets=result;
                    refresh();
                });
            } catch (RuntimeException error) {
                a.handler.post(()->{ failed=true; refresh(); });
            }
        },"cabinet3d-work");
        worker.start();
    }

    private void refresh() {
        if (!active()) return;
        rows.removeAllViews();
        scroll.scrollTo(0,0);
        if ("all".equals(mode)) {
            List<CabinetTree.Row> hits=search.apply(query);
            if (hits.isEmpty()) a.label(rows,query.trim().isEmpty()
                    ? "Enter the instrument designation or part of the name."
                    : "No match. Check the mark or cut the request.");
            for (CabinetTree.Row row:hits) if (!row.nodes.isEmpty()) add(row);
            return;
        }
        if (targets==null) {
            a.label(rows,failed ? "Could not read the marks. Open the list of controls."
                    : "Reading the marks of this cabinet…");
            if (!failed) startIndex();
            return;
        }
        boolean notes="notes".equals(mode);
        String q=Wiring.normPos(query);
        List<CabinetTree.Row> matches=new ArrayList<>();
        for (TwinWork.Target target:targets) {
            TwinWork w=target.work;
            if ((notes ? w.notes : w.left)==0 || !Wiring.upper(target.code).contains(q)) continue;
            String label=target.code+" · still "+w.left+" of "+w.total;
            if (w.notes>0) label+="\nComments wires · "+w.notes;
            if (target.check) label+=" · verification required";
            CabinetTree.Row row=new CabinetTree.Row("obj:"+target.code,label);
            row.nodes.add(target.node);
            matches.add(row);
        }
        if (matches.size()>1) {
            CabinetTree.Row group=new CabinetTree.Row("workGroup","Show Together · "+matches.size());
            for (CabinetTree.Row match:matches) group.nodes.addAll(match.nodes);
            if (group.nodes.stream().noneMatch(n->n.contains(","))) add(group);
        }
        for (CabinetTree.Row row:matches) add(row);
        if (matches.isEmpty()) a.label(rows,"No instruments for this filter.");
        a.label(rows,"Only the instruments with a single reference to the model are shown here. All lines are available in the unset.");
    }

    private void add(CabinetTree.Row row) {
        String renderedQuery=query, renderedMode=mode;
        boolean group="workGroup".equals(row.key);
        a.btn(rows,row.label,()->{
            if (!active()) return;
            if (!origin.current(a)) { dialog.dismiss(); a.toast("Open the model of this cabinet again."); return; }
            if (!renderedQuery.equals(query) || !renderedMode.equals(mode)) { refresh(); return; }
            a.view3d.groupSearch=group?selection():null;
            dialog.dismiss();
            pick.accept(row);
        },group);
    }
}
