package ru.electromontazh.lite;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Scene description written by docs/3d/UD_X/tools/build_udx.py next to each UD.X GLB: which glTF node shows which
 * BOM line. Identification only — composition, quantities and connections on screen still come from the database.
 */
final class UdxModelManifest {
    static final class Component {
        String pos, bomCode, designation, unit, geometryStatus;
        /** "owner_verified_omega" for lines the owner checked against «Омега»; empty in older manifests. */
        String bomStatus = "";
        double quantity;
        int sceneNodes, notInScene;
    }

    static final class Node {
        String name, pos, group, slot, placement;
    }

    String manifestHash;
    String connector, glb, glbSha256, completeness, layoutStatus, evidence, contactsNote, housing;
    /** Own status text of the model (LA.A01.X): gaps of CAD and documents; empty for UD.X, whose text is built in UdxScreen. */
    String summary = "";
    /** glTF axis the contact (mating) side faces: UD.X "+Y", LA.A01.X "-Y"; the contact view looks at it. */
    String contactAxis = "+Y";
    long glbBytes;
    final List<Component> components = new ArrayList<>();
    /** Where the model differs from the table or the documents (export warnings); shown in the card, never hidden. */
    final List<String> warnings = new ArrayList<>();
    final Map<String, Node> nodes = new LinkedHashMap<>();

    /** Format of a connector model manifest; the schema names the type first («<type>-udx-model-manifest-v1»). */
    static final String SCHEMA = "-udx-model-manifest-v1";

    static UdxModelManifest parse(String json) throws JSONException {
        JSONObject o = new JSONObject(json);
        if (!o.getString("schema").endsWith(SCHEMA)) throw new JSONException("schema"); // the type's prefix, one format
        UdxModelManifest m = new UdxModelManifest();
        m.manifestHash=UdxModelRepository.sha256(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        m.connector = o.getString("connector"); m.glb = o.getString("glb"); m.glbSha256 = o.getString("glbSha256");
        m.glbBytes = o.getLong("glbBytes"); m.completeness = o.getString("completeness");
        m.layoutStatus = o.getString("layoutStatus"); m.evidence = o.optString("evidence");
        m.contactsNote = o.optString("contactsNote"); m.housing = o.optString("housing");
        m.summary = o.optString("summary"); m.contactAxis = o.optString("contactAxis", "+Y");
        JSONArray ws = o.optJSONArray("warnings");
        if (ws != null) for (int i = 0; i < ws.length(); i++) m.warnings.add(ws.getString(i));
        Map<String,Integer> visible=new java.util.HashMap<>();
        JSONArray cs = o.getJSONArray("components");
        for (int i = 0; i < cs.length(); i++) {
            JSONObject c = cs.getJSONObject(i); Component x = new Component();
            x.pos = c.getString("pos"); x.bomCode = c.getString("bomCode"); x.designation = c.getString("designation");
            x.unit = c.optString("unit"); x.geometryStatus = c.getString("geometryStatus"); x.bomStatus = c.optString("bomStatus");
            x.quantity = c.getDouble("quantity"); x.sceneNodes = c.getInt("sceneNodes"); x.notInScene = c.optInt("notInScene");
            if (x.pos.trim().isEmpty() || visible.put(x.pos,0)!=null)
                throw new JSONException("Missing or duplicate connector position");
            if (!Double.isFinite(x.quantity) || x.quantity<=0 || x.sceneNodes<0 || x.notInScene<0
                    || x.sceneNodes!=c.getDouble("sceneNodes") || x.notInScene!=c.optDouble("notInScene",0))
                throw new JSONException("Incorrect quantity for item "+x.pos);
            m.components.add(x);
        }
        JSONArray ns = o.getJSONArray("nodes");
        for (int i = 0; i < ns.length(); i++) {
            JSONObject n = ns.getJSONObject(i); Node x = new Node();
            x.name = n.getString("node"); x.pos = n.optString("pos"); x.group = n.getString("group");
            x.slot = n.optString("slot"); x.placement = n.optString("placement");
            if (x.name.trim().isEmpty() || m.nodes.put(x.name,x)!=null)
                throw new JSONException("Missing or duplicate model part name");
            if (x.pos.isEmpty()) continue;
            if (!visible.containsKey(x.pos)) throw new JSONException("Part refers to a missing entry: "+x.pos);
            visible.put(x.pos,visible.get(x.pos)+1);
        }
        // Old print sheets have a BOM and rendered views, but no interactive scene index.
        if (!m.nodes.isEmpty() || !"schematic".equals(m.completeness)) {
            for (Component x:m.components) if (x.sceneNodes!=visible.get(x.pos))
                throw new JSONException("Model part count does not match the parts list for "+x.pos);
        }
        return m;
    }

    Component component(String pos) {
        for (Component c : components) if (c.pos.equals(pos)) return c;
        return null;
    }

    List<String> nodesOf(String pos) {
        List<String> r = new ArrayList<>();
        for (Node n : nodes.values()) if (n.pos.equals(pos)) r.add(n.name);
        return r;
    }

    List<String> labelNodes() {
        List<String> r = new ArrayList<>();
        for (Node n : nodes.values()) if ("label".equals(n.group)) r.add(n.name);
        return r;
    }

    String completenessLabel() {
        return "exact".equals(completeness) ? "complete" : "partial".equals(completeness) ? "partial"
                : "blocked_layout".equals(completeness) ? "parts mismatch; layout unconfirmed" : "schematic";
    }

    /** Contacts not drawn because the wire table has no pin for them (spares of the kit), per BOM position. */
    static String spareText(int spare) {
        return spare > 0 ? "Spare contacts: " + spare + " · not shown in 3D" : "";
    }

    static String geometryText(String status) {
        switch (status) {
            case "exact_step": return "geometry from the source STEP file";
            case "provisional_geometry": return "provisional geometry from a related variant; fit unverified";
            case "alias_mesh": return "shared geometry from a related variant";
            case "parametric": return "illustrative label; position unconfirmed";
            case "not_modelled": return "not modeled in 3D";
            case "excluded_owner": return "omitted from this model";
            case "no_cad": return "no CAD geometry available";
            case "blocked_layout": return "omitted: part family does not match the listed frame";
            default: return status;
        }
    }

    static String placementText(String placement) {
        switch (placement) {
            case "slot_from_pin_letters": return "slot inferred from pin letters in the connection table";
            case "slot_not_determined": return "slot not specified; placement is illustrative";
            case "tray_cavity_not_mapped": return "Contacts are shown in a row. Their positions are not mapped to pins.";
            case "geometric_only": return "Illustrative position only. The cavity number is not documented. Verify the pin in the table.";
            case "photo_1000039541_side": return "label side from a reference photo";
            case "beside_position_not_documented": return "position not documented; shown alongside the assembly";
            case "placement_unverified": return "placement unverified";
            case "bom_order_unverified": return "Inserts are shown in parts list order, not verified installation order.";
            default: return "";
        }
    }

    /** A warning of the export in the assembler's words: what the 3D shows differently from the table. */
    static String warningText(String w) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(\\S+): termination '(.+)' not a BOM line of this insert, used (.+)$").matcher(w);
        if (m.matches()) return "Pin " + m.group(1) + ": table lists “" + m.group(2) + "”; model shows “" + m.group(3) + "”. The listed termination is unavailable in this model.";
        if (w.startsWith("layout_unverified")) return "Insert order and orientation are unverified.";
        if (w.startsWith("pin_location_unverified")) return "No manufacturer pin map is available. Cavity assignments are unverified.";
        return w;
    }

    /** The manifest line for a database part, only when position and П-code both agree. */
    static Component verified(UdxModelManifest m, android.content.ContentValues p) {
        Component c = m.component(Db.s(p, "pos"));
        return c != null && c.bomCode.equals(Db.s(p, "designation")) ? c : null;
    }
}
