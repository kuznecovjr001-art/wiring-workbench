package ru.electromontazh.lite;

import android.app.AlertDialog;
import android.content.ContentValues;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * «Сверить жилу» (GATE 5): eight parameters of one physical wire row, each checked separately against the document,
 * with its own append-only history in {@code field_checks}. The card also shows the trace of the connection
 * (cabinet → panel → device → connector → contact → wire → opposite contact) and the honest 3D status of the contact.
 * Montage marks and the older end-level journal ({@code inspections}) are never touched.
 */
final class FieldVerifyScreen {
    private FieldVerifyScreen() { }

    private static FieldCheck.Sources sources;

    /** model/sources.json as file name -> SHA-256 (aliases and archive members); empty when unreadable (D6: conservative). */
    static FieldCheck.Sources sources(MainActivity a) {
        if (sources != null) return sources;
        FieldCheck.Sources out = new FieldCheck.Sources();
        try {
            JSONArray all = new JSONObject(Catalog.asset(a, "model/sources.json")).getJSONArray("sources");
            for (int i = 0; i < all.length(); i++) {
                JSONObject s = all.getJSONObject(i);
                JSONArray al = s.optJSONArray("aliases");
                for (int k = 0; al != null && !s.isNull("sha256") && k < al.length(); k++) out.add(al.getString(k), s.getString("sha256"));
                JSONArray m = s.optJSONArray("members");
                for (int k = 0; m != null && k < m.length(); k++) out.add(m.getJSONObject(k).getString("name"), m.getJSONObject(k).getString("sha256"));
            }
        } catch (Exception e) { return FieldCheck.Sources.NONE; }
        return sources = out;
    }

    static void open(MainActivity a, long wireId) { a.verifyWire = wireId; a.push("fieldverify"); }

    // ------------------------------------------------------------------ source issues per wire row

    /** QA issues of one source row («sheet:Все. для длин;row:295»), by kind; built once per package from its qa/issues.json. */
    private static Map<String, List<JSONObject>> byRow;
    private static JSONArray byRowOf;

    /** QA issues whose row pairing ENG-02 does not confirm (repeated «Резерв»/«Экран»), from the package's qa/issue_crosswalk.json. */
    private static java.util.Set<String> disputed = new java.util.HashSet<>();

    static Map<String, List<JSONObject>> issuesByRow(MainActivity a) {
        JSONArray all = VerifyScreen.issues(a);
        if (byRow != null && byRowOf == all) return byRow;
        disputed = new java.util.HashSet<>();
        JSONArray d = VerifyScreen.doc(a, "issue_crosswalk").optJSONArray("disputed_qa_issues");
        for (int i = 0; d != null && i < d.length(); i++) disputed.add(d.optString(i));
        Map<String, List<JSONObject>> out = new HashMap<>();
        for (int i = 0; i < all.length(); i++) {
            JSONObject x = all.optJSONObject(i);
            JSONObject va = x.optJSONObject("a");
            if (va == null) continue;
            List<String> rows = new ArrayList<>();
            String main = FieldCheck.sheetRow(va.optString("source"));
            if (!main.isEmpty()) rows.add(main);
            // duplicates / double occupation list all their rows in the value: «строки [318, 319]», [371, 372]
            if ("contact_occupied_twice".equals(x.optString("kind")) || "wire_designation_repeated".equals(x.optString("kind"))) {
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("[0-9]+").matcher(String.valueOf(va.opt("value")));
                String sheet = main.replaceFirst(";row:.*$", "");
                while (m.find()) { String r = sheet + ";row:" + m.group(); if (!rows.contains(r)) rows.add(r); }
            }
            for (String r : rows) out.computeIfAbsent(r, k -> new ArrayList<>()).add(x);
        }
        byRowOf = all;
        return byRow = out;
    }

    static List<FieldCheck.SheetConflict> conflicts(List<JSONObject> issues) {
        List<FieldCheck.SheetConflict> out = new ArrayList<>();
        for (JSONObject x : issues) {
            if (!"sheet_conflict".equals(x.optString("kind"))) continue;
            JSONObject va = x.optJSONObject("a"), vb = x.optJSONObject("b");
            if (va == null || vb == null || va.optJSONObject("value") == null || vb.optJSONObject("value") == null) continue;
            String other = vb.optString("source") + (disputed.contains(x.optString("id")) ? " — a couple lines in question: independent verification E/ /2004/2 - 2 has compared differently" : "");
            out.add(new FieldCheck.SheetConflict(x.optString("id"), va.optString("source"), map(va.optJSONObject("value")), other, map(vb.optJSONObject("value"))));
        }
        return out;
    }

    /** Open questions about a field's documented value that are not a second version (nonstandard section, duplicates…). */
    static List<String> openIssues(FieldCheck.Field f, ContentValues w, List<JSONObject> issues) {
        List<String> out = new ArrayList<>();
        for (JSONObject x : issues) {
            String kind = x.optString("kind");
            JSONObject va = x.optJSONObject("a");
            String v = va == null ? "" : String.valueOf(va.opt("value"));
            boolean hit;
            switch (kind) {
                case "section_nonstandard": hit = FieldCheck.SECTION.equals(f.key); break;
                case "termination_section_mismatch":
                    hit = FieldCheck.SECTION.equals(f.key) || FieldCheck.TERM_FROM.equals(f.key) && v.equals(Db.s(w, "termin_a"))
                            || FieldCheck.TERM_TO.equals(f.key) && v.equals(Db.s(w, "termin_b"));
                    break;
                case "wire_designation_repeated": hit = FieldCheck.MARKING.equals(f.key); break;
                case "contact_occupied_twice": {
                    String addr = x.optString("title").replaceFirst(" busy", "").trim();
                    hit = FieldCheck.FROM_ADDRESS.equals(f.key) && addr.equals(Db.s(w, "from_point") + ":" + Db.s(w, "from_pin"))
                            || FieldCheck.TO_ADDRESS.equals(f.key) && addr.equals(Db.s(w, "to_point") + ":" + Db.s(w, "to_pin"));
                    break;
                }
                default: hit = false;
            }
            if (hit) out.add(x.optString("id"));
        }
        return out;
    }

    private static Map<String, String> map(JSONObject o) {
        Map<String, String> m = new HashMap<>();
        for (Iterator<String> k = o.keys(); k.hasNext(); ) { String key = k.next(); m.put(key, o.optString(key)); }
        return m;
    }

    static Map<String, String> map(ContentValues w) {
        Map<String, String> m = new HashMap<>();
        for (String k : w.keySet()) m.put(k, w.get(k) == null ? "" : String.valueOf(w.get(k)));
        return m;
    }

    // ------------------------------------------------------------------ one field of one wire, fully resolved

    static final class Row {
        FieldCheck.Field field; List<FieldCheck.Variant> variants; String snapshot, source; List<String> open; FieldCheck.State state; List<ContentValues> history = new ArrayList<>();
    }

    /**
     * The wire card's check marks by the rule of this screen ({@link FieldCheck#state}: the current document, a decision
     * not hiding a mismatch): {@link Db#FLAG_MISMATCH} when a field's verdict is a mismatch, {@link Db#FLAG_CHECKED} when
     * all eight are «совпадает» / «не применимо». Only wires with checks are read.
     */
    static Map<Long, Integer> flags(android.content.Context c, Db db, long cabinet) {
        Map<String, List<ContentValues>> byKey = new HashMap<>();
        for (ContentValues e : db.fieldChecks(cabinet)) byKey.computeIfAbsent(Db.s(e, "wire_key"), k -> new ArrayList<>()).add(e);
        Map<Long, Integer> out = new HashMap<>();
        if (byKey.isEmpty()) return out;
        boolean app = c instanceof MainActivity;
        Map<String, List<JSONObject>> index = app ? issuesByRow((MainActivity) c) : Collections.emptyMap();
        FieldCheck.Sources src = app ? sources((MainActivity) c) : FieldCheck.Sources.NONE;
        for (ContentValues w : db.wires(cabinet)) {
            List<ContentValues> ev = byKey.get(Db.wireKey(w));
            if (ev == null) continue;
            boolean mismatch = false, all = true;
            for (Row r : rows(w, ev, index, src)) {
                if (FieldCheck.MISMATCH.equals(r.state.status)) mismatch = true;
                if (!FieldCheck.MATCH.equals(r.state.status) && !FieldCheck.NOT_APPLICABLE.equals(r.state.status)) all = false;
            }
            if (mismatch) out.put(Db.id(w), Db.FLAG_MISMATCH); else if (all) out.put(Db.id(w), Db.FLAG_CHECKED);
        }
        return out;
    }

    static List<Row> rows(MainActivity a, ContentValues w) { return rows(w, a.db.fieldChecks(a.cabinet, Db.wireKey(w)), issuesByRow(a), sources(a)); }

    static List<Row> rows(ContentValues w, List<ContentValues> events, Map<String, List<JSONObject>> index) { return rows(w, events, index, FieldCheck.Sources.NONE); }

    static List<Row> rows(ContentValues w, List<ContentValues> events, Map<String, List<JSONObject>> index, FieldCheck.Sources src) {
        List<JSONObject> issues = index.getOrDefault(FieldCheck.sheetRow(Db.s(w, "source_ref")), Collections.emptyList());
        List<FieldCheck.SheetConflict> conflicts = conflicts(issues);
        Map<String, String> wire = map(w);
        List<Row> out = new ArrayList<>();
        for (FieldCheck.Field f : FieldCheck.FIELDS) {
            Row r = new Row(); r.field = f;
            r.variants = FieldCheck.variants(f, wire, conflicts);
            r.snapshot = FieldCheck.snapshot(f, r.variants, Db.s(w, "cable") + "/" + Db.s(w, "core"));
            r.open = openIssues(f, w, issues);
            List<FieldCheck.Event> ev = new ArrayList<>();
            for (ContentValues e:events) {
                // A deleted source row keeps its events in the journal. A new row may reuse its key.
                if (!f.key.equals(Db.s(e,"field")) || !Long.valueOf(Db.id(w)).equals(e.getAsLong("wire_id"))) continue;
                ev.add(new FieldCheck.Event(Db.id(e),Db.s(e,"status"),Db.s(e,"doc_snapshot"),Db.s(e,"actual_value")));
                r.history.add(e);
            }
            r.state = FieldCheck.state(ev, r.snapshot, src);
            r.source = FieldCheck.sourceState(f, r.variants, r.state.adjudicated);
            out.add(r);
        }
        return out;
    }

    static int color(String status) {
        switch (status) {
            case FieldCheck.MATCH: return MainActivity.OK;
            case FieldCheck.MISMATCH: return MainActivity.BAD;
            case FieldCheck.DEFERRED: case FieldCheck.REVIEW_REQUIRED: return MainActivity.WARN;
            default: return MainActivity.SUB;
        }
    }

    // ------------------------------------------------------------------ screen

    static void render(MainActivity a) {
        ContentValues w = a.db.one("wires", a.verifyWire);
        if (w == null || w.getAsLong("cabinet_id") != a.cabinet) { a.title(a.content, "Wire verification"); a.label(a.content, "The conductor is not found in this cabinet."); return; }
        a.title(a.content, "Wire verification · " + WiresScreen.designation(w));
        a.label(a.content, "Verify each field against its source. Use Match when a single source value matches the observed value.");
        renderTrace(a, w);
        List<Row> rows = rows(a, w);
        FieldCheck.Progress p = new FieldCheck.Progress();
        for (Row r : rows) p.add(r.state.status, r.source);
        Wiring.State st = Db.state(w);
        LinearLayout sum = a.card(a.content);
        a.label(sum, "Installation: end A " + (st.needA ? st.doneA ? "connected" : "not connected" : "—") + " · end B " + (st.needB ? st.doneB ? "connected" : "not connected" : "—"));
        a.stat(sum, "Engineering verification (distinguished from installation))", p.verified, p.applicable, "");
        a.label(sum, "Mismatch: " + p.mismatch + " · postponed: " + p.deferred + " · recheck: " + p.review + (p.unknownSource > 0 ? " · no standard in source: " + p.unknownSource : ""));
        for (Row r : rows) renderField(a, w, r);
    }

    static void renderTrace(MainActivity a, ContentValues w) {
        Layout.Result layout = Layout.resolve(a.db, a.cabinet, Equipment.build(a.db, a.cabinet));
        LinearLayout c = a.card(a.content);
        c.addView(a.text("Connecting route", 15, MainActivity.INK, true));
        String cab = Db.s(a.db.one("cabinets", a.cabinet), "name");
        for (String side : new String[]{"A", "B"}) {
            String panel = place(layout, Equipment.key(layout.route, Db.s(w, "A".equals(side) ? "from_point" : "to_point")));
            ConnectionTrace.Trace t = ConnectionTrace.trace(map(w), side, cab, panel);
            UdxModelManifest manifest = t.end.real ? manifest(a, t.end.connector) : null;
            if (manifest != null) t.insert = ConnectionTrace.insert(slots(manifest), t.end.pin);
            if (!t.end.real) { a.label(c, "End " + side + ": " + (t.end.pin.isEmpty() ? "no point" : t.end.pin) + " — not connected (reserve/open end), no contact."); continue; }
            List<String> parts = new ArrayList<>();
            for (String[] lv : t.path()) parts.add(lv[0].toLowerCase(Locale.ROOT) + " " + lv[1]);
            a.label(c, "End " + side + " («" + ("A".equals(side) ? "From" : "To") + "»): " + String.join(" › ", parts));
            if (t.insert != null) a.label(c, "Insert: " + t.insert.label() + " — " + t.insert.basis);
            ConnectionTrace.Anchor an = ConnectionTrace.anchor(t.end.connector, "", t.end.pin, "", manifest == null ? null : manifest.glbSha256,
                    manifest != null, Collections.emptyMap(), false);
            c.addView(a.text(an.uiLabel(), 12, an.clickableAsExactPin ? MainActivity.OK : MainActivity.WARN, false));
            LinearLayout r=new ActionRow(a);
            String conn = t.end.connector;
            long wid = Db.id(w);
            a.rowButton(r, "Contact " + conn, () -> WiresScreen.openContact(a, conn, wid), false);
            a.rowButton(r, "Verify connector", () -> VerifyScreen.open(a, conn), false);
            c.addView(r);
        }
        a.label(c, "Source: " + Db.s(w, "source_ref") + " · key " + Db.wireKey(w));
    }

    /** Panel of a device as the map shows it — owner's placement first, then BOM, rule or unknown — with that source (QA-L05). */
    static String place(Layout.Result layout, String device) {
        Layout.Placed p = device == null ? null : layout.placed.get(device);
        if (p == null) return "";
        return (Layout.UNPLACED.equals(p.panel) ? "Not available" : layout.panels.get(p.panel).title) + " (" + Layout.statusText(p.status) + ")";
    }

    /** Insert positions of a manifest with the BOM designation of each insert node. */
    static List<ConnectionTrace.Slot> slots(UdxModelManifest m) {
        List<ConnectionTrace.Slot> out = new ArrayList<>();
        for (UdxModelManifest.Node n : m.nodes.values()) {
            if (!"inserts".equals(n.group)) continue;
            UdxModelManifest.Component c = m.component(n.pos);
            out.add(new ConnectionTrace.Slot(n.slot, c == null ? "" : c.designation, n.placement));
        }
        return out;
    }

    /** Use the same type, revision and composition as the interactive card. */
    static UdxModelManifest manifest(MainActivity a,String connector) {
        if (a.cabinet<0 || !UdxModelRepository.isUdx(connector)) return null;
        long node=a.db.findNode(a.cabinet,connector);
        if (node<0) return null;
        UdxModelManifest m=UdxModelRepository.manifest(a,connector);
        if (m==null || UdxModelRepository.configMismatch(m,a.db.partsIn(a.cabinet,node))!=null) return null;
        return m;
    }

    static void renderField(MainActivity a, ContentValues w, Row r) {
        LinearLayout c = a.card(a.content);
        Flow top=new Flow(a);
        a.addBadge(top,a.text(r.field.label,15,MainActivity.INK,true));
        a.addBadge(top, a.badge(FieldCheck.label(r.state.status), color(r.state.status), MainActivity.ACCENT_BG));
        c.addView(top);
        List<String> distinct = FieldCheck.distinct(r.field, r.variants);
        if (distinct.size() > 1) {
            c.addView(a.text("Sources Disparities - All versions shown:", 13, MainActivity.WARN, true));
            for (FieldCheck.Variant v : r.variants) a.label(c, "• " + shown(v.value) + "\n   " + v.source);
        } else a.label(c, "Documentation: " + shown(r.variants.get(0).value) + " · " + FieldCheck.sourceLabel(r.source));
        if (r.state.adjudicated != null) a.label(c, "Source decision: " + r.state.adjudicated + " · " + VerifyScreen.who(last(r.history, FieldCheck.ADJUDICATED)));
        if (!r.open.isEmpty()) c.addView(a.text("Question to source: " + String.join(", ", r.open), 12, MainActivity.WARN, false));
        ContentValues last = lastCheck(r.history);
        if (last != null) a.label(c, "Observed: " + (Db.s(last, "actual_value").isEmpty() ? "—" : Db.s(last, "actual_value")) + detail(last) + " · " + VerifyScreen.who(last));
        if (FieldCheck.REVIEW_REQUIRED.equals(r.state.status)) c.addView(a.text("The document changed after the verification -- the previous result is preserved in history, needs a recheck.", 12, MainActivity.WARN, false));
        LinearLayout row=new ActionRow(a);
        InspectionTarget target=InspectionTarget.field(a,w,r);
        a.rowButton(row,"Check…",()->{ if (target.available(a)) dialog(a,w,r); },false);
        if (!r.history.isEmpty()) a.rowButton(row, "History · " + r.history.size(), () -> history(a, r), false);
        c.addView(row);
    }

    static String shown(String v) { return v == null || v.trim().isEmpty() ? "(empty)" : v.replace('\n', ' '); }

    static ContentValues lastCheck(List<ContentValues> history) {
        ContentValues out = null;
        for (ContentValues e : history) if (!FieldCheck.ADJUDICATED.equals(Db.s(e, "status"))) out = e;
        return out;
    }

    static ContentValues last(List<ContentValues> history, String status) {
        ContentValues out = null;
        for (ContentValues e : history) if (status.equals(Db.s(e, "status"))) out = e;
        return out;
    }

    static String detail(ContentValues e) {
        List<String> d = new ArrayList<>();
        if (!Db.s(e, "length_kind").isEmpty()) d.add(Printing.label(FieldCheck.LENGTH_KINDS, Db.s(e, "length_kind")).toLowerCase(Locale.ROOT));
        if (!Db.s(e, "view_side").isEmpty()) d.add(Printing.label(FieldCheck.VIEW_SIDES, Db.s(e, "view_side")).toLowerCase(Locale.ROOT));
        if (!Db.s(e, "method").isEmpty()) d.add(Db.s(e, "method"));
        return d.isEmpty() ? "" : " (" + String.join(", ", d) + ")";
    }

    static void history(MainActivity a, Row r) {
        StringBuilder b = new StringBuilder();
        for (int i = r.history.size() - 1; i >= 0; i--) {
            ContentValues e = r.history.get(i);
            b.append(FieldCheck.label(Db.s(e, "status"))).append(" · ").append(VerifyScreen.who(e)).append('\n');
            if (!Db.s(e, "actual_value").isEmpty()) b.append("Fact/value: ").append(Db.s(e, "actual_value")).append(detail(e)).append('\n');
            b.append("Document then: ").append(Db.s(e, "doc_value")).append("\n\n");
        }
        a.alert(r.field.label + " · history", b.toString().trim());
    }

    // ------------------------------------------------------------------ the dialog

    static void dialog(MainActivity a, ContentValues w, Row r) {
        InspectionTarget target=InspectionTarget.field(a,w,r);
        LinearLayout f = a.form();
        for (FieldCheck.Variant v : r.variants) a.label(f, "Document: " + shown(v.value) + "\n" + v.source);
        if (r.state.adjudicated != null) a.label(f, "Required value selected: " + r.state.adjudicated);
        boolean length = FieldCheck.LENGTH.equals(r.field.key), address = FieldCheck.FROM_ADDRESS.equals(r.field.key) || FieldCheck.TO_ADDRESS.equals(r.field.key);
        ContentValues last=FieldCheck.REVIEW_REQUIRED.equals(r.state.status)?null:lastCheck(r.history);
        EditText actual = a.field(f, length ? "Actual (500 mm, 0.5 m))" : "Actual", last == null ? "" : Db.s(last, "actual_value"), false, false);
        RadioGroup kind = length ? radios(a, f, FieldCheck.LENGTH_KINDS, "Length type") : null;
        RadioGroup view = address ? radios(a, f, FieldCheck.VIEW_SIDES, "Party of review of separation") : null;
        String[][] methods = new String[FieldCheck.METHODS.length][];
        for (int i = 0; i < methods.length; i++) methods[i] = new String[]{FieldCheck.METHODS[i], FieldCheck.METHODS[i]};
        RadioGroup method = radios(a, f, methods, "Method" + (r.field.needsMethod ? " (mandatory)" : ""));
        EditText comment = a.field(f, "Comment/ Reason", "", false, true);
        EditText who = a.field(f, "Technician", VerifyScreen.inspector(a), false, false);
        android.widget.TextView reason = a.text("", 12, MainActivity.WARN, false); f.addView(reason);
        AlertDialog[] d = new AlertDialog[1];
        java.util.function.Supplier<FieldCheck.Fact> fact = () -> {
            FieldCheck.Fact x = new FieldCheck.Fact();
            x.actual = MainActivity.str(actual); x.comment = MainActivity.str(comment); x.inspector = MainActivity.str(who);
            x.lengthKind = picked(kind, FieldCheck.LENGTH_KINDS); x.viewSide = picked(view, FieldCheck.VIEW_SIDES); x.method = picked(method, methods);
            return x;
        };
        Button match = a.button("It's a match.", () -> { }, true);
        Runnable gate = () -> {
            String why = FieldCheck.matchBlocked(r.field, r.variants, r.state.adjudicated, r.open, fact.get());
            match.setEnabled(why == null); match.setAlpha(why == null ? 1f : 0.45f);
            reason.setText(why == null ? "" : "«It's not available: " + why);
        };
        android.text.TextWatcher watch = new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int st, int c, int af) { }
            public void onTextChanged(CharSequence s, int st, int b, int c) { }
            public void afterTextChanged(android.text.Editable s) { gate.run(); }
        };
        actual.addTextChangedListener(watch); who.addTextChangedListener(watch);
        for (RadioGroup g : new RadioGroup[]{kind, view, method}) if (g != null) g.setOnCheckedChangeListener((g1, id) -> gate.run());
        java.util.function.BiConsumer<String, Boolean> save = (status, photo) -> {
            FieldCheck.Fact x = fact.get();
            String why = FieldCheck.MATCH.equals(status) ? FieldCheck.matchBlocked(r.field, r.variants, r.state.adjudicated, r.open, x) : FieldCheck.saveBlocked(status, x);
            if (why != null) { reason.setText(why); return; }
            long id=target.save(a,()->a.db.addFieldCheck(event(a,w,r,status,x)));
            if (id<0) return;
            Theme.prefs(a).edit().putString("inspector",x.inspector).apply();
            d[0].dismiss();
            a.render();
            if (photo) { a.photoForField=id; MoreScreen.openImage(a); }
        };
        match.setOnClickListener(v -> save.accept(FieldCheck.MATCH, false));
        LinearLayout.LayoutParams mp = a.lp(); mp.topMargin = a.dp(8); f.addView(match, mp);
        LinearLayout r1=new ActionRow(a);
        a.rowButton(r1, "Mismatch", () -> save.accept(FieldCheck.MISMATCH, false), false);
        a.rowButton(r1, "Postpone", () -> save.accept(FieldCheck.DEFERRED, false), false);
        f.addView(r1);
        LinearLayout r2=new ActionRow(a);
        a.rowButton(r2, "Not applicable", () -> save.accept(FieldCheck.NOT_APPLICABLE, false), false);
        a.rowButton(r2, "Mismatch + photo", () -> save.accept(FieldCheck.MISMATCH, true), false);
        f.addView(r2);
        if (FieldCheck.SRC_CONFLICT.equals(r.source) || !r.open.isEmpty() || r.state.adjudicated != null)
            a.btn(f, "Resolve source conflict…", ()->{ if (target.available(a)) { d[0].dismiss(); adjudicate(a,w,r); } }, false);
        gate.run();
        android.widget.ScrollView scroll=a.scroll(f);
        d[0]=a.sheet(new AlertDialog.Builder(a).setTitle(r.field.label+" · "+WiresScreen.designation(w))
                .setView(scroll).setNegativeButton("Cancel",null));
        new InspectionDraft(a,target,false,d[0],scroll,actual,kind,view,method,comment,who);
    }

    /** An authorised choice of the normative value between documented versions; append-only, with its reason. */
    static void adjudicate(MainActivity a, ContentValues w, Row r) {
        LinearLayout f = a.form();
        a.label(f, "The choice of the rule is the decision of the responsible person. No version is chosen; the basis is mandatory.");
        List<String> distinct = FieldCheck.distinct(r.field, r.variants);
        String[][] options = new String[distinct.size()][];
        for (int i = 0; i < options.length; i++) options[i] = new String[]{distinct.get(i), shown(distinct.get(i))};
        RadioGroup g = radios(a, f, options, "Accept as a norm");
        EditText basis = a.field(f, "Basis (document, letter, decision))", "", false, true);
        EditText who = a.field(f, "Who made the decision?", VerifyScreen.inspector(a), false, false);
        InspectionTarget target=InspectionTarget.field(a,w,r);
        android.widget.ScrollView scroll=a.scroll(f);
        AlertDialog d=a.sheet(new AlertDialog.Builder(a).setTitle("Decision · "+r.field.label)
                .setView(scroll).setNegativeButton("Cancel",null).setPositiveButton("Save",null));
        new InspectionDraft(a,target,true,d,scroll,g,basis,who);
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            FieldCheck.Fact x = new FieldCheck.Fact();
            x.actual = picked(g, options); x.comment = MainActivity.str(basis); x.inspector = MainActivity.str(who);
            String why = FieldCheck.saveBlocked(FieldCheck.ADJUDICATED, x);
            if (why != null) { basis.setError(why); return; }
            if (target.save(a,()->a.db.addFieldCheck(event(a,w,r,FieldCheck.ADJUDICATED,x)))<0) return;
            d.dismiss(); a.render();
        });
    }

    static ContentValues event(MainActivity a, ContentValues w, Row r, String status, FieldCheck.Fact x) {
        ContentValues cv = new ContentValues();
        cv.put("cabinet_id", a.cabinet); cv.put("wire_id", Db.id(w)); cv.put("wire_key", Db.wireKey(w)); cv.put("field", r.field.key); cv.put("status", status);
        cv.put("doc_snapshot", r.snapshot);
        List<String> doc = new ArrayList<>();
        for (FieldCheck.Variant v : r.variants) doc.add(shown(v.value) + " [" + v.source + "]");
        cv.put("doc_value", String.join(" ≠ ", doc));
        cv.put("actual_value", x.actual);
        if (FieldCheck.LENGTH.equals(r.field.key)) { Long mm = FieldCheck.parseLengthMm(x.actual, "mm"); if (mm != null) cv.put("actual_mm", mm); }
        cv.put("length_kind", x.lengthKind); cv.put("method", x.method); cv.put("view_side", x.viewSide); cv.put("comment", x.comment);
        cv.put("inspector", x.inspector); cv.put("source_version", VerifyScreen.issuesVersion(a));
        return cv;
    }

    static RadioGroup radios(MainActivity a, LinearLayout f, String[][] options, String caption) {
        a.label(f, caption);
        RadioGroup g = new RadioGroup(a);
        for (String[] o : options) {
            RadioButton b = new RadioButton(a); b.setId(android.view.View.generateViewId()); b.setText(o[1]); b.setTag(o[0]); b.setMinHeight(a.dp(48)); g.addView(b);
        }
        f.addView(g);
        return g;
    }

    static String picked(RadioGroup g, String[][] options) {
        if (g == null) return "";
        android.view.View v = g.findViewById(g.getCheckedRadioButtonId());
        return v == null ? "" : String.valueOf(v.getTag());
    }

    // ------------------------------------------------------------------ queue: deferred / review / mismatch

    static final String[][] QUEUE = {{"attention", "Attention required"}, {FieldCheck.DEFERRED, "Postponed"}, {FieldCheck.REVIEW_REQUIRED, "Recheck"}, {FieldCheck.MISMATCH, "Mismatch"}, {FieldCheck.MATCH, "It's a match."}};

    static void renderQueue(MainActivity a) {
        a.title(a.content, "Engineering verification queue");
        a.label(a.content, "Fields of wires with verification records. Untested fields are in the wire card (Check button in the connection menu or from the verification. Progress of verification is considered separately from installation.");
        Map<String, List<ContentValues>> byWire = new java.util.LinkedHashMap<>();
        for (ContentValues e : a.db.fieldChecks(a.cabinet)) byWire.computeIfAbsent(Db.s(e, "wire_key"), k -> new ArrayList<>()).add(e);
        Map<String, ContentValues> wires = new HashMap<>();
        List<ContentValues> all = a.db.wires(a.cabinet);
        for (ContentValues w : all) wires.put(Db.wireKey(w), w);
        FieldCheck.Progress total = new FieldCheck.Progress();
        Map<String, List<JSONObject>> index = issuesByRow(a);
        List<Object[]> items = new ArrayList<>();
        for (ContentValues w : all) {
            List<ContentValues> ev = byWire.getOrDefault(Db.wireKey(w), Collections.emptyList());
            for (Row r : rows(w, ev, index, sources(a))) {
                total.add(r.state.status, r.source);
                if (r.history.isEmpty()) continue;
                String st = r.state.status;
                boolean show = "attention".equals(a.fieldFilter) ? FieldCheck.DEFERRED.equals(st) || FieldCheck.REVIEW_REQUIRED.equals(st) || FieldCheck.MISMATCH.equals(st) : a.fieldFilter.equals(st);
                if (show) items.add(new Object[]{w, r});
            }
        }
        LinearLayout sum = a.card(a.content);
        a.stat(sum, "Fields checked", total.verified, total.applicable, "");
        a.label(sum, "Mismatch: " + total.mismatch + " · postponed: " + total.deferred + " · recheck: " + total.review + " · without regulation: " + total.unknownSource);
        a.content.addView(a.chips(QUEUE, a.fieldFilter, k -> { a.fieldFilter = k; a.render(); }));
        if (items.isEmpty()) { a.label(a.content, "No records in this group."); return; }
        int shown = 0;
        for (Object[] it : items) {
            if (shown++ >= 200) { a.label(a.content, "shows the first 200; full log in CSV/JSON export."); break; }
            ContentValues w = (ContentValues) it[0]; Row r = (Row) it[1];
            LinearLayout c = a.card(a.content);
            LinearLayout top = a.row();
            top.addView(a.text(WiresScreen.designation(w) + " · " + r.field.label, 14, MainActivity.INK, true), a.weight());
            a.addBadge(top, a.badge(FieldCheck.label(r.state.status), color(r.state.status), MainActivity.ACCENT_BG));
            c.addView(top);
            a.label(c, WiresScreen.endText(w, true) + " → " + WiresScreen.endText(w, false));
            ContentValues last = lastCheck(r.history);
            if (last != null) a.label(c, VerifyScreen.who(last));
            long id = Db.id(w);
            a.btn(c, "Open conductor", () -> open(a, id), false);
        }
    }

    // ------------------------------------------------------------------ export (added to the journal export)

    static void csv(Db db, long cabinet, StringBuilder b) {
        b.append('\n').append(Csv.row("id", "time", "conductor (key))", "field", "status", "documentation", "actual", "mm", "length type", "method", "party of review", "comment", "photo", "executive", "source"));
        SimpleDateFormat t = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
        for (ContentValues e : db.fieldChecks(cabinet)) {
            b.append(Csv.row("" + Db.id(e), t.format(new Date(e.getAsLong("at"))), Db.s(e, "wire_key"), FieldCheck.field(Db.s(e, "field")).label, FieldCheck.label(Db.s(e, "status")),
                    Db.s(e, "doc_value"), Db.s(e, "actual_value"), e.getAsLong("actual_mm") == null ? "" : "" + e.getAsLong("actual_mm"), Db.s(e, "length_kind"), Db.s(e, "method"),
                    Db.s(e, "view_side"), Db.s(e, "comment"), "yes".equals(Photos.state(Db.s(e, "photo"))) && !Db.s(e, "photo_mime").isEmpty() ? Db.s(e, "photo_mime") : Photos.state(Db.s(e, "photo")), Db.s(e, "inspector"), Db.s(e, "source_version")));
        }
    }

    static JSONArray json(Db db, long cabinet) throws org.json.JSONException {
        JSONArray arr = new JSONArray();
        for (ContentValues e : db.fieldChecks(cabinet)) {
            JSONObject o = new JSONObject();
            for (String k : e.keySet()) o.put(k, e.get(k) == null ? JSONObject.NULL : e.get(k));
            o.put("status_label", FieldCheck.label(Db.s(e, "status")));
            arr.put(o);
        }
        return arr;
    }
}
