package ru.electromontazh.lite;

import android.content.ContentValues;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Connection diagram of the whole cabinet, built from the connection table and the composition (GOST 2.702,
 * address method: every terminal shows its wire, section and the address of the far end — no lines across the
 * cabinet, so 360 wires stay readable). Sheets follow the zones of the cabinet; a block is a device or connector with
 * its terminals in natural order. Pure data: the screen draws it, the tests check it, an export can write it.
 */
final class SchemeEngine {
    private SchemeEngine() { }

    /** One wire at a terminal: what is printed next to it and where its other end goes. */
    static final class Conn {
        long wire; String text = "", section = "", kind = "", remote = "", remotePin = "", remotePoint = ""; int remoteSheet = -1; boolean done, special;
        /**
         * Full address of the far end, «JH.A35.X4:3»: the point keeps its connector, otherwise five connectors of one
         * device would read as one pin 3. {@link #remote} stays the device, for the jump to its block.
         */
        String address() { String at = remotePoint.isEmpty() ? remote : remotePoint; return remotePin.isEmpty() ? at : at + ":" + remotePin; }
    }

    static final class Pin { final String name; final List<Conn> conns = new ArrayList<>(); Pin(String name) { this.name = name; } }

    static final class Block {
        final String code; String name = ""; int sheet;
        final Map<String, Pin> pins = new LinkedHashMap<>();
        Block(String code) { this.code = code; }
        List<Pin> sortedPins() { List<Pin> p = new ArrayList<>(pins.values()); p.sort((x, y) -> Wiring.natCompare(x.name, y.name)); return p; }
        int ends() { int n = 0; for (Pin p : pins.values()) n += p.conns.size(); return n; }
    }

    static final class Sheet { final String key, title; final List<Block> blocks = new ArrayList<>(); Sheet(String key, String title) { this.key = key; this.title = title; } }

    static final class Scheme {
        final List<Sheet> sheets = new ArrayList<>();
        final Map<String, Block> byCode = new HashMap<>();
        /** Real ends drawn at devices, and table rows without any real end (reserve, open) drawn on their own sheet. */
        int ends, loose;
    }

    /** Code of the block for rows with no device at either end; not a device, never opened as one. */
    static final String LOOSE = "No instrument";

    /** Point of the end without its device prefix: «X4» of JH.A35.X4, «3» of HD.U01.3; "" when it is the device itself. */
    static String tail(String point, String dev) {
        String p = Wiring.normPos(point);
        int colon = p.indexOf(':');
        if (colon > 0) p = p.substring(0, colon);
        String q = p.replace(" ", "");
        if (q.equals(dev)) return "";
        return q.startsWith(dev) ? q.substring(dev.length()).replaceFirst("^\\.", "") : p;
    }

    /** Terminal label at the block: connector and pin together («X4:3»), so equal pin numbers of different connectors never merge. */
    static String pinLabel(String point, String dev, String pin) {
        String t = tail(point, dev);
        if (t.isEmpty()) return pin.isEmpty() ? "—" : pin;
        return pin.isEmpty() ? t : t + ":" + pin;
    }

    /** @param names device code → name from the composition / device catalog ("" when unknown) */
    static Scheme build(Db db, long cabinet, Function<String, String> names) {
        Scheme s = new Scheme();
        Equipment.Model m = Equipment.build(db, cabinet);
        for (Equipment.Zone z : m.zones.values()) {
            if (z.devices.isEmpty()) continue;
            Sheet sh = new Sheet(z.key, z.title);
            List<String> devices = new ArrayList<>(z.devices);
            devices.sort(Wiring::natCompare);
            for (String d : devices) { Block b = new Block(d); b.name = names.apply(d); b.sheet = s.sheets.size(); sh.blocks.add(b); s.byCode.put(d, b); }
            s.sheets.add(sh);
        }
        Sheet other = null;
        Block loose = null;
        for (ContentValues w : db.wires(cabinet)) {
            if (!Wiring.isRealPoint(Db.s(w, "from_point")) && !Wiring.isRealPoint(Db.s(w, "to_point"))) {
                // reserve / open core: no device to hang it on, but every row of the table must be on the diagram
                if (loose == null) { Sheet sh = new Sheet("loose", "Reserve and open ends"); loose = new Block(LOOSE); loose.name = "table lines without instrument at both ends"; sh.blocks.add(loose); s.sheets.add(sh); }
                Conn c = new Conn();
                c.wire = Db.id(w); c.text = Db.designation(w); c.section = Db.s(w, "section"); c.kind = Db.s(w, "kind"); c.special = true;
                c.remote = Db.s(w, "from_point").trim() + " — " + Db.s(w, "to_point").trim();
                String h = Db.s(w, "harness");
                loose.pins.computeIfAbsent(h.isEmpty() ? "no harness specified" : "burns " + h, Pin::new).conns.add(c);
                s.loose++;
                continue;
            }
            for (boolean a : new boolean[]{true, false}) {
                String here = Db.s(w, a ? "from_point" : "to_point"), far = Db.s(w, a ? "to_point" : "from_point");
                if (!Wiring.isRealPoint(here)) continue;
                String dev = Equipment.key(m.route, here);
                if (dev == null) continue;
                Block b = s.byCode.get(dev);
                if (b == null) {
                    if (other == null) { other = new Sheet("other", "Other facilities"); s.sheets.add(other); }
                    b = new Block(dev); b.name = names.apply(dev); b.sheet = s.sheets.indexOf(other); other.blocks.add(b); s.byCode.put(dev, b);
                }
                String pin = Db.s(w, a ? "from_pin" : "to_pin");
                Conn c = new Conn();
                c.wire = Db.id(w); c.text = Db.designation(w); c.section = Db.s(w, "section"); c.kind = Db.s(w, "kind");
                // GND.00x to UD.XT062 and the bolt to the body are protective conductors whatever the table's kind says (drawn as PE, the CSV is untouched)
                if (Wiring.matchesAny(Wiring.normPos(here), Db.GROUND_PREFIXES) || Wiring.matchesAny(Wiring.normPos(far), Db.GROUND_PREFIXES)) c.kind = Wiring.PE;
                c.done = Db.b(w, a ? "done_a" : "done_b");
                String farKey = Equipment.key(m.route, far);
                c.special = farKey == null;
                c.remote = farKey == null ? (far.trim().isEmpty() ? "— no End" : far.trim()) : farKey;
                c.remotePin = farKey == null ? "" : Db.s(w, a ? "to_pin" : "from_pin");
                if (farKey != null) { String fp = Wiring.normPos(far); int colon = fp.indexOf(':'); c.remotePoint = colon > 0 ? fp.substring(0, colon) : fp; }
                b.pins.computeIfAbsent(pinLabel(here, dev, pin), Pin::new).conns.add(c);
                s.ends++;
            }
        }
        s.sheets.removeIf(sh -> sh.blocks.stream().allMatch(b -> b.pins.isEmpty()));
        s.byCode.values().removeIf(b -> b.pins.isEmpty()); // a block of a dropped sheet must not point past the last sheet
        // sheet numbers are final only after empty sheets are dropped
        for (int i = 0; i < s.sheets.size(); i++) for (Block b : s.sheets.get(i).blocks) b.sheet = i;
        for (Sheet sh : s.sheets) for (Block b : sh.blocks) for (Pin p : b.pins.values()) for (Conn c : p.conns) {
            Block r = s.byCode.get(c.remote);
            c.remoteSheet = r == null ? -1 : r.sheet;
        }
        return s;
    }
}
