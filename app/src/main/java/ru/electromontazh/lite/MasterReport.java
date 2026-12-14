package ru.electromontazh.lite;

import android.content.ContentValues;
import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The cabinet's report for the master (docs/NEXT_TASKS_RU.md, п. 11): readiness by stage of its package, how long the
 * marks of each stage took and where the work stood still, the undone marks and the open remarks. Everything is
 * counted from the marks journal and the cabinet's own data — nothing is estimated, and a montage mark is not an
 * electrical check. The same file goes by USB, a folder or the network; the PC program puts the reports of many
 * cabinets together (tools/pack/summary.py).
 */
final class MasterReport {
    static final String FORMAT = "electromontazh-cabinet-report";
    /** Two marks of a stage closer than this are one stretch of work; a longer gap is a pause. */
    static final long IDLE = 15 * 60_000L;

    private MasterReport() {}

    static String json(Context c, Db db, long cabinet) throws JSONException {
        ContentValues cab = db.one("cabinets", cabinet);
        if (cab == null) throw new IllegalArgumentException("Control cabinet not found");
        JSONObject root = new JSONObject().put("format", FORMAT).put("schema", 1).put("made_at", System.currentTimeMillis())
                .put("app_version", db.appVersion).put("tablet", (android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL).trim());
        JSONObject who = new JSONObject();
        for (String k : new String[]{"instance_uuid", "name", "serial", "type_code", "variant_code", "revision_code", "package_sha256"}) who.put(k, Db.s(cab, k));
        boolean signed=db.accepted(cabinet);
        boolean accepted=signed && Acceptance.reasons(db,c,cabinet).isEmpty();
        root.put("cabinet",who.put("label",Catalog.label(c,cab)).put("accepted",accepted)
                .put("acceptance_recorded",signed));
        List<ContentValues> log = db.rows("mark_log", "cabinet_id=?", new String[]{"" + cabinet}, "at, id", null);
        db.beginWorkSnapshot(cabinet);
        try {
            CabinetProfile prof = CabinetWork.route(db, cabinet);
            int n = prof == null ? 0 : prof.stages.size();
            List<List<ContentValues>> by = new ArrayList<>();
            for (int i = 0; i < n; i++) by.add(new ArrayList<>());
            for (ContentValues e : log) { int s = stageOf(prof, db, e); if (s >= 0 && s < n) by.get(s).add(e); }
            JSONArray stages = new JSONArray();
            for (int i = 0; i < n; i++) {
                CabinetWork.Progress p = prof.progress(db, cabinet, i);
                stages.put(times(by.get(i), new JSONObject().put("n", i + 1).put("title", prof.stages.get(i).title)
                        .put("done", p.done()).put("total", p.total())));
            }
            root.put("stages", stages);
            CabinetWork.Progress all = CabinetWork.cabinetProgress(db, cabinet);
            root.put("progress", times(log, new JSONObject().put("done", all.done()).put("total", all.total())));
        } finally { db.endWorkSnapshot(); }
        JSONArray open = new JSONArray(); int closed = 0;
        for (ContentValues r : db.rows("error_reports", "cabinet_id=?", new String[]{"" + cabinet}, "id", null)) {
            if (r.getAsLong("resolved_at") != null && r.getAsLong("resolved_at") != 0) { closed++; continue; }
            open.put(new JSONObject().put("at", r.getAsLong("created_at")).put("where", where(db, r)).put("note", Db.s(r, "note")).put("actor", Db.s(r, "actor")));
        }
        return root.put("remarks", open).put("remarks_closed", closed).toString(1);
    }

    /** The stage (0-based) a journal line belongs to by the cabinet's route; -1 when none does. */
    static int stageOf(CabinetProfile prof, Db db, ContentValues e) {
        if (prof == null) return -1;
        String field = Db.s(e, "field");
        if ("installed".equals(field)) {
            String code = Db.s(e, "object_code");
            for (int i = 0; i < prof.stages.size(); i++) if (prof.stages.get(i).nodes.contains(code) || prof.stages.get(i).install.contains(code)) return i;
            return -1;
        }
        Long id = e.getAsLong("wire_id");
        ContentValues w = id == null ? null : db.one("wires", id);
        if (w == null) return -1;
        return field.startsWith("sleeve") ? prof.sleeveStage(w) : prof.stageOf(w, "done_a".equals(field));
    }

    /** Marks, undone marks, first and last, work (gaps up to IDLE), pauses and who marked — of these journal lines. */
    private static JSONObject times(List<ContentValues> lines, JSONObject o) throws JSONException {
        int marks = 0, undone = 0, pauses = 0; long work = 0, longest = 0, prev = -1;
        Set<String> actors = new LinkedHashSet<>();
        for (ContentValues e : lines) {
            long at = e.getAsLong("at");
            if (e.getAsLong("undo_of") != null) undone++; else marks++;
            if (!Db.s(e, "actor").isEmpty()) actors.add(Db.s(e, "actor"));
            if (prev >= 0) { long gap = at - prev; if (gap <= IDLE) work += gap; else { pauses++; longest = Math.max(longest, gap); } }
            prev = at;
        }
        o.put("marks", marks).put("undone", undone).put("work_min", minutes(work)).put("pauses", pauses).put("longest_pause_min", minutes(longest));
        if (!lines.isEmpty()) o.put("first_at", lines.get(0).getAsLong("at")).put("last_at", lines.get(lines.size() - 1).getAsLong("at"));
        return o.put("actors", new JSONArray(actors));
    }

    private static double minutes(long ms) { return Math.round(ms / 6000.0) / 10.0; }

    /** What a remark is about: the object, else the wire («жила · откуда → куда»). */
    private static String where(Db db, ContentValues r) {
        String object = Db.reportObject(r);
        if (!object.isEmpty()) return object;
        Long id = r.getAsLong("wire_id");
        ContentValues w = id == null ? null : db.one("wires", id);
        return w == null ? "" : Db.designation(w) + " · " + Db.endText(w, true) + " → " + Db.endText(w, false);
    }
}
