package ru.electromontazh.lite;

import android.content.ContentValues;
import android.content.Context;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static ru.electromontazh.lite.MainActivity.*;

/**
 * «Приёмка шкафа» (owner task 26.10.2026, п. 10): the whole cabinet is accepted only when nothing blocks it, and every
 * reason is counted from the instance's own data — unfinished montage operations, open remarks, mismatches found by a
 * check, rows still to check against the document, conductors whose other end is not in the table, passport serial
 * numbers not entered. No criterion is invented here; a montage mark is not an electrical check, so rows «проверить
 * по документу» block too. Who accepted and when is kept; a revoke is its own row.
 */
final class Acceptance {
    private Acceptance() { }

    static final String PAGE = "acceptance";

    /** One blocking reason: a code (for the way to it), the words, the count. */
    static final class Reason {
        final String code, text; final int count;
        Reason(String code, String text, int count) { this.code = code; this.text = text; this.count = count; }
    }

    static List<Reason> reasons(Db db, Context c, long cabinet) {
        List<Reason> out = new ArrayList<>();
        CabinetProfile prof = CabinetProfile.of(c, db, cabinet);
        int total = 0, left = 0;
        if (prof != null) {
            // an end or unit the route does not place is work nobody is led to: it blocks until the route covers it
            List<String> gaps = prof.check(db, cabinet);
            if (!gaps.isEmpty()) out.add(new Reason("route", "The route of the type does not cover: " + gaps.size() + " (" + gaps.get(0) + (gaps.size() > 1 ? "…" : "") + ")", gaps.size()));
        } else if (CabinetProfile.error(c, db, cabinet) != null) out.add(new Reason("route", CabinetProfile.error(c, db, cabinet), 1));
        CabinetWork.Progress work = CabinetWork.cabinetProgress(db, cabinet); // the one percent of the cabinet
        total = work.total(); left = work.remaining();
        if (total == 0) out.add(new Reason("work", "No specific installation works — composition and connections not loaded", 1));
        else if (left > 0) out.add(new Reason("work", "Installations not performed: " + left + " of " + total, left));
        long remarks = db.remarks(cabinet, true);
        if (remarks > 0) out.add(new Reason("remarks", "Public comments: " + remarks, (int) remarks));
        int mismatch = 0;
        for (Map.Entry<Long, Integer> e : db.wireFlags(c, cabinet).entrySet()) if ((e.getValue() & Db.FLAG_MISMATCH) != 0) mismatch++;
        if (mismatch > 0) out.add(new Reason("mismatch", "Cricket wires: " + mismatch, mismatch));
        int verify = 0, loose = 0;
        for (ContentValues w : db.wires(cabinet)) { if (!"ok".equals(Db.s(w, "verify"))) verify++; if (Db.state(w).otherEndUnknown()) loose++; }
        for (ContentValues p : db.allParts(cabinet)) if (!"ok".equals(Db.s(p, "verify"))) verify++;
        if (verify > 0) out.add(new Reason("verify", "Line \"check by document\" (composite and connections)): " + verify, verify));
        if (loose > 0) out.add(new Reason("loose", "Wire not specified in the table: " + loose, loose));
        int serials = 0;
        for (ContentValues item : db.passport(cabinet)) serials += db.serialCounts(item)[2];
        if (serials > 0) out.add(new Reason("serials", "No passport item number provided: " + serials, serials));
        return out;
    }

    static void open(MainActivity a) { a.push(PAGE); }

    static void render(MainActivity a) {
        a.title(a.content, "Cabinet acceptance");
        List<Reason> reasons = reasons(a.db, a, a.cabinet);
        // «принят» holds only while nothing blocks: an undone mark or a new remark after the acceptance says so
        Decision decision=new Decision(a);
        boolean accepted=decision.accepted;
        LinearLayout c = a.card(a.content);
        if (accepted && reasons.isEmpty()) c.addView(a.text("✓ Control cabinet accepted", 20, OK, true));
        else if (accepted) c.addView(a.text("the cabinet was accepted, but after the acceptance check, there were reasons: " + reasons.size(), 18, WARN, true));
        else if (reasons.isEmpty()) c.addView(a.text("No obstacles — the cabinet can be accepted", 18, OK, true));
        else c.addView(a.text("cannot be accepted " + reasons.size(), 18, WARN, true));
        a.label(c, "Review work, verification, open notes and the equipment passport before recording acceptance.");
        for (Reason r : reasons) {
            // a tap leads to that work; the state is said in words with a sign, not by colour
            a.item(a.content, 0, "✕ " + r.text, hint(r.code), () -> go(a, r.code));
        }
        if (!accepted && reasons.isEmpty()) {
            Button ok = a.button("Accept cabinet", () -> confirm(a,decision), true);
            ok.setMinHeight(a.dp(64));
            LinearLayout.LayoutParams p = a.lp(); p.topMargin = a.dp(10); a.content.addView(ok, p);
        }
        if (accepted) a.btn(a.content, "Revoke acceptance…", () -> revoke(a,decision), false);
        List<ContentValues> history = a.db.acceptances(a.cabinet);
        if (!history.isEmpty()) {
            a.caption(a.content, "The acceptance history");
            LinearLayout h = a.card(a.content);
            SimpleDateFormat f = new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.ROOT);
            for (ContentValues e : history)
                h.addView(a.text(f.format(new Date(e.getAsLong("at"))) + " · " + ("accepted".equals(Db.s(e, "action")) ? "adopted" : "acceptive examination cancelled") + " · " + Db.s(e, "actor")
                        + (Db.s(e, "note").isEmpty() ? "" : " · " + Db.s(e, "note")), 14, INK, false));
        }
    }

    private static String hint(String code) {
        switch (code) {
            case "work": return "Open: still to be implemented";
            case "remarks": return "Open comment log";
            case "serials": return "Open passport";
            case "mismatch": case "verify": case "loose": return "Decision on document (engineering regime, \"Cricket»)";
            default: return null;
        }
    }

    private static void go(MainActivity a, String code) {
        switch (code) {
            case "work": MontageScreen.renderRemaining(a); break;
            case "remarks": WiresScreen.remarks(a); break;
            case "serials": a.push("passport"); break;
            default: a.alert("Needs decisions on document", "The difference, line \"check the document\" or undefined end is closed by the engineer (the engineer's mode of \"Corner\").");
        }
    }

    /** Both the signature and its cancellation belong to the cabinet and decision shown on screen. */
    private static final class Decision {
        final CabinetGuard guard;
        final boolean accepted;
        final String version,person;

        Decision(MainActivity a) {
            guard=new CabinetGuard(a);
            ContentValues row=latest(a);
            version=CabinetGuard.fingerprint(row);
            accepted=row!=null && "accepted".equals(Db.s(row,"action"));
            person=Profiles.current(a);
        }

        private ContentValues latest(MainActivity a) {
            List<ContentValues> rows=a.db.rows("acceptances","cabinet_id=?",
                    new String[]{""+a.cabinet},"id DESC","1");
            return rows.isEmpty()?null:rows.get(0);
        }

        boolean save(MainActivity a,String note) {
            return guard.apply(a,()->{
                if (person.isEmpty() || !person.equals(Profiles.current(a)) || !person.equals(a.db.actor))
                    throw new IllegalStateException("The technician has changed. Open the acceptance check again.");
                if (!version.equals(CabinetGuard.fingerprint(latest(a))))
                    throw new IllegalStateException("The decision has already been changed. Check the acceptance history.");
                if (!accepted && !reasons(a.db,a,a.cabinet).isEmpty())
                    throw new IllegalStateException("You can't accept. Check the list of comments and work.");
                a.db.addAcceptance(a.cabinet,!accepted,note,
                        accepted?"":CabinetWork.cabinetProgress(a.db,a.cabinet).label());
            });
        }
    }

    private static void confirm(MainActivity a,Decision decision) {
        if (Profiles.current(a).isEmpty()) { a.alert("Who takes?", "Select the technician on the main screen of the cabinet — the receipt check is signed by the person."); return; }
        LinearLayout f = a.form();
        EditText note = a.field(f, "Note (optional))", "", false, true);
        a.label(f, "Inspector: " + Profiles.current(a));
        android.app.AlertDialog d = new android.app.AlertDialog.Builder(a).setTitle("Accept the entire cabinet?").setView(f)
                .setNegativeButton("Cancel", null).setPositiveButton("Accept", (x, y) -> {
                    if (decision.save(a,str(note))) a.done("Control cabinet accepted",decision.person);
                    a.render();
                }).create();
        a.sheet(d);
    }

    private static void revoke(MainActivity a,Decision decision) {
        if (Profiles.current(a).isEmpty()) { a.alert("Who cancels?", "Select the technician on the main screen of the cabinet."); return; }
        LinearLayout f = a.form();
        EditText why = a.field(f, "Reason for cancellation", "", false, true);
        android.app.AlertDialog d = new android.app.AlertDialog.Builder(a).setTitle("Cancel the acceptance check?").setView(f)
                .setNegativeButton("Back", null).setPositiveButton("Cancel the acceptance check", null).create();
        d.setOnShowListener(x -> d.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (str(why).isEmpty()) { why.setError("Please specify why"); return; }
            decision.save(a,str(why)); d.dismiss(); a.render();
        }));
        a.sheet(d);
    }
}
