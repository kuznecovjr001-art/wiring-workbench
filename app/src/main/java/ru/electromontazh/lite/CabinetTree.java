package ru.electromontazh.lite;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * «Состав» of the cabinet 3D: the assembly units of the specification (…010СБ, …020СБ, UD.X071…, LA.A01, X2…) with
 * their parts grouped by name, then equipment outside the units, consumables and reference parts. Structure comes from
 * the model tree, labels of the units from the specification. Visibility is a set of hidden scene nodes where a hidden
 * node hides its whole subtree; showing a part inside a hidden unit splits the unit into its other children.
 */
final class CabinetTree {
    static final class Row {
        final String key, label;
        /** Scene nodes this row shows or hides (its leaves); never empty. */
        final List<String> nodes = new ArrayList<>();
        final List<Row> kids = new ArrayList<>();
        /** Stage of the fitter's route (1…10) at which this row is installed; 0 when the model cannot tell. */
        int stage;
        Row(String key, String label) { this.key = key; this.label = label; }
    }

    static final String EQUIPMENT = "EQUIPMENT", CONSUMABLES = "CONSUMABLES", REFERENCE = "REFERENCE";
    /** Piled-up consumables of the STEP: hundreds of ties and lugs nobody looks for on the model. */

    final List<Row> roots = new ArrayList<>();
    private final CabinetSceneManifest m;
    /** How the type's model names its units and stages (model.json tree). */
    private final TypeModel.Tree rules;
    private final Map<String, String> byPath = new HashMap<>();
    private final Map<String, List<String>> children = new HashMap<>();

    private CabinetTree(CabinetSceneManifest m, TypeModel.Tree rules) {
        this.m = m; this.rules = rules;
        for (CabinetSceneManifest.Node n : m.nodes.values()) if (n.inScene) byPath.put(n.path, n.node);
        for (CabinetSceneManifest.Node n : m.nodes.values()) {
            if (!n.inScene) continue;
            int cut = n.path.lastIndexOf('/');
            if (cut > 0) children.computeIfAbsent(n.path.substring(0, cut), k -> new ArrayList<>()).add(n.node);
        }
    }

    /** @param specNames unit number ("010", "050"…) → name of the unit's row of the specification (rules.unitDesignation) */
    static CabinetTree build(CabinetSceneManifest m, TypeModel.Tree rules, Map<String, String> specNames) {
        CabinetTree t = new CabinetTree(m, rules);
        // tops: nodes right under the cabinet root; loose bodies (UNMATCHED, no path) join the top their select lies in
        Map<String, List<String>> owned = new LinkedHashMap<>();
        List<String> loose = new ArrayList<>();
        for (CabinetSceneManifest.Node n : m.nodes.values()) {
            if (!n.inScene) continue;
            if (depth(n) == 1) owned.computeIfAbsent(n.node, k -> new ArrayList<>());
        }
        for (CabinetSceneManifest.Node n : m.nodes.values()) {
            if (!n.inScene || depth(n) != 0 || t.children.containsKey(n.path)) continue;
            String top = t.topOf(m.nodes.get(n.select));
            if (top != null && owned.containsKey(top)) owned.get(top).add(n.node); else loose.add(n.node);
        }
        List<Row> units = new ArrayList<>();
        Map<String, Row> equipment = new LinkedHashMap<>(), consumables = new LinkedHashMap<>();
        Row reference = new Row(REFERENCE, "Reference details (not included in the)");
        for (Map.Entry<String, List<String>> e : owned.entrySet()) {
            CabinetSceneManifest.Node top = m.nodes.get(e.getKey());
            String suffix = rules.suffix(top.name);
            if (suffix != null || rules.groups.containsKey(top.group)) units.add(t.unit(top, suffix, specNames, e.getValue()));
            else if ("REFERENCE_ONLY".equals(top.group)) { reference.nodes.add(top.node); reference.nodes.addAll(e.getValue()); }
            else {
                String name = clean(top.name);
                Row r = (rules.consumable(name) ? consumables : equipment).computeIfAbsent(name, k -> new Row(k, k));
                r.nodes.add(top.node); r.nodes.addAll(e.getValue());
            }
        }
        // a loose body with no top of its own goes to the unit of its group when that group has exactly one unit
        for (String node : loose) {
            Row home = null; int seen = 0;
            for (Row u : units) if (m.nodes.get(u.key).group.equals(m.nodes.get(node).group)) { home = u; seen++; }
            if (seen == 1) home.nodes.add(node);
            else equipment.computeIfAbsent("Model bodies without name", k -> new Row(k, k)).nodes.add(node);
        }
        units.sort((a, b) -> Integer.compare(t.order(m.nodes.get(a.key)), t.order(m.nodes.get(b.key))));
        t.roots.addAll(units);
        Row outside = group(EQUIPMENT, "Equipment outside subassemblies", equipment.values());
        // only the words of outside_stages give a stage (grounding kits); the rest stands outside any unit and the model does not say when
        for (Row r : outside.kids) r.stage = rules.outsideStage(r.label);
        t.roots.add(outside);
        t.roots.add(group(CONSUMABLES, "Dischargers: Tenders, tips", consumables.values()));
        if (!reference.nodes.isEmpty()) t.roots.add(reference);
        t.roots.removeIf(r -> r.nodes.isEmpty());
        return t;
    }

    /** A unit row: label from the specification, its parts grouped by name («Контакт КГ-16-1,5 × 18»). */
    private Row unit(CabinetSceneManifest.Node top, String suffix, Map<String, String> specNames, List<String> loose) {
        String spec = suffix == null ? null : specNames.get(suffix);
        String label = suffix == null ? rules.groups.get(top.group)[0] + " · " + clean(top.name)
                : rules.label(suffix) + " · " + (spec != null ? spec : clean(top.name).replaceFirst("^[^·]+ · ", "") + " (model)");
        Row u = new Row(top.node, label);
        Map<String, Row> parts = new LinkedHashMap<>();
        for (String c : children.getOrDefault(top.path, java.util.Collections.emptyList())) {
            String name = clean(m.nodes.get(c).name);
            parts.computeIfAbsent(name, k -> new Row(top.node + "|" + k, k)).nodes.add(c);
        }
        if (!loose.isEmpty()) parts.computeIfAbsent("Model bodies without name", k -> new Row(top.node + "|" + k, k)).nodes.addAll(loose);
        for (Row p : parts.values()) { Row c = counted(p); c.stage = rules.stage(suffix, top.group, p.label); u.kids.add(c); u.nodes.addAll(p.nodes); }
        if (u.nodes.isEmpty()) u.nodes.add(top.node);
        if (u.kids.isEmpty()) u.stage = rules.stage(suffix, top.group, u.label);
        return u;
    }

    /** Rows that carry a stage: parts of units (a unit itself when it has none) and equipment outside units. */
    private List<Row> staged() {
        List<Row> out = new ArrayList<>();
        for (Row r : roots) {
            if (r.kids.isEmpty()) out.add(r);
            for (Row k : r.kids) out.add(k);
        }
        out.removeIf(r -> r.stage == 0);
        return out;
    }

    /** Scene nodes the model cannot place in a stage: harnesses, covers, the door, unnamed bodies, reference parts. */
    List<String> unstaged() {
        List<String> out = new ArrayList<>();
        for (Row r : roots) {
            if (r.kids.isEmpty() && r.stage == 0) out.addAll(r.nodes);
            for (Row k : r.kids) if (k.stage == 0) out.addAll(k.nodes);
        }
        return out;
    }

    /** Stages that have parts in the model, ascending. */
    List<Integer> stages() {
        java.util.TreeSet<Integer> s = new java.util.TreeSet<>();
        for (Row r : staged()) s.add(r.stage);
        return new ArrayList<>(s);
    }

    /** Scene nodes installed at this stage: lit in its view. */
    List<String> stageNodes(int stage) {
        List<String> out = new ArrayList<>();
        for (Row r : staged()) if (r.stage == stage) out.addAll(r.nodes);
        return out;
    }

    /** Scene nodes installed after this stage: hidden in its view (rows without a stage stay as they are). */
    List<String> afterStage(int stage) {
        List<String> out = new ArrayList<>();
        for (Row r : staged()) if (r.stage > stage) out.addAll(r.nodes);
        return out;
    }

    private static Row group(String key, String label, Collection<Row> rows) {
        Row g = new Row(key, label);
        List<Row> sorted = new ArrayList<>(rows);
        sorted.sort((a, b) -> Wiring.natCompare(a.label, b.label));
        for (Row r : sorted) { g.kids.add(counted(r)); g.nodes.addAll(r.nodes); }
        return g;
    }

    /** «name × n» for a row standing for several identical parts. */
    private static Row counted(Row r) {
        if (r.nodes.size() < 2) return r;
        Row c = new Row(r.key, r.label + " × " + r.nodes.size());
        c.nodes.addAll(r.nodes);
        return c;
    }

    /** STEP name as a person reads it: no _MODEL / _00 tails, «ЕСРТ…006 · Уголок» instead of «ECPT…006_00-Уголок». */
    static String clean(String name) {
        String s = name.replaceAll("_MODEL$", "").replaceAll("(_\\d{2})+$", "").trim();
        return s.replaceFirst("^ECPT(\\d{10}\\.\\d{3})_\\d{2}-", "ERTK · ").replaceFirst("^(\\d{4,})_\\d{2}-", "$1 · ");
    }

    /** Scene nodes of the unit number {suffix} (its whole subtree), empty when the model has no such unit. */
    List<String> unitNodes(String suffix) {
        for (Row r : roots) { CabinetSceneManifest.Node top = m.nodes.get(r.key); if (top != null && suffix.equals(rules.suffix(top.name))) return r.nodes; }
        return java.util.Collections.emptyList();
    }


    /** Units by their number; a group's unit (LA.A01) at its order, before its connectors X2…X11. */
    private int order(CabinetSceneManifest.Node top) {
        String s = rules.suffix(top.name);
        return s != null ? Integer.parseInt(s) : rules.groups.containsKey(top.group) ? (Integer) rules.groups.get(top.group)[1] : 0;
    }

    private static int depth(CabinetSceneManifest.Node n) { return n.path.indexOf('/') < 0 ? 0 : n.path.split("/").length - 1; }

    /** The node right under the cabinet root that contains {@code n}; null for a loose body. */
    private String topOf(CabinetSceneManifest.Node n) {
        if (n == null) return null;
        String[] p = n.path.split("/");
        return p.length < 2 ? null : byPath.get(p[0] + "/" + p[1]);
    }

    // ------------------------------------------------------------------ visibility

    /** Hidden when the node or any of its ancestors is in {@code hidden}. */
    boolean hidden(Set<String> hidden, String node) {
        CabinetSceneManifest.Node n = m.nodes.get(node);
        if (n == null) return false;
        if (hidden.contains(node)) return true;
        String path = n.path;
        for (int cut = path.lastIndexOf('/'); cut > 0; cut = path.lastIndexOf('/')) {
            path = path.substring(0, cut);
            String a = byPath.get(path);
            if (a != null && hidden.contains(a)) return true;
        }
        return false;
    }

    /** 0 — nothing of the row is visible, 1 — part of it, 2 — all of it. */
    int state(Set<String> hidden, Row r) {
        int off = 0;
        for (String n : r.nodes) if (hidden(hidden, n)) off++;
        return off == 0 ? 2 : off == r.nodes.size() ? 0 : 1;
    }

    Set<String> hide(Set<String> hidden, Collection<String> nodes) {
        Set<String> h = new LinkedHashSet<>(hidden);
        h.addAll(nodes);
        return h;
    }

    /** Shows the nodes: they leave the set with their subtrees; a hidden ancestor is split into its other children. */
    Set<String> show(Set<String> hidden, Collection<String> nodes) {
        Set<String> h = new LinkedHashSet<>(hidden);
        for (String node : nodes) {
            CabinetSceneManifest.Node n = m.nodes.get(node);
            if (n == null) continue;
            h.removeIf(x -> { CabinetSceneManifest.Node o = m.nodes.get(x); return o != null && (o.path.equals(n.path) || o.path.startsWith(n.path + "/")); });
            String[] p = n.path.split("/");
            String path = p[0];
            for (int i = 1; i < p.length; i++) {
                String next = path + "/" + p[i];
                String a = byPath.get(path);
                if (a != null && h.remove(a))
                    for (String c : children.getOrDefault(path, java.util.Collections.emptyList())) if (!m.nodes.get(c).path.equals(next)) h.add(c);
                path = next;
            }
        }
        return h;
    }

    /** Only these nodes stay visible: every top and loose body is hidden, then the nodes are shown. */
    Set<String> only(Collection<String> nodes) {
        Set<String> all = new LinkedHashSet<>();
        for (Row r : roots) all.addAll(tops(r));
        return show(all, nodes);
    }

    /** Visible leaves become hidden and hidden ones visible. */
    Set<String> invert(Set<String> hidden) {
        Set<String> h = new LinkedHashSet<>();
        for (Row r : roots) for (String n : r.nodes) if (!hidden(hidden, n)) h.add(n);
        return h;
    }

    /** Topmost scene nodes covered by a row: a unit's top node and its loose bodies, otherwise its leaves. */
    private List<String> tops(Row r) {
        CabinetSceneManifest.Node n = m.nodes.get(r.key);
        if (n == null || !n.inScene) return r.nodes;
        List<String> out = new ArrayList<>();
        out.add(r.key);
        for (String x : r.nodes) if (!m.contains(r.key, x)) out.add(x);
        return out;
    }

    /** Rows whose label holds every word of the query (case-insensitive), units and parts alike, at most {@code limit}. */
    List<Row> find(String query, int limit) {
        List<Row> out = new ArrayList<>();
        String[] words = query.trim().toLowerCase(java.util.Locale.ROOT).split("\\s+");
        if (words.length == 0 || words[0].isEmpty()) return out;
        java.util.ArrayDeque<Row> todo = new java.util.ArrayDeque<>(roots);
        while (!todo.isEmpty() && out.size() < limit) {
            Row r = todo.poll();
            String l = r.label.toLowerCase(java.util.Locale.ROOT);
            boolean all = true;
            for (String w : words) if (!l.contains(w)) { all = false; break; }
            if (all) out.add(r);
            todo.addAll(r.kids);
        }
        return out;
    }

    /** The row with this key anywhere in the tree, or null. */
    Row row(String key) {
        java.util.ArrayDeque<Row> todo = new java.util.ArrayDeque<>(roots);
        while (!todo.isEmpty()) { Row r = todo.poll(); if (r.key.equals(key)) return r; todo.addAll(r.kids); }
        return null;
    }
}
