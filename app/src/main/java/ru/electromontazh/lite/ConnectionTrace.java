package ru.electromontazh.lite;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Read-only projection «шкаф → панель → устройство → разъём → контакт → жила → противоположный контакт» of ONE existing
 * {@code wires} row (GRAPH_CONTRACT: no second database, every line leads back to the wire id and its source key).
 * The contact is the raw source text: case is kept («a1» ≠ «A1»), nothing is synthesized for reserve / open ends.
 * Pure Java over the row as a map, so it is testable without Android.
 */
final class ConnectionTrace {
    private ConnectionTrace() { }

    /** One wire end with its opposite end. */
    static final class End {
        String side, place, point, device, connector, pin, termination, oppositePoint, oppositePin, oppositeSide;
        boolean real;
        /** Raw address exactly as in the source: «-UD.X075:aI3». */
        String address() { return point.isEmpty() && pin.isEmpty() ? "" : point + (pin.isEmpty() ? "" : ":" + pin); }
        String opposite() { return oppositePoint.isEmpty() && oppositePin.isEmpty() ? "" : oppositePoint + (oppositePin.isEmpty() ? "" : ":" + oppositePin); }
    }

    static final class Trace {
        long wireId; String wireKey, designation, harness, cable, kind, sourceRef, cabinet, panel;
        End end; Anchor anchor; Insert insert;
        /** Levels for the breadcrumb, from the cabinet down to the opposite contact; empty levels are skipped. */
        List<String[]> path() {
            List<String[]> p = new ArrayList<>();
            add(p, "Cabinet", cabinet); add(p, "Panel/area", panel); add(p, "Device", end.device);
            if (!end.connector.equals(end.device)) add(p, "Connector", end.connector);
            if (insert != null) add(p, "Box", insert.label());
            add(p, "Contact", end.pin); add(p, "Conductor", designation); add(p, "Counter-negotiation", end.opposite());
            return p;
        }
        private static void add(List<String[]> p, String level, String value) { if (value != null && !value.isEmpty()) p.add(new String[]{level, value}); }
    }

    private static final Pattern CONNECTOR = Pattern.compile("^(.+)\\.(X[0-9][0-9A-Za-z.]*)$");

    /** «-JH.A05.X1» → «JH.A05.X1»; leading «-»/«=»/«+» designation signs are presentation, not identity. */
    static String code(String point) {
        String p = point == null ? "" : point.trim();
        while (!p.isEmpty() && (p.charAt(0) == '-' || p.charAt(0) == '=' || p.charAt(0) == '+')) p = p.substring(1);
        return p;
    }

    /**
     * Device that carries the connector: «JH.A05.X1» → «JH.A05», «LA.A01.X3» → «LA.A01». A cabinet-wall connector
     * («UD.X071») and a terminal block («UD.XT036») are devices themselves.
     */
    static String device(String connector) {
        Matcher m = CONNECTOR.matcher(connector);
        if (m.matches() && m.group(1).contains(".")) return m.group(1);
        return connector;
    }

    /** Trace of the given end ("A" = «Откуда», "B" = «Куда»). */
    static Trace trace(Map<String, String> wire, String side, String cabinet, String panel) {
        boolean a = !"B".equals(side);
        Trace t = new Trace();
        t.wireId = parseLong(get(wire, "id"));
        t.wireKey = get(wire, "source_key").isEmpty() ? "id" + t.wireId : get(wire, "source_key");
        t.designation = get(wire, "core").isEmpty() ? get(wire, "cable") : get(wire, "core");
        t.harness = get(wire, "harness"); t.cable = get(wire, "cable_mark"); t.kind = get(wire, "kind"); t.sourceRef = get(wire, "source_ref");
        t.cabinet = cabinet == null ? "" : cabinet; t.panel = panel == null ? "" : panel;
        End e = new End();
        e.side = a ? "A" : "B"; e.oppositeSide = a ? "B" : "A";
        e.place = get(wire, a ? "from_place" : "to_place");
        e.point = get(wire, a ? "from_point" : "to_point");
        e.pin = get(wire, a ? "from_pin" : "to_pin");
        e.termination = get(wire, a ? "termin_a" : "termin_b");
        e.oppositePoint = get(wire, a ? "to_point" : "from_point");
        e.oppositePin = get(wire, a ? "to_pin" : "from_pin");
        e.real = Wiring.isRealPoint(e.point);
        e.connector = e.real ? code(e.point) : "";
        e.device = e.real ? device(e.connector) : "";
        t.end = e;
        return t;
    }

    // ------------------------------------------------------------------ insert (contact insert of the connector)

    /** One insert position of a 3D manifest: slot key («a», «ef» or ""), BOM designation, placement rule. */
    static final class Slot {
        final String slot, designation, placement;
        Slot(String slot, String designation, String placement) { this.slot = slot == null ? "" : slot; this.designation = designation == null ? "" : designation; this.placement = placement == null ? "" : placement; }
    }

    /** The insert a contact belongs to and WHY; never a cavity. */
    static final class Insert {
        String slot = "", designation = "", basis = ""; int candidates;
        boolean known() { return !slot.isEmpty(); }
        String label() {
            if (known()) return "slot «" + slot + "» " + designation;
            if (candidates > 0) return "one of the " + candidates + " × " + designation + " (unconfirmed)";
            return "not defined";
        }
    }

    private static final Pattern PIN_LETTERS = Pattern.compile("^([a-z]+)");

    /**
     * Insert of a raw contact. UD.X manifests place inserts by the documented rule «slot from pin letters» («aI3» → slot
     * a, «e5» → slot ef); LA.A01.X manifests keep the insert order unverified (bom_order_unverified), so only the type
     * and the number of candidates are shown. Case matters: «A1» has no lower-case slot letter.
     */
    static Insert insert(List<Slot> slots, String rawPin) {
        Insert x = new Insert();
        if (slots == null || slots.isEmpty()) { x.basis = "3D manifact no box"; return x; }
        Matcher m = PIN_LETTERS.matcher(rawPin == null ? "" : rawPin);
        if (m.find()) {
            char letter = m.group(1).charAt(0);
            Slot match=null;
            for (Slot s:slots) if ("slot_from_pin_letters".equals(s.placement) && s.slot.indexOf(letter)>=0) {
                if (match!=null) {
                    x.basis="output letter fits several boxes, verification required";
                    return x;
                }
                match=s;
            }
            if (match!=null) {
                x.slot=match.slot;
                x.designation=match.designation;
                x.basis="by the letter of the withdrawal (rule of the manifesto, not the drawing of the nests))";
                return x;
            }
        }
        java.util.Set<String> types = new java.util.LinkedHashSet<>();
        int n = 0;
        for (Slot s : slots) if (!s.designation.isEmpty()) { types.add(s.designation); n++; }
        if (types.size() == 1) { x.designation = types.iterator().next(); x.candidates = n; x.basis = "type by composition; place not confirmed"; }
        else x.basis = "box for this contact not defined by document";
        return x;
    }

    // ------------------------------------------------------------------ 3D anchor (GEOMETRY_GATES)

    /** Quality gates of a contact in 3D; only the last one allows highlighting an exact cavity. */
    static final String NO_MODEL = "NO_MODEL", MODEL_AVAILABLE = "MODEL_AVAILABLE", UNRESOLVED_PIN_TO_CAVITY = "UNRESOLVED_PIN_TO_CAVITY",
            PIN_TO_CAVITY_VERIFIED = "PIN_TO_CAVITY_VERIFIED";

    /** Explicit anchor; clickable as an exact pin only with a verified pin→cavity map entry AND a verified pose. */
    static final class Anchor {
        String connector, connectorSide, rawPin, viewSide, modelSha256, cavityId, status, evidence;
        boolean clickableAsExactPin;
        String uiLabel() {
            switch (status) {
                case NO_MODEL: return "3D model is missing - contact is shown by text and 2D";
                case MODEL_AVAILABLE: return "3D: Breakup model available; no model contact specified";
                case PIN_TO_CAVITY_VERIFIED: return "3D: nest confirmed (" + evidence + ")";
                default: return "3D: Geometry exists, but what nest is the contact «" + rawPin + "», documents not asked (Human_unver)";
            }
        }
    }

    /**
     * Resolves a raw contact to a model cavity. {@code verifiedCavities} maps raw pin (case-sensitive) to a cavity id
     * with evidence and is EMPTY for every current manifest: no pin→cavity map is documented, so the result is never an
     * «approximately exact» pin (GEO-01). {@code poseVerified} must also be true (scale, axes, view side).
     */
    static Anchor anchor(String connector, String connectorSide, String rawPin, String viewSide, String modelSha256, boolean contactsInCavities,
                         Map<String, String[]> verifiedCavities, boolean poseVerified) {
        Anchor x = new Anchor();
        x.connector = connector; x.connectorSide = connectorSide; x.rawPin = rawPin == null ? "" : rawPin; x.viewSide = viewSide; x.modelSha256 = modelSha256;
        if (modelSha256 == null || modelSha256.isEmpty()) { x.status = NO_MODEL; return x; }
        String[] cavity = verifiedCavities == null ? null : verifiedCavities.get(x.rawPin);
        if (cavity != null && poseVerified && viewSide != null && !viewSide.isEmpty()) {
            x.status = PIN_TO_CAVITY_VERIFIED; x.cavityId = cavity[0]; x.evidence = cavity.length > 1 ? cavity[1] : ""; x.clickableAsExactPin = !x.evidence.isEmpty();
            if (!x.clickableAsExactPin) x.status = UNRESOLVED_PIN_TO_CAVITY;
            return x;
        }
        // contactsInCavities=true only says the geometry sits in cavities; it never assigns a pin number.
        x.status = contactsInCavities || !x.rawPin.isEmpty() ? UNRESOLVED_PIN_TO_CAVITY : MODEL_AVAILABLE;
        return x;
    }

    static String get(Map<String, String> m, String k) { String v = m == null ? null : m.get(k); return v == null ? "" : v; }
    static long parseLong(String s) { try { return Long.parseLong(s); } catch (NumberFormatException e) { return -1; } }
}
