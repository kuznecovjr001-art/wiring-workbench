package ru.electromontazh.lite;

import android.content.ContentValues;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Printed documents (master task #16, section 12): one data snapshot of the selected cabinet instance ->
 * a semantic document model -> {@link DocPdf} (PDF / Android print) and {@link DocDocx} (Word).
 * Only reads the database; never changes wires, parts, marks or serial numbers.
 */
final class Docs {
    private Docs() { }

    static final String TEMPLATE_VERSION = "1";
    /** id, title, default paper, default orientation (P/L), scope kind: cabinet | object | item | assembly. */
    static final String[][] FORMS = {
            {"FORM-01", "Breaking List", "A4", "P", "object"},
            {"FORM-02", "Wiring table", "A4", "L", "cabinet"},
            {"FORM-03", "Compilation sheet", "A3", "L", "assembly"},
            {"FORM-04", "Cabinet passport", "A4", "P", "cabinet"},
            {"FORM-05", "Equipment passport", "A4", "P", "item"},
            {"FORM-06", "Assembly report", "A4", "L", "cabinet"},
            {"FORM-07", "Work Card", "A5", "P", "object"},
            {"FORM-08", "Full", "A4", "L", "cabinet"},
            {"FORM-09", "Road map", "A4", "L", "cabinet"},
            {"FORM-10", "Selected cards", "A4", "P", "selection"},
            {"FORM-11", "Work Log", "A4", "L", "cabinet"}};
    /** Scope prefix of FORM-10: the picked object codes follow, one per line. */
    static final String SELECTION = "sel:";
    /** Cards per FORM-10 document: every card carries a picture, so the document stays within the phone's memory. */
    static final int MAX_CARDS = 50;
    static final String VERIFIED = "VERIFIED", UNVERIFIED = "UNVERIFIED", NO_DATA = "NO DATA";

    static String[] form(String id) { for (String[] f : FORMS) if (f[0].equals(id)) return f; throw new IllegalArgumentException(id); }

    /** What the user picked on the documents screen. Scope: "" = whole cabinet, a device code, "pi:<id>", "as:<id>". */
    static final class Request {
        String form = "FORM-02", scope = "", paper = "";
        Boolean landscape;
        boolean signatures = true, sources = false;
        /** Gives access to the installed 3D models and their print renders; null = a document without pictures. */
        android.content.Context context;
        String paper() { return paper.isEmpty() ? form(form)[2] : paper; }
        boolean landscape() { return landscape == null ? "L".equals(form(form)[3]) : landscape; }
    }

    static final int HEADING = 1, PARA = 2, TABLE = 3, SIGN = 4, NOTE = 5, BIG = 6, LINES = 7, IMAGES = 8;

    static final class Table {
        final String[] head; final float[] widths; final List<String[]> rows = new ArrayList<>();
        /** Column with verification status (drawn with a marker, not colour only), -1 = none; columns in a monospace face. */
        int status = -1; boolean[] mono;
        Table(String[] head, float[] widths) { this.head = head; this.widths = widths; mono = new boolean[head.length]; }
        Table mono(int... cols) { for (int c : cols) mono[c] = true; return this; }
    }

    static final class Block {
        final int kind; final String text; final Table table; final String[] items;
        /** IMAGES: JPEG renders with their captions in items; at most {@code columns} per row. */
        final List<UdxModelRepository.Render> images = new ArrayList<>(); int columns = 2;
        /** Tallest picture in points (0 = 45 % of the text area); keeps renders from pushing the tables away. */
        float maxHeight;
        Block(int kind, String text, Table table, String[] items) { this.kind = kind; this.text = text; this.table = table; this.items = items; }
    }

    static final class Doc {
        String form, title, subtitle = "", paper, generated, checksum = "", cabinetLine = "";
        /** Product designation of the title block (ГОСТ 2.104, graph 2). */
        String designation = "";
        boolean landscape;
        final List<String[]> meta = new ArrayList<>();
        /** «Итог» only without warnings; anything open keeps the document a «Черновик». */
        String status = "Draft";
        final List<Block> blocks = new ArrayList<>();
        /** Shown before printing: missing data, unverified rows, CAD rights. */
        final List<String> warnings = new ArrayList<>();
        int unverified;
        void heading(String s) { blocks.add(new Block(HEADING, s, null, null)); }
        void para(String s) { blocks.add(new Block(PARA, s, null, null)); }
        void note(String s) { blocks.add(new Block(NOTE, s, null, null)); }
        void big(String s) { blocks.add(new Block(BIG, s, null, null)); }
        void lines(String title, int n) { blocks.add(new Block(LINES, title, null, new String[]{"" + n})); }
        void sign(String... roles) { blocks.add(new Block(SIGN, null, null, roles)); }
        Block images(List<UdxModelRepository.Render> renders, List<String> captions, int columns) {
            StringBuilder ids = new StringBuilder();
            for (UdxModelRepository.Render x : renders) ids.append(x.imageSha256).append(' ');
            Block b = new Block(IMAGES, ids.toString().trim(), null, captions.toArray(new String[0]));
            b.images.addAll(renders); b.columns = columns;
            blocks.add(b);
            return b;
        }
        Table table(Table t) { blocks.add(new Block(TABLE, null, t, null)); return t; }
        String footer() { return form + " · v" + TEMPLATE_VERSION + " · " + generated + " · photo " + checksum; }
    }

    static String verify(String v) {
        if (v == null || v.isEmpty()) return NO_DATA;
        return "ok".equals(v) ? VERIFIED : "check".equals(v) ? UNVERIFIED : v.toUpperCase(Locale.ROOT);
    }
    static String yes(int v) { return v != 0 ? "yes" : "no"; }
    static String point(String point, String pin) {
        if (!Wiring.isRealPoint(point)) return point.isEmpty() ? "— (no End)" : point + " (no End)";
        return pin.isEmpty() ? point : point + ":" + pin;
    }

    static Doc build(Db db, long cabinet, Request r) {
        String[] f = form(r.form);
        Doc d = new Doc();
        d.form = f[0]; d.title = f[1]; d.paper = r.paper(); d.landscape = r.landscape();
        d.generated = new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.ROOT).format(new Date());
        ContentValues cab = db.one("cabinets", cabinet);
        String type = Db.s(cab, "type_code"), rev = Db.s(cab, "revision_code"), serial = Db.s(cab, "serial");
        DocPdf.loadFont(r.context);
        CabinetProfile route = CabinetWork.route(db, cabinet);
        d.designation = route != null && route.pkg != null && !route.pkg.designation.isEmpty() ? route.pkg.designation : type.isEmpty() ? Db.s(cab, "name") : type;
        d.cabinetLine = Db.s(cab, "name") + " · " + MainActivity.variant(cab) + (serial.isEmpty() ? "" : " · № " + serial);
        d.meta.add(new String[]{"Cabinet", Db.s(cab, "name")});
        d.meta.add(new String[]{"Type/version", (type.isEmpty() ? "—" : type) + " / " + (rev.isEmpty() ? "—" : rev)});
        d.meta.add(new String[]{"Type of cabinet", Db.s(cab, "variant_code").isEmpty() ? "not specified" : Db.s(cab, "variant_code")});
        d.meta.add(new String[]{"Plant №", serial.isEmpty() ? NO_DATA : serial});
        if (serial.isEmpty()) d.warnings.add("No manufacturer's number for the cabinet.");
        switch (d.form) {
            case "FORM-01": connectorSheet(db, cabinet, r, d); break;
            case "FORM-02": connections(db, cabinet, r, d); break;
            case "FORM-03": assemblySheet(db, cabinet, r, d); break;
            case "FORM-04": cabinetPassport(db, cabinet, r, d); break;
            case "FORM-05": equipmentPassport(db, cabinet, r, d); break;
            case "FORM-06": assemblyReport(db, cabinet, r, d); break;
            case "FORM-07": shopCard(db, cabinet, r, d); break;
            case "FORM-09": routeCard(db, cabinet, r, d); break;
            case "FORM-10": selectedCards(db, cabinet, r, d); break;
            case "FORM-11": journal(db, cabinet, d); break;
            default: fullBom(db, cabinet, r, d); break;
        }
        if (d.unverified > 0) d.warnings.add("Line «" + UNVERIFIED + "»: " + d.unverified + " — status printed in document.");
        d.status = d.warnings.isEmpty() ? "Outcome" : "Draft";
        d.meta.add(new String[]{"Status of the document", d.status});
        d.checksum = checksum(d);
        return d;
    }

    /** SHA-256 of the form, scope and every printed value except the generation time: equal data -> equal checksum. */
    static String checksum(Doc d) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            StringBuilder b = new StringBuilder(d.form).append('|').append(d.title).append('|').append(d.subtitle);
            for (String[] m : d.meta) if (!"Date".equals(m[0])) b.append('|').append(m[0]).append('=').append(m[1]);
            for (Block k : d.blocks) {
                b.append('\n').append(k.kind).append(':').append(k.text);
                if (k.table != null) for (String[] row : k.table.rows) b.append('\n').append(String.join("\t", row));
                if (k.items != null) b.append('\n').append(String.join("\t", k.items));
            }
            byte[] h = md.digest(b.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 6; i++) hex.append(String.format(Locale.ROOT, "%02x", h[i]));
            return hex.toString();
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    // ------------------------------------------------------------------ data

    static List<ContentValues> wiresOf(Db db, long cabinet, String device) {
        List<ContentValues> all = db.wires(cabinet);
        if (device.isEmpty()) return all;
        Map<Long, Integer> att = Db.attached(all, Collections.singletonList(device));
        List<ContentValues> out = new ArrayList<>();
        for (ContentValues w : all) if (att.containsKey(Db.id(w))) out.add(w);
        return out;
    }

    /** Connectors and devices that have connections or composition: the scope choices of object forms. */
    static List<String> objects(Db db, long cabinet) {
        List<String> out = new ArrayList<>(Equipment.build(db, cabinet).ends.keySet());
        out.sort(Wiring::natCompare);
        return out;
    }

    private static String defaultObject(Db db, long cabinet, String scope) {
        if (!scope.isEmpty() && !scope.contains(":")) return scope;
        List<String> all = objects(db, cabinet);
        for (String o : all) if (o.matches("UD\\.X0[0-9]{2}|LA\\.A01\\.X[0-9]+")) return o; // a connector sheet starts at a connector
        return all.isEmpty() ? "" : all.get(0);
    }

    /** Wires changed by hand on site are said under their table, not passed off as the KD (audit, question 7). */
    private static void onSite(Db db, Doc d, List<ContentValues> wires) {
        List<String> out = new ArrayList<>();
        for (ContentValues w : wires) { String f = db.onSite(w); if (!f.isEmpty()) out.add(Db.s(w, "cable") + (Db.s(w, "core").isEmpty() ? "" : " · " + Db.s(w, "core")) + " — " + f); }
        if (!out.isEmpty()) d.note("Changed on site, not on CD: " + String.join("; ", out) + ".");
    }

    private static Table wireTable(Doc d, List<ContentValues> wires, boolean full, boolean sources) {
        List<String> head = new ArrayList<>(); List<Float> w = new ArrayList<>();
        String[][] cols = full
                ? new String[][]{{"№", "3"}, {"Cable", "7"}, {"Conductor", "8"}, {"Where did you get that?)", "14"}, {"Where (point: output))", "14"}, {"End A", "9"}, {"End B", "9"}, {"Scch.", "4"}, {"View", "6"}, {"A", "3"}, {"B", "3"}, {"Verification", "11.5"}}
                : new String[][]{{"№", "3"}, {"Cable · conductor", "10"}, {"From", "14"}, {"To", "14"}, {"End A", "9"}, {"End B", "9"}, {"A", "3"}, {"B", "3"}, {"Verification", "11.5"}};
        for (String[] c : cols) { head.add(c[0]); w.add(Float.parseFloat(c[1])); }
        if (sources) { head.add("Source"); w.add(9f); }
        float[] widths = new float[w.size()]; for (int i = 0; i < widths.length; i++) widths[i] = w.get(i);
        Table t = new Table(head.toArray(new String[0]), widths);
        t.status = full ? 11 : 8;
        if (full) t.mono(3, 4); else t.mono(2, 3);
        int n = 0;
        for (ContentValues x : wires) {
            String from = point(Db.s(x, "from_point"), Db.s(x, "from_pin")), to = point(Db.s(x, "to_point"), Db.s(x, "to_pin"));
            String v = verify(Db.s(x, "verify"));
            if (UNVERIFIED.equals(v)) d.unverified++;
            // an end without a device is not marked at all: «—», not «нет» (it would never become «да»)
            Wiring.State st = Db.state(x);
            String a = st.needA ? yes(x.getAsInteger("done_a")) : "—", b = st.needB ? yes(x.getAsInteger("done_b")) : "—";
            List<String> row = new ArrayList<>();
            row.add("" + (++n));
            if (full) { row.add(Db.s(x, "cable")); row.add(Db.s(x, "core")); }
            else row.add(Db.s(x, "cable") + (Db.s(x, "core").isEmpty() ? "" : " · " + Db.s(x, "core")));
            row.add(from); row.add(to); row.add(Db.s(x, "termin_a")); row.add(Db.s(x, "termin_b"));
            if (full) { row.add(Db.s(x, "section")); row.add(kind(Db.s(x, "kind"))); }
            row.add(a); row.add(b); row.add(v);
            if (sources) row.add(source(x));
            t.rows.add(row.toArray(new String[0]));
        }
        return full ? dropEmpty(t, "Cable", "Scch.", "View") : t;
    }

    /** Optional columns that are empty in every row are left out instead of printing blank space. */
    static Table dropEmpty(Table t, String... optional) {
        List<Integer> keep = new ArrayList<>();
        for (int c = 0; c < t.head.length; c++) {
            boolean empty = java.util.Arrays.asList(optional).contains(t.head[c]);
            for (String[] r : t.rows) if (empty && c < r.length && !r[c].isEmpty()) empty = false;
            if (!empty) keep.add(c);
        }
        if (keep.size() == t.head.length) return t;
        String[] head = new String[keep.size()]; float[] w = new float[keep.size()];
        for (int i = 0; i < head.length; i++) { head[i] = t.head[keep.get(i)]; w[i] = t.widths[keep.get(i)]; }
        Table out = new Table(head, w);
        for (int i = 0; i < head.length; i++) { out.mono[i] = t.mono[keep.get(i)]; if (keep.get(i) == t.status) out.status = i; }
        for (String[] r : t.rows) { String[] n = new String[head.length]; for (int i = 0; i < n.length; i++) n[i] = keep.get(i) < r.length ? r[keep.get(i)] : ""; out.rows.add(n); }
        return out;
    }

    static String kind(String k) { return "normal".equals(k) ? "" : "jumper".equals(k) ? "lock" : "reserve".equals(k) ? "reserve" : k; }
    static String source(ContentValues x) { String s = Db.s(x, "source_ref"); return s.isEmpty() ? Db.s(x, "source_key") : s; }

    private static Table partTable(Doc d, List<ContentValues> parts, boolean received, boolean sources, String assemblyColumn, Db db) {
        List<String> head = new ArrayList<>(); List<Float> w = new ArrayList<>();
        if (assemblyColumn != null) { head.add(assemblyColumn); w.add(12f); }
        String[][] cols = {{"Pos.", "4"}, {"Symbol", "14"}, {"Name", "24"}, {"Food.", "4"}, {"Demand.", "5"}};
        for (String[] c : cols) { head.add(c[0]); w.add(Float.parseFloat(c[1])); }
        if (received) { head.add("Received."); w.add(5f); }
        head.add("Repair."); w.add(5f); head.add("Verification"); w.add(9f);
        if (sources) { head.add("Source"); w.add(9f); }
        float[] widths = new float[w.size()]; for (int i = 0; i < widths.length; i++) widths[i] = w.get(i);
        Table t = new Table(head.toArray(new String[0]), widths);
        t.status = head.indexOf("Verification");
        w.set(t.status, 11.5f); t.widths[t.status] = 11.5f;
        t.mono(head.indexOf("Symbol"));
        Map<Long, String> names = new java.util.HashMap<>();
        if (assemblyColumn != null && !parts.isEmpty()) for (ContentValues a : db.allNodes(parts.get(0).getAsLong("cabinet_id"))) names.put(Db.id(a), Db.s(a, "name"));
        for (ContentValues p : parts) {
            String v = verify(Db.s(p, "verify"));
            if (UNVERIFIED.equals(v)) d.unverified++;
            List<String> row = new ArrayList<>();
            if (assemblyColumn != null) { String n = names.get(p.getAsLong("assembly_id")); row.add(n == null ? "" : n); }
            row.add(Db.s(p, "pos")); row.add(Db.s(p, "designation")); row.add(Db.s(p, "name")); row.add(Db.s(p, "unit")); row.add(Db.fmt(Db.d(p, "required")));
            if (received) row.add(Db.fmt(Db.d(p, "received")));
            row.add(Db.fmt(Db.d(p, "mounted"))); row.add(v);
            if (sources) row.add(source(p));
            t.rows.add(row.toArray(new String[0]));
        }
        return t;
    }

    static boolean udx(String code) { return code.startsWith("UD.X"); }
    static String vendor(String code) { return udx(code) ? "NGO Kascad»" : "WAIN"; }
    static String contactCaption(String code) {
        return udx(code) ? "Contact view: place a below, label right" : "Contact view (background); box order BOM, not confirmed";
    }

    /** Verified print renders of the connector, or a note with the reason why there are none. */
    static List<UdxModelRepository.Render> renders(Request r, Doc d, String code, List<ContentValues> parts, String... views) {
        List<UdxModelRepository.Render> out = new ArrayList<>();
        if (r.context == null) { d.note("3D image not downloaded: document formed without access to models."); return out; }
        try { for (String v : views) out.add(UdxModelRepository.printRender(r.context, code, v, parts)); }
        catch (UdxModelRepository.Missing e) { out.clear(); d.note(e.getMessage()); d.warnings.add(e.getMessage()); }
        return out;
    }

    static final String NO_MODEL = "Model not included in this assembly.";
    /** Longest side of a card picture: 300 dpi over the 220 pt print height is about 920 px; 1200 leaves margin. */
    static final int PRINT_PX = 1200;

    /**
     * The picture re-encoded at {@link #PRINT_PX} when it is larger, decoded with a sample size so the full bitmap never
     * sits in memory: the document then keeps a few hundred KB per card. An undecodable image is kept as it is.
     */
    static UdxModelRepository.Render printSize(UdxModelRepository.Render x) {
        android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
        o.inJustDecodeBounds = true; android.graphics.BitmapFactory.decodeByteArray(x.jpeg, 0, x.jpeg.length, o);
        int big = Math.max(o.outWidth, o.outHeight);
        if (big <= PRINT_PX) return x;
        android.graphics.BitmapFactory.Options s = new android.graphics.BitmapFactory.Options(); s.inSampleSize = 1;
        while (big / (s.inSampleSize * 2) >= PRINT_PX) s.inSampleSize *= 2;
        android.graphics.Bitmap bm = android.graphics.BitmapFactory.decodeByteArray(x.jpeg, 0, x.jpeg.length, s);
        if (bm == null) return x;
        float k = (float) PRINT_PX / Math.max(bm.getWidth(), bm.getHeight());
        if (k < 1f) { android.graphics.Bitmap scaled = android.graphics.Bitmap.createScaledBitmap(bm, Math.max(1, Math.round(bm.getWidth() * k)), Math.max(1, Math.round(bm.getHeight() * k)), true); if (scaled != bm) bm.recycle(); bm = scaled; }
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        bm.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, out);
        int w = bm.getWidth(), h = bm.getHeight(); bm.recycle();
        return new UdxModelRepository.Render(x.connector, x.view, x.glbSha256, x.imageSha256, x.renderer, out.toByteArray(), w, h);
    }

    /**
     * Picture of a non-connector object on its place in the cabinet: assets 3d/renders/renders.json maps the object code to
     * {"file": "3d/renders/<CODE>.jpg", "sha256", "view", "width", "height"} (rendered in Blender into git-ignored
     * local-models/, packed with -PfullModels). Absent -> a note, the form prints without it; a damaged file is also a warning.
     */
    static Block objectPicture(Request r, Doc d, String code) {
        org.json.JSONObject x = null;
        if (r.context != null) try { x = new org.json.JSONObject(Catalog.asset(r.context, "3d/renders/renders.json")).optJSONObject(code); } catch (Exception e) { x = null; }
        if (x == null) { d.note(NO_MODEL); return d.blocks.get(d.blocks.size() - 1); }
        String view = x.optString("view");
        byte[] jpeg;
        try (java.io.InputStream in = r.context.getAssets().open(x.optString("file"))) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(); byte[] b = new byte[8192]; int n;
            while ((n = in.read(b)) != -1) out.write(b, 0, n);
            jpeg = out.toByteArray();
        } catch (Exception e) { jpeg = null; }
        if (jpeg == null || !UdxModelRepository.sha256(jpeg).equals(x.optString("sha256"))) {
            String why = "Model image " + code + " damaged or not in accordance with description - not printed.";
            d.warnings.add(why); d.note(why); return d.blocks.get(d.blocks.size() - 1);
        }
        UdxModelRepository.Render shot = printSize(new UdxModelRepository.Render(code, view, "", x.optString("sha256"), x.optString("renderer"), jpeg, x.optInt("width", 1600), x.optInt("height", 1200)));
        return d.images(java.util.Collections.singletonList(shot), java.util.Collections.singletonList(code + " in his seat in the cabinet" + (view.isEmpty() ? "" : " · " + view)), 1);
    }

    /** Linear scheme of the object (ГОСТ 2.702, address method) drawn from the connection table, one picture per sheet. */
    static void schemeBlock(Db db, long cabinet, Request r, Doc d, String code) {
        SchemeEngine.Block b = SchemeEngine.build(db, cabinet, x -> x.equals(code) && r.context instanceof MainActivity ? WiresScreen.equipName((MainActivity) r.context, code) : "").byCode.get(code);
        if (b == null || b.ends() == 0) return;
        if (r.context != null) DocPdf.loadFont(r.context);
        List<UdxModelRepository.Render> sheets = SchemeViews.linearPrint(b, DocPdf.gostFont);
        d.heading("Connection diagram " + code + " · address method (GOST 2.702))");
        for (int i = 0; i < sheets.size(); i++)
            d.images(java.util.Collections.singletonList(sheets.get(i)), java.util.Collections.singletonList("Output · wire · section · address of the oncoming end" + (sheets.size() > 1 ? " · sheet " + (i + 1) + " of " + sheets.size() : "")), 1).maxHeight = 420;
    }

    /** «Технологический процесс» of the object (TpScreen data): operations with transitions, tools, control; recommendations with sources. */
    static void tpBlock(Db db, long cabinet, Request r, Doc d, String code) {
        if (r.context == null) return;
        List<org.json.JSONObject> ops = TpScreen.operations(r.context, code), recs = TpScreen.recommendations(r.context, code);
        if (ops.isEmpty() && recs.isEmpty() && TpScreen.typeMap(r.context, code) == null) return;
        org.json.JSONObject route = TypeStore.doc(db, cabinet, "route_card");
        org.json.JSONObject type = TpScreen.typeMap(r.context, code);
        if (type != null) {
            d.heading(code + " · operational map · " + type.optString("title"));
            Table t = new Table(new String[]{"Opera.", "Transitions, equipment, instrument, monitoring", "Source"}, new float[]{12, 50, 18});
            for (ObjectProcess.Step st : ObjectProcess.build(r.context, db, cabinet, code)) if (st.op.matches("\\d{3} .*")) t.rows.add(new String[]{st.op, st.text, st.source});
            d.table(t);
        }
        if (!ops.isEmpty()) {
            d.heading(code + " · technology process");
            Table t = new Table(new String[]{"Opera.", "Transition, tool, control"}, new float[]{6, 60});
            for (org.json.JSONObject op : ops) {
                StringBuilder b = new StringBuilder(op.optString("title"));
                List<String> tr = RouteScreen.strings(op, "transitions");
                for (int i = 0; i < tr.size(); i++) b.append('\n').append(i + 1).append(". ").append(tr.get(i));
                List<String> tools = TpScreen.tools(op);
                if (!tools.isEmpty()) b.append("\nInstrument: ").append(String.join("; ", tools));
                List<String> control = RouteScreen.strings(op, "control");
                for (org.json.JSONObject x : RouteScreen.checkpoints(route, op)) control.add(x.optString("id") + " " + x.optString("name"));
                if (!control.isEmpty()) b.append(op.optBoolean("otk") ? "\nMonitoring (TCC)): " : "\nMonitoring: ").append(String.join("; ", control));
                t.rows.add(new String[]{op.optString("no"), b.toString()});
            }
            d.table(t);
        }
        if (!recs.isEmpty()) {
            d.heading(code + " · recommendations for installation");
            Table t = new Table(new String[]{"Recommendation", "Source"}, new float[]{40, 26});
            for (org.json.JSONObject x : recs) t.rows.add(new String[]{x.optString("title") + ": " + x.optString("text"), x.optString("source")});
            d.table(t);
        }
    }

    // ------------------------------------------------------------------ forms

    /** FORM-10: one card per picked object — name, place, picture, composition with quantities, connections if it has ends. */
    private static void selectedCards(Db db, long cabinet, Request r, Doc d) {
        List<String> codes = new ArrayList<>();
        if (r.scope.startsWith(SELECTION)) for (String c : r.scope.substring(SELECTION.length()).split("\n")) if (!c.trim().isEmpty() && !codes.contains(c.trim())) codes.add(c.trim()); // one card per object, even picked twice
        d.subtitle = codes.size() + " object(s))";
        d.meta.add(new String[]{"Selected", codes.isEmpty() ? "nothing." : String.join(", ", codes)});
        if (codes.isEmpty()) { d.warnings.add("Nothing is chosen."); d.note(NO_DATA + ": select the items in the \"Managing cabinet\" or \"Disconnect\"»."); return; }
        if (codes.size() > MAX_CARDS) {
            String why = "Selected " + codes.size() + " the first items included in the document are " + MAX_CARDS + ". The rest of you print a separate document.";
            d.warnings.add(why); d.note(why); codes = new ArrayList<>(codes.subList(0, MAX_CARDS));
        }
        for (String code : codes) {
            d.big(code);
            Object[] passport = db.passportFor(cabinet, Wiring.normPos(code));
            CabinetProfile route = CabinetWork.route(db, cabinet);
            String name = route == null ? "" : route.name(code);
            if (name.isEmpty() && passport != null) name = Db.s((ContentValues) passport[0], "name");
            if (name.isEmpty()) name = CabinetWork.panelFullTitle(db, cabinet, code);
            String zone = Wiring.zoneLabel(Wiring.zone(code));
            d.para("Name: " + (name.isEmpty() || name.equals(code) ? NO_DATA : name) + " · Place: " + (zone.isEmpty() ? NO_DATA : zone));
            List<ContentValues> parts = db.partsForObject(cabinet, code);
            if (UdxScreen.has(code)) {
                List<UdxModelRepository.Render> shots = new ArrayList<>();
                for (UdxModelRepository.Render x : renders(r, d, code, parts, "front")) shots.add(printSize(x));
                if (!shots.isEmpty()) d.images(shots, java.util.Collections.singletonList(contactCaption(code)), 1).maxHeight = 220;
            } else objectPicture(r, d, code).maxHeight = 220;
            d.heading(code + " · composition · " + parts.size());
            if (parts.isEmpty()) d.para("No line (" + NO_DATA + ").");
            else d.table(partTable(d, parts, false, r.sources, null, db));
            List<ContentValues> wires = wiresOf(db, cabinet, code);
            if (!wires.isEmpty()) { d.heading(code + " · compounds · " + wires.size()); d.table(wireTable(d, wires, false, false)); onSite(db, d, wires); }
            tpBlock(db, cabinet, r, d, code);
        }
        if (r.signatures) d.sign("Fixer", "Control");
    }

    private static void connectorSheet(Db db, long cabinet, Request r, Doc d) {
        String code = defaultObject(db, cabinet, r.scope);
        d.subtitle = code;
        d.meta.add(new String[]{"Object", code.isEmpty() ? NO_DATA : code});
        String zone = Wiring.zoneLabel(Wiring.zone(code));
        if (!zone.isEmpty()) d.meta.add(new String[]{"Zone", zone});
        List<ContentValues> parts = db.partsForObject(cabinet, code);
        d.heading("3D image");
        if (UdxScreen.has(code)) {
            List<UdxModelRepository.Render> shots = renders(r, d, code, parts, "iso", "front");
            if (!shots.isEmpty()) {
                d.images(shots, java.util.Arrays.asList("Isometric", contactCaption(code)), 2).maxHeight = 250;
                UdxModelManifest m = UdxModelRepository.manifest(r.context, code);
                d.para("Model render " + code + " STEP " + vendor(code) + " (så> model " + shots.get(0).glbSha256.substring(0, 12) + "), the model composition is the same as the composition of the breakout in this cabinet. "
                        + (m != null && !m.summary.isEmpty() ? m.summary : "Contacts are in the C-Darth; the match to the output number is not confirmed."));
            }
        } else objectPicture(r, d, code);
        d.heading("Parts list · " + parts.size());
        if (parts.isEmpty()) d.para("No line for the site (" + NO_DATA + ").");
        else d.table(partTable(d, parts, false, r.sources, null, db));
        List<ContentValues> wires = wiresOf(db, cabinet, code);
        d.heading("Connections · " + wires.size());
        if (wires.isEmpty()) d.para("No connections in the table (" + NO_DATA + ").");
        else { d.table(wireTable(d, wires, false, r.sources)); onSite(db, d, wires); }
        schemeBlock(db, cabinet, r, d, code);
        tpBlock(db, cabinet, r, d, code);
        if (r.signatures) { d.heading("Monitoring"); d.sign("Fixer", "Control"); }
    }

    private static void connections(Db db, long cabinet, Request r, Doc d) {
        String code = r.scope.contains(":") ? "" : r.scope;
        List<ContentValues> wires = wiresOf(db, cabinet, code);
        d.subtitle = code.isEmpty() ? "The entire cabinet" : code;
        d.meta.add(new String[]{"Area", d.subtitle});
        // the same rule as the progress: every end that has a device, and the sleeve where one is due (audit 26.10.2026)
        int both = 0; for (ContentValues w : wires) if (Db.state(w).complete()) both++;
        d.meta.add(new String[]{"Leads", wires.size() + " · fully implemented: " + both});
        d.para("One guide is one line of the original table; the direction \"from where to where\" as a source is not supplemented by the missing conclusion.");
        if (wires.isEmpty()) d.para("No connections (" + NO_DATA + ").");
        else { d.table(wireTable(d, wires, true, r.sources)); onSite(db, d, wires); }
        if (r.signatures) { d.heading("Monitoring"); d.sign("Fixer", "Control"); }
    }

    /** Depth-first assemblies under a root (or the whole tree). */
    private static void walk(Db db, long cabinet, long parent, String path, List<Object[]> out) {
        for (ContentValues a : db.nodes(cabinet, parent)) {
            String name = path.isEmpty() ? Db.s(a, "name") : path + " › " + Db.s(a, "name");
            out.add(new Object[]{a, name});
            walk(db, cabinet, Db.id(a), name, out);
        }
    }

    private static List<Object[]> assemblies(Db db, long cabinet, String scope) {
        List<Object[]> out = new ArrayList<>();
        if (scope.startsWith("as:")) {
            ContentValues a = db.one("assemblies", Long.parseLong(scope.substring(3)));
            if (a != null && a.getAsLong("cabinet_id") == cabinet) { out.add(new Object[]{a, Db.s(a, "name")}); walk(db, cabinet, Db.id(a), Db.s(a, "name"), out); }
        } else walk(db, cabinet, -1, "", out);
        return out;
    }

    private static void assemblySheet(Db db, long cabinet, Request r, Doc d) {
        List<Object[]> list = assemblies(db, cabinet, r.scope);
        d.subtitle = r.scope.startsWith("as:") && !list.isEmpty() ? (String) list.get(0)[1] : "All assemblies";
        d.meta.add(new String[]{"Area", d.subtitle});
        Table sum = new Table(new String[]{"Assembly", "Positions", "Fully installed", "Noted ready"}, new float[]{30, 6, 10, 8});
        for (Object[] o : list) {
            List<ContentValues> parts = db.parts(cabinet, Db.id((ContentValues) o[0]));
            int full = 0; for (ContentValues p : parts) if (Db.d(p, "mounted") + 1e-9 >= Db.d(p, "required")) full++;
            sum.rows.add(new String[]{(String) o[1], "" + parts.size(), full + " / " + parts.size(), yes(((ContentValues) o[0]).getAsInteger("checked_done"))});
        }
        d.heading("Assembly Summary");
        d.table(sum);
        for (Object[] o : list) {
            List<ContentValues> parts = db.parts(cabinet, Db.id((ContentValues) o[0]));
            if (parts.isEmpty()) continue;
            d.heading((String) o[1]);
            d.table(partTable(d, parts, true, r.sources, null, db));
        }
        java.util.Set<Long> scoped = new java.util.HashSet<>();
        for (Object[] o : list) scoped.add(Db.id((ContentValues) o[0]));
        List<UdxModelRepository.Render> shots = new ArrayList<>(); List<String> captions = new ArrayList<>(); List<String> missing = new ArrayList<>();
        if (r.context != null) for (String code : objects(db, cabinet)) {
            if (!UdxScreen.has(code)) continue;
            List<ContentValues> parts = db.partsForObject(cabinet, code);
            boolean in = !r.scope.startsWith("as:");
            for (ContentValues p : parts) if (scoped.contains(p.getAsLong("assembly_id"))) in = true;
            if (!in) continue;
            try { shots.add(UdxModelRepository.printRender(r.context, code, "iso", parts)); captions.add(code); }
            catch (UdxModelRepository.Missing e) { missing.add(code + ": " + e.getMessage()); }
        }
        if (!shots.isEmpty() || !missing.isEmpty()) {
            d.heading("3D image of breakups");
            if (!shots.isEmpty()) d.images(shots, captions, 3);
            for (String m : missing) d.note(m);
            if (!shots.isEmpty()) d.para("Models from STE5 manufacturers (Cascad NGO, LA.A01.X - WAIN); each model is checked against the composition of the breakout in this cabinet. The nesting has not been confirmed; the LA.A01.X is in the breakout sheet.");
        }
        if (r.signatures) { d.heading("Monitoring"); d.sign("Collector", "Control"); }
    }

    static String serials(Db db, ContentValues item) {
        int n = Db.instances(item);
        if (item.getAsInteger("serial_mode") != null && item.getAsInteger("serial_mode") == 0) return "no number";
        Map<Integer, ContentValues> by = new java.util.HashMap<>();
        for (ContentValues s : db.serials(Db.id(item))) by.put(s.getAsInteger("inst"), s);
        List<String> out = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            ContentValues s = by.get(i);
            String v = s == null ? "" : s.getAsInteger("absent") != 0 ? "no number" : Db.s(s, "value");
            out.add((n > 1 ? Db.instanceLabel(item, i) + ": " : "") + (v.isEmpty() ? NO_DATA : v));
        }
        return String.join("\n", out);
    }

    static boolean included(ContentValues item) { Integer v = item.getAsInteger("in_passport"); return v == null || v != 0; }

    private static void cabinetPassport(Db db, long cabinet, Request r, Doc d) {
        d.subtitle = "Technology passport";
        Table t = new Table(new String[]{"№", "Symbol", "Name", "Coke.", "Plant numbers", "Installed", "Verification"}, new float[]{3, 13, 22, 4, 18, 7, 9});
        t.status = 6; t.mono(1, 4);
        int excluded = 0, pending = 0, n = 0;
        for (ContentValues it : db.passport(cabinet)) {
            if (!included(it)) { excluded++; continue; }
            pending += db.serialCounts(it)[2];
            String v = verify(Db.s(it, "verify"));
            if (UNVERIFIED.equals(v)) d.unverified++;
            String no = Db.s(it, "no");
            t.rows.add(new String[]{no.isEmpty() ? "" + (n + 1) : no, Db.s(it, "designation"), Db.s(it, "name"), Db.fmt(Db.d(it, "qty")) + " " + Db.s(it, "unit"), serials(db, it), db.installed(it) ? "yes" : "no", v});
            n++;
        }
        d.meta.add(new String[]{"Positions in passport", n + (excluded > 0 ? " · not excluded by the owner: " + excluded + " (data retained)" : "")});
        if (pending > 0) d.warnings.add("No plant numbers provided: " + pending + " — in document «" + NO_DATA + "».");
        d.heading("Equipment and factory numbers");
        if (t.rows.isEmpty()) d.para("No passport position (" + NO_DATA + ").");
        else d.table(t);
        if (r.signatures) { d.heading("Signatures"); d.sign("Collector", "TCI", "Customer representative"); }
    }

    private static void equipmentPassport(Db db, long cabinet, Request r, Doc d) {
        ContentValues it = null;
        if (r.scope.startsWith("pi:")) it = db.one("passport_items", Long.parseLong(r.scope.substring(3)));
        if (it == null || it.getAsLong("cabinet_id") != cabinet) { List<ContentValues> all = db.passport(cabinet); it = all.isEmpty() ? null : all.get(0); }
        if (it == null) { d.subtitle = NO_DATA; d.para("No passport position (" + NO_DATA + ")."); return; }
        d.subtitle = Db.s(it, "designation").isEmpty() ? Db.s(it, "name") : Db.s(it, "designation");
        d.meta.add(new String[]{"Position", Db.s(it, "positions").isEmpty() ? NO_DATA : Db.s(it, "positions")});
        d.meta.add(new String[]{"Name", Db.s(it, "name")});
        d.meta.add(new String[]{"Quantity", Db.fmt(Db.d(it, "qty")) + " " + Db.s(it, "unit")});
        d.meta.add(new String[]{"Source", source(it).isEmpty() ? (Db.s(it, "source_file") + (it.getAsInteger("source_row") > 0 ? ", page. " + it.getAsInteger("source_row") : "")) : source(it)});
        d.meta.add(new String[]{"In the passport of the cabinet", included(it) ? "on" : "deleted (data retained))"});
        String v = verify(Db.s(it, "verify"));
        if (UNVERIFIED.equals(v)) d.unverified++;
        d.heading("Copies and factory numbers");
        Table t = new Table(new String[]{"Exc.", "Position", "Plant №", "Verification"}, new float[]{5, 14, 22, 10});
        t.status = 3; t.mono(1, 2);
        int n = Db.instances(it);
        String[] numbers = serials(db, it).split("\n", -1);
        for (int i = 1; i <= n; i++) {
            String s = i - 1 < numbers.length ? numbers[i - 1] : NO_DATA;
            int colon = n > 1 ? s.indexOf(": ") : -1;
            t.rows.add(new String[]{"" + i, Db.instanceLabel(it, i), colon >= 0 ? s.substring(colon + 2) : s, v});
        }
        d.table(t);
        d.heading("Complexity");
        Long part = it.getAsLong("part_id");
        ContentValues p = part == null ? null : db.one("parts", part);
        if (p == null) d.para("The line of composition is not connected (" + NO_DATA + "). Installed: " + (db.installed(it) ? "yes" : "no") + ".");
        else d.para("Required " + Db.fmt(Db.d(p, "required")) + ", received " + Db.fmt(Db.d(p, "received")) + ", installed " + Db.fmt(Db.d(p, "mounted")) + " " + Db.s(p, "unit") + ".");
        d.lines("Notes", 3);
        if (r.signatures) { d.heading("Signatures"); d.sign("Collector", "TCI"); }
    }

    /** Who did what and when on this instance: marks with undos, remarks, corrections, acceptance — the same rows as the .xlsx. */
    private static void journal(Db db, long cabinet, Doc d) {
        d.subtitle = "Copy Log";
        d.para("The activity log records assembly marks, including marks later undone.");
        for (Xlsx.Sheet s : journalSheets(db, cabinet)) {
            d.heading(s.name + " · " + (s.rows.size() - 1));
            if (s.rows.size() == 1) { d.para("No records."); continue; }
            float[] w = new float[s.rows.get(0).length]; java.util.Arrays.fill(w, 1); w[w.length - 1] = 3;
            Table t = new Table(s.rows.get(0), w);
            t.rows.addAll(s.rows.subList(1, s.rows.size()));
            d.table(t);
        }
    }

    /** The journal of one instance as sheets: marks (newest first, undone ones flagged), remarks, corrections, acceptance. */
    static List<Xlsx.Sheet> journalSheets(Db db, long cabinet) {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("dd.MM.yyyy HH:mm:ss", java.util.Locale.ROOT);
        Xlsx.Sheet marks = new Xlsx.Sheet("Marks", "Time", "Technician", "Action", "What");
        // labels of composition rows once, not a scan of the whole composition per journal line
        java.util.Map<String, String> labels = new java.util.HashMap<>();
        for (ContentValues e : db.markLog(cabinet, 0, Integer.MAX_VALUE)) {
            boolean undo = e.getAsLong("undo_of") != null;
            String act = undo ? "denoting" : Db.b(e, "new_value") ? "note" : "cut";
            if (Db.b(e, "undone")) act += " (cancelled)";
            marks.row(f.format(new java.util.Date(e.getAsLong("at"))), Db.s(e, "actor"), act, labels.computeIfAbsent(Db.s(e, "label"), k -> db.objectLabel(cabinet, k)));
        }
        Xlsx.Sheet remarks = new Xlsx.Sheet("Notes", "№", "Time", "Technician", "Status", "Photo", "Text");
        for (ContentValues r : db.rows("error_reports", "cabinet_id=?", new String[]{"" + cabinet}, "id", null))
            remarks.row("" + Db.id(r), f.format(new java.util.Date(r.getAsLong("created_at"))), Db.s(r, "actor"), r.getAsLong("resolved_at") != 0 ? "closed" : "open",
                    Db.s(r, "photo").isEmpty() ? "" : Photos.state(Db.s(r, "photo")), Db.s(r, "note"));
        Xlsx.Sheet fixes = new Xlsx.Sheet("Corrections", "Time", "Line", "Field", "Was.", "It's now.", "Reason");
        for (ContentValues e : db.corrections(cabinet))
            fixes.row(f.format(new java.util.Date(e.getAsLong("at"))), Db.s(e, "row_key"), Db.s(e, "field"), Db.s(e, "old_value"), Db.s(e, "new_value"), Db.s(e, "reason"));
        Xlsx.Sheet acc = new Xlsx.Sheet("Acceptance", "Time", "Technician", "Action", "Note");
        for (ContentValues e : db.acceptances(cabinet))
            acc.row(f.format(new java.util.Date(e.getAsLong("at"))), Db.s(e, "actor"), "accepted".equals(Db.s(e, "action")) ? "adopted" : "acceptive examination cancelled", Db.s(e, "note"));
        return java.util.Arrays.asList(marks, remarks, fixes, acc);
    }

    private static void assemblyReport(Db db, long cabinet, Request r, Doc d) {
        d.subtitle = "Subassembly readiness";
        Table t = new Table(new String[]{"Assembly", "Positions", "Installation", "Preparedness", "Not checked"}, new float[]{30, 7, 9, 8, 8});
        for (ContentValues a : db.nodes(cabinet, -1)) {
            List<Object[]> sub = new ArrayList<>(); sub.add(new Object[]{a, ""}); walk(db, cabinet, Db.id(a), "", sub);
            int total = 0, full = 0, unv = 0;
            for (Object[] o : sub) for (ContentValues p : db.parts(cabinet, Db.id((ContentValues) o[0]))) {
                total++; if (Db.d(p, "mounted") + 1e-9 >= Db.d(p, "required")) full++; if ("check".equals(Db.s(p, "verify"))) unv++;
            }
            t.rows.add(new String[]{Db.s(a, "name"), "" + total, full + " / " + total, total == 0 ? "—" : Math.round(100f * full / total) + " %", "" + unv});
        }
        d.heading("The composition by root assembly");
        d.table(t);
        List<ContentValues> wires = db.wires(cabinet);
        int a = 0, b = 0, both = 0, unv = 0;
        for (ContentValues w : wires) {
            boolean da = w.getAsInteger("done_a") != 0, dbb = w.getAsInteger("done_b") != 0;
            if (da) a++; if (dbb) b++; if (Db.state(w).complete()) both++; if ("check".equals(Db.s(w, "verify"))) unv++;
        }
        d.heading("Connections");
        Table c = new Table(new String[]{"Indicator", "Value"}, new float[]{30, 12});
        c.rows.add(new String[]{"Leads in table", "" + wires.size()});
        c.rows.add(new String[]{"End A implemented", "" + a});
        c.rows.add(new String[]{"End B implemented", "" + b});
        c.rows.add(new String[]{"Fully implemented (all ends with device, marker sleeves))", both + " / " + wires.size()});
        c.rows.add(new String[]{"Line «" + UNVERIFIED + "»", "" + unv});
        d.table(c);
        d.meta.add(new String[]{"Connections", both + " / " + wires.size() + " fully implemented"});
        d.lines("Notes", 4);
        if (r.signatures) { d.heading("Signatures"); d.sign("Collector", "Control", "Master"); }
    }

    private static void shopCard(Db db, long cabinet, Request r, Doc d) {
        String code = defaultObject(db, cabinet, r.scope);
        d.subtitle = code;
        d.meta.clear();
        d.meta.add(new String[]{"Cabinet", d.cabinetLine});
        d.big(code.isEmpty() ? NO_DATA : code);
        List<ContentValues> parts = db.partsForObject(cabinet, code), wires = wiresOf(db, cabinet, code);
        if (UdxScreen.has(code)) {
            List<UdxModelRepository.Render> shots = renders(r, d, code, parts, "front");
            if (!shots.isEmpty()) d.images(shots, java.util.Collections.singletonList(contactCaption(code)), 1).maxHeight = 220;
        } else objectPicture(r, d, code).maxHeight = 220;
        int mounted = 0; for (ContentValues p : parts) if (Db.d(p, "mounted") + 1e-9 >= Db.d(p, "required")) mounted++;
        int both = 0; for (ContentValues w : wires) if (Db.state(w).complete()) both++;
        Table check = new Table(new String[]{"✓", "Operation", "Fact"}, new float[]{3, 22, 9});
        check.rows.add(new String[]{"☐", "Composition", mounted + " / " + parts.size()});
        check.rows.add(new String[]{"☐", "The connections are fully implemented", both + " / " + wires.size()});
        check.rows.add(new String[]{"☐", "Marking checked", ""});
        d.table(check);
        if (!wires.isEmpty()) {
            d.heading("Connections");
            Table t = new Table(new String[]{"From", "To", "A", "B"}, new float[]{14, 14, 3, 3});
            t.mono(0, 1);
            for (ContentValues w : wires) t.rows.add(new String[]{point(Db.s(w, "from_point"), Db.s(w, "from_pin")), point(Db.s(w, "to_point"), Db.s(w, "to_pin")), yes(w.getAsInteger("done_a")), yes(w.getAsInteger("done_b"))});
            d.table(t);
        }
        schemeBlock(db, cabinet, r, d, code);
        tpBlock(db, cabinet, r, d, code);
        if (r.signatures) d.sign("Fixer");
    }

    /** МК (ГОСТ 3.1118 rows А/Б/О/Т/М/К) from the package's qa/tp.json; every value missing from the sources stays «уточнить у технолога». */
    private static void routeCard(Db db, long cabinet, Request r, Doc d) {
        d.subtitle = "assembly and electrical installation";
        d.meta.add(new String[]{"Date", d.generated.substring(0, 10)});
        org.json.JSONObject tp = TypeStore.doc(db, cabinet, "tp"), route = TypeStore.doc(db, cabinet, "route_card");
        List<org.json.JSONObject> ops = RouteScreen.list(tp, "operations");
        if (ops.isEmpty()) { d.warnings.add("No data from process (Q/tp.jcon package type))."); d.note(NO_DATA + ": process not loaded."); return; }
        String unknown = tp.optString("unknown");
        d.warnings.add("Process not approved by the tech: workshop, time standards, moments, bits — «" + unknown + "».");
        d.meta.add(new String[]{"Area", unknown});
        d.note(tp.optString("note"));
        Table t = new Table(new String[]{"", "Opera.", "Contents", "STEP / STEP of the route", "Document", "Shh."}, new float[]{2.5f, 4.5f, 50, 15, 18, 6});
        for (org.json.JSONObject op : ops) {
            List<String> steps = new ArrayList<>();
            for (org.json.JSONObject s : RouteScreen.steps(route, op)) steps.add("" + s.optInt("n"));
            List<String> where = new ArrayList<>();
            org.json.JSONArray st = op.optJSONArray("appStages");
            for (int k = 0; st != null && k < st.length(); k++) where.add(st.optInt(k) + ". " + CabinetWork.stageTitle(db, cabinet, st.optInt(k)));
            if (!op.optString("page").isEmpty()) where.add(RouteScreen.pageTitle(op.optString("page")));
            String m = String.join(", ", RouteScreen.strings(op, "m"));
            t.rows.add(new String[]{"A", op.optString("no"), op.optString("title") + " · " + op.optString("kind") + (op.optBoolean("otk") ? " · TCI" : ""),
                    (where.isEmpty() ? "—" : String.join(", ", where)) + " · STEP " + (steps.isEmpty() ? "not named" : String.join(", ", steps)) + (m.isEmpty() ? "" : " (" + m + ")"),
                    String.join("; ", RouteScreen.strings(op, "docs")), unknown});
            if (!op.optString("note").isEmpty()) t.rows.add(new String[]{"", "", "! " + op.optString("note"), "", "", ""});
            row(t, "B", RouteScreen.strings(op, "equipment"));
            List<String> tr = RouteScreen.strings(op, "transitions");
            for (int i = 0; i < tr.size(); i++) t.rows.add(new String[]{"Oh.", "", (i + 1) + ". " + tr.get(i), "", "", ""});
            List<String> tools = RouteScreen.strings(op, "tooling"); tools.addAll(RouteScreen.strings(op, "tools"));
            row(t, "T", tools);
            row(t, "Mm-hmm.", RouteScreen.strings(op, "materials"));
            List<String> control = RouteScreen.strings(op, "control");
            for (org.json.JSONObject x : RouteScreen.checkpoints(route, op)) control.add(x.optString("id") + " " + x.optString("name"));
            row(t, "K", control);
        }
        d.heading("Operations");
        d.table(t);
        d.para("Line: A — operation, B — equipment, O — crossings, T — equipment and tool, M — materials, K — control.");
        d.heading("Questions to Technology");
        Table q = new Table(new String[]{"№", "Question"}, new float[]{3, 80});
        List<String> qs = RouteScreen.strings(tp, "questions");
        for (int i = 0; i < qs.size(); i++) q.rows.add(new String[]{"" + (i + 1), qs.get(i)});
        d.table(q);
        if (r.signatures) { d.heading("Signatures"); d.sign("Rabbi.", "Prov.", "H. Counter.", "Uh-huh."); }
    }

    private static void row(Table t, String symbol, List<String> items) {
        if (!items.isEmpty()) t.rows.add(new String[]{symbol, "", String.join("; ", items), "", "", ""});
    }

    private static void fullBom(Db db, long cabinet, Request r, Doc d) {
        List<ContentValues> parts = db.allParts(cabinet);
        d.subtitle = "Specification · " + parts.size() + " line";
        d.meta.add(new String[]{"Line of composition", "" + parts.size()});
        if (parts.isEmpty()) { d.para("Composition empty (" + NO_DATA + ")."); return; }
        d.table(partTable(d, parts, true, r.sources, "Assembly", db));
    }
}
