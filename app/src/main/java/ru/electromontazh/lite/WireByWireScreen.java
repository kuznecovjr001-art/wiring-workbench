package ru.electromontazh.lite;

import android.content.ContentValues;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static ru.electromontazh.lite.MainActivity.*;

/**
 * «Провод за проводом»: the assembler does not look for a wire, the app leads through one queue — a node, a harness
 * or a panel — one large card at a time. Marks go through {@link WiresScreen#mark}, so the undo strip reverts them.
 */
final class WireByWireScreen {
    private WireByWireScreen() {}

    /** Wires put aside with «Пропустить» in this run of the app; they come after the others. */
    static final Set<Long> skipped = new HashSet<>();

    /** «Пропустить» is kept per cabinet and survives a restart of the app (audit 07.11.2026, С10). */
    static void loadSkipped(android.content.Context c, long cabinet) {
        OwnerPreferences.loadSkipped(c, cabinet, skipped);
    }

    private static void saveSkipped(MainActivity a) {
        OwnerPreferences.saveSkipped(a, a.cabinet, skipped);
    }

    /** The wire a mark finished and left by itself: «Отменить» brings the card back to it (owner 24.10.2026). */
    static long returnTo = -1;

    /** When a mark moved the card on by itself: the second tap of a double tap lands on the next wire's button. */
    static long advancedAt = -1;
    static final long DOUBLE_TAP_MS = 600;

    /** Route of the cabinet's type for «pstage:N» queues (a type's own stages from its data file); null otherwise. */
    static CabinetProfile profile; // the route of the open pstage queue, set by scoped (a test may set it)

    /** Ends of a node queue that are attached in the node (bit 1 = A, 2 = B), from its match prefixes, not its name. */
    private static final Map<Long, Integer> nodeEnds = new HashMap<>();

    /** Undo strip on this screen: the reverted mark's wire is shown again instead of the one the queue moved on to. */
    static void undone(MainActivity a) {
        if ("wire".equals(a.page) && returnTo >= 0) a.wireCurrent = returnTo;
        returnTo = -1; advancedAt = -1;
    }

    /** Scope: "" whole cabinet, "dev:CODE" node or device, "panel:KEY" map panel, "harness:NAME" harness, "pstage:N" the queue of stage N of the route. */
    static void open(MainActivity a,String scope) {
        a.wireScope=scope;
        resetFilters(a);
        a.push("wire");
    }

    private static void resetFilters(MainActivity a) {
        a.wireOpen=true;
        a.wireCurrent=-1;
        a.wireQuery="";
        a.wireProblems=false;
        returnTo=advancedAt=-1;
    }

    private static int stageIndex(String scope,CabinetProfile route) {
        if (route==null || !scope.startsWith("pstage:")) return -1;
        try {
            int number=Integer.parseInt(scope.substring(7));
            return number>0 && number<=route.stages.size()?number-1:-1;
        } catch (NumberFormatException ignored) { return -1; }
    }

    static boolean hasSleeve(String scope,ContentValues w) {
        if (!scope.startsWith("pstage:")) return true;
        int stage=stageIndex(scope,profile);
        return stage>=0 && profile.sleeveStages(w).contains(stage);
    }

    /** Map device of an end, or null for a special / empty point. */
    static Layout.Placed place(Layout.Result L, ContentValues w, boolean isA) {
        String key = Equipment.key(L.route, Db.s(w, isA ? "from_point" : "to_point"));
        return key == null ? null : L.placed.get(key);
    }

    /** Wires of the scope that have an operation; bFirst gets the ones whose scope end is B (B is their sort end). */
    static List<ContentValues> scoped(MainActivity a, String scope, Layout.Result L, Map<Long, Boolean> bFirst) {
        List<ContentValues> all = new ArrayList<>(), out = new ArrayList<>();
        if (scope.startsWith("dev:")) {
            Map<Long, Integer> att = MontageScreen.attachedHere(a, scope.substring(4), all);
            nodeEnds.clear(); nodeEnds.putAll(att);
            for (ContentValues w : all) bFirst.put(Db.id(w), att.get(Db.id(w)) == 2);
        } else all = a.db.wires(a.cabinet);
        profile = scope.startsWith("pstage:") ? CabinetWork.route(a.db, a.cabinet) : null;
        for (ContentValues w : all) {
            if (Db.state(w).required() == 0) continue;
            if (scope.startsWith("harness:") && !Db.s(w, "harness").equals(scope.substring(8))) continue;
            if (scope.startsWith("pstage:")) {
                int mask = mask(scope, w);
                if (mask==0 && !hasSleeve(scope,w)) continue;
                bFirst.put(Db.id(w), mask == 2);
            }
            if (scope.startsWith("panel:")) {
                String k = scope.substring(6);
                Layout.Placed pa = place(L, w, true), pb = place(L, w, false);
                boolean onA = pa != null && k.equals(pa.panel), onB = pb != null && k.equals(pb.panel);
                if (!onA && !onB) continue;
                bFirst.put(Db.id(w), !onA);
            }
            out.add(w);
        }
        return out;
    }

    /**
     * Queue order: devices with a real place (STEP, owner, confirmed) first — panel by panel, top to bottom, left to
     * right — then the rest; ties and unplaced devices in natural order of device, contact and designation.
     */
    static void order(List<ContentValues> q, Map<Long, Boolean> bFirst, Layout.Result L) {
        List<String> panels = new ArrayList<>(L.panels.keySet());
        Set<String> real = new HashSet<>(Arrays.asList(Layout.STEP, Layout.MANUAL, Layout.CONFIRMED));
        Map<Long, Object[]> keys = new HashMap<>();
        for (ContentValues w : q) {
            boolean b = Boolean.TRUE.equals(bFirst.get(Db.id(w)));
            Layout.Placed p = place(L, w, !b);
            boolean placed = p != null && real.contains(p.status) && p.x >= 0 && p.y >= 0;
            // a DIN rail row shares y up to the map's snap step; without banding a 0.001 difference would break left-to-right
            keys.put(Db.id(w), new Object[]{placed ? 0 : 1, placed ? panels.indexOf(p.panel) : 0, placed ? Math.round(p.y / Layout.SNAP) : 0, placed ? p.x : 0f,
                    Wiring.normPos(Db.s(w, b ? "to_point" : "from_point")), Db.s(w, b ? "to_pin" : "from_pin"), WiresScreen.designation(w)});
        }
        q.sort((x, y) -> {
            Object[] kx = keys.get(Db.id(x)), ky = keys.get(Db.id(y));
            for (int i = 0; i < 4; i++) { int c = Float.compare(((Number) kx[i]).floatValue(), ((Number) ky[i]).floatValue()); if (c != 0) return c; }
            for (int i = 4; i < 7; i++) { int c = Wiring.natCompare((String) kx[i], (String) ky[i]); if (c != 0) return c; }
            return Long.compare(Db.id(x), Db.id(y));
        });
    }

    /**
     * Current card: the wire kept from before unless advancing; otherwise the next one after it (cyclic) that is
     * not done when {@code open}, preferring not skipped ones. Null when nothing is left.
     */
    static ContentValues pick(List<ContentValues> q, long current, boolean open, Set<Long> skipped, boolean advance) {
        return pick(q, current, open, skipped, advance, w -> Db.state(w).complete());
    }

    /** Ends this queue owns: a stage queue only its stage's ends (bit 1 = A, 2 = B), every other queue both. */
    static int mask(String scope, ContentValues w) {
        if (scope.startsWith("pstage:")) {
            int i=stageIndex(scope,profile);
            return i<0?0:profile.ends(w,i);
        }
        if (scope.startsWith("dev:")) {
            // the connector or device being wired: its own ends only (owner 25.10.2026); an assembly node — the ends its
            // devices hold (audit 26.10.2026: by name alone a node queue showed both ends)
            String code = scope.substring(4);
            int m = (Wiring.matchesAny(Wiring.normPos(Db.s(w, "from_point")), code) ? 1 : 0) | (Wiring.matchesAny(Wiring.normPos(Db.s(w, "to_point")), code) ? 2 : 0);
            Integer att = nodeEnds.get(Db.id(w));
            return m != 0 ? m : att != null && att != 0 ? att : 3;
        }
        return 3;
    }

    /**
     * Done in this queue: a stage queue counts only its own ends and the sleeves the stage counter counts (grounding
     * stage; a reserve / open core without device ends in queue 7 — audit 25.10.2026: «все подключены» with open
     * cambrics), so a wire whose far end belongs to another stage is not held open — nor finished — by that end.
     */
    static boolean done(String scope, ContentValues w) {
        return doneHere(w,mask(scope,w),hasSleeve(scope,w));
    }

    static boolean doneHere(ContentValues w,int mask,boolean sleeves) {
        Wiring.State state=Db.state(w);
        return ((mask & 1)==0 || !state.needA || state.doneA)
                && ((mask & 2)==0 || !state.needB || state.doneB)
                && (!sleeves || state.sleevesComplete());
    }

    static ContentValues pick(List<ContentValues> q, long current, boolean open, Set<Long> skipped, boolean advance, java.util.function.Predicate<ContentValues> done) {
        int at = -1;
        for (int i = 0; i < q.size(); i++) if (Db.id(q.get(i)) == current) at = i;
        if (at >= 0 && !advance) return q.get(at);
        for (int pass = 0; pass < 2; pass++)
            for (int i = 1; i <= q.size(); i++) {
                ContentValues w = q.get(Math.floorMod(at + i, q.size()));
                if (Db.id(w) == current || open && done.test(w) || pass == 0 && skipped.contains(Db.id(w))) continue;
                return w;
            }
        return at >= 0 && !(open && done.test(q.get(at))) ? q.get(at) : null;
    }

    static void render(MainActivity a) {
        if (a.wireScope.startsWith("pstage:") && stageIndex(a.wireScope,CabinetWork.route(a.db,a.cabinet))<0) {
            a.wireCurrent=-1;
            a.title(a.content,"Stage unavailable");
            a.label(a.content,"Choose a valid stage for this cabinet.");
            a.btn(a.content,"Back to Wiring",()->a.openTab("equipment"),true);
            return;
        }
        Equipment.Model m = Equipment.build(a.db, a.cabinet);
        Layout.Result L = Layout.resolve(a.db, a.cabinet, m);
        Map<Long, Boolean> bFirst = new HashMap<>();
        List<ContentValues> all = scoped(a, a.wireScope, L, bFirst);
        order(all, bFirst, L);
        a.allRowsCheck = false;
        a.wireFlags = a.db.wireFlags(a, a.cabinet);
        boolean compact = a.shortWindow() || a.narrowText();
        LinearLayout filters = compact ? a.col() : a.content;
        String[][] options = scopes(a, L);
        if (compact) {
            String scope = "";
            for (String[] option : options) if (option[0].equals(a.wireScope)) scope = option[1];
            String summary = (scope.isEmpty() ? "Conductors" : scope) + " · Search and Filters";
            boolean collapsed = a.wireQuery.isEmpty() && !a.wireProblems;
            Button show = a.button(summary + (collapsed ? " ▾" : " ▴"), () -> {}, false);
            show.setContentDescription("Wire-by-wire connection. " + summary);
            filters.setVisibility(collapsed ? android.view.View.GONE : android.view.View.VISIBLE);
            show.setOnClickListener(v -> {
                boolean visible = filters.getVisibility() == android.view.View.VISIBLE;
                filters.setVisibility(visible ? android.view.View.GONE : android.view.View.VISIBLE);
                show.setText(summary + (visible ? " ▾" : " ▴"));
            });
            a.content.addView(show, a.lp()); a.content.addView(filters, a.lp());
        } else a.title(a.content, "Wire-by-wire connection");
        filters.addView(a.chips(options, a.wireScope, k -> { a.wireScope = k; a.wireCurrent = -1; advancedAt = -1; a.render(); }));
        LinearLayout body = a.col();
        // Keep navigation pinned only while it leaves enough space for the contact.
        LinearLayout nav = a.row(); nav.setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(4));
        // the fitter's own search: cable, core, device, contact (owner task 26.10.2026), the queue narrows as he types
        android.widget.EditText find = WiresScreen.searchField(a, a.narrowText() ? "Searching the wire" : "Cable, conductor, break or contact", a.wireQuery, value->{
            a.wireQuery=value;
            a.wireCurrent=-1;
            if (a.queueHeading!=null) a.queueHeading.accept(null);
            body.removeAllViews();
            nav.setVisibility(android.view.View.GONE);
        },()->fill(a,body,nav,all,filter(a,all)));
        find.setContentDescription("Search conductors in queue");
        LinearLayout opts = a.row();
        // landscape tablet: search and the two filters share a row, the card gets the height (review 08.11.2026)
        if (a.rail()) opts.addView(find, new LinearLayout.LayoutParams(0, -2, 1.3f)); else filters.addView(find, a.lp());
        // short words on the two filters: on a 360 dp phone «Только неподключённые» broke inside the word
        android.widget.Button open=a.toggle("Not connected",a.wireOpen,()->{
            a.wireOpen=!a.wireOpen;
            if (a.wireOpen) {
                for (ContentValues row:all) if (Db.id(row)==a.wireCurrent && done(a.wireScope,row)) {
                    a.wireCurrent=-1; break;
                }
            }
            a.render();
        });
        open.setContentDescription("Show only unconnected wires" + (a.wireOpen ? ": included" : ": off"));
        android.widget.Button problems = a.toggle("Challenges", a.wireProblems, () -> { a.wireProblems = !a.wireProblems; a.wireCurrent = -1; a.render(); });
        problems.setContentDescription("Show only the trouble wires: comment, discrepancy, check the document" + (a.wireProblems ? ": included" : ": off"));
        if (a.narrowText()) {
            opts.setOrientation(LinearLayout.VERTICAL);
            opts.addView(open, a.lp());
            a.space(opts, 4);
            opts.addView(problems, a.lp());
        } else {
            a.rowButton(opts, open);
            a.rowButton(opts, problems);
        }
        filters.addView(opts);
        a.content.addView(body, a.lp());
        if (compact) {
            nav.setPadding(0, a.dp(8), 0, 0);
            a.content.addView(nav, a.lp());
        } else a.root.addView(nav, a.lp());
        fill(a,body,nav,all,filter(a,all));
    }

    /**
     * A problem the fitter should see before he connects: an open remark, a mismatch found by a check, a row to check
     * against the document, or a conductor whose other end is not in the table.
     */
    static boolean problem(MainActivity a, ContentValues w) {
        int flags = a.wireFlags == null ? 0 : a.wireFlags.getOrDefault(Db.id(w), 0);
        return (flags & (Db.FLAG_REMARK | Db.FLAG_MISMATCH)) != 0 || !"ok".equals(Db.s(w, "verify")) || Db.state(w).otherEndUnknown();
    }

    static List<ContentValues> filter(MainActivity a, List<ContentValues> all) {
        List<ContentValues> out = new ArrayList<>();
        for (ContentValues w : all) if (WiresScreen.searchMatches(w, a.wireQuery) && (!a.wireProblems || problem(a, w))) out.add(w);
        return out;
    }

    /** A mark changes the shared row, never the positions used to order the queue. */
    private static void fill(MainActivity a,LinearLayout body,LinearLayout nav,List<ContentValues> all,List<ContentValues> q) {
        body.removeAllViews();
        nav.removeAllViews();
        nav.setVisibility(android.view.View.GONE);
        Runnable refresh=()->{
            fill(a,body,nav,all,q);
            a.popMark=null;
        };
        boolean narrowed=(!a.wireQuery.trim().isEmpty() || a.wireProblems) && (q.isEmpty() || q.size()<all.size());
        int done = 0;
        for (ContentValues w : q) if (done(a.wireScope, w)) done++;
        android.widget.TextView progress=a.label(body,(narrowed?"By Filter · ":"")+"Connected "+done+" of "+q.size()
                +(a.shortWindow() || a.narrowText()?"":" wire in line"));
        if (!q.isEmpty()) body.addView(a.bar(done, q.size(), done == q.size() ? OK : ACCENT), a.lp());
        a.space(body, 8);
        ContentValues w = pick(q, a.wireCurrent, a.wireOpen, skipped, false, x -> done(a.wireScope, x));
        if (a.queueHeading!=null) a.queueHeading.accept(w);
        if (w == null) {
            LinearLayout c = a.card(body);
            a.wireCurrent=-1;
            if (!narrowed) QueueReturn.remember(a,null);
            if (narrowed) {
                int remaining=0;
                for (ContentValues wire:all) if (!done(a.wireScope,wire)) remaining++;
                c.addView(a.text(q.isEmpty()?"No matches":"The sample has all been marked.",20,INK,true));
                a.label(c,"Remaining in queue: "+remaining+" of "+all.size()+" wire");
                a.btn(c,"Clear filters",()->{resetFilters(a); a.render();},true);
            } else {
                c.addView(a.text(q.isEmpty()?"There are no wires in this line to install.":"✓ All the lines of this line are connected",
                        20,q.isEmpty()?SUB:OK,true));
            }
            a.btn(c,"Return",a::back,!narrowed);
            return;
        }
        a.wireCurrent = Db.id(w);
        if (!done(a.wireScope,w)) QueueReturn.remember(a,w);
        String position = "Conductor " + (q.indexOf(w) + 1) + " of " + q.size() + (skipped.contains(Db.id(w)) ? " · was missed" : "");
        if (a.shortWindow()) progress.setText(position + "  ·  Connected " + done);
        else a.label(body, position);
        LinearLayout c = a.card(body);
        WiresScreen.header(a, c, w, 22);
        a.space(c, 8);
        // a long press on the card: the same journaled correction of length, section, mark as on the connector card
        c.setOnLongClickListener(v -> { WiresScreen.wireActions(a, w, ""); return true; });
        int own = mask(a.wireScope, w);
        long id = Db.id(w);
        // a mark that finishes the wire in this queue moves on by itself; «Отменить» below brings the mark back
        CabinetGuard target=new CabinetGuard(a);
        java.util.function.Consumer<String> marked = field -> {
            if (id!=a.wireCurrent || !"wire".equals(a.page) || !target.current(a)) { a.toast("Open up the current guide"); return; }
            // audit 26.10.2026: a double tap marked two wires — the card had moved on under the finger
            long since = android.os.SystemClock.uptimeMillis() - advancedAt;
            if (advancedAt >= 0 && since >= 0 && since < DOUBLE_TAP_MS) { a.toast("Double touch: One conductor marked"); return; }
            boolean on = !Db.b(w, field);
            WiresScreen.mark(a, w, field, on);
            returnTo = -1;
            if (on && done(a.wireScope, w)) { next(a, q, id, refresh); returnTo = id; advancedAt = android.os.SystemClock.uptimeMillis(); } else refresh.run();
        };
        // only where the contact goes in this card (owner 25.10.2026): the other end, length and section — on a tap
        // landscape tablet: «Откуда» and «Куда» side by side, so both «Подключить» stay above the bar (review 08.11.2026)
        boolean pair = (own & 3) == 3 && a.rail();
        LinearLayout ends = c;
        if (pair) { ends = a.row(); c.addView(ends, a.lp()); }
        if ((own & 1) != 0) end(a, ends, w, true, marked, a.tablet() && !pair);
        if ((own & 2) != 0) end(a, ends, w, false, marked, a.tablet() && !pair);
        Wiring.State st = Db.state(w);
        if (st.needSleeve && hasSleeve(a.wireScope,w)) big(a, c, a.toggle(Wiring.sleeveLabel(Db.s(w, "kind"), false, st.needSleeve2), st.sleeve, () -> marked.accept("sleeve_done")));
        if (st.needSleeve2 && hasSleeve(a.wireScope,w)) big(a, c, a.toggle(Wiring.sleeveLabel(Db.s(w, "kind"), true, true), st.sleeve2, () -> marked.accept("sleeve_b_done")));
        nav.setVisibility(android.view.View.VISIBLE);
        // 64 dp under the thumb, taller when a large font wraps the words
        java.util.function.Consumer<Boolean> move=skipIt->{
            if (id!=a.wireCurrent || !"wire".equals(a.page) || !target.current(a)) return;
            returnTo=-1;
            if (skipIt ? skipped.add(id) : skipped.remove(id)) saveSkipped(a);
            next(a,q,id,refresh);
        };
        Button skip=a.button("Skip",()->move.accept(true),false);
        Button go=a.button("Next conductor ›",()->move.accept(false),false);
        // what a long press opened is also a visible button, under the thumb with the way on: 3D, schemes, source, remark
        Button more = a.button("More ⋮", () -> WiresScreen.wireActions(a, w, ""), false);
        more.setContentDescription("Another lead " + WiresScreen.designation(w) + ": 3D, diagram, source, comment");
        for (Button b : new Button[]{more, skip, go}) { b.setMinHeight(a.dp(64)); b.setMinimumHeight(a.dp(64)); }
        if (a.narrowText()) {
            nav.setOrientation(LinearLayout.VERTICAL);
            nav.addView(go, a.lp());
            a.space(nav, 6);
            nav.addView(skip, a.lp());
            a.space(nav, 6);
            nav.addView(more, a.lp());
            return;
        }
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-2, -2); mp.rightMargin = a.dp(8);
        nav.addView(more, mp);
        nav.addView(skip, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1); p.leftMargin = a.dp(8);
        nav.addView(go, p);
    }

    private static void next(MainActivity a, List<ContentValues> q, long id, Runnable refresh) {
        ContentValues n = pick(q, id, a.wireOpen, skipped, true, x -> done(a.wireScope, x));
        if (n != null && Db.id(n) == id) a.toast("No other wires in line.");
        a.wireCurrent = n == null ? -1 : Db.id(n); // null: everything is done, the card gives way to «все отмечены»
        refresh.run();
    }

    /** Whole cabinet, the opened node, every panel and harness that has a wire end. */
    private static String[][] scopes(MainActivity a, Layout.Result L) {
        List<String[]> out = new ArrayList<>();
        if (a.wireScope.startsWith("dev:")) out.add(new String[]{a.wireScope, a.wireScope.substring(4)});
        CabinetProfile route = CabinetWork.route(a.db, a.cabinet);
        if (a.wireScope.startsWith("pstage:") && route != null) {
            int n=stageIndex(a.wireScope,route)+1;
            if (route.stages.get(n - 1).queue.isEmpty()) out.add(new String[]{a.wireScope, "Phase " + n + ". " + route.stages.get(n - 1).title});
        }
        out.add(new String[]{"", "The entire cabinet"});
        // the queues of «Расключение»: stages of the route that name one (route.json queue)
        if (route != null) for (int n = 1; n <= route.stages.size(); n++) if (!route.stages.get(n - 1).queue.isEmpty()) out.add(new String[]{"pstage:" + n, route.stages.get(n - 1).queue});
        Set<String> panels = new HashSet<>();
        Set<String> harness = new TreeSet<>(Wiring::natCompare);
        for (ContentValues w : a.db.wires(a.cabinet)) {
            for (boolean isA : new boolean[]{true, false}) { Layout.Placed p = place(L, w, isA); if (p != null) panels.add(p.panel); }
            if (!Db.s(w, "harness").isEmpty()) harness.add(Db.s(w, "harness"));
        }
        for (Layout.Panel p : L.panels.values()) if (panels.contains(p.key)) out.add(new String[]{"panel:" + p.key, p.title});
        for (String h : harness) out.add(new String[]{"harness:" + h, "Harness " + h});
        return out.toArray(new String[0][]);
    }

    /**
     * The end landed in this card in large type: the contact, lug and marker text from the row, the mark button. A tap
     * on the contact shows length, section, mark and the other end (with the way to it); nothing else is on the card.
     */
    private static void end(MainActivity a, LinearLayout c, ContentValues w, boolean isA, java.util.function.Consumer<String> marked, boolean beside) {
        String point = Db.s(w, isA ? "from_point" : "to_point");
        boolean real = Wiring.isRealPoint(point);
        LinearLayout r = a.col(), block = r;
        // tablet: «Подключить» beside the contact, not under it — under it the button went below the bar (review 08.11.2026)
        if (real && beside) { block = a.row(); block.setGravity(android.view.Gravity.CENTER_VERTICAL); block.addView(r, new LinearLayout.LayoutParams(0, -2, 1)); }
        // prototype wire card: the start end on the info tint, the other on raised graphite, contacts in big mono
        block.setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12));
        block.setBackground(a.shape(isA ? Theme.INFO_BG : Theme.ELEVATED, 14));
        TextView eyebrow = a.text("CONTACT · Details ›", 12, SUB, true); eyebrow.setLetterSpacing(0.08f);
        r.addView(eyebrow);
        // the system font already enlarges it at 150 % and more: 28 sp × 2 would not fit «LA.A01.X10 : A1» on a phone
        boolean large = a.narrowText() || a.getResources().getConfiguration().fontScale > 1.45f;
        TextView contact = real ? a.mono(Db.endText(w, isA), large ? 20 : 28, INK) : a.text(FieldRecords.freeEnd(w,isA), large ? 18 : 24, SUB, true);
        r.addView(contact);
        String place=Db.s(w,isA?"from_place":"to_place").trim();
        if (!place.isEmpty() && !Wiring.isPanelGround(point)) r.addView(a.text("Place "+place,15,INK,true));
        String other = Db.s(w, isA ? "to_point" : "from_point");
        String otherDev = Wiring.isRealPoint(other) ? Wiring.normPos(other) : "";
        android.view.View.OnClickListener details=v->WiresScreen.wireDetails(a,w,otherDev);
        contact.setOnClickListener(details);
        eyebrow.setOnClickListener(details);
        contact.setMinimumHeight(a.dp(MoreScreen.gloves(a)?56:48));
        contact.setGravity(android.view.Gravity.CENTER_VERTICAL);
        contact.setContentDescription(WiresScreen.endText(w, isA) + ": details of the wire");
        String equip = real ? WiresScreen.equipName(a, point) : "";
        if (!equip.isEmpty()) r.addView(a.text(equip, 14, ACCENT, false));
        String term = Db.s(w, isA ? "termin_a" : "termin_b");
        if (!term.isEmpty()) r.addView(a.text("Termination: " + term, 16, INK, false));
        String side = isA ? Printing.SIDE_A : Printing.SIDE_B;
        if (Printing.hasEnd(w, side)) r.addView(a.mono("Labeling: " + Printing.labelText(w, side, Printing.T_CORE), 16, INK));
        if (real) {
            String field = isA ? "done_a" : "done_b";
            boolean done = Db.b(w, field);
            Button b = a.toggle(done ? "Connected" : "Connect", done, () -> { a.popMark = "Connected"; marked.accept(field); }, R.drawable.ic_plug, R.drawable.ic_plug_on);
            if (!done) {
                // Keep navigation secondary. The actual work action stays next to its full address.
                b.setBackground(a.press(a.shape(Theme.STEEL,14),14));
                b.setTextColor(Theme.ON_STEEL);
                android.text.SpannableString caption=new android.text.SpannableString("○ Mark connected");
                caption.setSpan(a.iconSpan(R.drawable.ic_plug,Theme.ON_STEEL,22),0,1,0);
                b.setText(caption);
            }
            b.setContentDescription((isA ? "From " : "To ") + WiresScreen.endText(w, isA) + (done ? ": connected" : ": unconnected"));
            if (block == r) big(a, r, b);
            else {
                b.setTextSize(18); b.setMinHeight(a.dp(64)); b.setMinimumHeight(a.dp(64));
                LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(a.dp(220), -2); bp.leftMargin = a.dp(12); block.addView(b, bp);
            }
        }
        boolean pair = c.getOrientation() == LinearLayout.HORIZONTAL;
        LinearLayout.LayoutParams p = pair ? new LinearLayout.LayoutParams(0, -1, 1) : a.lp(); p.bottomMargin = a.dp(8);
        if (pair && c.getChildCount() > 0) p.leftMargin = a.dp(8);
        c.addView(block, p);
    }

    /** Glove / stylus size: full width, 64 dp. */
    private static void big(MainActivity a, LinearLayout parent, Button b) {
        b.setTextSize(18); b.setMinHeight(a.dp(64)); b.setMinimumHeight(a.dp(64));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.topMargin = a.dp(6); parent.addView(b, p);
    }
}
