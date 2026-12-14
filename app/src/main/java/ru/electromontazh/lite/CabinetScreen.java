package ru.electromontazh.lite;

import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.os.Build;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static ru.electromontazh.lite.MainActivity.*;

/**
 * The cabinet as one model and the app as its navigator: every object card, the «Карта» tab and the full screen look
 * at the same whole-cabinet scene (TEST_PREVIEW from the factory STEP). The operator flies to a part, sees it in place
 * with only what physically surrounds it, hides or isolates parts, reads the part's name from the specification and
 * jumps to its card. Positions are as exported from STEP and not verified; the screen says so and never writes data.
 */
final class CabinetScreen {
    static final String PAGE = "cabinet3d";
    /** Key of the whole-cabinet model in the shared viewer slot of MainActivity (connectors use their code). */
    static final String CODE = "CABINET";
    /** Studio background of the model: light paper in the light theme, graphite in the dark one. */
    static int background() { return Theme.dark ? 0xFF3A3F45 : 0xFFE6EAEE; }
    private static final String[][] VIEWS = {{"front", "Door side"}, {"rear", "Rear"}, {"top", "Top"}, {"iso", "Isometric"}};
    /** «Выровнять вид по плоскости» of the long-press menu: every face of the cabinet and the three-quarter view. */
    static final String[][] PLANES = {{"front", "Door side"}, {"rear", "Rear"}, {"top", "Top"}, {"bottom", "Down"}, {"left", "Left"}, {"right", "Right"}, {"iso", "Isometric"}};
    /** «Разрез»: the view to align and cut along — the front plane, a horizontal one, a side one. */
    static final String[][] SECTIONS = {{"front", "Along the front (door view))"}, {"top", "Horizontal (upper view))"}, {"left", "Side (left view))"}};
    private CabinetScreen() {}

    static void open(MainActivity a) { wholeCabinet(a); a.push(PAGE); }

    /** Stages whose parts the installed model has («Состав модели»), for «Этап в 3D»; empty without a model. */
    static List<Integer> stagesInModel(MainActivity a) {
        if (!CabinetModelRepository.installed(a)) return Collections.emptyList();
        try { return tree(a, CabinetModelRepository.scene(a)).stages(); } catch (UdxModelRepository.Missing e) { return Collections.emptyList(); }
    }

    /** The «3D-модель» tab: the whole cabinet as the fitter left it, never the object of the last card. */
    static void wholeCabinet(MainActivity a) {
        if (a.view3d.card) {
            if (a.model3d!=null && CODE.equals(a.model3dCode)) a.model3d.section(false);
            a.view3d.selected=a.view3d.wholeSelected;
            a.view3d.treeChoice=a.view3d.wholeTreeChoice;
            a.view3d.cardFor="";
            a.view3d.reframe=true;
        }
        a.view3d.card = false; a.view3d.alone = false; a.view3d.isolated = ""; a.view3d.focus = ""; a.view3d.cardWhole = false;
    }

    // ------------------------------------------------------------------ the model page and the full screen

    static void render(MainActivity a) {
        // tablet: the model stands still on the left and fills the height; title, controls and «Состав модели» scroll
        // in their own column on the right (owner 23.10.2026). Phone: one under the other in the page.
        float font=a.getResources().getConfiguration().fontScale;
        boolean large=font>1.3f || a.bodyWidth()<365 || a.shortWindow();
        boolean landscape=a.landscapeTabs() && a.bodyWidth()>=575;
        boolean wide = landscape || (a.rail() && a.bodyWidth()>=760);
        LinearLayout box = a.col();
        if (wide) {
            LinearLayout split = a.row(); split.setGravity(Gravity.TOP);
            android.widget.ScrollView right = new android.widget.ScrollView(a); right.setTag(a.scroller.getTag());
            LinearLayout side = a.col(); side.setPadding(a.dp(12), a.dp(14), a.dp(16), a.dp(28)); right.addView(side);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, -1, large?1.18f:1.6f); bp.setMargins(a.dp(16), a.dp(14), a.dp(4), a.dp(14));
            split.addView(box, bp); split.addView(right, new LinearLayout.LayoutParams(0, -1, 1f));
            int at = a.root.indexOfChild(a.scroller); a.root.removeView(a.scroller); a.root.addView(split, at, new LinearLayout.LayoutParams(-1, 0, 1));
            a.scroller = right; a.content = side;
        }
        String warning="Locate cabinet parts in 3D.";
        if (large) a.content.addView(a.text("Cabinet 3D model",14,INK,true));
        else a.title(a.content,"Cabinet 3D model");
        a.content.addView(a.text(large?"Use source drawings for installation and contact assignments.":warning+" Use source drawings for installation and contact assignments.",
                13,WARN,false));
        a.space(a.content,8);
        CabinetSceneManifest m = scene(a);
        // the «3D-модель» tab opens here; the 2D layout is one tap away, also when the model cannot be shown
        if (m == null) {
            box.setVisibility(android.view.View.GONE);
            a.btn(a.content,"2D layout ›",()->a.push("map"),false);
            if (large) a.content.addView(a.text(warning,13,WARN,false));
            return;
        }
        tree(a,m);
        validateGroup(a,m);
        UdxModelViewer v=viewer(a,m,box);
        if (a.savedFinder!=null) findInModel(a,m,a.savedFinder);
        LinearLayout actions=new ActionRow(a);
        actions.setTag("cabinet3d-shortcuts");
        a.rowButton(actions,"Find in 3D",()->findInModel(a,m,null),false);
        if (v!=null) a.rowButton(actions,"Full screen",()->{ a.view3d.fullFromCard=false; a.view3d.full=true; a.render(); },false);
        a.content.addView(actions,a.lp());
        a.space(a.content,8);
        if (large && wide) a.content.addView(a.text(warning,13,WARN,false));
        if (!wide) {
            int height=v==null?-2:a.dp(Math.max(245,Math.min(560,Math.round(a.windowDp(false)*.5f))));
            box.setTag("cabinet3d-viewport");
            a.content.addView(box,new LinearLayout.LayoutParams(-1,height));
            a.space(a.content,8);
        }
        LinearLayout info = a.col();
        info.setTag("cabinet3d-details");
        if (v != null) {
            visibility(a, v, m);
            focus(a, v, m);
            glass(a,v,m,box,landscape ? a.content : null);
            stageViews(a, v, m, a.content);
            listen(a, v, m, info);
        }
        a.space(a.content, 6);
        a.content.addView(info);
        select(a, v, m, info);
        a.scroller.addOnLayoutChangeListener((view,l,t,r,b,oldL,oldT,oldR,oldB)->{
            // The search keyboard may still occupy half the window when the result first appears.
            if (oldB>oldT && b-t>oldB-oldT && a.scroller==view) revealSelection(a);
        });
        if (large && !wide) a.content.addView(a.text(warning,13,WARN,false));
        if (v!=null) explodeControl(a,v,m,a.content);
        a.btn(a.content, "2D layout ›", () -> a.push("map"), false);
        if (v != null) {
            a.caption(a.content, "Model tree");
            LinearLayout composition = a.col(); a.content.addView(composition, a.lp());
            fillTree(a, v, m, composition, info);
        }
    }

    /** The model alone on the screen, system bars hidden; part info, model control and the way out float at the bottom. */
    static void renderFull(MainActivity a) {
        CabinetSceneManifest m;
        try { m = CabinetModelRepository.scene(a); }
        catch (UdxModelRepository.Missing e) { a.view3d.full = false; unpackBundled(a); a.render(); return; }
        tree(a,m);
        if (!a.view3d.full) { a.render(); return; }
        boolean side=!a.view3d.barFolded && a.windowDp(true)>=700 && a.windowDp(true)>a.windowDp(false);
        LinearLayout f=side ? a.row() : a.col();
        f.setBackgroundColor(background());
        LinearLayout box=a.col();
        f.addView(box,side ? new LinearLayout.LayoutParams(0,-1,1) : new LinearLayout.LayoutParams(-1,0,1));
        validateGroup(a,m);
        UdxModelViewer v=viewer(a,m,box);
        if (a.savedFinder!=null) findInModel(a,m,a.savedFinder);
        if (v!=null) glass(a,v,m,box,null);
        LinearLayout bar = a.col();
        bar.setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(8));
        bar.setBackground(glassPlate(a, 18));
        LinearLayout info = a.col(), body = a.col();
        a.btn(body,"Find in 3D",()->findInModel(a,m,null),false);
        body.addView(info,a.lp());
        if (v != null) {
            visibility(a, v, m);
            focus(a, v, m);
            explodeControl(a, v, m, body);
            listen(a, v, m, info);
        }
        select(a, v, m, info);
        if (side) {
            android.widget.ScrollView panel=new android.widget.ScrollView(a);
            panel.addView(body);
            bar.addView(panel,new LinearLayout.LayoutParams(-1,0,1));
        } else if (!a.view3d.barFolded) {
            bar.addView(a.bounded(body,Math.round(a.windowDp(false)*.35f)),a.lp());
        }
        LinearLayout r = a.row();
        boolean tight=a.narrowText() || a.getResources().getConfiguration().fontScale>1.35f;
        android.widget.Button fold=a.button(a.view3d.barFolded?(tight?"Panel":"The panel,"):(tight?"Cut":"Flip"),()->{},false);
        fold.setOnClickListener(x -> {
            a.view3d.barFolded = !a.view3d.barFolded;
            a.render();
        });
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(0, -2, 1); fp.rightMargin = a.dp(6);
        r.addView(fold, fp);
        android.widget.Button exit = a.button(side || a.narrowText() || a.shortWindow() ? "Quit" : "Quit the whole screen", () -> exitFull(a), false);
        if (tight) for (android.widget.Button b:new android.widget.Button[]{fold,exit}) {
            b.setPadding(a.dp(4),a.dp(4),a.dp(4),a.dp(4));
            b.setTextSize(14);
        }
        exit.setContentDescription("Quit the whole screen");
        a.rowButton(r, exit);
        bar.addView(r, a.lp());
        LinearLayout.LayoutParams bp=side
                ? new LinearLayout.LayoutParams(a.dp(Math.max(280,Math.min(tight?464:364,Math.round(a.windowDp(true)*(tight?.43f:.33f))))),-1)
                : new LinearLayout.LayoutParams(-1,-2);
        bp.setMargins(a.dp(8),0,a.dp(8),a.dp(8));
        f.addView(bar,bp);
        a.root.addView(f, new LinearLayout.LayoutParams(-1, -1));
        systemBars(a, false);
        if (a.savedComposition!=null && a.composition==null && (v!=null || !a.model3dShown))
            compositionSheet(a,v,m);
    }

    static void exitFull(MainActivity a) {
        a.savedComposition=null;
        boolean back=a.view3d.fullFromCard;
        a.view3d.fullFromCard=a.view3d.full=false;
        systemBars(a,true);
        if (back && !a.navigation.isEmpty()) a.back();
        else a.render();
    }

    private static void systemBars(MainActivity a, boolean show) {
        if (Build.VERSION.SDK_INT >= 30) {
            android.view.WindowInsetsController c = a.getWindow().getInsetsController();
            if (c == null) return;
            if (show) c.show(android.view.WindowInsets.Type.systemBars());
            else { c.hide(android.view.WindowInsets.Type.systemBars()); c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE); }
        } else {
            a.getWindow().getDecorView().setSystemUiVisibility(show ? 0 : android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | android.view.View.SYSTEM_UI_FLAG_FULLSCREEN | android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);
        }
    }

    /** Coming from an object card: fly to that object and keep it isolated with its surroundings. */
    private static void focus(MainActivity a, UdxModelViewer v, CabinetSceneManifest m) {
        // a redraw (rotation) builds the page again: an isolated part keeps the camera on it, not on the whole cabinet (Codex, stage 6)
        // only then: on every other redraw (hiding another part) the camera stays where the fitter left it
        boolean fresh = a.view3d.newViewer || a.view3d.reframe; a.view3d.newViewer = false; a.view3d.reframe=false;
        if (a.view3d.focus.isEmpty()) {
            if (fresh) {
                Set<String> isolated=split(a.view3d.isolated);
                double[] d=direction(a.view3d.direction(),m.frontYaw());
                if (!isolated.isEmpty()) v.frame(isolated,false,d[0],d[1]);
                else if (m.selectOf(a.view3d.selected)!=null && !tree(a,m).hidden(effectiveHidden(a,m),a.view3d.selected))
                    v.frame(Collections.singletonList(a.view3d.selected),false,d[0],d[1]);
                else {
                    List<String> nodes=visibleChoice(a,m,chosen(a,m,false));
                    v.frame(nodes.isEmpty()?null:nodes,false,d[0],d[1]);
                }
            }
            return;
        }
        if (a.view3d.focus.startsWith("stage:")) {
            // opened from a stage of «Сборка»: the camera goes to what that stage installs
            List<String> lit = tree(a, m).stageNodes(a.view3d.stage);
            if (!lit.isEmpty()) { double[] d = direction("iso", m.frontYaw()); v.frame(lit, true, d[0], d[1]); }
            a.view3d.focus = "";
            return;
        }
        List<String> nodes = cardNodes(a, m, a.view3d.focus);
        if (!nodes.isEmpty()) {
            // one object in front of the fitter: no glow, face on; an assembly unit alone, without its neighbours
            a.view3d.alone = unitSuffix(a, a.view3d.focus) != null;
            a.view3d.setHidden(join(tree(a,m).show(hiddenParts(a,m),nodes)));
            a.view3d.isolated = join(nodes); visibility(a, v, m); v.clearHighlight();
            a.view3d.direction("front");
            double[] d = direction("front", m.frontYaw());
            v.frame(nodes, true, d[0], d[1]);
        }
        a.view3d.focus = "";
    }

    /**
     * The card shows its assembly unit alone while what is isolated is that unit or a part of it: hiding the door of the
     * frame keeps the frame alone instead of falling back to the whole cabinet (owner 25.10.2026).
     */
    static boolean aloneUnit(boolean unit, boolean whole, java.util.Collection<String> isolated, List<String> nodes) {
        return unit && !whole && !isolated.isEmpty() && nodes.containsAll(isolated);
    }

    /**
     * «Показать объект» always starts the same way, whatever the model looked like before: assembled, no section,
     * isolation left to the caller. A leftover explode was the «broken view»: neighbours and the camera follow the
     * assembled boxes while the parts stood exploded elsewhere. The card mode keeps its own state: what the fitter hid
     * in the whole cabinet, the stage view and the explode stay for the «3D-модель» tab (audit 25.10.2026).
     */
    static void startObject(MainActivity a) {
        stopAnimation(a);
        a.view3d.groupSearch=null;
        a.view3d.beginCard();
        a.view3d.focus="";
        a.view3d.selected="";
        a.view3d.isolated="";
        a.view3d.alone=false;
        a.view3d.treeChoice="";
        if (a.model3d != null && CODE.equals(a.model3dCode)) { a.model3d.assemble(); a.model3d.section(false); }
    }

    /** Translucent graphite / white plate with a light edge: controls float over the model without hiding it. */
    static android.graphics.drawable.GradientDrawable glassPlate(MainActivity a, int radius) {
        android.graphics.drawable.GradientDrawable g = a.shape(Theme.GLASS, radius); g.setStroke(Math.max(1, a.dp(1)), Theme.GLASS_EDGE); return g;
    }

    /** A glass strip that scrolls sideways when its buttons do not fit. */
    private static android.widget.HorizontalScrollView strip(MainActivity a, LinearLayout content, String name) {
        android.widget.HorizontalScrollView h = new android.widget.HorizontalScrollView(a);
        h.setHorizontalScrollBarEnabled(false); h.setFillViewport(false); h.setBackground(glassPlate(a, 16));
        content.setPadding(a.dp(6), a.dp(6), a.dp(2), a.dp(6)); h.addView(content); h.setContentDescription(name);
        return h;
    }

    /** Each camera choice follows the system font and keeps a glove-sized touch area. */
    private static void pill(MainActivity a, LinearLayout strip, String text, Runnable run) {
        android.widget.Button b = a.button(text, run, false); b.setTextSize(14); b.setPadding(a.dp(14), 0, a.dp(14), 0);
        int height=a.dp(MoreScreen.gloves(a)?56:48);
        b.setMinHeight(height); b.setMinimumHeight(height);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,-2); p.rightMargin=a.dp(4);
        strip.addView(b,p);
    }

    /** Hint of the gestures, once per launch; it fades after a few seconds. */
    private static boolean hinted;

    /**
     * The model with its controls floating on glass (owner 24.10.2026) instead of a column of buttons under it: views
     * and «На весь экран» along the bottom (in the full screen: along the top, the part panel takes the bottom), stages
     * of the assembly along the top, and a short gesture hint.
     */
    private static void glass(MainActivity a,UdxModelViewer v,CabinetSceneManifest m,LinearLayout box,LinearLayout side) {
        box.removeView(v.surface);
        int gap=a.dp(6);
        box.setBackgroundColor(background());
        FrameLayout f=new FrameLayout(a);
        f.addView(v.surface,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout controls=side==null ? box : side;
        android.widget.HorizontalScrollView stages=a.view3d.full ? null : stageChips(a,v,m);
        if (stages!=null) {
            stages.setBackground(glassPlate(a,16));
            stages.setPadding(gap,gap,a.dp(2),gap);
            controls.addView(stages,new LinearLayout.LayoutParams(-1,-2));
        }
        // Give the viewer its actual visible bounds. A strip drawn over a fitted view hides the bottom rail.
        if (!a.view3d.full) box.addView(f,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout tools=a.row();
        for (String[] o:VIEWS) pill(a,tools,o[1],()->{ a.view3d.direction(o[0]); look(v,m,o[0]); });
        LinearLayout.LayoutParams views=new LinearLayout.LayoutParams(-2,-2);
        views.gravity=Gravity.CENTER_HORIZONTAL;
        controls.addView(strip(a,tools,"Types of model"),views);
        if (a.view3d.full) box.addView(f,new LinearLayout.LayoutParams(-1,0,1));
        if (hinted) return;
        hinted = true;
        android.widget.TextView hint = a.text("One finger — rotate · two — scale · retention — menu of details", 13, Theme.INK, false);
        hint.setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(8)); hint.setBackground(glassPlate(a, 12));
        FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START); hp.setMargins(gap, gap, gap, 0);
        f.addView(hint, hp);
        hint.animate().alpha(0f).setStartDelay(4000).setDuration(300).withEndAction(() -> hint.setVisibility(android.view.View.GONE)).start();
    }

    // ------------------------------------------------------------------ what is on screen

    /** Explicit isolation keeps just the selection. Object cards can add its row or nearby objects. */
    static void visibility(MainActivity a, UdxModelViewer v, CabinetSceneManifest m) {
        Set<String> hidden = hiddenParts(a, m);
        Set<String> visible=isolation(a,v,m,hidden);
        if (visible.isEmpty()) v.showAll(); else v.showOnly(visible);
        if (!hidden.isEmpty()) v.setTreesVisible(hidden,false);
    }

    /** Resolve the same set of subtrees for the renderer and for the checkboxes in the component list. */
    private static Set<String> isolation(MainActivity a,UdxModelViewer v,CabinetSceneManifest m,Set<String> hidden) {
        if (a.view3d.isolated.isEmpty()) return Collections.emptySet();
        List<String> focus=new ArrayList<>(split(a.view3d.isolated));
        CabinetTree hierarchy=tree(a,m);
        focus.removeIf(node->hierarchy.hidden(hidden,node));
        if (focus.isEmpty()) return Collections.emptySet();
        if (a.view3d.alone || v==null) return new LinkedHashSet<>(focus);
        List<String> row=connectorRow(v,m,focus);
        Set<String> visible=new LinkedHashSet<>(row!=null?row:around(v,m,focus));
        visible.removeAll(hidden);
        visible.addAll(focus);
        return visible;
    }

    private static Set<String> listHidden(MainActivity a,UdxModelViewer v,CabinetSceneManifest m) {
        Set<String> hidden=hiddenParts(a,m);
        Set<String> visible=isolation(a,v,m,hidden);
        if (!visible.isEmpty()) hidden.addAll(tree(a,m).only(visible));
        return hidden;
    }

    /**
     * Parts the operator does not see — one list for the model and «Состав модели». Groups hidden by the package
     * defaults (reference parts) or by an older version of the screen are turned into parts once, so they can be
     * shown again part by part and «Показать всё» really shows everything.
     */
    static Set<String> hiddenParts(MainActivity a, CabinetSceneManifest m) {
        Set<String> hidden=effectiveHidden(a,m);
        // Reveal a card's original scope once. Never resurrect an explicitly hidden descendant on redraw.
        if (a.view3d.card && !a.view3d.cardManual && !a.view3d.isolated.isEmpty())
            hidden=tree(a,m).show(hidden,split(a.view3d.isolated));
        if (a.view3d.card ? a.view3d.cardHidden==null
                : a.view3d.hiddenGroups==null || !a.view3d.hiddenGroups.isEmpty())
            a.view3d.setHidden(join(hidden));
        return hidden;
    }

    private static Set<String> effectiveHidden(MainActivity a,CabinetSceneManifest m) {
        if (a.view3d.card && a.view3d.cardHidden!=null) return split(a.view3d.cardHidden);
        Set<String> h=split(a.view3d.card?"":a.view3d.hiddenParts);
        Set<String> groups=hiddenGroups(a,m);
        boolean first=a.view3d.card || a.view3d.hiddenGroups==null;
        if (first || !a.view3d.hiddenGroups.isEmpty()) {
            for (CabinetSceneManifest.Group g : m.groups) if (groups.contains(g.id)) h.addAll(m.unitsOfGroup(g.id));
            // hundreds of ties and lugs piled up in the STEP: out of sight until asked for in «Состав модели»
            CabinetTree.Row consumables = first ? tree(a, m).row(CabinetTree.CONSUMABLES) : null;
            if (consumables != null) h.addAll(consumables.nodes);
        }
        return h;
    }

    /**
     * A connector of the upper or lower row in its place: the panel the row stands on and the other connectors of the
     * row, nothing else (owner 23.10.2026: neighbours pulled in grounding kits and loose bits around it). Null when the
     * focus is not such a connector. The panel is the frame panel the row's box passes through most, by the model.
     */
    static List<String> connectorRow(UdxModelViewer v, CabinetSceneManifest m, List<String> focus) {
        String group = rowGroup(m, focus);
        if (group == null) return null;
        List<String> out = new ArrayList<>(m.unitsOfGroup(group));
        String panel = UdxModelViewer.mostOverlap(v.boxesOf(m.framePanels()), v.box(out));
        if (panel != null) out.add(panel);
        return out;
    }

    /** UDX_TOP / UDX_BOTTOM when every focused node is a connector of that one row, otherwise null. */
    static String rowGroup(CabinetSceneManifest m, java.util.Collection<String> focus) {
        String group = null;
        for (String f : focus) {
            CabinetSceneManifest.Node n = m.nodes.get(f);
            String g = n == null ? null : n.group;
            if (!"UDX_TOP".equals(g) && !"UDX_BOTTOM".equals(g) || group != null && !group.equals(g)) return null;
            group = g;
        }
        return group;
    }

    /** The focus and what touches it: parts whose box meets the focus box grown by half its size (at least 6 cm). */
    static List<String> around(UdxModelViewer v, CabinetSceneManifest m, List<String> focus) {
        float[] f = v.box(focus);
        if (f == null) return focus;
        float size = Math.max(f[3] - f[0], Math.max(f[4] - f[1], f[5] - f[2]));
        List<String> out = new ArrayList<>(focus);
        out.addAll(UdxModelViewer.neighbours(v.boxesOf(m.contextCandidates()), f, Math.max(0.06f, size * 0.5f)));
        return out;
    }

    /** Hidden groups: the operator's choice, or the package defaults until the first change. */
    private static Set<String> hiddenGroups(MainActivity a, CabinetSceneManifest m) {
        Set<String> h = new HashSet<>();
        if (a.view3d.card || a.view3d.hiddenGroups == null) { for (CabinetSceneManifest.Group g : m.groups) if (!g.defaultVisible) h.add(g.id); }
        else if (!a.view3d.hiddenGroups.isEmpty()) h.addAll(Arrays.asList(a.view3d.hiddenGroups.split(",")));
        return h;
    }

    static Set<String> split(String csv) { Set<String> s = new LinkedHashSet<>(); if (csv != null) for (String x : csv.split(",")) if (!x.isEmpty()) s.add(x); return s; }
    static String join(java.util.Collection<String> s) { return android.text.TextUtils.join(",", s); }

    // ------------------------------------------------------------------ picking and the part panel

    private static void listen(MainActivity a, UdxModelViewer v, CabinetSceneManifest m, LinearLayout info) {
        v.setListener(name -> {
            a.view3d.treeChoice="";
            CabinetSceneManifest.Node n = m.selectOf(name);
            a.view3d.selected = n == null ? "" : n.node;
            select(a, v, m, info);
            if (n!=null && !a.view3d.full) {
                String selected=n.node;
                info.post(()->{
                    if (a.view3d.selected.equals(selected) && a.model3d==v && info.getParent()==a.content)
                        revealWork(a,a.scroller,info);
                });
            }
        });
        v.setLongPressListener(name -> {
            a.view3d.treeChoice="";
            CabinetSceneManifest.Node n = m.selectOf(name);
            if (n != null) { a.view3d.selected = n.node; select(a, v, m, info); }
            menu(a, v, m, n == null ? "" : n.node);
        });
    }

    /**
     * Long press: the part under the finger (or, on empty space, the whole cabinet) with what can be done to it —
     * visibility, aligning the view to a plane of the cabinet, a section through its centre, its card.
     */
    static void menu(MainActivity a, UdxModelViewer v, CabinetSceneManifest m, String node) {
        CabinetSceneManifest.Node n = m.nodes.get(node);
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        List<String> target = n == null ? null : Collections.singletonList(node);
        if (n != null) {
            labels.add("Hide"); actions.add(() -> hide(a, m, node));
            labels.add(isolationLabel(a,node)); actions.add(() -> isolate(a, v, node));
            labels.add("Hide the Others"); actions.add(() -> {
                // Hide selectable units, then uncover the target and its ancestor path.
                apply(a,v,m,tree(a,m).show(new LinkedHashSet<>(parts(m)),target));
                a.render();
                if (v != null) v.frame(target, true);
            });
        }
        labels.add("Show all"); actions.add(() -> { showAll(a,v); a.render(); });
        if (v != null) {
            labels.add("Fix the view in the plane…"); actions.add(() -> choose(a, "Fix View", PLANES, k -> {
                a.view3d.direction(k); double[] d = direction(k, m.frontYaw()); v.frame(target, true, d[0], d[1]);
            }));
            labels.add(v.section() ? "Cut… (set))" : "The cut in the plane…"); actions.add(() -> {
                String[][] items = v.section() ? Arrays.copyOf(SECTIONS, SECTIONS.length + 1) : SECTIONS;
                if (v.section()) items[SECTIONS.length] = new String[]{"off", "Remove Incision"};
                choose(a, "Cut across the center " + (n == null ? "cabinet" : "details"), items, k -> {
                    if ("off".equals(k)) { v.section(false); return; }
                    a.view3d.direction(k); double[] d = direction(k, m.frontYaw()); v.frame(target, true, d[0], d[1]); v.section(true);
                });
            });
        }
        String code = n == null ? "" : objectOf(a, m, node);
        if (known(a, code)) {
            labels.add("Open item"); actions.add(() -> { leaveFull(a); MontageScreen.openFromList(a, code); });
            if (UdxModelRepository.isUdx(code) && UdxModelRepository.manifest(a, code) != null) { labels.add("Connector in 3D ›"); actions.add(() -> openObject(a, code, UdxScreen.SECTION)); }
        }
        a.sheet(new AlertDialog.Builder(a).setTitle(n == null ? "The entire cabinet" : title(a, m, n))
                .setItems(labels.toArray(new String[0]), (d, i) -> actions.get(i).run())
                .setNegativeButton("Close", null));
    }

    private static void choose(MainActivity a, String title, String[][] items, java.util.function.Consumer<String> then) {
        String[] names = new String[items.length];
        for (int i = 0; i < items.length; i++) names[i] = items[i][1];
        a.sheet(new AlertDialog.Builder(a).setTitle(title).setItems(names, (d, i) -> then.accept(items[i][0])).setNegativeButton("Cancel", null));
    }

    private static void hide(MainActivity a, CabinetSceneManifest m, String node) {
        Set<String> h=hiddenParts(a,m);
        h.add(node);
        a.view3d.setHidden(join(h));
        a.view3d.manualVisibility();
        Set<String> iso=split(a.view3d.isolated);
        iso.removeIf(id->tree(a,m).hidden(h,id));
        a.view3d.isolated=join(iso);
        if (iso.isEmpty()) {
            a.view3d.alone=false;
            a.view3d.groupSearch=null;
            a.view3d.cardWhole=a.view3d.card;
        }
        a.view3d.selected="";
        a.render();
    }

    private static boolean isolated(MainActivity a,String node) {
        return a.view3d.alone && node.equals(a.view3d.isolated);
    }

    private static String isolationLabel(MainActivity a,String node) {
        return isolated(a,node) ? "Neighbors" : "Isolate";
    }

    private static void isolate(MainActivity a, UdxModelViewer v, String node) {
        a.view3d.groupSearch=null;
        a.view3d.alone=!isolated(a,node);
        a.view3d.isolated=node; a.view3d.selected=node; a.view3d.focus="";
        a.view3d.manualVisibility(); a.view3d.spread(0); a.view3d.cardWhole=false;
        if (v!=null) v.section(false);
        a.render();
        if (v!=null) v.frame(Collections.singletonList(node),true);
    }

    private static void showAll(MainActivity a,UdxModelViewer v) {
        a.view3d.treeChoice="";
        assembled(a,v);
        a.view3d.groupSearch=null;
        a.view3d.setHidden(""); a.view3d.selected="";
        a.view3d.focus=""; a.view3d.isolated=""; a.view3d.alone=false;
        a.view3d.cardWhole=true; a.view3d.manualVisibility(); a.view3d.spread(0);
        if (v!=null) {
            v.section(false);
            v.showAll();
            v.clearHighlight();
            v.frame(null,true);
        }
    }

    /** Header of a part: the object and its name from the specification, else the STEP name. */
    private static String title(MainActivity a, CabinetSceneManifest m, CabinetSceneManifest.Node n) {
        List<String> all = candidatesOf(a, m, n.node);
        if (all.size() > 1) return "One of them: " + android.text.TextUtils.join(" / ", all);
        String object = objectOf(a, m, n.node);
        String spec = object.isEmpty() ? "" : specName(a, object);
        return object.isEmpty() ? n.name : object + (spec.isEmpty() ? "" : " · " + spec);
    }

    /**
     * Panel of the tapped part: its name from the specification (when the part is an object of the cabinet), the STEP
     * name and place, and what can be done with it — hide, isolate, open its card — plus the model-wide controls.
     */
    private static void select(MainActivity a, UdxModelViewer v, CabinetSceneManifest m, LinearLayout info) {
        info.removeAllViews();
        CabinetSceneManifest.Node n=m.selectOf(a.view3d.selected);
        boolean group=!a.view3d.card && a.view3d.groupSearch!=null && !a.view3d.isolated.isEmpty();
        if (n!=null && !a.view3d.card && tree(a,m).hidden(effectiveHidden(a,m),n.node)) {
            a.view3d.selected="";
            n=null;
        }
        CabinetTree.Row row=n==null && !group?chosen(a,m,false):null;
        List<String> selection=visibleChoice(a,m,row);
        if (v != null) {
            List<String> iso = new ArrayList<>(split(a.view3d.isolated));
            // a card's object is shown face on without the glow (owner 25.10.2026); a tapped part still lights up
            if (n != null) v.highlightTrees(Collections.singletonList(n.node));
            else if (!selection.isEmpty()) v.highlightTrees(selection);
            else if (!iso.isEmpty() && !a.view3d.card && !group) v.highlightTrees(iso);
            else if (a.view3d.visibleStage()>0) v.highlightTrees(tree(a, m).stageNodes(a.view3d.stage)); else v.clearHighlight();
        }
        LinearLayout card=a.card(info);
        if (group) {
            LinearLayout panel=a.card(info);
            panel.addView(a.text("Instrument selected · "+split(a.view3d.isolated).size(),16,INK,true));
            if (n==null) a.label(panel,"Tap a device to see its contacts.");
            a.btn(panel,"Browse devices",()->findInModel(a,m,a.view3d.groupSearch),false);
            if (v==null) a.btn(panel,"Show all",()->{showAll(a,null); a.render();},false);
        }
        if (group && n==null) card.setVisibility(android.view.View.GONE);
        if (row!=null && row.nodes.size()>1) {
            card.addView(a.text(row.label,16,INK,true));
            a.label(card,"Parts visible · "+selection.size()+" of "+row.nodes.size());
        } else if (n == null) {
            List<String> context = new ArrayList<>(split(a.view3d.isolated));
            if (a.view3d.card && context.isEmpty()) context = cardNodes(a,m,a.view3d.cardFor);
            String uncertain = locationWarning(a,m,a.view3d.cardFor,context);
            if (!uncertain.isEmpty()) card.addView(a.text(uncertain,14,WARN,true));
            card.addView(a.text("Tap a part to see its details.", 14, SUB, false));
        } else {
            String object = objectOf(a, m, n.node);
            card.addView(a.text(title(a, m, n), 17, INK, true));
            CabinetSceneManifest.Group g = m.group(n.group);
            if (MoreScreen.engineering(a)) a.label(card, "Group: " + (g == null ? n.group : g.label));
            // how the part was matched is for the engineer; the fitter reads the title from the specification
            if (MoreScreen.engineering(a)) {
                if (!object.isEmpty()) a.label(card, "Name in the model: " + n.name);
                if (!n.designation.isEmpty())
                    a.label(card, "Designator: " + n.designation + ("CAD10_CANDIDATE".equals(n.designationStatus) ? " (not confirmed)" : " (by name in the model)"));
            }
            card.addView(a.text("Use source drawings for installation and contact assignments.", 13, WARN, false));
            if (object.isEmpty() && !n.designation.isEmpty() && !"NAME_MATCH".equals(n.designationStatus))
                card.addView(a.text("The connection to the device is not confirmed. Check the symbol to document.", 14, WARN, true));
            if (candidatesOf(a, m, n.node).size() > 1)
                card.addView(a.text("What kind of device is this, you can't tell by model: the same details. You need to look at the cabinet; you don't want to move to the position so you don't open the device.", 13, WARN, false));
            String cf = mappedWarning(a,m,n.node,true);
            // the conflict register is the engineer's; the fitter only learns that the variant is not settled yet
            if (!cf.isEmpty()) card.addView(a.text(MoreScreen.engineering(a) ? "Sources are scattered (" + cf + "): instrument not confirmed - see conflict register"
                    : "the instrument &apos; s execution shall be specified", 13, WARN, false));
            String doubt = mappedWarning(a,m,n.node,false);
            if (!doubt.isEmpty()) card.addView(a.text("Question: " + doubt, 13, WARN, false));
            for (String r : n.poseRisk) card.addView(a.text("Question: " + CabinetSceneManifest.poseRiskText(r), 13, WARN, false));
            int hiddenParts = m.notInScene(n.node);
            String node = n.node, code = object;
            LinearLayout controls=new ActionRow(a);
            if (v != null) {
                LinearLayout r = controls;
                a.rowButton(r, "Hide", () -> hide(a, m, node), false);
                android.widget.Button alone=a.button(isolationLabel(a,node),()->isolate(a,v,node),false);
                alone.setPadding(a.dp(4),a.dp(4),a.dp(4),a.dp(4));
                a.rowButton(r,alone);
            }
            if (known(a, code)) {
                TwinWork status=TwinWork.at(a,code);
                if (status.total>0) {
                    if (status.left>0) {
                        android.widget.Button next=a.button("Staying here · "+status.left+" of "+status.total+" ›",
                                () -> openObject(a,code,"wires"),true);
                        next.setTag("cabinet3d-work");
                        next.setContentDescription(code+". There's still operations here "+status.left+" of "+status.total+". Open List");
                        card.addView(next,a.lp());
                    } else a.label(card,"Completed here: "+status.total+" of "+status.total).setTag("cabinet3d-work");
                    if (status.notes>0) a.btn(card,"Wire notes · "+status.notes+" ›",
                        () -> openObject(a,code,"notes"),false);
                }
                LinearLayout r=new ActionRow(a);
                if (UdxModelRepository.isUdx(code) && UdxModelRepository.manifest(a,code)!=null)
                    a.rowButton(r,"Connector in 3D ›",()->openObject(a,code,UdxScreen.SECTION),false);
                a.rowButton(r,"Open item",()->{ leaveFull(a); MontageScreen.openFromList(a,code); },false);
                a.space(card,6); card.addView(r,a.lp());
            }
            if (hiddenParts > 0) a.label(card, "Parts outside the overview model: " + hiddenParts + " (strength, etc.) — they remain");
            if (v!=null) {
                a.space(card,6);
                card.addView(controls,a.lp());
            }
        }
        if (v == null) return;
        LinearLayout g=new ActionRow(a);
        boolean filtered = !split(a.view3d.isolated).isEmpty() || !hiddenParts(a, m).isEmpty();
        if (filtered && (a.view3d.full || a.view3d.card || n!=null || row!=null || group)) a.rowButton(g, "Show all", () -> { showAll(a,v); a.render(); }, false);
        // on the page «Состав модели» lies under the model; the full screen opens it as a sheet
        if (a.view3d.full) a.rowButton(g, "Model tree…", () -> compositionSheet(a, v, m), false);
        if (g.getChildCount()>0) { LinearLayout.LayoutParams gp = a.lp(); gp.topMargin = a.dp(6); info.addView(g, gp); }
    }

    /** Open branches of «Состав модели», the row its actions work on and the search text; live while the app runs. */
    static final Set<String> treeOpen = new HashSet<>();
    static String treeQuery = "";
    private static CabinetTree tree;
    private static String treeFor = "";

    /** «Состав модели», built once per package and cabinet: unit names come from this cabinet's specification. */
    private static String viewKey(MainActivity a,CabinetSceneManifest m) {
        return m.identity()+"|"+DisplayedMark.cabinetId(a.db.one("cabinets",a.cabinet));
    }

    static CabinetTree tree(MainActivity a, CabinetSceneManifest m) {
        String key=viewKey(a,m);
        a.view3d.bind(key);
        if (tree == null || !key.equals(treeFor)) {
            TypeModel.Tree rules = rules(a);
            Map<String, String> spec = new java.util.HashMap<>();
            if (a.cabinet >= 0) for (android.content.ContentValues p : a.db.allParts(a.cabinet)) {
                String n = rules.unitOfRow(Db.s(p, "designation"));
                if (n != null) spec.putIfAbsent(n, Db.s(p, "name"));
            }
            tree = CabinetTree.build(m, rules, spec); treeFor = key; treeQuery=""; treeOpen.clear();
        }
        return tree;
    }

    /** How the cabinet type's model names its units and stages; {@link TypeModel.Tree#NONE} for a type without a model. */
    static TypeModel.Tree rules(MainActivity a) {
        TypeModel tm = TypeModel.of(a.db, a.cabinet);
        return tm == null ? TypeModel.Tree.NONE : tm.tree;
    }

    /** Full screen: the same «Состав модели» in a sheet over the model; the page is drawn again when it closes. */
    private static List<CabinetTree.Row> matches(MainActivity a,CabinetSceneManifest m,CabinetTree t,String query) {
        String q=query.trim();
        if (q.startsWith("-") && q.length()>1) q=q.substring(1).trim();
        if (q.isEmpty()) return Collections.emptyList();
        List<CabinetTree.Row> hits=objectRows(a,m,q);
        hits.addAll(t.find(q,50-hits.size()));
        return hits;
    }

    private static void validateGroup(MainActivity a,CabinetSceneManifest m) {
        android.os.Bundle state=a.view3d.groupSearch;
        if (state!=null && (!TwinFinder.sameModel(a,m,state) || a.view3d.isolated.isEmpty() || a.view3d.card)) {
            a.view3d.groupSearch=null;
            if (!a.view3d.card) { a.view3d.isolated=""; a.view3d.alone=false; }
        }
    }

    private static void findInModel(MainActivity a,CabinetSceneManifest m,android.os.Bundle saved) {
        CabinetTree t=tree(a,m);
        new TwinFinder(a,m,q->matches(a,m,t,q),r->{
            // The GLB may finish loading while the query is being typed.
            UdxModelViewer v=CODE.equals(a.model3dCode) && viewKey(a,m).equals(a.shownCabinet)
                    ? a.model3d : null;
            stopAnimation(a);
            wholeCabinet(a);
            a.view3d.barFolded=false;
            if (a.view3d.groupSearch==null) pick(a,v,m,t,r,true);
            else {
                // A fixed selection, not a second counter. Returning to the list recalculates the work.
                a.view3d.treeChoice="";
                a.view3d.selected="";
                a.view3d.explode=0;
                a.view3d.stage=0;
                a.view3d.hiddenParts=join(t.show(hiddenParts(a,m),r.nodes));
                a.view3d.hiddenGroups="";
                a.view3d.isolated=join(r.nodes);
                a.view3d.alone=true;
                if (v!=null) { v.section(false); v.assemble(); v.frame(r.nodes,true); }
            }
            a.render();
            if (!a.view3d.full) {
                android.widget.ScrollView current=a.scroller;
                current.post(()->{
                    if (a.scroller!=current || a.isDestroyed()) return;
                    android.view.View info=current.findViewWithTag("cabinet3d-details");
                    if (info!=null && v!=null) revealWork(a,current,info);
                    else current.scrollTo(0,0);
                });
            }
        }).show(saved);
    }

    // A card can be rotated independently. The old scroll offset then belongs to a different layout.
    static void revealSelection(MainActivity a) {
        android.widget.ScrollView panel=a.scroller;
        if (panel==null || a.view3d.card || a.view3d.full || a.view3d.selected.isEmpty()) return;
        panel.post(()->{
            if (a.scroller!=panel || a.isDestroyed()) return;
            android.view.View info=panel.findViewWithTag("cabinet3d-details");
            if (info!=null) revealWork(a,panel,info);
        });
    }

    /** On a phone keep the model in view. In a split layout bring the selected contact into the side panel. */
    private static void revealWork(MainActivity a,android.widget.ScrollView sc,android.view.View info) {
        android.view.View shortcuts=sc.findViewWithTag("cabinet3d-shortcuts");
        android.view.View model=sc.findViewWithTag("cabinet3d-viewport");
        int top=Math.max(0,info.getTop()-a.dp(6));
        android.view.View start=shortcuts!=null ? shortcuts:model;
        int y=start==null ? top:Math.max(0,start.getTop()-a.dp(8));
        int bottom=info.getTop()+Math.min(info.getHeight(),a.dp(174));
        android.view.View next=info.findViewWithTag("cabinet3d-work");
        if (next!=null) {
            android.graphics.Rect bounds=new android.graphics.Rect();
            next.getDrawingRect(bounds);
            sc.offsetDescendantRectToMyCoords(next,bounds);
            bottom=bounds.bottom;
        }
        // Keep search and full screen available whenever the warning and primary action fit.
        sc.scrollTo(0,Math.min(top,Math.max(y,bottom+a.dp(8)-sc.getHeight())));
    }

    static final class Composition {
        final String scope;
        final AlertDialog dialog;
        final android.widget.EditText query;
        final android.widget.ScrollView scroll;

        Composition(AlertDialog dialog,android.widget.EditText query,android.widget.ScrollView scroll) {
            this.scope=treeFor; this.dialog=dialog; this.query=query; this.scroll=scroll;
        }

        android.os.Bundle save() {
            android.os.Bundle b=new android.os.Bundle();
            b.putString("scope",scope);
            b.putString("query",query.getText().toString());
            b.putInt("cursor",query.getSelectionStart());
            b.putInt("scroll",scroll.getScrollY());
            return b;
        }
    }

    private static void compositionSheet(MainActivity a, UdxModelViewer v, CabinetSceneManifest m) {
        if (a.composition!=null) return;
        tree(a,m);
        android.os.Bundle state=a.savedComposition;
        a.savedComposition=null;
        if (state!=null) {
            if (!treeFor.equals(state.getString("scope"))) return;
            treeQuery=state.getString("query","");
        }
        android.widget.ScrollView scroll = new android.widget.ScrollView(a);
        LinearLayout box = a.col(); box.setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(8)); scroll.addView(box);
        android.widget.EditText query=fillTree(a,v,m,box,null);
        AlertDialog d = new AlertDialog.Builder(a).setTitle("Model tree").setView(scroll).setPositiveButton("Done", null).create();
        a.composition=new Composition(d,query,scroll);
        d.setOnDismissListener(x -> {
            if (a.composition==null || a.composition.dialog!=d) return;
            a.composition=null;
            if (!a.isDestroyed() && !a.isFinishing()) a.render();
        });
        a.sheet(d);
        if (state!=null) {
            query.setSelection(Math.max(0,Math.min(state.getInt("cursor"),query.length())));
            scroll.post(()->scroll.scrollTo(0,state.getInt("scroll")));
        }
    }

    /**
     * «Состав модели»: search, the four actions and the tree of units → parts. A check box shows or hides a whole
     * branch at once; a tap on a row lights it in the model and flies the camera there; the actions work on that row.
     * Changes go straight to the model, the page is not rebuilt (the list keeps its place).
     */
    static void fillTree(MainActivity a, UdxModelViewer v, CabinetSceneManifest m, LinearLayout box) {
        fillTree(a,v,m,box,null);
    }

    private static android.widget.EditText fillTree(MainActivity a, UdxModelViewer v, CabinetSceneManifest m, LinearLayout box, LinearLayout info) {
        CabinetTree t = tree(a, m);
        LinearLayout rows = a.col();
        Runnable[] refresh = new Runnable[1];
        android.widget.EditText query=WiresScreen.searchField(a, "Search designator or name", treeQuery, q -> treeQuery = q, () -> refresh[0].run());
        query.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(256)});
        box.addView(query,a.lp());
        LinearLayout act1=new ActionRow(a),act2=new ActionRow(a);
        a.rowButton(act1, "Show all", () -> { showAll(a,v); refresh[0].run(); }, false);
        a.rowButton(act1, "Invert", () -> { apply(a, v, m, t.invert(listHidden(a,v,m))); refresh[0].run(); }, false);
        a.rowButton(act2, "Isolate selected", () -> { CabinetTree.Row r=chosen(a,m,true); if (r!=null) { apply(a, v, m, t.only(r.nodes)); refresh[0].run(); } }, false);
        a.rowButton(act2, "Hide selected", () -> { CabinetTree.Row r=chosen(a,m,true); if (r!=null) { apply(a, v, m, t.hide(listHidden(a,v,m), r.nodes)); refresh[0].run(); } }, false);
        for (LinearLayout r : new LinearLayout[]{act1, act2}) { LinearLayout.LayoutParams p=a.lp(); p.topMargin = a.dp(6); box.addView(r, p); }
        box.addView(rows, a.lp());
        int originalStage=a.view3d.visibleStage();
        boolean wasIsolated=!a.view3d.isolated.isEmpty();
        refresh[0] = () -> {
            // A visibility command supersedes the stage. Rebuild its chips and explanation together.
            if (info!=null && info.getParent()==a.content &&
                    (originalStage!=a.view3d.visibleStage() || wasIsolated==a.view3d.isolated.isEmpty())) {
                a.render();
                return;
            }
            rows.removeAllViews();
            Set<String> h = listHidden(a,v,m);
            if (t.hidden(h,a.view3d.selected)) a.view3d.selected="";
            if (info!=null) select(a,v,m,info);
            if (treeQuery.trim().isEmpty()) { for (CabinetTree.Row r : t.roots) treeRows(a, v, m, t, h, r, 0, rows, refresh[0]); return; }
            List<CabinetTree.Row> found=matches(a,m,t,treeQuery);
            if (found.isEmpty()) rows.addView(a.text("No found in the model. Try the designation (2002.X077, JH.Aä) or the word of the name.", 14, SUB, false));
            for (CabinetTree.Row r : found) rows.addView(treeRow(a, v, m, t, h, r, 0, refresh[0], true));
        };
        refresh[0].run();
        return query;
    }

    /** Resolve the saved row in this scene. Avoid holding a process-wide selection across cabinets or cards. */
    private static CabinetTree.Row chosen(MainActivity a,CabinetSceneManifest m,boolean prompt) {
        String key=a.view3d.treeChoice;
        if (!key.isEmpty()) {
            CabinetTree.Row r=tree(a,m).row(key);
            if (r!=null) return r;
            if (key.startsWith("obj:")) {
                for (CabinetTree.Row candidate:objectRows(a,m,key.substring(4)))
                    if (candidate.key.equals(key)) return candidate;
            }
        }
        if (prompt) a.toast("First, touch the lines of the convoy");
        return null;
    }

    private static List<String> visibleChoice(MainActivity a,CabinetSceneManifest m,CabinetTree.Row row) {
        if (row==null || row.nodes.size()<2) return Collections.emptyList();
        CabinetTree hierarchy=tree(a,m);
        Set<String> hidden=hiddenParts(a,m);
        List<String> nodes=new ArrayList<>(row.nodes);
        nodes.removeIf(id->hierarchy.hidden(hidden,id));
        return nodes;
    }

    /** Objects of the cabinet whose designation holds the query (mapping table), as rows of their scene nodes. */
    private static List<CabinetTree.Row> objectRows(MainActivity a, CabinetSceneManifest m, String query) {
        List<CabinetTree.Row> out = new ArrayList<>();
        String q = Wiring.upper(query.trim());
        Set<String> codes = new LinkedHashSet<>();
        for (String[] r : objectNodes(a)) if (Wiring.upper(r[0]).contains(q)) codes.add(r[0]);
        for (CabinetSceneManifest.Node n:m.nodes.values()) {
            if (n.inScene && !n.designation.isEmpty() && Wiring.upper(n.designation).equals(q))
                codes.add(n.designation);
        }
        List<String> ordered=new ArrayList<>(codes);
        ordered.sort(java.util.Comparator.comparing(code->!Wiring.upper(code).equals(q)));
        for (String code : ordered) {
            if (out.size()>=20) break;
            List<String> nodes = nodesOf(a, m, code);
            if (nodes.isEmpty()) continue;
            String spec = specName(a, code);
            String warning=locationWarning(a,m,code,nodes);
            CabinetTree.Row r = new CabinetTree.Row("obj:" + code, code + (spec.isEmpty() ? "" : " · " + spec)
                    + (warning.isEmpty() ? "" : " · verification required"));
            r.nodes.addAll(nodes);
            out.add(r);
        }
        return out;
    }

    private static void treeRows(MainActivity a, UdxModelViewer v, CabinetSceneManifest m, CabinetTree t, Set<String> h, CabinetTree.Row r, int level, LinearLayout out, Runnable refresh) {
        out.addView(treeRow(a, v, m, t, h, r, level, refresh, false));
        if (!r.kids.isEmpty() && treeOpen.contains(r.key)) for (CabinetTree.Row k : r.kids) treeRows(a, v, m, t, h, k, level + 1, out, refresh);
    }

    /** One row: a three-state check box (all / part / none of it visible) and the name; a found row is shown on a tap. */
    private static android.view.View treeRow(MainActivity a, UdxModelViewer v, CabinetSceneManifest m, CabinetTree t, Set<String> h, CabinetTree.Row r, int level, Runnable refresh, boolean found) {
        int state = t.state(h, r);
        LinearLayout row = a.row(); row.setPadding(a.dp(2 + 18 * level), 0, 0, 0);
        if (r.key.equals(a.view3d.treeChoice)) row.setBackground(a.shape(ACCENT_BG, 10));
        android.widget.Button check = a.button(state == 2 ? "✓" : state == 1 ? "–" : "", () -> {
            apply(a, v, m, state == 2 ? t.hide(h, r.nodes) : t.show(h, r.nodes)); refresh.run();
        }, false);
        check.setBackground(a.press(state == 0 ? a.outlined(CARD, Theme.LINE, 8) : a.outlined(ACCENT_BG, ACCENT, 8), 8));
        check.setContentDescription((state == 2 ? "Hide: " : "Show: ") + r.label + (state == 1 ? " (part visible)" : ""));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(a.dp(48), a.dp(48)); cp.rightMargin = a.dp(6);
        row.addView(check, cp);
        String arrow = r.kids.isEmpty() ? "" : treeOpen.contains(r.key) ? "▾ " : "▸ ";
        android.widget.TextView label = a.text(arrow + r.label, 15, state == 0 ? SUB : INK, level == 0 && !r.kids.isEmpty());
        label.setPadding(a.dp(4), a.dp(10), a.dp(4), a.dp(10)); label.setMinHeight(a.dp(48)); label.setGravity(android.view.Gravity.CENTER_VERTICAL);
        label.setOnClickListener(x -> {
            pick(a, v, m, t, r, found || state!=2);
            if (!r.kids.isEmpty() && !found && !treeOpen.remove(r.key)) treeOpen.add(r.key);
            refresh.run();
        });
        row.addView(label, a.weight());
        return row;
    }

    /** The row the actions work on: lit in the model, the camera flown to it; a found row is shown first. */
    private static void pick(MainActivity a, UdxModelViewer v, CabinetSceneManifest m, CabinetTree t, CabinetTree.Row r, boolean reveal) {
        a.view3d.treeChoice=r.key;
        a.view3d.selected = r.nodes.size()==1 ? r.nodes.get(0) : "";
        Set<String> hidden=hiddenParts(a,m);
        if (reveal || a.view3d.spread()>0 || r.nodes.stream().anyMatch(id->t.hidden(hidden,id)))
            apply(a,v,m,t.show(hidden,r.nodes));
        if (v != null) { if (reveal) v.section(false); v.highlightTrees(r.nodes); v.frame(r.nodes, true); }
    }

    /** New hidden set from «Состав модели»: isolation gives way to it, the model follows at once. */
    private static void apply(MainActivity a, UdxModelViewer v, CabinetSceneManifest m, Set<String> hidden) {
        assembled(a,v);
        a.view3d.groupSearch=null;
        a.view3d.setHidden(join(hidden));
        a.view3d.isolated=""; a.view3d.alone=false;
        a.view3d.manualVisibility();
        a.view3d.cardWhole=a.view3d.card;
        if (v != null) visibility(a, v, m);
    }

    // ------------------------------------------------------------------ views by stage of the route

    /** Short names of the stages for the chips (DeskScreen.stageTitle gives the full ones). */
    static String stageChip(int stage) {
        switch (stage) {
            case 1: return "1 frame";
            case 2: return "2 Panels";
            case 5: return "5 Divisions .";
            case 6: return "6 Earthing";
            case 8: return "8 LA.A01 Cluster";
            default: return stage + "";
        }
    }

    /** The next stage with unmarked work (what «Продолжить монтаж» opens), -1 when all is marked or the model stages nothing. */
    static int currentStage(MainActivity a) {
        if (a.cabinet < 0 || rules(a).stages.isEmpty()) return -1;
        Object[] next = DeskScreen.next(a);
        return next == null ? -1 : (Integer) next[0];
    }

    /**
     * «Вид по этапу сборки»: what stands in the cabinet by the end of a stage, the parts of that stage lit; «сейчас»
     * marks the next stage with unmarked work. Equipment the model cannot place in a stage is always shown.
     * Chips for the glass strip over the model; null when the cabinet has no KD stages.
     */
    private static android.widget.HorizontalScrollView stageChips(MainActivity a, UdxModelViewer v, CabinetSceneManifest m) {
        if (a.view3d.card || a.cabinet < 0 || rules(a).stages.isEmpty()) return null;
        List<Integer> stages = tree(a, m).stages();
        if (stages.isEmpty()) return null;
        int now = currentStage(a);
        List<String[]> chips = new ArrayList<>();
        chips.add(new String[]{"0", "The entire cabinet"});
        for (int st : stages) chips.add(new String[]{"" + st, stageChip(st) + (st == now ? " · now" : "")});
        String active=a.view3d.isolated.isEmpty()?Integer.toString(a.view3d.stage):"";
        android.widget.HorizontalScrollView h = a.chips(chips.toArray(new String[0][]), active, k -> showStage(a, v, m, Integer.parseInt(k)));
        h.setContentDescription("Type by stage of assembly");
        return h;
    }

    /** Under the model: what a chosen stage view shows (the chips themselves float over the model). */
    private static void stageViews(MainActivity a, UdxModelViewer v, CabinetSceneManifest m, LinearLayout parent) {
        if (a.cabinet < 0 || rules(a).stages.isEmpty()) return;
        if (a.view3d.visibleStage()>0)
            a.label(parent, "Showed what is at the end of the phase «" + DeskScreen.stageTitle(a, a.view3d.stage) + "», his details are lit. "
                    + (a.view3d.stage <= rules(a).assemblyUntil ? "Tenders, lids, door and equipment without stage hidden."
                    : "Off-assembly equipment can be seen: the model STEP cannot be determined."));
        a.space(parent, 6);
    }


    /**
     * The cabinet as it stands by the end of {@code stage} (0 = everything); parts of later stages and consumables hidden.
     * Assembly stages show only their own parts (owner 23.10.2026: the frame without harnesses, covers and door);
     * from the wiring on, equipment the model cannot place in a stage stays in sight.
     */
    static Set<String> stageHidden(MainActivity a, CabinetSceneManifest m, int stage) {
        CabinetTree t = tree(a, m);
        Set<String> hidden = new LinkedHashSet<>();
        CabinetTree.Row consumables = t.row(CabinetTree.CONSUMABLES);
        if (consumables != null) hidden.addAll(consumables.nodes);
        if (stage > 0) hidden.addAll(t.afterStage(stage));
        // up to the last stage of the mechanical assembly (model.json assembly_until) only staged parts are shown
        if (stage > 0 && stage <= rules(a).assemblyUntil) hidden.addAll(t.unstaged());
        return hidden;
    }

    private static void showStage(MainActivity a, UdxModelViewer v, CabinetSceneManifest m, int stage) {
        apply(a, v, m, stageHidden(a, m, stage));
        a.view3d.treeChoice=""; a.view3d.stage = stage; a.view3d.selected = "";
        a.render();
        List<String> lit = stage > 0 ? tree(a, m).stageNodes(stage) : Collections.emptyList();
        if (v!=null) { v.section(false); v.frame(lit.isEmpty()?null:lit,true); }
    }

    /** «Показать этап в 3D» of «Сборка»: the model page with that stage's view, the camera on its parts; Back returns. */
    static void openStage(MainActivity a, int stage) {
        a.remember();
        startObject(a); a.view3d.card = false; a.view3d.explode = 0;
        try {
            CabinetSceneManifest m = CabinetModelRepository.scene(a);
            a.view3d.hiddenParts = join(stageHidden(a, m, stage)); a.view3d.hiddenGroups = "";
            a.view3d.stage = stage; a.view3d.focus = "stage:" + stage;
        } catch (UdxModelRepository.Missing ignored) { }
        a.page = PAGE; a.render();
    }

    /**
     * The cabinet object a scene node stands for (mapping table or STEP designation); "" when it is not mapped or when
     * the table lists look-alikes for the node (three relays on three identical STEP bodies): naming one of them would
     * send the assembler to the wrong device.
     */
    static String objectOf(android.content.Context c, CabinetSceneManifest m, String node) {
        List<String> all = candidatesOf(c, m, node);
        if (all.size() == 1) return all.get(0);
        if (all.size() > 1) return "";
        CabinetSceneManifest.Node n=m.selectOf(node);
        return n!=null && "NAME_MATCH".equals(n.designationStatus) ? n.designation : "";
    }

    /** Every object the mapping table puts on this node; a node without geometry never stands for its container. */
    static List<String> candidatesOf(android.content.Context c, CabinetSceneManifest m, String node) {
        CabinetSceneManifest.Node selected=m.selectOf(node);
        if (selected==null) return Collections.emptyList();
        List<String> out=new ArrayList<>();
        for (String[] r:objectNodes(c)) {
            if (m.selectOf(r[1])==selected && !out.contains(r[0])) out.add(r[0]);
        }
        return out;
    }

    /** The picked root owns all visible mesh aliases; rows without geometry cannot supply evidence. */
    private static String mappedWarning(android.content.Context c,CabinetSceneManifest m,String node,boolean conflict) {
        CabinetSceneManifest.Node selected=m==null?null:m.selectOf(node);
        for (String[] r:objectNodes(c)) {
            if (m==null?!r[1].equals(node):selected==null || m.selectOf(r[1])!=selected) continue;
            if (conflict && r.length>13 && !r[13].isEmpty()) return r[13];
            if (!conflict && r.length>12 && "CHECK".equals(r[11])) return r[12].isEmpty()?"unconfirmed":r[12];
        }
        return "";
    }

    static String conflictOf(android.content.Context c,String node) { return mappedWarning(c,null,node,true); }
    static String checkNote(android.content.Context c,String node) { return mappedWarning(c,null,node,false); }

    /** Name of an object as the specification gives it (device catalog or composition), "" when unknown. */
    private static String specName(MainActivity a, String code) {
        String name = WiresScreen.deviceName(a, code);
        if (name.isEmpty()) name = WiresScreen.equipName(a, code);
        if (name.isEmpty() && a.cabinet >= 0) for (android.content.ContentValues p : a.db.partsForObject(a.cabinet, code)) { name = Db.s(p, "name"); break; }
        return name;
    }

    // ------------------------------------------------------------------ explode

    /** Explode units: what a tap selects (a device, a panel, the frame) — each moves as one piece. */
    static List<String> parts(CabinetSceneManifest m) {
        Set<String> out = new LinkedHashSet<>();
        for (CabinetSceneManifest.Node n : m.nodes.values()) if (n.inScene) out.add(n.select);
        return new ArrayList<>(out);
    }

    /** The phased plan of the open viewer, built once from its assembled boxes (ExplodePlan). */
    static ExplodePlan plan(UdxModelViewer v, CabinetSceneManifest m) {
        return v.cabinetPlan(m);
    }

    private static void explode(MainActivity a, UdxModelViewer v, CabinetSceneManifest m, float amount) {
        v.explode(plan(v, m), amount);
        // back to assembled: the parts the explode hid come back, the operator's own hidden parts stay hidden
        if (amount == 0) visibility(a, v, m);
    }

    /**
     * «Разнесённый вид» (owner 27.10.2026): the slider drives it directly; the steps «Собрать», «Корпус», «Блок»,
     * «Панели» move to each phase — the housing apart, then the control unit rolled out, then the panels.
     */
    private static void explodeControl(MainActivity a, UdxModelViewer v, CabinetSceneManifest m, LinearLayout parent) {
        boolean stack=a.getResources().getConfiguration().fontScale>1.2f || a.bodyWidth()<365 || a.shortWindow();
        LinearLayout r=stack?a.col():a.row();
        r.addView(a.text("Exploded view",15,INK,true));
        SeekBar s = new SeekBar(a);
        s.setTag("cabinet3d-explode");
        s.setMax(100); s.setProgress(Math.round(a.view3d.spread() * 100));
        s.setContentDescription("The disempowered view: left, collected; the door and walls with the roof are removed in order, the break-ups show their parts, the control unit rolls out, then the panels");
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int p, boolean user) { if (user) { stopAnimation(a); a.view3d.spread(p/100f); explode(a,v,m,a.view3d.spread()); } }
            @Override public void onStartTrackingTouch(SeekBar bar) { stopAnimation(a); }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        r.addView(s,new LinearLayout.LayoutParams(stack?-1:0,a.dp(48),stack?0:1));
        parent.addView(r, a.lp());
        String[] steps = {"Assembled", "Enclosure", "Connectors", "Connector block", "Panels"};
        LinearLayout b = null;
        for (int i = 0; i < steps.length; i++) {
            int columns=stack?2:3;
            if (i%columns==0) {
                b=new ActionRow(a);
                LinearLayout.LayoutParams rp=a.lp();
                rp.topMargin=a.dp(i==0?0:8);
                parent.addView(b,rp);
            }
            float to = ExplodePlan.STEPS[i]; a.rowButton(b, steps[i], () -> animate(a, v, m, s, to), false);
        }
    }

    static void stopAnimation(MainActivity a) {
        ValueAnimator active=a.explodeAnimation;
        a.explodeAnimation=null;
        if (active!=null) active.cancel();
    }

    private static void assembled(MainActivity a,UdxModelViewer v) {
        stopAnimation(a);
        a.view3d.spread(0);
        if (v!=null) v.assemble();
        SeekBar slider=a.root==null ? null : a.root.findViewWithTag("cabinet3d-explode");
        if (slider!=null) slider.setProgress(0);
    }

    /** A slider or newer target takes ownership of the current view immediately. */
    private static void animate(MainActivity a, UdxModelViewer v, CabinetSceneManifest m, SeekBar s, float to) {
        stopAnimation(a);
        if (!MainActivity.motion()) {
            a.view3d.spread(to);
            explode(a,v,m,to);
            s.setProgress(Math.round(to*100));
            return;
        }
        ValueAnimator anim=ValueAnimator.ofFloat(a.view3d.spread(),to);
        a.explodeAnimation=anim;
        anim.setDuration(700+Math.round(500*Math.abs(to-a.view3d.spread())));
        anim.setInterpolator(new android.view.animation.LinearInterpolator());
        anim.addUpdateListener(x -> {
            if (a.model3d!=v || a.explodeAnimation!=x) { x.cancel(); return; }
            a.view3d.spread((float)x.getAnimatedValue());
            explode(a,v,m,a.view3d.spread());
            s.setProgress(Math.round(a.view3d.spread()*100));
        });
        anim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator x) {
                if (a.explodeAnimation==x) a.explodeAnimation=null;
            }
        });
        anim.start();
    }

    // ------------------------------------------------------------------ the bundled package

    /** True while the bundled package is being unpacked in the background (once per install). */
    private static volatile Thread installer;
    static boolean unpacking() {
        Thread worker=installer;
        return worker!=null && worker.isAlive();
    }

    /**
     * A full APK carries the model inside: the first time it is needed it is installed in the background with the same
     * checks as a manual import, then the screen redraws. Returns true when the caller should show «устанавливается».
     */
    static boolean unpackBundled(MainActivity a) {
        if (CabinetModelRepository.installed(a) || !CabinetModelRepository.bundled(a)) return false;
        if (a.cabinet>=0 && !CabinetModelRepository.available(a)) return false;
        if (!CabinetModelRepository.bundledMayFit(a, Model3d.type(a))) return false; // another type's model: «не установлен»
        if (a.unpackError != null) return false;
        a.waitingForCabinetModel = true;
        if (!unpacking()) {
            installer = new Thread(() -> {
                String why = null;
                try { CabinetModelRepository.installBundled(a.getApplicationContext()); }
                catch (Exception e) { why = e.getMessage()==null ? "Unable to open package" : e.getMessage(); }
                String error = why;
                Thread finished=Thread.currentThread();
                a.runOnUiThread(() -> {
                    if (installer!=finished) return;
                    installer=null;
                    if (!a.isDestroyed()) a.unpackError = error;
                    MainActivity active = MainActivity.activeOwner();
                    if (active == null || !active.waitingForCabinetModel) return;
                    active.unpackError = error;
                    if (error != null) active.alert("No cabinet model installed", error);
                    active.render();
                });
            }, "cabinet3d-unpack");
            installer.start();
        }
        return true;
    }

    /** The scene, or null after writing why it is not available (and starting the bundled install when there is one). */
    private static CabinetSceneManifest scene(MainActivity a) {
        try { return CabinetModelRepository.scene(a); }
        catch (UdxModelRepository.Missing e) {
            if (unpackBundled(a)) a.label(a.content, "Preparing the bundled cabinet model…");
            else if (a.unpackError != null && CabinetModelRepository.bundledMayFit(a, Model3d.type(a))) {
                a.label(a.content, a.unpackError);
                a.btn(a.content,"Retry model installation",() -> { a.unpackError = null; a.render(); },true);
            } else missing(a, e.getMessage());
            return null;
        }
    }

    // ------------------------------------------------------------------ objects of the cabinet in the model

    /** A table a test stands in for the synthetic scene; null — the cabinet type's own. */
    static List<String[]> objectNodes;

    /** object_nodes.csv of the cabinet type's model (model.json object_nodes): object code → scene node; empty without one. */
    static List<String[]> objectNodes(android.content.Context c) {
        if (objectNodes != null) return objectNodes;
        TypeModel tm = c instanceof MainActivity ? TypeModel.of(((MainActivity) c).db, ((MainActivity) c).cabinet) : null;
        return tm == null ? Collections.emptyList() : tm.objectRows();
    }

    /**
     * Number of the assembly unit a card stands for, as the type's model names it (model.json unit_marks, unit_code):
     * «Каркас» → 010, «Панель в сборе №3» → 030, a unit designation → its number; null for equipment and connectors.
     */
    static String unitSuffix(MainActivity a, String code) { return rules(a).unitOf(code); }

    /** Scene nodes a card shows: the unit's subtree of «Состав модели» for an assembly unit, else the object mapping. */
    static List<String> cardNodes(MainActivity a, CabinetSceneManifest m, String code) {
        String unit = unitSuffix(a, code);
        if (unit != null) { List<String> nodes = tree(a, m).unitNodes(unit); if (!nodes.isEmpty()) return nodes; }
        return nodesOf(a, m, code);
    }

    /** Scene nodes of a cabinet object: the mapping table first, then nodes whose STEP name carries the designation. */
    static List<String> nodesOf(android.content.Context c, CabinetSceneManifest m, String code) {
        Set<String> out = new LinkedHashSet<>();
        for (String[] r : objectNodes(c)) {
            CabinetSceneManifest.Node n = m.nodes.get(r[1]);
            if (r[0].equals(code) && n != null && n.inScene) out.add(n.select);
        }
        if (out.isEmpty() && !code.isEmpty()) for (CabinetSceneManifest.Node n : m.nodes.values())
            if (n.inScene && code.equals(n.designation) && code.equals(objectOf(c,m,n.node))) out.add(n.select);
        return new ArrayList<>(out);
    }

    private static String locationWarning(MainActivity a,CabinetSceneManifest m,String code,List<String> nodes) {
        if (code.isEmpty() || nodes.isEmpty()) return "";
        String note="";
        for (String id:nodes) {
            if (candidatesOf(a,m,id).size()>1)
                return "Possible locations for "+code+" · "+nodes.size()+". The instruments are not distinguishable by model. Check the symbol with the document.";
            String check=mappedWarning(a,m,id,false);
            if (!check.isEmpty()) note="Place "+code+" › requires a verification ›. "+check;
            else if (note.isEmpty() && !mappedWarning(a,m,id,true).isEmpty()) note="Implementation "+code+" requires document verification.";
        }
        return note;
    }

    private static String focusNode(MainActivity a,CabinetSceneManifest m,String code,List<String> nodes) {
        if (nodes.size()!=1 || !locationWarning(a,m,code,nodes).isEmpty()) return "";
        return nodes.get(0);
    }

    /**
     * «3D» of an object card: the object in its place in the cabinet with only what physically surrounds it (no frame,
     * no housing), the camera flown to it; «Весь шкаф» puts everything back with the object still highlighted.
     */
    static void renderInCard(MainActivity a, String code) {
        CabinetSceneManifest m = scene(a);
        if (m == null) return;
        List<String> nodes = cardNodes(a, m, code);
        boolean unit = unitSuffix(a, code) != null && !nodes.isEmpty();
        String row = nodes.isEmpty() || unit ? null : rowGroup(m, nodes);
        if (!a.view3d.cardManual) {
            a.view3d.isolated=a.view3d.cardWhole?"":join(nodes);
            a.view3d.alone=aloneUnit(unit,a.view3d.cardWhole,split(a.view3d.isolated),nodes);
        }
        String warning=locationWarning(a,m,code,nodes);
        if (!warning.isEmpty()) a.content.addView(a.text(warning,15,WARN,true));
        else if (nodes.isEmpty()) a.label(a.content,code+" the cabinet model is not yet compared, showing the entire cabinet.");
        else {
            String scope=a.view3d.cardManual ?
                    (a.view3d.alone?"SECTION OF THE PART":"View modified manually") :
                    a.view3d.cardWhole?"The entire cabinet":unit?"Subassembly only":
                    row==null?"Neighboring details":"Connectors "+("UDX_TOP".equals(row)?"top":"lower")+" series";
            a.content.addView(a.text(scope+" · position not checked by drawing",14,WARN,true));
        }
        LinearLayout box=a.col();
        UdxModelViewer v=viewer(a,m,box);
        TwinPane pane=TwinPane.attach(a,box,v!=null,false);
        LinearLayout info=a.col();
        if (v!=null) {
            visibility(a,v,m);
            if (nodes.isEmpty() && !a.view3d.cardManual) { v.clearHighlight(); look(v,m,"iso"); }
            else {
                if (a.view3d.cardWhole && !a.view3d.cardManual) v.highlightTrees(nodes);
                else v.clearHighlight();
                if (a.view3d.freshView) a.view3d.direction("front");
                double[] d=direction(a.view3d.direction(),m.frontYaw());
                List<String> focus=new ArrayList<>(split(a.view3d.isolated));
                if (a.view3d.freshView || a.view3d.newViewer || a.view3d.reframe)
                    v.frame(focus.isEmpty()?null:focus,true,d[0],d[1]);
            }
            a.view3d.freshView=a.view3d.newViewer=a.view3d.reframe=false;
            listen(a,v,m,info);
            if (!a.view3d.selected.isEmpty()) select(a,v,m,info);
        }
        LinearLayout r=new ActionRow(a);
        if (!nodes.isEmpty()) a.rowButton(r,a.view3d.cardManual?"Return to Position":
                a.view3d.cardWhole?(unit?"Subassembly only":row==null?"Only neighbours":"Only the break-in panel"):"The entire cabinet",()->{
            a.view3d.cardWhole=!a.view3d.cardManual && !a.view3d.cardWhole;
            a.view3d.cardManual=false;
            a.view3d.cardHidden=null;
            a.view3d.cardExplode=0;
            a.view3d.selected="";
            a.view3d.freshView=true;
            a.render();
        },false);
        a.rowButton(r, "Full screen", () -> openFocused(a, code, focusNode(a,m,code,nodes)), false);
        LinearLayout.LayoutParams p=a.lp(); p.topMargin=a.dp(8); pane.controls.addView(r,p);
        a.content.addView(info,a.lp());
    }

    /** «Показать в 3D» of a card: the full-screen cabinet flown to the object (the whole cabinet when it is not mapped). */
    static void showInModel(MainActivity a, String code) {
        String node = "";
        try {
            CabinetSceneManifest m=CabinetModelRepository.scene(a);
            node=focusNode(a,m,code,cardNodes(a,m,code));
        }
        catch (UdxModelRepository.Missing ignored) { }
        openFocused(a, code, node);
    }

    /** The whole cabinet on the full screen, flown to the object and isolated with its surroundings; Back returns. */
    static void openFocused(MainActivity a, String code, String node) {
        a.remember();
        boolean current=a.view3d.card && code.equals(a.view3d.cardFor) && UdxScreen.SECTION.equals(a.section);
        if (!current) {
            startObject(a);
            a.view3d.cardFor=code;
            a.view3d.selected=node;
            a.view3d.focus=code;
        } else {
            a.view3d.reframe=true;
            if (a.view3d.selected.isEmpty() && !a.view3d.cardManual) a.view3d.selected=node;
        }
        a.view3d.fullFromCard=true;
        a.page = PAGE; a.view3d.full = true; a.render();
    }

    /**
     * The «3D» tab of every object card: the object in the cabinet model; a connector can also switch to its detailed
     * model (contacts, label), which comes from the vendor STEP of that connector.
     */
    static void objectTab(MainActivity a, String code, List<android.content.ContentValues> parts, List<android.content.ContentValues> wires, Map<Long, Integer> att) {
        // «Весь шкаф» / «Разъём подробно» belong to the card where they were chosen, not to the next object
        if (!a.view3d.card || !code.equals(a.view3d.cardFor)) { a.view3d.cardFor = code; a.view3d.cardDetail = false; startObject(a); }
        if (UdxScreen.has(code)) {
            a.content.addView(a.chips(new String[][]{{"place", "In the cabinet."}, {"detail", "We're going to go through it."}}, a.view3d.cardDetail ? "detail" : "place",
                    k -> { a.view3d.cardDetail = "detail".equals(k); a.render(); }));
            a.space(a.content, 6);
            if (a.view3d.cardDetail) { UdxScreen.render(a, code, parts, wires, att); return; }
        }
        renderInCard(a, code);
    }

    private static void missing(MainActivity a, String why) {
        LinearLayout c = a.card(a.content);
        c.addView(a.text(why, 15, INK, false));
        a.btn(c, "Import cabinet 3D package (.zip)…", () -> MoreScreen.openFile(a, MainActivity.IMPORT_CABINET_3D), false);
    }

    private static void look(UdxModelViewer v, CabinetSceneManifest m, String view) {
        double[] d = direction(view, m.frontYaw());
        v.look(d[0], d[1]);
    }

    /** {yaw, pitch} of the camera looking at a face of the cabinet; «Слева» stands at the left hand of a person facing the front. */
    static double[] direction(String view, double front) {
        switch (view) {
            case "front": return new double[]{front, 0};
            case "rear": return new double[]{front + 180, 0};
            case "top": return new double[]{front, 90};
            case "bottom": return new double[]{front, -90};
            case "left": return new double[]{front - 90, 0};
            case "right": return new double[]{front + 90, 0};
            default: return new double[]{front + 35, 25};
        }
    }

    private static UdxModelViewer viewer(MainActivity a, CabinetSceneManifest m, LinearLayout box) {
        String why;
        if (!CabinetAssets.supports3d(a) || !UdxModelViewer.available()) why = "3D not supported on this device. The remaining sections are functioning as before.";
        else try {
            String key=viewKey(a,m);
            if (a.model3d==null || !CODE.equals(a.model3dCode) || !key.equals(a.shownCabinet)) {
                if (a.model3d!=null) UdxScreen.release(a);
                ByteBuffer glb=CabinetAssets.forViewer(a,m,key);
                if (glb==null) {
                    a.model3dShown=true;
                    a.label(box,"Checking 3D models…");
                    return null;
                }
                long t0 = android.os.SystemClock.uptimeMillis();
                UdxModelViewer v = new UdxModelViewer(a, glb, background(), "Cabinet 3D model");
                v.setPickable(name -> m.selectOf(name) != null);
                v.setHome(() -> { a.view3d.direction("iso"); v.section(false); look(v, m, "iso"); });
                look(v,m,a.view3d.direction());
                if ((a.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0)
                    android.util.Log.d("udx3d", "cabinet open " + (android.os.SystemClock.uptimeMillis() - t0) + " ms, glb " + m.glbBytes + " B");
                a.model3d = v; a.model3dCode = CODE; a.shownCabinet=key; a.view3d.newViewer=true;
            }
            UdxModelViewer v = a.model3d;
            // the viewer outlives screens: an explode left from the model page must not leak into the next view
            if (a.view3d.spread()>0) explode(a,v,m,a.view3d.spread()); else v.assemble();
            if (v.surface.getParent() != null) ((ViewGroup) v.surface.getParent()).removeView(v.surface);
            box.addView(v.surface, new LinearLayout.LayoutParams(-1, -1));
            a.model3dShown = true;
            return v;
        } catch (UdxModelRepository.Missing e) { why = e.getMessage(); }
        catch (Throwable e) { UdxScreen.release(a); why = "The other sections are still functioning as before."; }
        box.setBackgroundColor(CARD);
        box.setPadding(a.dp(16), a.dp(16), a.dp(16), a.dp(16));
        box.addView(a.text(why, 15, INK, false));
        return null;
    }

    /** The designation is an object of the open cabinet: a montage node or a device with wires. */
    static boolean known(MainActivity a, String code) {
        return a.cabinet >= 0 && !code.isEmpty()
                && (a.db.findNode(a.cabinet, code) >= 0 || !Db.attached(a.db.wires(a.cabinet), Collections.singletonList(code)).isEmpty());
    }

    /** Opens the object's card on the given tab; Back returns to the cabinet model. */
    /** Going from the full-screen model to a card: the card is a normal page with system bars, Back returns to the model page. */
    private static void leaveFull(MainActivity a) { if (a.view3d.full) { a.view3d.fullFromCard=a.view3d.full=false; systemBars(a, true); } }

    private static void openObject(MainActivity a, String code, String section) {
        leaveFull(a);
        a.remember();
        long id = a.db.findNode(a.cabinet, code);
        if (id >= 0) { a.node = id; a.page = "nodes"; } else { a.device = code; a.page = "device"; }
        boolean notes = "notes".equals(section);
        a.section = notes ? "wires" : section;
        a.nodeWireFilter = notes ? "notes" : "wires".equals(section) ? "left" : "all";
        a.sectionAuto = false; a.highlightWire = -1; a.pinSearch=null; a.otherFilter = ""; a.wireShow = MainActivity.PAGE;
        a.highlightPending=false;
        if (UdxScreen.SECTION.equals(section)) { a.view3d.cardFor = code; a.view3d.cardDetail = true; startObject(a); }
        a.render();
    }
}
