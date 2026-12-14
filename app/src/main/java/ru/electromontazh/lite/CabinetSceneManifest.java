package ru.electromontazh.lite;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * cabinet.scene.json of the whole-cabinet test package (docs/3d/cabinet/CAB3D_PACKAGE_CONTRACT.md): which glTF node is
 * which STEP occurrence, its group and what a tap selects. Identification only — nothing here reaches the database.
 */
final class CabinetSceneManifest {
    /** Format of the scene; the schema names the type first («<type>-cabinet-scene-v1»), its package was checked against the type. */
    static final String SCHEMA = "-cabinet-scene-v1";

    static final class Group { String id, label; boolean defaultVisible; }

    static final class Node {
        String node, path, name, group, select, designation, designationStatus, reason;
        boolean inScene;
        final List<String> poseRisk = new ArrayList<>();
    }

    String glb, glbSha256, frontAxis;
    String sceneHash, schema;

    String identity() { return glbSha256+"|"+sceneHash; }

    void checkType(JSONObject metadata) throws JSONException {
        if (!(Model3d.typeOf(metadata)+SCHEMA).equals(schema)) throw new JSONException("The scene of another type of cabinet");
    }
    long glbBytes;
    final List<Group> groups = new ArrayList<>();
    final Map<String, Node> nodes = new LinkedHashMap<>();

    /** Parses and checks the links inside the file; a broken scene is rejected as a whole. */
    static CabinetSceneManifest parse(String json) throws JSONException {
        JSONObject o = new JSONObject(json);
        if (!o.getString("schema").endsWith(SCHEMA)) throw new JSONException("scheme " + o.optString("schema"));
        if (!"m".equals(o.getString("units")) || !"+Y".equals(o.getString("upAxis"))) throw new JSONException("unit/axial not m/+Y");
        CabinetSceneManifest m = new CabinetSceneManifest();
        m.schema=o.getString("schema");
        m.sceneHash=UdxModelRepository.sha256(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        m.glb = o.getString("glb"); m.glbSha256 = o.getString("glbSha256"); m.glbBytes = o.getLong("glbBytes");
        m.frontAxis = o.getString("frontAxis");
        if (!m.frontAxis.matches("[+-][XZ]")) throw new JSONException("frontAxis " + m.frontAxis);
        JSONArray gs = o.getJSONArray("groups");
        for (int i = 0; i < gs.length(); i++) {
            JSONObject g = gs.getJSONObject(i); Group x = new Group();
            x.id = g.getString("id"); x.label = g.getString("label"); x.defaultVisible = g.getBoolean("defaultVisible");
            if (m.group(x.id) != null) throw new JSONException("group " + x.id + " repeated");
            m.groups.add(x);
        }
        JSONArray ns = o.getJSONArray("nodes");
        for (int i = 0; i < ns.length(); i++) {
            JSONObject n = ns.getJSONObject(i); Node x = new Node();
            x.node = n.getString("node"); x.path = n.getString("path"); x.name = n.getString("name"); x.group = n.getString("group");
            x.select = n.optString("select"); x.designation = n.optString("designation"); x.designationStatus = n.optString("designationStatus");
            x.inScene = n.getBoolean("inScene"); x.reason = n.optString("reason");
            JSONArray r = n.optJSONArray("poseRisk");
            if (r != null) for (int k = 0; k < r.length(); k++) x.poseRisk.add(r.getString(k));
            if (m.group(x.group) == null) throw new JSONException(x.node + ": group " + x.group + " not declared");
            if (m.nodes.put(x.node, x) != null) throw new JSONException("knot " + x.node + " repeated");
        }
        for (Node x : m.nodes.values()) {
            if (!x.inScene) continue;
            Node s = m.nodes.get(x.select);
            if (s == null || !s.inScene) throw new JSONException(x.node + ": select " + x.select + " no stage knot");
            // A second selection (restoring the card, picking again) must never lead to a different object.
            if (!s.node.equals(s.select) || !s.group.equals(x.group))
                throw new JSONException(x.node + ": the knot is linked to the assembly " + x.select);
        }
        return m;
    }

    Group group(String id) {
        for (Group g : groups) if (g.id.equals(id)) return g;
        return null;
    }

    /** The node a tap on {@code name} selects, or null when the name is not a node of the scene. */
    Node selectOf(String name) {
        Node n = name == null ? null : nodes.get(name);
        return n == null || !n.inScene ? null : nodes.get(n.select);
    }

    List<String> nodesOfGroup(String id) {
        List<String> r = new ArrayList<>();
        for (Node n : nodes.values()) if (n.inScene && n.group.equals(id)) r.add(n.node);
        return r;
    }

    /** Groups that are never «around» a device: the frame and housing, fasteners and reference-only parts. */
    static final java.util.Set<String> SHELL = new java.util.HashSet<>(java.util.Arrays.asList("STRUCTURE", "FASTENERS", "REFERENCE_ONLY"));

    /** Nodes right under the cabinet root (panels, frame, connectors, control unit…) that move in the first explode step. */
    List<String> assemblies() {
        List<String> out = new ArrayList<>();
        for (Node n : nodes.values()) if (n.inScene && n.path.split("/").length == 2 && !"FASTENERS".equals(n.group) && !"REFERENCE_ONLY".equals(n.group)) out.add(n.node);
        return out;
    }

    /** Selectable part → the assembly it belongs to (the second explode step moves it away from that assembly). */
    Map<String, String> assemblyOf() {
        Map<String, String> byPath = new java.util.HashMap<>(), out = new LinkedHashMap<>();
        for (Node n : nodes.values()) byPath.put(n.path, n.node);
        for (Node n : nodes.values()) {
            if (!n.inScene || !n.node.equals(n.select) || "FASTENERS".equals(n.group) || "REFERENCE_ONLY".equals(n.group)) continue;
            String[] p = n.path.split("/");
            if (p.length < 3) continue;
            String asm = byPath.get(p[0] + "/" + p[1]);
            if (asm != null && !asm.equals(n.node)) out.put(n.node, asm);
        }
        return out;
    }

    /** Selectable parts that may appear as neighbours of a device: everything but the shell groups. */
    List<String> contextCandidates() {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        for (Node n : nodes.values()) if (n.inScene && !SHELL.contains(n.group) && !background(nodes.get(n.select))) out.add(n.select);
        // only leaves: a panel or the harness assembly contains half the cabinet and would pull it all in (audit 21.10)
        List<String> leaves = new ArrayList<>();
        for (String u : out) { boolean container = false; for (String o : out) if (!o.equals(u) && contains(u, o)) { container = true; break; } if (!container) leaves.add(u); }
        return leaves;
    }

    /** Parts never shown as neighbours: STEP harness bodies (route not confirmed), unnamed geometry, consumables piled in one spot. */
    static boolean background(Node n) {
        return n == null || n.node.startsWith("PUNMATCHED") || n.name.matches("(?i).*(Жгут|COMPOUND|Стяжка кабельная).*");
    }

    /** True when {@code inner} lies in the subtree of {@code outer} (or is it). */
    boolean contains(String outer, String inner) {
        Node o = nodes.get(outer), i = nodes.get(inner);
        return o != null && i != null && (o.path.equals(i.path) || i.path.startsWith(o.path + "/"));
    }

    /** Panels of the frame unit (roof, bottom strip, walls): candidates for the panel a connector row stands on. */
    List<String> framePanels() {
        List<String> out = new ArrayList<>();
        for (Node n : nodes.values()) if (n.inScene && "STRUCTURE".equals(n.group) && n.path.split("/").length == 3 && n.name.contains("Панель")) out.add(n.node);
        return out;
    }

    /** Selectable parts of a group, sorted by name (the «Состав модели» list). */
    List<String> unitsOfGroup(String id) {
        java.util.Set<String> seen = new java.util.HashSet<>();
        List<String> out = new ArrayList<>();
        for (Node n : nodes.values()) if (n.inScene && n.group.equals(id) && seen.add(n.select)) out.add(n.select);
        out.sort((x, y) -> Wiring.natCompare(nodes.get(x).name, nodes.get(y).name));
        return out;
    }

    /** Parts of the selection kept out of the overview model (fasteners, small parts), per contract field select. */
    int notInScene(String select) {
        int count = 0;
        for (Node n : nodes.values()) if (!n.inScene && select.equals(n.select)) count++;
        return count;
    }

    /** Camera yaw in {@link UdxModelViewer#look} that faces the cabinet front. */
    double frontYaw() {
        switch (frontAxis) {
            case "-Z": return 180;
            case "+X": return 90;
            case "-X": return -90;
            default: return 0;
        }
    }

    static String poseRiskText(String risk) {
        switch (risk) {
            case "IDENTITY_CANDIDATE": return "the location matrix is unique - perhaps the detail is not in place";
            case "ORIGIN_CANDIDATE": return "the detail at the beginning of the coordinates is probably not in place.";
            default: return risk;
        }
    }
}
