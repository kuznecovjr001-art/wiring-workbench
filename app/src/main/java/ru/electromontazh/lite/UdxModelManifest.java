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
                throw new JSONException("Repeat or pass the position in the breakup");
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
                throw new JSONException("The model part name is missing or repeated");
            if (x.pos.isEmpty()) continue;
            if (!visible.containsKey(x.pos)) throw new JSONException("The detail refers to the missing entry "+x.pos);
            visible.put(x.pos,visible.get(x.pos)+1);
        }
        // Old print sheets have a BOM and rendered views, but no interactive scene index.
        if (!m.nodes.isEmpty() || !"schematic".equals(m.completeness)) {
            for (Component x:m.components) if (x.sceneNodes!=visible.get(x.pos))
                throw new JSONException("Number of model details not matched the entry description "+x.pos);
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
        return "exact".equals(completeness) ? "accurate" : "partial".equals(completeness) ? "partial"
                : "blocked_layout".equals(completeness) ? "the composition does not add up - assembly not confirmed" : "scheme";
    }

    /** Contacts not drawn because the wire table has no pin for them (spares of the kit), per BOM position. */
    static String spareText(int spare) {
        return spare > 0 ? "without wires in a set: " + spare + " — no scene shown" : "";
    }

    static String geometryText(String status) {
        switch (status) {
            case "exact_step": return "geometry from STEP factory";
            case "provisional_geometry": return "STEG Close Performance — Not Interfaced";
            case "alias_mesh": return "general model with neighbouring performance (approved by the owner)";
            case "parametric": return "condition label, location not confirmed photo";
            case "not_modelled": return "3D not simulated (source material))";
            case "excluded_owner": return "3D not yet shown (owner &apos; s decision)";
            case "no_cad": return "c2 manufacturer - not shown in 3D";
            case "blocked_layout": return "not shown: family not matched to BOM frame";
            default: return status;
        }
    }

    static String placementText(String placement) {
        switch (placement) {
            case "slot_from_pin_letters": return "figure 1 place in the table of connections";
            case "slot_not_determined": return "space in the frame undefined by document — shown by";
            case "tray_cavity_not_mapped": return "Contact position not compared to connection - contacts shown by a row";
            case "geometric_only": return "Contact position not compared to connection. Nest number not documented. Check output from table.";
            case "photo_1000039541_side": return "label — side of photo 1000039541";
            case "beside_position_not_documented": return "undocumented — shown by";
            case "placement_unverified": return "no photo confirmed.";
            case "bom_order_unverified": return "The boxes are shown in the order of the rows of the convoy.";
            default: return "";
        }
    }

    /** A warning of the export in the assembler's words: what the 3D shows differently from the table. */
    static String warningText(String w) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(\\S+): termination '(.+)' not a BOM line of this insert, used (.+)$").matcher(w);
        if (m.matches()) return "Conclusion " + m.group(1) + ": table «" + m.group(2) + "», model shows other contact — «" + m.group(3) + "» (line from table not included)";
        if (w.startsWith("layout_unverified")) return "The order of the boxes in the frame and their conversion is not confirmed";
        if (w.startsWith("pin_location_unverified")) return "Which nest each conclusion is not determined: no manufacturer's puncture map";
        return w;
    }

    /** The manifest line for a database part, only when position and П-code both agree. */
    static Component verified(UdxModelManifest m, android.content.ContentValues p) {
        Component c = m.component(Db.s(p, "pos"));
        return c != null && c.bomCode.equals(Db.s(p, "designation")) ? c : null;
    }
}
