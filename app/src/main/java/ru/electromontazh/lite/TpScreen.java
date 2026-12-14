package ru.electromontazh.lite;

import android.content.Context;
import android.widget.LinearLayout;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * «Технологический процесс» of one object: the МК/ОК operations of the package's qa/tp.json that name the object
 * (or its family, e.g. JH for JH.A05) and the mounting recommendations of its qa/mount_rules.json for its type, each with
 * its source. Read-only; the same data goes into the printed object cards ({@link Docs}).
 */
final class TpScreen {
    private TpScreen() { }

    /** Operation maps by object type (the package's qa/object_maps.json): terminal, relay, connector_udx, la_a01_x, harness, pe. */
    static JSONObject maps(Context c) { return TypeStore.doc(c, "object_maps"); }

    /** The first type whose match fits the object code; null for objects without a type map (frame, panels). */
    static JSONObject typeMap(Context c, String code) {
        if (c == null) return null;
        for (JSONObject t : RouteScreen.list(maps(c), "types"))
            for (String re : RouteScreen.strings(t, "match")) if (code.matches(re + ".*")) return t;
        return null;
    }

    static JSONObject rules(Context c) { return TypeStore.doc(c, "mount_rules"); }

    /** Names an operation uses for this object: the code itself, a panel «Панель в сборе №2» as «Панель 20». */
    private static boolean names(String obj, String code) {
        if (obj.equals(code) || code.startsWith(obj + ".") || obj.startsWith(code + ".")) return true;
        String label = CabinetWork.panelLabel(code);
        return !label.equals(code) && (obj.equals("Панель " + label) || obj.equalsIgnoreCase("Panel " + label));
    }

    static List<JSONObject> operations(Context c, String code) {
        List<JSONObject> out = new ArrayList<>();
        for (JSONObject op : RouteScreen.list(RouteScreen.tp(c), "operations"))
            for (String obj : RouteScreen.strings(op, "objects")) if (names(obj, code)) { out.add(op); break; }
        return out;
    }

    static List<JSONObject> recommendations(Context c, String code) {
        List<JSONObject> out = new ArrayList<>();
        for (JSONObject r : RouteScreen.list(rules(c), "rules"))
            for (String re : RouteScreen.strings(r, "match")) if (code.matches(re + ".*")) { out.add(r); break; }
        return out;
    }

    /** Tools of an operation: tooling first, then hand tools. */
    static List<String> tools(JSONObject op) {
        List<String> t = RouteScreen.strings(op, "tooling"); t.addAll(RouteScreen.strings(op, "tools"));
        return t;
    }

    /** Block for an object card: operations with transitions, tools and control, then the recommendations with sources. */
    static void renderForObject(MainActivity a, String code) {
        List<JSONObject> ops = operations(a, code), recs = recommendations(a, code);
        if (ops.isEmpty() && recs.isEmpty()) return;
        a.caption(a.content, "Work instructions");
        JSONObject route = RouteScreen.route(a);
        for (JSONObject op : ops) {
            LinearLayout c = a.card(a.content);
            c.addView(a.text(op.optString("no") + "  " + op.optString("title"), 16, MainActivity.INK, true));
            List<String> tr = RouteScreen.strings(op, "transitions");
            for (int i = 0; i < tr.size(); i++) c.addView(a.text((i + 1) + ". " + tr.get(i), 13, MainActivity.INK, false));
            List<String> tools = tools(op);
            if (!tools.isEmpty()) c.addView(a.text("Tools: " + String.join("; ", tools), 13, MainActivity.SUB, false));
            List<String> control = RouteScreen.strings(op, "control");
            for (JSONObject x : RouteScreen.checkpoints(route, op)) control.add(x.optString("id") + " " + x.optString("name"));
            if (!control.isEmpty()) c.addView(a.text((op.optBoolean("otk") ? "Quality checkpoint: " : "Checks: ") + String.join("; ", control), 13, MainActivity.SUB, false));
            String no = op.optString("no");
            a.btn(c, "Open on the route map", () -> { RouteScreen.expand(no); a.push("route"); }, false);
        }
        if (recs.isEmpty()) return;
        a.caption(a.content, "Installation guidance");
        LinearLayout c = a.card(a.content);
        for (JSONObject r : recs) {
            c.addView(a.text(r.optString("title"), 14, MainActivity.INK, true));
            c.addView(a.text(r.optString("text"), 13, MainActivity.INK, false));
            c.addView(a.text("Source: " + r.optString("source"), 12, MainActivity.SUB, false));
            a.space(c, 6);
        }
        a.label(a.content, rules(a).optString("note"));
    }
}
