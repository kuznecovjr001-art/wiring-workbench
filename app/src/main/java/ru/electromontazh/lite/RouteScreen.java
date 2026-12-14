package ru.electromontazh.lite;

import android.content.Context;
import android.widget.LinearLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * «Технологический маршрут» as a route card (МК): operations 005…080 of the package's qa/tp.json, each linked to the
 * stages of its route and ENG-05 operations M01–M20 of qa/route_card.json. An operation opens into its transitions,
 * tooling, control and error-proofing. Read-only: it creates no marks; progress is the progress of the linked stages.
 */
final class RouteScreen {
    private RouteScreen() { }

    /** Operation numbers opened on the screen. */
    private static final Set<String> open = new HashSet<>();

    /** Opens operation {@code no} on the next render (from an object card). */
    static void expand(String no) { open.add(no); }

    /** The technological route of the open cabinet's package (qa/route_card.json); empty for a type without one. */
    static JSONObject route(Context c) { return TypeStore.doc(c, "route_card"); }

    /** МК/ОК of the open cabinet's package (qa/tp.json); empty for a type without one. */
    static JSONObject tp(Context c) { return TypeStore.doc(c, "tp"); }

    static List<JSONObject> list(JSONObject o, String key) {
        List<JSONObject> out = new ArrayList<>();
        JSONArray x = o.optJSONArray(key);
        for (int i = 0; x != null && i < x.length(); i++) out.add(x.optJSONObject(i));
        return out;
    }

    static List<String> strings(JSONObject o, String key) {
        List<String> out = new ArrayList<>();
        JSONArray x = o.optJSONArray(key);
        for (int i = 0; x != null && i < x.length(); i++) out.add(x.optString(i));
        return out;
    }

    /** Route steps that contain the operation's M ids, in route order, each once. */
    static List<JSONObject> steps(JSONObject route, JSONObject op) {
        List<String> m = strings(op, "m");
        List<JSONObject> out = new ArrayList<>();
        for (JSONObject s : list(route, "steps")) for (JSONObject o : list(s, "operations")) if (m.contains(o.optString("id")) && !out.contains(s)) out.add(s);
        return out;
    }

    /** QC checkpoints of the operation's M ids, in M order. */
    static List<JSONObject> checkpoints(JSONObject route, JSONObject op) {
        List<JSONObject> out = new ArrayList<>();
        for (String id : strings(op, "m"))
            for (JSONObject s : list(route, "steps")) for (JSONObject o : list(s, "operations")) if (id.equals(o.optString("id"))) out.addAll(list(o, "checkpoints"));
        return out;
    }


    static String pageTitle(String page) {
        switch (page) {
            case "print": return "Labeling";
            case "remaining": return "Not done.";
            case "fieldqueue": return "Engineering verification line";
            case "passport": return "Data sheet";
            default: return page;
        }
    }

    static void render(MainActivity a) {
        JSONObject r = route(a), t = tp(a);
        String unknown = t.optString("unknown");
        a.title(a.content, "Technology route");
        a.label(a.content, "Road map · " + t.optString("status") + ". Press the operation to open the crossings, the equipment and the control.");
        a.label(a.content, "Area, discharge, time, moments and marks of materials — " + unknown + ". Progress — Annex Phases.");
        // the card and the route come in one package: its stages are this cabinet's
        boolean handbook = CabinetWork.route(a.db, a.cabinet) != null;
        for (JSONObject op : list(t, "operations")) {
            String no = op.optString("no");
            boolean expanded = open.contains(no);
            LinearLayout c = a.card(a.content);
            c.setOnClickListener(v -> { if (!open.remove(no)) open.add(no); a.render(); });
            c.addView(a.text((expanded ? "▾ " : "▸ ") + no + "  " + op.optString("title"), 17, MainActivity.INK, true));
            List<String> head = new ArrayList<>();
            for (JSONObject s : steps(r, op)) head.add(s.optInt("n") + ". " + s.optString("title"));
            List<String> qc = new ArrayList<>();
            for (JSONObject x : checkpoints(r, op)) qc.add(x.optString("id"));
            StringBuilder sub = new StringBuilder(op.optString("kind"));
            sub.append(" · route: ").append(head.isEmpty() ? "STEP not named" : String.join("; ", head));
            if (!strings(op, "m").isEmpty()) sub.append(" · ").append(String.join(", ", strings(op, "m")));
            if (!qc.isEmpty()) sub.append(" · ").append(String.join(", ", qc));
            if (op.optBoolean("otk")) sub.append(" · TCI");
            JSONArray st = op.optJSONArray("appStages");
            for (int k = 0; handbook && st != null && k < st.length(); k++)
                sub.append(" · phase ").append(st.optInt(k)).append(": ").append(CabinetWork.progress(a.db, a.cabinet, st.optInt(k)).percentText());
            c.addView(a.text(sub.toString(), 13, MainActivity.SUB, false));
            if (!expanded) continue;
            if (!op.optString("note").isEmpty()) c.addView(a.text(op.optString("note"), 13, MainActivity.WARN, false));
            section(a, c, "Facilities", strings(op, "objects"), false);
            section(a, c, "Documents", strings(op, "docs"), false);
            section(a, c, "Equipment", strings(op, "equipment"), false);
            section(a, c, "Authentication", strings(op, "tooling"), false);
            section(a, c, "Instrument", strings(op, "tools"), false);
            section(a, c, "Materials", strings(op, "materials"), false);
            section(a, c, "Transitions", strings(op, "transitions"), true);
            List<String> control = strings(op, "control");
            for (JSONObject x : checkpoints(r, op)) control.add(x.optString("id") + " " + x.optString("name") + (x.optString("warning").isEmpty() ? "" : " — " + x.optString("warning")));
            section(a, c, op.optBoolean("otk") ? "Control · TCI point" : "Monitoring", control, false);
            section(a, c, "Error protection", strings(op, "pokayoke"), false);
            if (!handbook) continue;
            for (int k = 0; st != null && k < st.length(); k++) {
                int n = st.optInt(k);
                CabinetProfile prof = CabinetWork.route(a.db, a.cabinet);
                if (prof != null && n >= 1 && n <= prof.stages.size()) a.btn(c, "Go to work: " + DeskScreen.stageTitle(a, n), () -> MontageScreen.openStage(a, n), true);
            }
            String page = op.optString("page");
            if (!page.isEmpty()) a.btn(c, "Go to work: " + pageTitle(page), () -> a.push(page), true);
        }
        a.btn(a.content, "Stamp of route map", () -> DocsScreen.open(a, "FORM-09", ""), false);
    }

    private static void section(MainActivity a, LinearLayout c, String name, List<String> items, boolean numbered) {
        if (items.isEmpty()) return;
        c.addView(a.text(name, 14, MainActivity.INK, true));
        for (int i = 0; i < items.size(); i++) c.addView(a.text((numbered ? (i + 1) + ". " : "• ") + items.get(i), 13, MainActivity.INK, false));
    }
}
