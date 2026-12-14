package ru.electromontazh.lite;

import android.app.AlertDialog;
import android.content.ContentValues;
import android.widget.Button;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;

/**
 * «Работа» of an open cabinet (docs/process/UX_AUDIT_AND_IA_RU.md, D1): what is left of assembly and wiring with
 * its progress, and one main action «Продолжить монтаж» to the next unfinished stage. Connectors and devices are
 * found in «Расключение»; this screen does not list them a second time.
 */
final class DeskScreen {
    private DeskScreen() { }

    static void render(MainActivity a) {
        ContentValues c = a.db.one("cabinets", a.cabinet);
        String type = Db.s(c, "type_code"), rev = Db.s(c, "revision_code"), serial = Db.s(c, "serial");
        // the name is in the header; here only the path to this instance, quietly
        android.widget.TextView path = a.text("Cabinets › " + (type.isEmpty() ? "no type" : type) + " › revision " + (rev.isEmpty() ? "—" : rev) + " › " + (serial.isEmpty() ? "No serial number" : "Serial " + serial), 12, MainActivity.SUB, false);
        boolean tight=a.shortWindow() || a.narrowText();
        if (tight) path.setText("Cabinets › "+(type.isEmpty()?"no type":type)+" · "+(rev.isEmpty()?"no revision":rev));
        a.content.addView(path); a.space(a.content,4);
        String routeError = CabinetProfile.error(a, a.db, a.cabinet);
        if (routeError != null) { android.widget.TextView e = a.text("⚠ " + routeError + " · use the main work list", 14, MainActivity.WARN, false); e.setBackground(a.shape(MainActivity.WARN_BG, 10)); e.setPadding(a.dp(10), a.dp(8), a.dp(10), a.dp(8)); a.content.addView(e, a.lp()); a.space(a.content, 4); }
        String who = Profiles.current(a);
        if (tight) a.btn(a.content,who.isEmpty()?"Select technician":"Technician · "+who,()->Profiles.pick(a),false);
        else a.item(a.content,R.drawable.ic_id,"Technician",who.isEmpty()?"Select a technician for the activity log":who,()->Profiles.pick(a));
        a.space(a.content, 4);

        // Keep the next job in reach without scrolling past two counters on a phone.
        boolean columns = a.bodyWidth() >= 920 && !a.narrowText();
        LinearLayout current = a.content, counters = a.content;
        if (columns) {
            LinearLayout dashboard = a.row(); dashboard.setGravity(android.view.Gravity.TOP);
            current = a.col(); counters = a.col();
            dashboard.addView(current, a.weight());
            LinearLayout.LayoutParams right = a.weight(); right.leftMargin = a.dp(16);
            dashboard.addView(counters, right);
            a.content.addView(dashboard, a.lp());
        }
        // the same counts as the stages and «Продолжить монтаж»: installation operations, not every BOM line with fasteners
        CabinetWork.Progress work = CabinetWork.cabinetProgress(a.db, a.cabinet);
        QueueReturn.show(a,current);
        int activeStage=now(a,current,work);
        int ends = work.ends, done = work.endsDone;
        // «Осталось выполнить» is the one place for the counts: what is left, how far along, and a tap leads to that work
        a.caption(counters, "Remaining work");
        LinearLayout t1 = a.row(), t2 = a.row();
        progress(a, a.tile(t1, R.drawable.ic_plug_on, Integer.toString(ends - done), "wire ends remaining", Theme.STEEL, () -> MontageScreen.renderRemaining(a)), done, ends, "connected");
        progress(a, a.tile(t1, R.drawable.ic_tab_nodes, Integer.toString(work.installations - work.installed), "installation tasks remaining", Theme.STEEL, () -> a.openTab("nodes")), work.installed, work.installations, "installed");
        counters.addView(t1, a.lp());
        if (work.special>0) {
            a.space(counters,6);
            a.item(counters,R.drawable.ic_list,"Sleeves and finishing",
                    (work.special-work.specialDone)+" of "+work.special+" remaining",
                    ()->MontageScreen.renderRemaining(a));
        }
        a.space(counters, 6); a.label(counters, "Progress tracks assembly tasks, not electrical checks or acceptance.");
        // source checks and the layout are the engineer's: the fitter's main screen keeps only his own two counts
        if (MoreScreen.engineering(a)) {
            int check = 0;
            for (ContentValues p : a.db.allParts(a.cabinet)) if ("check".equals(Db.s(p, "verify"))) check++;
            for (ContentValues w : a.db.wires(a.cabinet)) if ("check".equals(Db.s(w, "verify"))) check++;
            a.tile(t2, 0, Integer.toString(check), "rows to check against source", MainActivity.WARN, () -> a.push("engineering"));
            // the layout is resolved only for the engineer: the fitter's screen does not pay for it
            a.tile(t2, 0, Integer.toString(Layout.resolve(a.db, a.cabinet, Equipment.build(a.db, a.cabinet)).unplaced.size()), "items without a layout position", MainActivity.WARN, () -> a.openTab("map"));
            a.space(counters, 8); counters.addView(t2, a.lp());
        }
        stages(a,activeStage);
        today(a);
        long remarks = a.db.remarks(a.cabinet, false), open = a.db.remarks(a.cabinet, true);
        a.item(a.content, R.drawable.ic_remark, "Notes", remarks == 0 ? "No notes yet. Press and hold a contact or part to add one." : open + " of " + remarks + " open · wires, contacts and parts", () -> WiresScreen.remarks(a));
        // acceptance of the whole cabinet: what still blocks it, counted from this instance's data
        List<Acceptance.Reason> block = Acceptance.reasons(a.db, a, a.cabinet);
        a.item(a.content, R.drawable.ic_box_on, "Cabinet acceptance", a.db.accepted(a.cabinet) ? block.isEmpty() ? "✓ Accepted" : "Accepted earlier · checks to review: " + block.size() : block.isEmpty() ? "Ready for acceptance" : "Not ready · checks to review: " + block.size(), () -> Acceptance.open(a));
    }

    /**
     * «Сейчас»: the stage in work in big type with its progress, the one main action «Продолжить монтаж», the stage in
     * 3D and another stage. Owner 23.10.2026: the current stage was missing on the main screen.
     */
    private static int now(MainActivity a,LinearLayout parent,CabinetWork.Progress work) {
        Object[] n = next(a);
        if (!a.shortWindow() && !a.narrowText()) a.caption(parent,"Next up");
        LinearLayout c = a.card(parent);
        CabinetProfile prof = CabinetWork.route(a.db, a.cabinet);
        if (n==null) {
            // A custom cabinet can have connections outside every assembly, including an import with no nodes.
            if (work.complete()) c.addView(a.text("✓ All assembly tasks marked complete",20,MainActivity.OK,true));
            else if (work.total()==0) {
                c.addView(a.text("No work defined",19,MainActivity.INK,true));
                a.label(c,"Add assemblies or import the cabinet's wiring table.");
                a.btn(c,"Open cabinet parts",()->a.openTab("nodes"),true);
            } else {
                c.addView(a.text("Tasks remaining: "+work.remaining(),20,MainActivity.INK,true));
                a.label(c,work.label());
                if (work.ends>work.endsDone || work.special>work.specialDone)
                    a.btn(c,"Continue wiring ›",()->WireByWireScreen.open(a,""),true);
                else a.btn(c,"View remaining tasks",()->MontageScreen.renderRemaining(a),true);
            }
        } else {
            CabinetWork.Progress p = (CabinetWork.Progress) n[2];
            // the ring of the stage beside its name; the same numbers stay in words under the name
            LinearLayout head = a.row();
            if (!a.narrowText()) head.addView(Charts.ring(a, p.done(), p.total(), p.percentText()), new LinearLayout.LayoutParams(a.dp(88), a.dp(88)));
            LinearLayout words = a.col(); words.setPadding(a.narrowText() ? 0 : a.dp(14), 0, 0, 0);
            android.widget.TextView t = a.text(String.valueOf(n[1]), 20, MainActivity.INK, true); t.setTypeface(Theme.bold); words.addView(t);
            a.space(words, 4);
            words.addView(a.text(p.remaining() + " of " + p.total() + " remaining" + (a.narrowText()?" · "+p.percentText():""), 14, MainActivity.SUB, false));
            head.addView(words, a.weight()); c.addView(head, a.lp());
            Button go = a.button("Continue assembly ›", () -> {
                if (prof != null) openStage(a, (Integer) n[0]);
                else MontageScreen.openFromList(a,(String)n[1]);
            }, true);
            go.setMinHeight(a.dp(64)); go.setTextSize(17);
            go.setContentDescription("Continue assembly: " + n[1] + ", remaining " + p.remaining());
            LinearLayout.LayoutParams gp = a.lp(); gp.topMargin = a.dp(10); c.addView(go, gp);
        }
        int stage=n!=null && prof!=null?(Integer)n[0]:-1;
        if (prof!=null || work.ends+work.special>0) {
            a.space(c,8);
            boolean stack=a.bodyWidth()<365*a.getResources().getConfiguration().fontScale;
            LinearLayout tools=stack?a.col():a.row();
            Runnable find=()->{ a.focusSearch=true; a.openTab("equipment"); };
            if (stack) a.btn(tools,"Find a contact",find,false);
            else a.rowButton(tools,"Find a contact",find,false);
            if (prof!=null) {
                if (stack) a.btn(tools,"Choose a stage",()->pickStage(a),false);
                else a.rowButton(tools,"Choose a stage",()->pickStage(a),false);
            }
            c.addView(tools,a.lp());
        }
        if (stage>0 && CabinetScreen.stagesInModel(a).contains(stage))
            a.btn(c,"View stage in 3D ›",()->CabinetScreen.openStage(a,stage),false);
        return stage;
    }

    private static void stages(MainActivity a,int stage) {
        CabinetProfile prof=CabinetWork.route(a.db,a.cabinet);
        if (prof==null) return;
        LinearLayout parent=a.content;
        // every stage of the route at a glance; a tap opens one
        int k = prof.stages.size();
        int[] done = new int[k], total = new int[k];
        for (int i = 0; i < k; i++) { CabinetWork.Progress p = CabinetWork.progress(a.db, a.cabinet, i + 1); done[i] = p.done(); total[i] = p.total(); }
        a.caption(parent, "Assembly stages");
        parent.addView(Charts.stages(a,done,total,stage,st->openStage(a,st)),a.lp());
    }

    /** «Сегодня»: what this shift marked (net of the marks taken back) and the last three marks, the latest can be undone. */
    private static void today(MainActivity a) {
        java.util.Calendar day = java.util.Calendar.getInstance();
        day.set(java.util.Calendar.HOUR_OF_DAY, 0); day.set(java.util.Calendar.MINUTE, 0); day.set(java.util.Calendar.SECOND, 0); day.set(java.util.Calendar.MILLISECOND, 0);
        List<ContentValues> log = a.db.markLog(a.cabinet,day.getTimeInMillis(),Integer.MAX_VALUE);
        int ends=0,positions=0,finishing=0;
        for (ContentValues e : log) {
            int sign = Db.b(e, "new_value") ? 1 : -1;
            if (!Db.s(e, "object_code").isEmpty()) positions += sign;
            else if ("done_a".equals(Db.s(e, "field")) || "done_b".equals(Db.s(e, "field"))) ends += sign;
            else if (Db.s(e,"field").startsWith("sleeve")) finishing+=sign;
        }
        a.caption(a.content, "Today");
        LinearLayout c = a.card(a.content);
        c.addView(a.text(log.isEmpty() ? "No progress recorded today" : "Connected wire ends: " + Math.max(0, ends) + " · parts installed: " + Math.max(0, positions)
                +(finishing>0?" · sleeves and finishing: "+finishing:""),16,MainActivity.INK,true));
        if (!log.isEmpty()) {
            // the shift by hour: marks set in each of the last ten hours, the current one last
            int nowHour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY), first = Math.max(0, nowHour - 9);
            int[] perHour = new int[nowHour - first + 1];
            java.util.Calendar at = java.util.Calendar.getInstance();
            for (ContentValues e : log) {
                // marks that stand: an undo line and the mark it undid are not work done this hour
                if (!Db.b(e, "new_value") || Db.b(e, "undone") || e.getAsLong("undo_of") != null) continue;
                at.setTimeInMillis(e.getAsLong("at")); int h = at.get(java.util.Calendar.HOUR_OF_DAY) - first;
                if (h >= 0 && h < perHour.length) perHour[h]++;
            }
            LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, a.dp(64)); hp.topMargin = a.dp(8); hp.bottomMargin = a.dp(4);
            c.addView(Charts.hours(a, perHour, first), hp);
        }
        java.text.SimpleDateFormat time = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT);
        for (int i = 0; i < Math.min(3, log.size()); i++) {
            ContentValues e = log.get(i);
            c.addView(a.text(time.format(new java.util.Date(e.getAsLong("at"))) + " · " + (e.getAsLong("undo_of") != null ? "undone: " : Db.b(e, "new_value") ? "marked: " : "cleared: ") + Db.s(e, "label"), 14, MainActivity.SUB, false));
        }
        if (log.isEmpty()) return;
        LinearLayout r = a.row();
        ContentValues undoable = a.db.lastUndoable(a.cabinet);
        if (undoable!=null) a.rowButton(r,"Undo last action",MontageScreen.undoAction(a,undoable),false);
        a.rowButton(r, "Activity log ›", () -> a.push("journal"), false);
        LinearLayout.LayoutParams rp = a.lp(); rp.topMargin = a.dp(8); c.addView(r, rp);
    }

    /** Under a tile's count: the bar and «подключено 120 из 358». */
    private static void progress(MainActivity a, LinearLayout tile, int done, int total, String what) {
        a.space(tile, 8); tile.addView(a.bar(done, total, total > 0 && done >= total ? MainActivity.OK : MainActivity.ACCENT), a.lp());
        a.space(tile, 4); tile.addView(a.text(what + " " + done + " of " + total, 13, MainActivity.SUB, false));
    }

    /** First stage of the route (in the order of the KD, owner 24.10.2026) or root assembly (a type without a route) with unmarked work; null when everything is marked. */
    static Object[] next(MainActivity a) {
        CabinetProfile prof = CabinetWork.route(a.db, a.cabinet);
        if (prof != null) {
            for (int n = 1; n <= prof.stages.size(); n++) {
                CabinetWork.Progress p = CabinetWork.progress(a.db, a.cabinet, n);
                if (p.total() > 0 && !p.complete()) return new Object[]{n, stageTitle(a, n), p};
            }
            return null;
        }
        for (ContentValues root : a.db.nodes(a.cabinet, -1)) {
            CabinetWork.Progress p = CabinetWork.nodeProgress(a.db, a.cabinet, root);
            if (p.total() > 0 && !p.complete()) return new Object[]{Db.id(root), Db.s(root, "name"), p};
        }
        return null;
    }

    static String stageTitle(MainActivity a, int n) { return n + ". " + CabinetWork.stageTitle(a.db, a.cabinet, n); }

    static void openStage(MainActivity a, int n) { MontageScreen.openStage(a, n); }

    private static void pickStage(MainActivity a) {
        CabinetProfile prof = CabinetWork.route(a.db, a.cabinet);
        int k = prof == null ? 0 : prof.stages.size();
        List<String> names = new ArrayList<>();
        for (int n = 1; n <= k; n++) names.add(stageTitle(a, n) + " · " + CabinetWork.progress(a.db, a.cabinet, n).percentText());
        // the technological route comes with the package of the type (qa/route_card.json)
        boolean eng = MoreScreen.engineering(a) && RouteScreen.route(a).length() > 0;
        if (eng) names.add("Process route · reference");
        a.sheet(new AlertDialog.Builder(a).setTitle("Assembly stage").setItems(names.toArray(new String[0]), (d, i) -> {
            if (i < k) openStage(a, i + 1); else a.push("route");
        }).setNegativeButton("Close", null));
    }

    /** Engineering checks, kept out of the installer's «Работа» (reached from the «Инженер» menu). */
    static void renderEngineering(MainActivity a) {
        Equipment.Model m = Equipment.build(a.db, a.cabinet);
        List<String> all = new ArrayList<>(m.ends.keySet());
        all.sort(Wiring::natCompare);
        a.title(a.content, "Engineering verification");
        LinearLayout v = a.card(a.content);
        a.label(v, "Compare the source value with the observed value and record your assessment.");
        List<String> connectors = new ArrayList<>();
        for (String code : all) if (code.matches(UdxModelRepository.CODE)) connectors.add(code);
        if (connectors.isEmpty()) a.label(v, "No supported connectors to verify in this cabinet.");
        else a.btn(v, "Verify connector contacts…", () -> a.sheet(new AlertDialog.Builder(a).setTitle("Connector").setItems(connectors.toArray(new String[0]), (d, i) -> VerifyScreen.open(a, connectors.get(i))).setNegativeButton("Close", null)), false);
        a.btn(v, "Verification queue · deferred items and rechecks", () -> a.push("fieldqueue"), false);
        a.btn(v, "Source conflicts · " + VerifyScreen.issues(a).length(), () -> a.push("issues"), false);
        a.btn(v, "Connector plugs", () -> a.push("plugs"), false);
        a.btn(v, "Verification log", () -> a.push("inspections"), false);
        a.btn(v, "Connector assembly instructions", () -> a.push("instructions"), false);
    }

}
