package ru.electromontazh.lite;

import android.content.ContentValues;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static ru.electromontazh.lite.MainActivity.*;

/**
 * «Состав шкафа»: the product structure as the composition (Omega) has it — product → assembly units
 * (.010СБ, .020СБ …) → their own positions. A composition row stands for a sub-assembly only when exactly one
 * assembly matches it; the process grouping (top cover, bottom strip, internal equipment) is not part of the tree.
 * Rows are built only for open branches; counts come from one pass over the render's work snapshot.
 */
final class TreeScreen {
    static final String PAGE = "tree";
    /** Keys of open branches in {@link MainActivity#expanded}, apart from the cable keys of «Расключение». */
    static final String KEY = "tree:";
    private TreeScreen() {}

    /** One tree row: a composition position (possibly standing for a sub-assembly) or an assembly without a row of its own. */
    static final class Item {
        final ContentValues part, node;
        final Item parent;
        final String key;
        final List<Item> kids = new ArrayList<>();
        /** Mounted and counted objects, unverified («уточнить») and composition rows in the subtree. */
        int done, total, unverified, rows;
        Item(ContentValues part, ContentValues node, Item parent) {
            this.part = part; this.node = node; this.parent = parent;
            key = part != null ? "p" + Db.id(part) : "n" + Db.id(node);
        }
        boolean check() { return part != null && "check".equals(s(part, "verify")); }
    }

    static final class Model {
        final List<Item> roots = new ArrayList<>(), all = new ArrayList<>();
        final Map<Long, String> partCodes = new HashMap<>();
        final Set<String> installed = new HashSet<>();
    }
    private static Model cached;
    private static List<ContentValues> cachedFor;

    /** The snapshot hands out one node list per render: the same list means the same data, so the model is reused. */
    static Model model(MainActivity a) {
        List<ContentValues> nodes = a.db.allNodes(a.cabinet);
        if (nodes == cachedFor && cached != null) return cached;
        Model m = new Model();
        Map<Long, ContentValues> byId = new HashMap<>();
        for (ContentValues n : nodes) byId.put(Db.id(n), n);
        Map<Long, List<ContentValues>> childNodes = new HashMap<>(), own = new HashMap<>();
        for (ContentValues n : nodes) childNodes.computeIfAbsent(parent(n, byId), k -> new ArrayList<>()).add(n);
        for (List<ContentValues> l : childNodes.values()) l.sort((x, y) -> {
            int order = Integer.compare(x.getAsInteger("sort_order"), y.getAsInteger("sort_order"));
            return order != 0 ? order : Wiring.natCompare(s(x, "name"), s(y, "name"));
        });
        List<ContentValues> parts = a.db.allParts(a.cabinet);
        for (ContentValues p : parts) {
            own.computeIfAbsent(p.getAsLong("assembly_id"), k -> new ArrayList<>()).add(p);
            m.partCodes.put(Db.id(p), CabinetWork.partCode(a.db, a.cabinet, p));
        }
        for (List<ContentValues> l : own.values()) l.sort((x, y) -> Wiring.natCompare(s(x, "pos"), s(y, "pos")));
        // composition links: the row «.010СБ Каркас» stands for the assembly «Каркас»
        List<ContentValues> assemblies = new ArrayList<>();
        for (ContentValues n : nodes) if (own.containsKey(Db.id(n))) assemblies.add(n);
        Map<Long, ContentValues> linkOf = new HashMap<>();
        Set<Long> linked = new HashSet<>();
        for (ContentValues p : parts) {
            ContentValues sub = subAssembly(p, assemblies);
            if (sub != null && linked.add(Db.id(sub))) linkOf.put(Db.id(p), sub);
        }
        Builder b = new Builder(a, m, childNodes, own, linkOf, linked);
        for (ContentValues n : nodes) if (parent(n, byId) < 0 && !linked.contains(Db.id(n))) b.root(n);
        // an assembly reachable only through a broken link loop is still shown, never lost
        for (ContentValues n : assemblies) if (!b.seen.contains(Db.id(n))) b.root(n);
        cached = m; cachedFor = nodes;
        return m;
    }

    private static long parent(ContentValues n, Map<Long, ContentValues> byId) { Long p = n.getAsLong("parent_id"); return p == null || !byId.containsKey(p) ? -1 : p; }

    /**
     * The assembly a composition row stands for: an «…СБ» row whose name is the assembly («Каркас»), whose connector
     * code ends it («Разъём X2» → LA.A01.X2), or whose designation is the panel's (.020СБ → «Панель в сборе №2»).
     * Two candidates are a conflict to check in the sources, so no link is guessed.
     */
    static ContentValues subAssembly(ContentValues part, List<ContentValues> assemblies) {
        String designation = s(part, "designation"), name = s(part, "name").trim();
        if (!designation.endsWith("SB") && !designation.endsWith("СБ")) return null;
        String code = name.regionMatches(true, 0, "Connector ", 0, 10) ? name.substring(10).trim()
                : name.startsWith("Разъём ") || name.startsWith("Разъем ") ? name.substring(7).trim() : "";
        ContentValues found = null;
        for (ContentValues n : assemblies) {
            String node = s(n, "name"), label = CabinetWork.panelLabel(node);
            if (Db.id(n) == part.getAsLong("assembly_id")) continue;
            boolean match = node.equals(name) || !code.isEmpty() && (node.equals(code) || node.endsWith("." + code))
                    || !label.equals(node) && (designation.endsWith(".0" + label + "SB") || designation.endsWith(".0" + label + "СБ"));
            if (!match) continue;
            if (found != null) return null;
            found = n;
        }
        return found;
    }

    private static final class Builder {
        final MainActivity a; final Model m; final Map<Long, List<ContentValues>> childNodes, own; final Map<Long, ContentValues> linkOf; final Set<Long> linked;
        final Set<Long> seen = new HashSet<>();
        final Map<String, Boolean> installed = new HashMap<>();
        final boolean dictated;
        final CabinetProfile prof;
        Builder(MainActivity a, Model m, Map<Long, List<ContentValues>> childNodes, Map<Long, List<ContentValues>> own, Map<Long, ContentValues> linkOf, Set<Long> linked) {
            this.a = a; this.m = m; this.childNodes = childNodes; this.own = own; this.linkOf = linkOf; this.linked = linked;
            prof = CabinetWork.route(a.db, a.cabinet); dictated = prof != null && prof.dictated();
        }
        void root(ContentValues n) {
            int before = m.all.size();
            Item it = build(null, n, null, new HashSet<>());
            // grouping nodes of a dictated tree hold no composition rows of their own
            if (!dictated || it.rows > 0) m.roots.add(it); else m.all.subList(before, m.all.size()).clear();
        }
        private List<ContentValues> list(Map<Long, List<ContentValues>> map, long id) { List<ContentValues> l = map.get(id); return l == null ? Collections.emptyList() : l; }

        Item build(ContentValues part, ContentValues node, Item parent, Set<String> codes) {
            Item it = new Item(part, node, parent);
            Set<String> mine = new HashSet<>();
            if (node != null && marked(node)) mine.add(s(node, "name"));
            else if (part != null) mine.add(m.partCodes.get(Db.id(part)));
            if (part != null) { it.rows = 1; if (it.check()) it.unverified = 1; }
            if (node != null && seen.add(Db.id(node))) {
                for (ContentValues p : list(own, Db.id(node))) add(it, build(p, linkOf.get(Db.id(p)), it, mine));
                for (ContentValues k : list(childNodes, Db.id(node))) if (!linked.contains(Db.id(k))) {
                    Set<String> sub = new HashSet<>(); int before = m.all.size(); Item child = build(null, k, it, sub);
                    if (!dictated || child.rows > 0) { add(it, child); mine.addAll(sub); } else m.all.subList(before, m.all.size()).clear();
                }
            }
            for (String code : mine) if (installed.computeIfAbsent(code, c -> a.db.objectInstalled(a.cabinet, c))) { it.done++; m.installed.add(code); }
            it.total = mine.size();
            codes.addAll(mine);
            m.all.add(it);
            return it;
        }
        private void add(Item it, Item kid) { it.kids.add(kid); it.unverified += kid.unverified; it.rows += kid.rows; }
        /** Only objects with an installation mark of their own (as on their card) count themselves. */
        private boolean marked(ContentValues node) {
            String name = s(node, "name");
            return dictated ? CabinetWork.functional(name) || prof != null && prof.assembly(name) : node.getAsLong("parent_id") == null;
        }
    }

    /** Status of a branch: {text, foreground, background}. */
    static Object[] status(Item it) {
        if (it.total == 0) return new Object[]{"check source", WARN, WARN_BG};
        if (it.done == it.total) return new Object[]{"complete", OK, OK_BG};
        // started work is shown as such; unverified rows matter before the branch is started
        if (it.done > 0) return new Object[]{"in progress", ACCENT, ACCENT_BG};
        if (it.unverified > 0) return new Object[]{"check source", WARN, WARN_BG};
        return new Object[]{"not started", SUB, LINE};
    }

    /** {first line, second line, object code opened by a tap}. */
    static String[] texts(Model m, Item it) {
        String nodeName = it.node == null ? "" : s(it.node, "name"), label = CabinetWork.panelLabel(nodeName);
        if (it.part == null) return new String[]{label, "", nodeName};
        String pos = s(it.part, "pos"), designation = s(it.part, "designation"), name = s(it.part, "name");
        String first = (pos.isEmpty() ? "" : "pos. " + pos) + (designation.isEmpty() ? "" : (pos.isEmpty() ? "" : " · ") + designation);
        if (first.isEmpty()) first = name;
        String second = (first.equals(name) ? "" : name) + (it.node != null && !label.equals(name) && !name.endsWith(label) ? " · " + label : "");
        String code = m.partCodes.get(Db.id(it.part));
        // a plain BOM row opens the assembly it belongs to
        String open = it.node != null ? nodeName : !code.startsWith("BOM|") ? code : it.parent != null ? texts(m, it.parent)[2] : "";
        return new String[]{first, second, open};
    }

    static void open(MainActivity a) { a.push(PAGE); }

    /** A single product opens on its assembly units once per session, like the first level of a PDM structure. */
    private static void openProduct(MainActivity a, Model m) {
        if (a.expanded.add(KEY + "init") && m.roots.size() == 1) a.expanded.add(KEY + m.roots.get(0).key);
    }

    static void render(MainActivity a) {
        Model m = model(a);
        openProduct(a, m);
        a.title(a.content, "Cabinet parts");
        a.label(a.content, "Browse subassemblies and their parts by position.");
        a.space(a.content, 8);
        LinearLayout list = a.col();
        EditText search = WiresScreen.searchField(a, "Find position, designation or subassembly", a.treeSearch, v -> a.treeSearch = v, () -> fill(a, list, m, false));
        search.setContentDescription("Search the cabinet structure");
        a.content.addView(search, a.lp());
        LinearLayout tools = a.row();
        a.rowButton(tools, "Unlock All", () -> { for (Item it : m.all) if (!it.kids.isEmpty()) a.expanded.add(KEY + it.key); fill(a, list, m, false); }, false);
        a.rowButton(tools, "Cut All", () -> { a.expanded.removeIf(k -> k.startsWith(KEY) && !k.equals(KEY + "init")); fill(a, list, m, false); }, false);
        LinearLayout.LayoutParams prm = a.lp(); prm.topMargin = a.dp(8); prm.bottomMargin = a.dp(8);
        a.content.addView(tools, prm);
        DocsScreen.pickBar(a, a.content);
        a.content.addView(list, a.lp());
        fill(a, list, m, false);
    }

    /** Tablet: the tree as a permanent left column beside a card; the open object is revealed and marked. */
    static void index(MainActivity a, LinearLayout box) {
        Model m = model(a);
        openProduct(a, m);
        if (a.node >= 0 && a.treeRevealed != a.node) {
            Item selected = null;
            for (Item it : m.all) if (selected(a, m, it)) { selected = it; break; }
            if (selected != null && !selected.kids.isEmpty()) a.expanded.add(KEY + selected.key); // the open object shows what it is made of
            for (Item p = selected == null ? null : selected.parent; p != null; p = p.parent) a.expanded.add(KEY + p.key);
            a.treeRevealed = a.node;
        }
        LinearLayout list = a.col(); box.addView(list, a.lp());
        fill(a, list, m, true);
        // the open object stays in sight in a long column
        box.post(() -> {
            View selected = list.findViewWithTag(KEY + "selected");
            if (selected != null && box.getParent() instanceof android.widget.ScrollView) ((android.widget.ScrollView) box.getParent()).scrollTo(0, Math.max(0, list.getTop() + selected.getTop() - a.dp(120)));
        });
    }

    private static boolean selected(MainActivity a, Model m, Item it) {
        if (it.node != null) return Db.id(it.node) == a.node;
        if (it.part == null || a.node < 0) return false;
        String code = m.partCodes.get(Db.id(it.part));
        return !code.startsWith("BOM|") && a.db.findNode(a.cabinet, code) == a.node;
    }

    // shortcut: «Раскрыть всё» on a big tree builds every row at once; a RecyclerView-like pool if it gets slow
    static void fill(MainActivity a, LinearLayout list, Model m, boolean compact) {
        list.removeAllViews();
        String query = compact ? "" : Db.lower(a.treeSearch.trim());
        Set<Item> hits = new HashSet<>(), forced = new HashSet<>();
        if (!query.isEmpty()) {
            for (Item it : m.all) {
                String[] t = texts(m, it);
                if (Db.lower(t[0]).contains(query) || Db.lower(t[1]).contains(query) || it.node != null && Db.lower(s(it.node, "name")).contains(query)) {
                    hits.add(it);
                    for (Item p = it.parent; p != null && forced.add(p); p = p.parent) {}
                }
            }
            list.addView(a.text(hits.isEmpty() ? "No matches" : "Convergence: " + hits.size(), 13, SUB, true));
        }
        for (Item root : m.roots) walk(a, list, m, root, 0, compact, forced, hits);
        if (m.roots.isEmpty()) a.label(list, "No parts list is loaded. Select a catalog entry or import a parts list.");
    }

    private static void walk(MainActivity a, LinearLayout list, Model m, Item it, int depth, boolean compact, Set<Item> forced, Set<Item> hits) {
        boolean open = !it.kids.isEmpty() && (a.expanded.contains(KEY + it.key) || forced.contains(it));
        row(a, list, m, it, depth, compact, open, hits.contains(it));
        if (open) for (Item k : it.kids) walk(a, list, m, k, depth + 1, compact, forced, hits);
    }

    /** Indent guides, one per level: the vertical lines of the hierarchy. */
    private static LinearLayout indent(MainActivity a, int depth, boolean compact) {
        LinearLayout r = a.row(); r.setGravity(Gravity.TOP);
        for (int i = 0; i < depth; i++) {
            LinearLayout guide = a.row(); guide.setGravity(Gravity.CENTER_HORIZONTAL);
            View line = new View(a); line.setBackgroundColor(Theme.LINE);
            guide.addView(line, new LinearLayout.LayoutParams(Math.max(1, a.dp(1)), -1));
            r.addView(guide, new LinearLayout.LayoutParams(a.dp(compact ? 10 : 16), -1));
        }
        return r;
    }

    private static void row(MainActivity a, LinearLayout list, Model m, Item it, int depth, boolean compact, boolean open, boolean hit) {
        String[] t = texts(m, it);
        boolean branch = !it.kids.isEmpty(), leaf = it.part != null && !branch;
        Object[] status = branch || it.part == null ? status(it) : null;
        String mark = it.node != null ? CabinetWork.panelLabel(s(it.node, "name")) : "Position";
        LinearLayout r = indent(a, depth, compact);
        r.setMinimumHeight(a.dp(compact ? 48 : 56));
        boolean selected = compact && selected(a, m, it);
        if (selected) r.setTag(KEY + "selected");
        if (hit || selected) r.setBackground(a.outlined(hit ? WARN_BG : ACCENT_BG, hit ? WARN : ACCENT, 8));
        boolean done = leaf && m.installed.contains(m.partCodes.get(Db.id(it.part)));
        TextView arrow = a.text(branch ? (open ? "▾" : "▸") : leaf ? (done ? "✓" : "○") : "", branch ? 20 : 14, done ? OK : SUB, true);
        arrow.setGravity(Gravity.CENTER);
        arrow.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,branch?22:17);
        if (branch) {
            arrow.setContentDescription((open ? "Cut " : "Open ") + (it.node != null ? mark : t[0]));
            arrow.setOnClickListener(v -> { if (!a.expanded.remove(KEY + it.key)) a.expanded.add(KEY + it.key); a.smooth(list); fill(a, list, m, compact); });
        }
        int touch=a.dp(MoreScreen.gloves(a)||!compact?56:48);
        r.addView(arrow,new LinearLayout.LayoutParams(touch,touch));
        LinearLayout body = a.col(); body.setPadding(0, a.dp(6), a.dp(6), a.dp(6));
        boolean tall=compact && a.getResources().getConfiguration().fontScale>1.45f || !compact && a.narrowText();
        LinearLayout head=tall?a.col():a.row();
        head.addView(a.text(t[0],compact?13:15,INK,true),tall?a.lp():a.weight());
        if (it.part != null) head.addView(a.text(fmt(Db.d(it.part, "required")) + " " + s(it.part, "unit"), 12, SUB, true));
        if (compact && status != null) { TextView count = a.text(it.done + "/" + it.total, 12, (int) status[1], true); count.setPadding(a.dp(6), 0, 0, 0); head.addView(count); }
        else if (status != null) a.addBadge(head, a.badge((String) status[0], (int) status[1], (int) status[2]));
        // the side pane has no room for the badge: the name comes first, the check stays in the full tree
        else if (it.check() && !compact) a.addBadge(head, a.badge("Check against the source", WARN, WARN_BG));
        body.addView(head);
        if (!t[1].isEmpty()) { TextView name = a.text(t[1], compact ? 12 : 13, SUB, false); body.addView(name); }
        if (status != null && compact) { LinearLayout.LayoutParams prm = a.lp(); prm.topMargin = a.dp(4); body.addView(a.bar(it.done, it.total, it.done == it.total && it.total > 0 ? OK : ACCENT), prm); }
        else if (status != null) {
            LinearLayout progress=tall?a.col():a.row(); progress.setPadding(0,a.dp(4),0,0);
            TextView count = a.text("installed " + it.done + " of " + it.total, 12, SUB, false); count.setPadding(0, 0, a.dp(8), 0);
            progress.addView(count);
            progress.addView(a.bar(it.done,it.total,it.done==it.total && it.total>0?OK:ACCENT),tall?a.lp():a.weight()); body.addView(progress);
        }
        body.setContentDescription(mark + (it.part == null ? "" : (it.node != null ? " · " : " ") + t[0] + (t[1].isEmpty() ? "" : " · " + t[1]))
                + (status != null ? " · " + status[0] : done ? " · installed" : it.check() ? " · check source" : ""));
        body.setBackground(a.press(null, 8));
        String code = t[2];
        if (!code.isEmpty()) body.setOnClickListener(v -> openObject(a, code, compact));
        // hold a position: a remark on it (wrong part, holes…), the same window as on a contact
        if (!code.isEmpty()) body.setOnLongClickListener(v -> {
            WiresScreen.objectRemark(a, code, t[0] + (t[1].isEmpty() ? "" : " · " + t[1]), it.part == null ? "" : fmt(Db.d(it.part, "required")) + " " + s(it.part, "unit"));
            return true;
        });
        // a plain BOM row has no object of its own: it is printed with its assembly
        boolean object = it.node != null || it.part != null && !m.partCodes.get(Db.id(it.part)).startsWith("BOM|");
        if (a.picking && !compact && object) { DocsScreen.pickBox(a, r, code); body.setOnClickListener(v -> DocsScreen.toggle(a, code)); }
        r.addView(body, a.weight());
        list.addView(r, a.lp());
    }

    /** From the tree page Back returns to the tree; the tablet column only switches the card beside it. */
    static void openObject(MainActivity a, String code, boolean fromIndex) {
        if (fromIndex) MontageScreen.openHandbookNode(a, code);
        else MontageScreen.openFromList(a, code);
    }
}
