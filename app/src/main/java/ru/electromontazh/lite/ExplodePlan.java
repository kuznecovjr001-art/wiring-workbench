package ru.electromontazh.lite;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * The exploded view of the cabinet as the owner asked (27.10.2026): first the outside moves away — the door forward and
 * towards its hinges, the rear and side walls out, the roof with the connectors UD.X071–079 up; then the control unit
 * LA.A01 rolls forward whole, with its connectors X2–X11, never taken apart; then the assembled panels with their
 * equipment; between the housing and the unit the connectors show how they are put together (phase «Разъёмы»).
 * One pure function of t ∈ [0, 1], built once from the scene and the assembled boxes; only the picture moves.
 *
 * <p>Groups come from the scene, not from fixed ids: the walls are the thin plates of the frame lying on a face of the
 * cabinet box, the door is the plate on the front face (frontAxis) plus the frame parts named «… двер…», the unit is the
 * LA_A01 group with the «Разъем X…» connectors, the panels are the PANEL_* groups. Every other top-level part goes with
 * the group whose box holds it (or, outside every box, the nearest one within 60 mm); a part that cannot be told apart
 * — or the long harness through the whole cabinet — is hidden while exploded, never sent flying on a guess
 * (owner 27.10.2026: the rear wall is the one facing the door, the door goes to its hinges, ties and lugs go with
 * the nearest unit).
 */
final class ExplodePlan {
    /**
     * Phases: the housing 0–0.30, the connectors 0.30–0.50 (whole first, then their parts), the control unit 0.50–0.75,
     * the panels 0.75–1 (side panels start 0.07 later).
     */
    static final float SHELL_END = 0.30f, CONNECTOR_MID = 0.40f, CONNECTORS_END = 0.50f, BLOCK_END = 0.75f, SIDE_PANEL_LAG = 0.07f;
    /** Steps of the buttons «Собрать», «Корпус», «Разъёмы», «Блок», «Панели». */
    static final float[] STEPS = {0f, SHELL_END, CONNECTORS_END, BLOCK_END, 1f};

    static final String DOOR = "door", REAR = "rear", SIDE = "side", ROOF = "roof", BLOCK = "block", PANEL = "panel", STAY = "stay",
            CONNECTOR = "connector", HOUSING = "connector-housing", INSERTS = "connector-inserts", ADAPTER = "connector-adapter";

    static final class Move {
        final String node, group; final float[] offset; final float from, to;
        Move(String node, String group, float[] offset, float from, float to) { this.node = node; this.group = group; this.offset = offset; this.from = from; this.to = to; }
        /** Share of the full offset at t: 0 before its phase, 1 after it, smoothstep within. */
        float progress(float t) { float x = Math.max(0f, Math.min(1f, (t - from) / (to - from))); return x * x * (3 - 2 * x); }
    }

    final List<Move> moves = new ArrayList<>();
    /** Parts hidden while exploded: undecided between two groups, or spanning the cabinet (the harness). */
    final Set<String> hidden = new LinkedHashSet<>();
    /** Every top-level node or frame child that was decided: node → group (for the tests and the report). */
    final Map<String, String> groupOf = new LinkedHashMap<>();

    static float[] offsetAt(Move m, float t) { float k = m.progress(t); return new float[]{m.offset[0] * k, m.offset[1] * k, m.offset[2] * k}; }

    /** A flat shell has independently selectable panels, not an outer assembly with children. */
    static boolean flatShell(CabinetSceneManifest m) {
        if (m.nodes.size() < 2) return false;
        for (CabinetSceneManifest.Node n : m.nodes.values())
            if (!n.inScene || depth(n) != 2 || !"STRUCTURE".equals(n.group)
                    || !n.designation.isEmpty() || !n.node.equals(n.select)) return false;
        return true;
    }

    /** Move each thin panel along its outward normal over the full slider range. */
    private static ExplodePlan shell(CabinetSceneManifest m, Function<String, float[]> box) {
        ExplodePlan p = new ExplodePlan();
        Map<String, float[]> panels = new LinkedHashMap<>();
        float[] bounds = null;
        for (String id : m.nodes.keySet()) {
            float[] b = box.apply(id);
            if (b == null) return p; // No complete bounds yet; never hide a panel on a guess.
            panels.put(id, b);
            if (bounds == null) bounds = b.clone();
            for (int i = 0; i < 3; i++) {
                bounds[i] = Math.min(bounds[i], b[i]);
                bounds[i + 3] = Math.max(bounds[i + 3], b[i + 3]);
            }
        }
        for (Map.Entry<String, float[]> entry : panels.entrySet()) {
            float[] b = entry.getValue();
            int thin = 0;
            for (int i = 1; i < 3; i++)
                if (b[i + 3] - b[i] < b[thin + 3] - b[thin]) thin = i;
            float direction = Math.signum(mid(b, thin) - mid(bounds, thin));
            float delta = direction * 0.12f * (bounds[thin + 3] - bounds[thin]);
            String id = entry.getKey();
            p.groupOf.put(id, id);
            p.moves.add(new Move(id, id, axis(thin, delta), 0, 1));
        }
        return p;
    }

    /** Builds the plan; {@code box} gives the assembled world box [minX,minY,minZ,maxX,maxY,maxZ] of a node, or null. */
    static ExplodePlan build(CabinetSceneManifest m, Function<String, float[]> box) {
        if (flatShell(m)) return shell(m, box);
        ExplodePlan p = new ExplodePlan();
        CabinetSceneManifest.Node frame = null;
        for (CabinetSceneManifest.Node n : m.nodes.values()) if (n.inScene && depth(n) == 2 && "STRUCTURE".equals(n.group)) { frame = n; break; }
        float[] cab = frame == null ? null : box.apply(frame.node);
        if (cab == null) return p; // no frame, no plan: the model stays assembled
        int fi = m.frontAxis.endsWith("X") ? 0 : 2, si = 2 - fi;
        float fs = m.frontAxis.startsWith("-") ? -1 : 1;
        float d = cab[3 + fi] - cab[fi], w = cab[3 + si] - cab[si], h = cab[4] - cab[1];
        Map<String, List<float[]>> anchors = new LinkedHashMap<>();
        // the hinges tell the side the door opens to
        float hinge = 0; int hinges = 0;
        for (CabinetSceneManifest.Node n : m.nodes.values()) if (n.inScene && n.name.contains("Петля")) { float[] b = box.apply(n.node); if (b != null) { hinge += mid(b, si); hinges++; } }
        String doorNode = null;
        List<String> doorParts = new ArrayList<>();
        for (CabinetSceneManifest.Node n : m.nodes.values()) {
            if (!n.inScene || depth(n) != 3 || !n.path.startsWith(frame.path + "/")) continue;
            float[] b = box.apply(n.node);
            if (b == null) continue;
            String face = face(b, cab, fi, si, fs);
            if (n.name.contains("Дверь") || DOOR.equals(face)) { if (doorNode == null && plate(b, cab, fi, 0.15f)) doorNode = n.node; doorParts.add(n.node); p.add(anchors, n.node, DOOR, b); continue; }
            if (n.name.toLowerCase(java.util.Locale.ROOT).contains("двер")) { doorParts.add(n.node); p.add(anchors, n.node, DOOR, b); continue; }
            if (face == null) { if (!encloses(b, cab)) p.add(anchors, n.node, STAY, b); continue; }
            if (REAR.equals(face)) p.move(n.node, REAR, axis(fi, -fs * 1.0f * d), 0, SHELL_END, anchors, b);
            else if (ROOF.equals(face)) p.move(n.node, ROOF, axis(1, 0.2f * h), 0, SHELL_END, anchors, b);
            else if (SIDE.equals(face)) p.move(n.node, SIDE + (mid(b, si) > mid(cab, si) ? "+" : "-"), axis(si, (mid(b, si) > mid(cab, si) ? 1 : -1) * 0.6f * w), 0, SHELL_END, anchors, b);
            else p.add(anchors, n.node, STAY, b); // the bottom stays with the frame
        }
        float doorSide = doorNode == null || hinges == 0 ? 0 : Math.signum(hinge / hinges - mid(box.apply(doorNode), si));
        float[] doorOffset = axis(fi, fs * 1.8f * d); doorOffset[si] += doorSide * 0.35f * w;
        for (String n : doorParts) p.moves.add(new Move(n, DOOR, doorOffset, 0, SHELL_END));
        float[] roofOffset = axis(1, 0.2f * h);
        List<CabinetSceneManifest.Node> rest = new ArrayList<>();
        for (CabinetSceneManifest.Node n : m.nodes.values()) {
            if (!n.inScene || depth(n) != 2 || n == frame) continue;
            float[] b = box.apply(n.node);
            if (b == null) continue;
            if ("UDX_TOP".equals(n.group)) { p.move(n.node, ROOF, roofOffset, 0, SHELL_END, anchors, b); p.connector(m, n, b, true, fi, fs, si, cab, box); }
            else if ("UDX_BOTTOM".equals(n.group)) { p.add(anchors, n.node, STAY, b); p.connector(m, n, b, false, fi, fs, si, cab, box); }
            else if ("LA_A01".equals(n.group) || n.name.matches(".*Разъем X\\d+_MODEL.*")) p.move(n.node, BLOCK, axis(fi, fs * 1.4f * d), CONNECTORS_END, BLOCK_END, anchors, b);
            else if (n.group.startsWith("PANEL_")) {
                float dx = mid(b, fi) - mid(cab, fi), dz = mid(b, si) - mid(cab, si);
                boolean side = Math.abs(dz) / w > Math.abs(dx) / d;
                float[] o = side ? axis(si, Math.signum(dz) * 0.45f * w) : axis(fi, Math.signum(dx) * 0.7f * d);
                if (side) o[fi] += fs * 0.25f * d;
                p.move(n.node, PANEL + "-" + n.group, o, side ? BLOCK_END + SIDE_PANEL_LAG : BLOCK_END, 1f, anchors, b);
            } else rest.add(n);
        }
        // the rest follows the group that holds it; undecided parts and the harness are hidden while exploded
        Map<String, Move> byGroup = new LinkedHashMap<>();
        for (Move mv : p.moves) byGroup.putIfAbsent(mv.group, mv);
        for (CabinetSceneManifest.Node n : rest) {
            float[] b = box.apply(n.node);
            // the harness is hidden while exploded; ties and lugs go with the nearest unit, undecided ones are hidden
            // (owner 27.10.2026)
            if (spans(b, cab)) { p.hidden.add(n.node); p.groupOf.put(n.node, "hidden"); continue; }
            String g = assign(anchors, b);
            if (g == null) { p.hidden.add(n.node); p.groupOf.put(n.node, "hidden"); continue; }
            p.groupOf.put(n.node, g);
            Move lead = byGroup.get(g);
            if (lead != null) p.moves.add(new Move(n.node, g, lead.offset, lead.from, lead.to));
        }
        return p;
    }

    /**
     * The phase «Разъёмы» (owner 27.10.2026): how a connector is put together, small steps along its axis. A top
     * connector rises with the roof, then the housing «Корпус КМ…» with its frames and sockets a little higher, then the
     * frames and sockets up out of the housing, which stays. A bottom connector: the frames and sockets out of the strip
     * into the cabinet, away from the side wall, then the screw adapters «Адаптер винтовой…» half as far.
     */
    private void connector(CabinetSceneManifest m, CabinetSceneManifest.Node c, float[] b, boolean top, int fi, float fs, int si, float[] cab, Function<String, float[]> box) {
        // owner 27.10.2026, his answers: the top ones — up with the roof, the housing with frames and sockets a little
        // higher, then the frames and sockets up out of the housing, which stays; the bottom ones — along the connector's
        // axis, out of the strip away from the side wall .011 into the cabinet: frames and sockets first, then the adapters
        float[] out = top ? axis(1, 0.8f * (b[4] - b[1])) : axis(si, Math.signum(mid(cab, si) - mid(b, si)) * 1.0f * (b[3 + si] - b[si]));
        if (top) moves.add(new Move(c.node, CONNECTOR, out, SHELL_END, CONNECTOR_MID));
        for (CabinetSceneManifest.Node k : m.nodes.values()) {
            if (!k.inScene || !k.path.startsWith(c.path + "/") || k.path.split("/").length != c.path.split("/").length + 1) continue;
            if (box.apply(k.node) == null) continue;
            if (top && k.name.startsWith("Enclosure")) { groupOf.put(k.node, HOUSING); continue; }
            if (!top && k.name.startsWith("Adaptation")) {
                // half as far as the inserts, all by one offset: between the strip and the inserts, none runs into another
                moves.add(new Move(k.node, ADAPTER, new float[]{out[0] / 2, out[1] / 2, out[2] / 2}, CONNECTOR_MID, CONNECTORS_END));
                groupOf.put(k.node, ADAPTER);
                continue;
            }
            // the frames — mounting and grounding РЗ12 — with the sockets / plugs, contacts, blanks and keys: one block
            // (owner 27.10.2026: «рамки вместе с розетками»)
            moves.add(new Move(k.node, INSERTS, out, top ? CONNECTOR_MID : SHELL_END, top ? CONNECTORS_END : CONNECTOR_MID));
            groupOf.put(k.node, INSERTS);
        }
    }

    private void add(Map<String, List<float[]>> anchors, String node, String group, float[] b) {
        anchors.computeIfAbsent(group, k -> new ArrayList<>()).add(b);
        groupOf.put(node, group);
    }

    private void move(String node, String group, float[] offset, float from, float to, Map<String, List<float[]>> anchors, float[] b) {
        moves.add(new Move(node, group, offset, from, to));
        add(anchors, node, group, b);
    }

    /**
     * The group of a part from its box: the group whose box holds most of it (by share of its volume, a margin of 0.1
     * over the next), else — outside every box — the nearest within 60 mm with 10 mm to spare. Null: undecided.
     */
    static String assign(Map<String, List<float[]>> anchors, float[] b) {
        String best = null; double bestScore = Double.NEGATIVE_INFINITY, second = Double.NEGATIVE_INFINITY;
        for (Map.Entry<String, List<float[]>> e : anchors.entrySet()) {
            double s = Double.NEGATIVE_INFINITY;
            for (float[] a : e.getValue()) s = Math.max(s, score(b, a));
            if (s > bestScore) { second = bestScore; bestScore = s; best = e.getKey(); } else if (s > second) second = s;
        }
        if (best == null) return null;
        if (bestScore > 0) return bestScore - Math.max(second, 0) >= 0.1 ? best : null;
        return -bestScore <= 0.060 && bestScore - second >= 0.010 ? best : null;
    }

    /** Share of b's volume inside a (0…1], or minus the gap between the boxes in metres. */
    static double score(float[] b, float[] a) {
        double inter = 1, vol = 1, gap = 0;
        for (int i = 0; i < 3; i++) {
            double lo = Math.max(b[i], a[i]), hi = Math.min(b[3 + i], a[3 + i]), len = Math.max(1e-6, b[3 + i] - b[i]);
            inter *= Math.max(0, hi - lo); vol *= len;
            if (hi < lo) gap += (lo - hi) * (lo - hi);
        }
        return inter > 0 ? inter / vol : -Math.sqrt(gap);
    }

    /** Which face of the cabinet a thin plate of the frame lies on, or null for anything else. */
    static String face(float[] b, float[] cab, int fi, int si, float fs) {
        if (plate(b, cab, fi, 0.15f)) return (mid(b, fi) - mid(cab, fi)) * fs > 0 ? DOOR : REAR;
        if (plate(b, cab, si, 0.15f)) return SIDE;
        if (plate(b, cab, 1, 0.15f)) return mid(b, 1) > mid(cab, 1) ? ROOF : STAY;
        return null;
    }

    /** Thin across {@code axis}, lying at a face of the cabinet, and covering at least half of the face. */
    static boolean plate(float[] b, float[] cab, int axis, float thin) {
        float ext = cab[3 + axis] - cab[axis];
        if (b[3 + axis] - b[axis] > thin * ext) return false;
        if (Math.min(b[axis] - cab[axis], cab[3 + axis] - b[3 + axis]) > thin * ext) return false;
        for (int i = 0; i < 3; i++) if (i != axis && (b[3 + i] - b[i]) < 0.5f * (cab[3 + i] - cab[i])) return false;
        return true;
    }

    /** The frame itself (or a member as big): 80 % of the cabinet across two axes — never an anchor. */
    static boolean encloses(float[] b, float[] cab) { int n = 0; for (int i = 0; i < 3; i++) if (b[3 + i] - b[i] >= 0.8f * (cab[3 + i] - cab[i])) n++; return n >= 2; }

    /** Runs through the cabinet (the harness): over half of it across two axes. */
    static boolean spans(float[] b, float[] cab) { if (b == null) return false; int n = 0; for (int i = 0; i < 3; i++) if (b[3 + i] - b[i] >= 0.5f * (cab[3 + i] - cab[i])) n++; return n >= 2; }

    private static float mid(float[] b, int i) { return (b[i] + b[3 + i]) / 2; }
    private static float[] axis(int i, float v) { float[] o = new float[3]; o[i] = v; return o; }
    private static int depth(CabinetSceneManifest.Node n) { return n.path.split("/").length; }

    List<Move> movesOf(String group) { List<Move> out = new ArrayList<>(); for (Move m : moves) if (m.group.equals(group)) out.add(m); return Collections.unmodifiableList(out); }
}
