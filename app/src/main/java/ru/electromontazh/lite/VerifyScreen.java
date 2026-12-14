package ru.electromontazh.lite;

import android.app.AlertDialog;
import android.content.ContentValues;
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
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * «Инженерная сверка» (GENERAL_TASK_CLOUD G3): document value vs the fact at the cabinet for a wire end, a source ISSUE or a
 * plug count. A separate append-only journal: montage marks (A/B, installed) are never touched, and nothing is
 * «проверено» after an import — every target starts as НЕ ПРОВЕРЕНО until a person records a check.
 */
final class VerifyScreen {
    private VerifyScreen() { }

    static final String[][] STATUS = {{"not_checked", "NOT EXPECTED"}, {"match", "SHE SAYS"}, {"mismatch", "EXCESS"}, {"unverifiable", "Impossible to verify"}};
    static String label(String status) { for (String[] s : STATUS) if (s[0].equals(status)) return s[1]; return STATUS[0][1]; }
    static int color(String status) {
        return "match".equals(status) ? MainActivity.OK : "mismatch".equals(status) ? MainActivity.BAD : "unverifiable".equals(status) ? MainActivity.WARN : MainActivity.SUB;
    }

    private static JSONObject instructions;
    static JSONObject asset(MainActivity a, String name) {
        try { return new JSONObject(Catalog.asset(a, "qa/" + name)); } catch (Exception e) { return new JSONObject(); }
    }
    /** A checker's document of the open cabinet's package (qa/conflicts.json, issues, plugs, issue_crosswalk); empty without it. */
    static JSONObject doc(MainActivity a, String role) { return TypeStore.doc(a, role); }
    /** CF-01…CF-27 of the conflict register (the package's qa/conflicts.json): owner questions with ALL documented values; kept apart from the 108 QA issues. */
    static JSONArray conflicts(MainActivity a) { JSONArray x = doc(a, "conflicts").optJSONArray("conflicts"); return x == null ? new JSONArray() : x; }
    static String conflictsVersion(MainActivity a) {
        JSONObject r = doc(a, "conflicts").optJSONObject("register");
        String sha = r == null ? "" : r.optString("sha256");
        return "/ 6x6s.jcon · registry " + sha.substring(0, Math.min(12, sha.length()));
    }
    static JSONArray issues(MainActivity a) { JSONArray x = doc(a, "issues").optJSONArray("issues"); return x == null ? new JSONArray() : x; }

    /** A wire end of this connector: the key stays the same across re-imports (source row), so checks are not lost. */
    static final class End {
        ContentValues wire;
        String side,pin,other,key;
        boolean compatible(ContentValues last,Map<String,Long> changes) {
            if (last==null || !Long.valueOf(Db.id(wire)).equals(last.getAsLong("wire_id"))) return false;
            Long changed=changes.get(Db.wireKey(wire));
            return (changed==null || changed<last.getAsLong("at")) && pin.equals(Db.s(last,"contact"))
                    && doc(this).equals(Db.s(last,"doc_value"))
                    && Db.s(wire,"source_ref").equals(Db.s(last,"source_version"));
        }
    }

    private static End end(ContentValues w,int side) {
        End x = new End(); x.wire = w; x.side = side == 1 ? "A" : "B";
        x.pin = Db.s(w, side == 1 ? "from_point" : "to_point") + ":" + Db.s(w, side == 1 ? "from_pin" : "to_pin");
        x.other = Db.s(w, side == 1 ? "to_point" : "from_point") + ":" + Db.s(w, side == 1 ? "to_pin" : "from_pin");
        x.key = Db.wireKey(w) + "|" + x.side;
        return x;
    }

    /** Apply exactly the same document check as the contact card, including a re-imported address. */
    static void flagMismatches(Db db,long cabinet,Map<Long,Integer> flags) {
        Map<String,ContentValues> current=db.latestInspections(cabinet,"end");
        if (current.isEmpty()) return;
        Map<String,Long> changes=db.inspectedWireChanges(cabinet);
        for (ContentValues w:db.wires(cabinet)) {
            String key=Db.wireKey(w);
            for (int side=1;side<=2;side++) {
                ContentValues e=current.get(key+(side==1?"|A":"|B"));
                if (e==null || !"mismatch".equals(Db.s(e,"status")) || !end(w,side).compatible(e,changes)) continue;
                // A mismatch on either side overrides a green field-only verdict.
                flags.put(Db.id(w),Db.FLAG_MISMATCH);
                break;
            }
        }
    }

    static List<End> ends(MainActivity a, String code) {
        List<End> out = new ArrayList<>();
        List<ContentValues> all = a.db.wires(a.cabinet);
        Map<Long, Integer> att = Db.attached(all, Collections.singletonList(code));
        for (ContentValues w : all) {
            Integer e = att.get(Db.id(w));
            if (e == null) continue;
            for (int side : new int[]{1, 2}) {
                if ((e & side) == 0) continue;
                End x=end(w,side);
                out.add(x);
            }
        }
        return out;
    }

    static String doc(End e) {
        ContentValues w = e.wire; String t = Db.s(w, "A".equals(e.side) ? "termin_a" : "termin_b");
        return e.pin + " → " + e.other + " · wire " + Db.s(w, "cable") + (Db.s(w, "core").isEmpty() ? "" : "/" + Db.s(w, "core"))
                + (t.isEmpty() ? "" : " · run " + t) + (Db.s(w, "section").isEmpty() ? "" : " · " + Db.s(w, "section") + " mm2")
                + (Db.s(w, "cable_mark").isEmpty() ? "" : " · " + Db.s(w, "cable_mark"));
    }

    // ------------------------------------------------------------------ connector

    static void open(MainActivity a, String code) { a.device = code; a.push("verify"); }

    static void renderConnector(MainActivity a) {
        String code = a.device;
        a.title(a.content, "Engineering verification · " + code);
        a.label(a.content, "Compare the table line to what you see in the cabinet. Imports do not confirm the verification. Installation marks are kept separately.");
        List<End> ends = ends(a, code);
        Map<String, ContentValues> last = a.db.latestInspections(a.cabinet, "end");
        int[] n = new int[4];
        Map<String,Long> changes=a.db.inspectedWireChanges(a.cabinet);
        for (End e:ends) {
            ContentValues l=last.get(e.key);
            n[index(e.compatible(l,changes)?l:null)]++;
        }
        LinearLayout sum = a.card(a.content);
        a.stat(sum, "End checked", n[1] + n[2] + n[3], ends.size(), "");
        a.label(sum, "It's a match: " + n[1] + " · discrepancies: " + n[2] + " · unable to verify: " + n[3] + " · not verified: " + n[0]);
        a.btn(a.content, "Verification log", () -> a.push("inspections"), false);
        if (ends.isEmpty()) { a.label(a.content, "There are no ends to this breakup in the table of compounds."); return; }
        for (End e : ends) {
            ContentValues previous=last.get(e.key);
            ContentValues l=e.compatible(previous,changes)?previous:null;
            InspectionTarget target=InspectionTarget.end(a,code,e,previous);
            String st = l == null ? "not_checked" : Db.s(l, "status");
            LinearLayout c = a.card(a.content);
            Flow top=new Flow(a);
            a.addBadge(top,a.text(e.pin+" · end "+e.side,15,MainActivity.INK,true));
            a.addBadge(top, a.badge(label(st), color(st), MainActivity.ACCENT_BG));
            c.addView(top);
            if (previous!=null && l==null) changed(a,c);
            a.label(c, "Documentation: " + doc(e));
            a.label(c, "Source: " + Db.s(e.wire, "source_ref"));
            if (l != null) a.label(c, "Actual: " + (Db.s(l, "actual_value").isEmpty() ? "—" : Db.s(l, "actual_value")) + " · " + who(l));
            LinearLayout r=new ActionRow(a);
            a.rowButton(r,"It's a match.",()->quick(a,target),false);
            a.rowButton(r,"Detailed…",()->dialog(a,target,l),false);
            c.addView(r);
            long wid = Db.id(e.wire);
            a.btn(c, "The parameters of the wire in the fields…", () -> FieldVerifyScreen.open(a, wid), false);
        }
    }

    static int index(ContentValues l) {
        String st = l == null ? "not_checked" : Db.s(l, "status");
        for (int i = 0; i < STATUS.length; i++) if (STATUS[i][0].equals(st)) return i;
        return 0;
    }

    static String who(ContentValues l) {
        return Db.s(l, "inspector") + ", " + new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.ROOT).format(new Date(l.getAsLong("at")))
                + (Photos.state(Db.s(l, "photo")).isEmpty() ? "" : " · photo" + ("yes".equals(Photos.state(Db.s(l, "photo"))) ? "" : " missing")) + (Db.s(l, "comment").isEmpty() ? "" : " · «" + Db.s(l, "comment") + "»");
    }

    static String inspector(MainActivity a) { return Theme.prefs(a).getString("inspector", ""); }

    private static void changed(MainActivity a,LinearLayout card) {
        card.addView(a.text("Rechecking · data changed. The previous verification remains in the journal.",
                14,MainActivity.WARN,true));
    }

    private static void quick(MainActivity a,InspectionTarget target) {
        if (inspector(a).isEmpty()) { dialog(a,target,null); return; }
        if (target.inspect(a,"match","","",inspector(a))>=0) a.render();
    }

    private static void dialog(MainActivity a,InspectionTarget target,ContentValues last) {
        if (!target.available(a)) return;
        LinearLayout f=a.form();
        a.label(f,"Documentation: "+target.document);
        RadioGroup g = new RadioGroup(a);
        for (int i = 0; i < STATUS.length; i++) {
            RadioButton b = new RadioButton(a); b.setId(android.view.View.generateViewId()); b.setText(STATUS[i][1]); b.setMinHeight(a.dp(48)); g.addView(b);
        }
        g.check(g.getChildAt(index(last)).getId());
        f.addView(g);
        EditText actual = a.field(f, "Actual (which is on the cabinet))", last == null ? "" : Db.s(last, "actual_value"), false, false);
        EditText comment = a.field(f, "Commentary", "", false, true);
        EditText who = a.field(f, "Technician", inspector(a), false, false);
        android.widget.ScrollView scroll=a.scroll(f);
        AlertDialog d=a.sheet(new AlertDialog.Builder(a).setTitle("Verification · "+target.contact)
                .setView(scroll).setNegativeButton("Cancel",null)
                .setNeutralButton("Save the photo…",null).setPositiveButton("Save",null));
        new InspectionDraft(a,target,false,d,scroll,g,actual,comment,who);
        java.util.function.Consumer<Boolean> commit = photo -> {
            String name = MainActivity.str(who);
            if (name.isEmpty()) { who.setError("Please specify the implementing entity"); return; }
            String status=STATUS[Math.max(0,g.indexOfChild(g.findViewById(g.getCheckedRadioButtonId())))][0];
            long id=target.inspect(a,status,MainActivity.str(actual),MainActivity.str(comment),name);
            if (id<0) return;
            Theme.prefs(a).edit().putString("inspector",name).apply();
            d.dismiss();
            a.render();
            if (photo) { a.photoFor=id; MoreScreen.openImage(a); }
        };
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> commit.accept(false));
        d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> commit.accept(true));
    }

    // ------------------------------------------------------------------ source issues

    static void renderIssues(MainActivity a) {
        a.title(a.content, "Counterfeitures of sources");
        JSONArray all = issues(a);
        a.label(a.content, "The differences between the leaves of theta, the PE4, the composition and the C1, nothing is corrected in silence: each version has a place in the source. The status changes only by recording the verification.");
        Map<String, ContentValues> last = a.db.latestInspections(a.cabinet, "issue");
        String[][] chips = {{"all", "All · " + all.length()}, {"not_checked", "Not checked"}, {"match", "It's a match."}, {"mismatch", "Disparity"}, {"unverifiable", "Impossible"}};
        a.content.addView(a.chips(chips, a.issueFilter, k -> { a.issueFilter = k; a.issuePages = 1; a.render(); }));
        LinearLayout box = a.col();
        Runnable[] fill = new Runnable[1];
        fill[0] = () -> fillIssues(a, box, all, last, fill[0]);
        // typing refills only the list: the search field keeps focus and the keyboard
        Runnable[] cfFill = new Runnable[1];
        a.content.addView(WiresScreen.searchField(a, "Search: , 10, 10, guide, break, word", a.issueSearch, v -> { a.issueSearch = v; a.issuePages = 1; },
                () -> { fill[0].run(); if (cfFill[0] != null) cfFill[0].run(); }));
        a.content.addView(box, a.lp());
        fill[0].run();
        JSONArray cf = conflicts(a);
        if (cf.length() == 0) return;
        a.title(a.content, "Conflicts for owner inspection · " + cf.length());
        a.label(a.content, "CF from the conflict register: all source versions are grouped by location at the cabinet in cipher/XV/ 917)_DecI \\_QU XXIE.CSV. Decision only - recording of owner verification; these connections remain unchanged.");
        LinearLayout cfBox = a.col();
        a.content.addView(cfBox, a.lp());
        cfFill[0] = () -> fillIssues(a, cfBox, cf, last, cfFill[0]);
        cfFill[0].run();
    }

    static void fillIssues(MainActivity a, LinearLayout box, JSONArray all, Map<String, ContentValues> last, Runnable refill) {
        box.removeAllViews();
        List<JSONObject> matching = new ArrayList<>();
        String version=issuesVersion(a),register=conflictsVersion(a);
        for (int i = 0; i < all.length(); i++) {
            JSONObject x = all.optJSONObject(i);
            if (x==null) continue;
            ContentValues previous=last.get(x.optString("id"));
            String source=x.has("values")?register:version;
            ContentValues l=currentIssue(x,source,previous);
            String st = l == null ? "not_checked" : Db.s(l, "status");
            if (!"all".equals(a.issueFilter) && !a.issueFilter.equals(st)) continue;
            if (issueMatches(x, a.issueSearch)) matching.add(x);
        }
        int limit = ISSUE_PAGE * Math.max(1, a.issuePages);
        a.label(box, "Found: " + matching.size() + (matching.size() > limit ? " · as shown " + limit : ""));
        for (int i = 0; i < matching.size() && i < limit; i++) {
            JSONObject x = matching.get(i);
            if (x==null) continue;
            ContentValues previous=last.get(x.optString("id"));
            String source=x.has("values")?register:version;
            ContentValues l=currentIssue(x,source,previous);
            String st = l == null ? "not_checked" : Db.s(l, "status");
            LinearLayout c = a.card(box);
            Flow top=new Flow(a);
            a.addBadge(top,a.text(x.optString("id")+" · "+x.optString("severity",x.optString("place")),13,MainActivity.SUB,true));
            a.addBadge(top, a.badge(label(st), color(st), MainActivity.ACCENT_BG));
            c.addView(top);
            boolean cf = x.has("values");
            c.addView(a.text(x.optString("title", x.optString("object")), 15, MainActivity.INK, true));
            JSONObject va = x.optJSONObject("a"), vb = x.optJSONObject("b");
            if (va != null) a.label(c, "Version 1: " + va.opt("value") + "\n" + va.optString("source"));
            if (vb != null) a.label(c, "Version 2: " + vb.opt("value") + "\n" + vb.optString("source"));
            JSONArray vs = x.optJSONArray("values");
            for (int k = 0; vs != null && k < vs.length(); k++) a.label(c, "Version " + (k + 1) + ": " + vs.optJSONObject(k).optString("text"));
            if (cf && vs != null && vs.length() < 2) a.label(c, "No second value in sources: " + x.optString("single_value_reason"));
            if (cf) a.label(c, x.optString("owner_question").isEmpty() ? "Status in the registry: " + x.optString("register_status") : "Question to owner: " + x.optString("owner_question"));
            if (l != null) a.label(c, "Verification: " + who(l));
            if (previous!=null && l==null) {
                changed(a,c);
                a.label(c,"Previously recorded: "+who(previous));
            }
            InspectionTarget target=issue(a,x,source,previous);
            a.btn(c,"Write a check…",()->dialog(a,target,l),false);
        }
        if (matching.size() > limit) a.btn(box, "Show another " + Math.min(ISSUE_PAGE, matching.size() - limit) + " of " + (matching.size() - limit), () -> { a.issuePages++; refill.run(); }, false);
    }

    /** Page size of the issue list; the rest is one tap away, never hidden (UI-03: all 108 reachable). */
    static final int ISSUE_PAGE = 40;

    static boolean issueMatches(JSONObject x, String query) {
        if (query == null || query.trim().isEmpty()) return true;
        String hay = (x.optString("id") + " " + x.optString("kind") + " " + x.optString("title") + " " + x.opt("a") + " " + x.opt("b") + " " + x.opt("objects")
                + " " + x.optString("object") + " " + x.optString("place") + " " + x.opt("values")).toLowerCase(Locale.ROOT);
        for (String t : query.toLowerCase(Locale.ROOT).trim().split("\\s+")) if (!hay.contains(t)) return false;
        return true;
    }

    private static ContentValues currentIssue(JSONObject x,String source,ContentValues last) {
        return source.equals(Db.s(last,"source_version"))
                && x.optString("title",x.optString("object")).equals(Db.s(last,"doc_value"))?last:null;
    }

    private static InspectionTarget issue(MainActivity a,JSONObject x,String source,ContentValues previous) {
        String object=x.has("values") ? x.optString("object")
                : x.optJSONArray("objects")==null?"":x.optJSONArray("objects").optString(0);
        return InspectionTarget.issue(a,x.optString("id"),object,x.optString("title",object),source,previous);
    }

    static String issuesVersion(MainActivity a) {
        JSONObject w = doc(a, "issues").optJSONObject("workbook");
        return w == null ? "" : "qa/issues.json · Excel " + w.optString("sha256").substring(0, Math.min(12, w.optString("sha256").length()));
    }

    // ------------------------------------------------------------------ plugs

    static void renderPlugs(MainActivity a) {
        JSONObject plugs = doc(a, "plugs");
        a.title(a.content, "Connector plugs");
        a.label(a.content, plugs.optString("note"));
        Map<String, ContentValues> fact = new java.util.HashMap<>();
        for (ContentValues c : a.db.plugChecks(a.cabinet)) fact.putIfAbsent(Db.s(c, "connector") + "|" + Db.s(c, "side"), c);
        JSONArray list = plugs.optJSONArray("plugs") == null ? new JSONArray() : plugs.optJSONArray("plugs");
        for (int i = 0; i < list.length(); i++) {
            JSONObject p = list.optJSONObject(i);
            if (p==null) continue;
            String code = p.optString("connector");
            LinearLayout c = a.card(a.content);
            c.addView(a.text(code + " · " + p.optString("type"), 16, MainActivity.INK, true));
            for (String[] side : new String[][]{{"block", "Party to the block (PE4))", "blockSideQty", "blockSideSource"}, {"cable", "Cable (constitution))", "cableSideQty", "cableSideSource"}}) {
                int spec = (int) Math.round(p.optDouble(side[2], 0));
                ContentValues f = fact.get(code + "|" + side[0]);
                String factText = f == null ? "no, no, no, no." : "fact " + f.getAsInteger("actual_qty") + " · " + who(f);
                boolean differs = f != null && f.getAsInteger("actual_qty") != spec;
                c.addView(a.text(side[1] + ": on Documents " + spec + " · " + factText, 14, differs ? MainActivity.BAD : MainActivity.INK, differs));
                if (!p.optString(side[3]).isEmpty()) a.label(c, "Source: " + p.optString(side[3]));
                InspectionTarget target=InspectionTarget.plugs(a,code,side[0],spec,f);
                a.btn(c,"Enter Fact · "+side[1].toLowerCase(Locale.ROOT),()->plugDialog(a,target),false);
            }
            a.label(c, "Installation locations: Not supported (UNKNOWN) No connection does not mean that a plug is required.");
        }
        List<ContentValues> log = a.db.plugChecks(a.cabinet);
        if (!log.isEmpty()) {
            a.caption(a.content, "Stamp log");
            LinearLayout l = a.card(a.content);
            for (ContentValues c : log) a.label(l, Db.s(c, "connector") + " · " + ("block".equals(Db.s(c, "side")) ? "block" : "cable") + " · " + c.getAsInteger("actual_qty") + " pcs. · " + who(c));
        }
    }

    private static void plugDialog(MainActivity a,InspectionTarget target) {
        if (!target.available(a)) return;
        String code=target.code,side=target.key,spec=target.document;
        LinearLayout f = a.form();
        a.label(f, "Documents: " + spec + " places not specified — only number.");
        EditText qty = a.field(f, "In fact.", "", true, false);
        EditText comment = a.field(f, "Commentary", "", false, true);
        EditText who = a.field(f, "Technician", inspector(a), false, false);
        android.widget.ScrollView scroll=a.scroll(f);
        AlertDialog d=a.sheet(new AlertDialog.Builder(a).setTitle(code+" · "+("block".equals(side)?"block":"cable"))
                .setView(scroll).setNegativeButton("Cancel",null).setPositiveButton("Save",null));
        new InspectionDraft(a,target,false,d,scroll,qty,comment,who);
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int n;
            try { n = Integer.parseInt(MainActivity.str(qty)); } catch (NumberFormatException e) { qty.setError("Number"); return; }
            if (n < 0) { qty.setError("At least 0"); return; }
            if (MainActivity.str(who).isEmpty()) { who.setError("Please specify the implementing entity"); return; }
            if (target.save(a,()->a.db.addPlugCheck(a.cabinet,code,side,n,MainActivity.str(comment),MainActivity.str(who)))<0) return;
            Theme.prefs(a).edit().putString("inspector",MainActivity.str(who)).apply();
            d.dismiss(); a.render();
        });
    }

    /** Re-resolve the exact target in the current revision, including the last journal entry. */
    static void reopen(MainActivity a,android.os.Bundle d) {
        String kind=d.getString("type",""),key=d.getString("key",""),code=d.getString("code","");
        String identity=d.getString("identity","");
        if ("plug".equals(kind)) {
            JSONArray plugs=doc(a,"plugs").optJSONArray("plugs");
            if (plugs==null) return;
            ContentValues prev=null;
            for (ContentValues item:a.db.plugChecks(a.cabinet))
                if (code.equals(Db.s(item,"connector")) && key.equals(Db.s(item,"side"))) { prev=item; break; }
            for (int i=0;i<plugs.length();i++) {
                JSONObject p=plugs.optJSONObject(i);
                if (p==null || !code.equals(p.optString("connector"))) continue;
                int qty=(int)Math.round(p.optDouble("block".equals(key)?"blockSideQty":"cableSideQty",0));
                InspectionTarget t=InspectionTarget.plugs(a,code,key,qty,prev);
                if (t.fingerprint().equals(identity)) { plugDialog(a,t); return; }
            }
            return;
        }
        ContentValues prev=a.db.latestInspections(a.cabinet,kind).get(key);
        if ("end".equals(kind)) {
            for (End e:ends(a,code)) if (key.equals(e.key)) {
                InspectionTarget t=InspectionTarget.end(a,code,e,prev);
                if (t.fingerprint().equals(identity)) {
                    dialog(a,t,e.compatible(prev,a.db.inspectedWireChanges(a.cabinet))?prev:null);
                    return;
                }
            }
        } else if ("issue".equals(kind)) {
            for (JSONArray list:new JSONArray[]{issues(a),conflicts(a)}) for (int i=0;i<list.length();i++) {
                JSONObject x=list.optJSONObject(i);
                if (x==null || !key.equals(x.optString("id"))) continue;
                String source=x.has("values")?conflictsVersion(a):issuesVersion(a);
                InspectionTarget t=issue(a,x,source,prev);
                if (t.fingerprint().equals(identity)) { dialog(a,t,currentIssue(x,source,prev)); return; }
            }
        }
    }

    // ------------------------------------------------------------------ journal and export

    static void renderJournal(MainActivity a) {
        a.title(a.content, "Verification log");
        List<ContentValues> all = a.db.inspections(a.cabinet);
        String[][] chips = {{"all", "All · " + all.size()}, {"match", "It's a match."}, {"mismatch", "Disparity"}, {"unverifiable", "Impossible"}, {"not_checked", "Not checked"}};
        a.content.addView(a.chips(chips, a.issueFilter, k -> { a.issueFilter = k; a.render(); }));
        LinearLayout r = a.row();
        a.rowButton(r, "Export CSV", () -> MoreScreen.createFile(a, MainActivity.EXPORT_INSPECTIONS_CSV, "text/csv", PassportScreen.fileStem(a) + "-verification.csv"), false);
        a.rowButton(r, "Export JSON", () -> MoreScreen.createFile(a, MainActivity.EXPORT_INSPECTIONS_JSON, "application/json", PassportScreen.fileStem(a) + "-verification.json"), false);
        a.content.addView(r);
        if (all.isEmpty()) { a.label(a.content, "No records yet. All objects are unverified."); return; }
        int shown = 0;
        for (ContentValues l : all) {
            if (!"all".equals(a.issueFilter) && !a.issueFilter.equals(Db.s(l, "status"))) continue;
            if (shown++ >= 150) { a.label(a.content, "shows the last 150; complete log - in export."); break; }
            LinearLayout c = a.card(a.content);
            LinearLayout top = a.row();
            top.addView(a.text(Db.s(l, "object_code") + " · " + Db.s(l, "contact"), 14, MainActivity.INK, true), a.weight());
            a.addBadge(top, a.badge(label(Db.s(l, "status")), color(Db.s(l, "status")), MainActivity.ACCENT_BG));
            c.addView(top);
            a.label(c, "Documentation: " + Db.s(l, "doc_value"));
            if (!Db.s(l, "actual_value").isEmpty()) a.label(c, "Actual: " + Db.s(l, "actual_value"));
            a.label(c, who(l) + " · source: " + Db.s(l, "source_version"));
        }
    }

    static String csv(MainActivity a) {
        StringBuilder b = new StringBuilder(endsCsv(a));
        b.append("\nCricket by wire fields").append('\n');
        FieldVerifyScreen.csv(a.db, a.cabinet, b);
        return b.toString();
    }

    static String endsCsv(MainActivity a) {
        StringBuilder b = new StringBuilder(Csv.row("id", "time", "object", "contact", "objective", "key", "status", "documentation", "actual", "comment", "photo", "executive", "source"));
        SimpleDateFormat t = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
        for (ContentValues l : a.db.inspections(a.cabinet)) {
            String[] v = {"" + Db.id(l), t.format(new Date(l.getAsLong("at"))), Db.s(l, "object_code"), Db.s(l, "contact"), Db.s(l, "target"), Db.s(l, "target_key"), label(Db.s(l, "status")),
                    Db.s(l, "doc_value"), Db.s(l, "actual_value"), Db.s(l, "comment"), Photos.state(Db.s(l, "photo")), Db.s(l, "inspector"), Db.s(l, "source_version")};
            b.append(Csv.row(v));
        }
        return b.toString();
    }

    static String json(MainActivity a) throws org.json.JSONException {
        JSONArray arr = new JSONArray();
        for (ContentValues l : a.db.inspections(a.cabinet)) {
            JSONObject o = new JSONObject();
            for (String k : l.keySet()) o.put(k, l.get(k));
            o.put("status_label", label(Db.s(l, "status")));
            arr.put(o);
        }
        return new JSONObject().put("cabinet", Db.s(a.db.one("cabinets", a.cabinet), "name")).put("inspections", arr)
                .put("field_checks", FieldVerifyScreen.json(a.db, a.cabinet)).toString(1);
    }

    // ------------------------------------------------------------------ instructions

    static void renderInstructions(MainActivity a) {
        if (instructions == null) instructions = asset(a, "instructions.json");
        a.title(a.content, "Connector assembly instructions");
        a.label(a.content, instructions.optString("note"));
        JSONArray docs = instructions.optJSONArray("documents") == null ? new JSONArray() : instructions.optJSONArray("documents");
        for (int i = 0; i < docs.length(); i++) {
            JSONObject d = docs.optJSONObject(i);
            LinearLayout c = a.card(a.content);
            c.addView(a.text(d.optString("id"), 13, MainActivity.SUB, true));
            c.addView(a.text(d.optString("title"), 16, MainActivity.INK, true));
            a.label(c, d.optString("issuer"));
            JSONArray series = d.optJSONArray("series");
            if (series != null && series.length() > 0) {
                List<String> names = new ArrayList<>();
                for (int k = 0; k < series.length(); k++) names.add(series.optString(k));
                a.label(c, "Series: " + String.join(", ", names));
            }
            c.addView(a.text("Applicability: " + d.optString("applicability"), 14, MainActivity.WARN, false));
            JSONArray s = d.optJSONArray("sections");
            for (int k = 0; s != null && k < s.length(); k++) {
                JSONObject x = s.optJSONObject(k);
                a.label(c, x.optString("n") + ". " + x.optString("title") + (x.optInt("page") > 0 ? " — c. " + x.optInt("page") : ""));
            }
        }
    }
}
