package ru.electromontazh.lite;

import android.app.AlertDialog;
import android.content.ContentValues;
import android.text.TextUtils;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static ru.electromontazh.lite.MainActivity.*;

/** "Паспорт" tab: serial numbers of equipment and CSV exports. */
final class PassportScreen {
    private PassportScreen() {}

    // ================================================================ passport

    static void renderPassport(MainActivity a) {
        List<ContentValues> items = a.db.passport(a.cabinet);
        PrintScreen.sectionSwitch(a, "passport");
        a.title(a.content, "Equipment passport");
        a.label(a.content, "Record the serial numbers required by the equipment passport.");
        a.space(a.content, 8);
        int entered = 0, absent = 0, pending = 0, notInstalled = 0;
        for (ContentValues it : items) { int[] c = a.db.serialCounts(it); entered += c[0]; absent += c[1]; pending += c[2]; if (!a.db.installed(it)) notInstalled++; }
        if (!items.isEmpty()) {
            LinearLayout sum = a.card(a.content);
            a.stat(sum, "Number entered / not included", entered + absent, entered + absent + pending, "");
            a.label(sum, "Entered: " + entered + " · no number: " + absent + " · not yet submitted: " + pending + " · no positions established: " + notInstalled);
        }
        // one main action of the screen: the next numbers to enter; export and the engineer's data edits are secondary
        LinearLayout main = a.col(); a.content.addView(main, a.lp());
        LinearLayout actions=new ActionRow(a);
        if (MoreScreen.engineering(a)) {
            a.rowButton(actions, "+ Position", () -> editPassportItem(a, null), false);
            a.rowButton(actions, "Import passport CSV", () -> MoreScreen.openFile(a, REQ_PASSPORT), false);
        }
        a.rowButton(actions, "Export", () -> exportPassportAction(a), false);
        LinearLayout.LayoutParams ap = a.lp(); ap.topMargin = a.dp(8); a.content.addView(actions, ap);
        a.btn(a.content, "Cabinet passport · PDF and DOCX", () -> DocsScreen.open(a, "FORM-04", ""), false);
        a.space(a.content, 10);
        if (items.isEmpty()) {
            LinearLayout l = a.card(a.content); a.title(l, "No passport items");
            a.label(l, "Import a passport CSV or add an item from the parts list.");
        }
        a.passportWires = a.db.wires(a.cabinet);
        int no = 0;
        boolean offered = false;
        for (ContentValues it : items) {
            LinearLayout c = a.card(a.content); fillPassport(a, c, it, ++no);
            if (!offered && Db.b(it, "serial_mode") && a.db.serialCounts(it)[2] > 0) {
                offered = true; int n = no;
                a.btn(main, "Enter serial numbers · " + s(it, "designation"), () -> editSerials(a, c, it, n), true);
            }
        }
    }

    static void fillPassport(MainActivity a, LinearLayout c, ContentValues it, int no) {
        c.removeAllViews();
        long id = Db.id(it);
        int[] sc = a.db.serialCounts(it);
        CabinetGuard origin=new CabinetGuard(a);
        String version=CabinetGuard.fingerprint(it);
        c.addView(a.text((s(it,"no").isEmpty()?no:s(it,"no"))+". "+s(it,"designation"),15,SUB,true));
        Flow top=new Flow(a);
        if (!Db.b(it, "serial_mode")) a.addBadge(top, a.badge("No number", SUB, Theme.ELEVATED));
        else if (sc[2] == 0) a.addBadge(top, a.badge("✓ Number entered", OK, OK_BG));
        else a.addBadge(top, a.badge("Not introduced: " + sc[2], WARN, WARN_BG));
        if (!"ok".equals(s(it, "verify"))) a.addBadge(top, a.badge("Check against the source", WARN, WARN_BG));
        c.addView(top);
        c.addView(a.text(s(it, "name"), 16, INK, true));
        a.label(c, "Quantity: " + fmt(Db.d(it, "qty")) + " " + s(it, "unit"));
        java.util.function.BiConsumer<String,Integer> toggle=(key,value)->{
            if (origin.apply(a,()->{
                CabinetGuard.sameRow(a.db,"passport_items",id,a.cabinet,version);
                a.db.set("passport_items",id,key,value);
            })) a.render();
        };
        Long part = it.getAsLong("part_id");
        ContentValues p = part == null ? null : a.db.one("parts", part);
        boolean inst = a.db.installed(it);
        if (p != null) {
            TextView t = a.text((inst ? "✓ Installed" : "Pending installation") + " — by composition: installed " + fmt(Db.d(p, "mounted")) + " of " + fmt(Db.d(p, "required")), 13, inst ? OK : WARN, true);
            c.addView(t);
        } else {
            Button b = a.toggle("Installed", inst, ()->toggle.accept("installed",inst?0:1));
            LinearLayout.LayoutParams lp = a.lp(); lp.topMargin = a.dp(4); c.addView(b, lp);
        }
        // inclusion only shapes the printed cabinet passport: the item, its numbers and history stay
        boolean included = Docs.included(it);
        Button inPassport = a.toggle("In the passport of the cabinet", included, ()->toggle.accept("in_passport",included?0:1));
        LinearLayout.LayoutParams ip = a.lp(); ip.topMargin = a.dp(4); c.addView(inPassport, ip);
        if (!included) a.label(c, "Not printed in the cabinet passport. Position, factory numbers and history retained.");
        List<String> positions = Wiring.splitPositions(s(it, "positions"));
        Map<Integer, ContentValues> byInst = new HashMap<>();
        for (ContentValues x : a.db.serials(id)) byInst.put(x.getAsInteger("inst"), x);
        int n = Db.b(it, "serial_mode") ? Db.instances(it) : 0;
        if (a.passportWires == null) a.passportWires = a.db.wires(a.cabinet);
        a.space(c, 4);
        for (int i = 1; i <= Math.max(n, positions.size()); i++) {
            LinearLayout r = a.row(); r.setPadding(a.dp(8), a.dp(6), a.dp(4), a.dp(6));
            r.setBackground(a.shape(Theme.ELEVATED, 10));
            LinearLayout info = a.col();
            String pos = i <= positions.size() ? positions.get(i - 1) : "";
            if (!pos.isEmpty()) info.addView(a.text(pos, 16, INK, true));
            if (i <= n) {
                ContentValues x = byInst.get(i);
                String v = x == null ? "" : s(x, "value");
                boolean absentOne = x != null && Db.b(x, "absent");
                String txt = (pos.isEmpty() && n > 1 ? "Exc. " + i + ": " : "Plant №: ") + (absentOne ? "— no number" : v.isEmpty() ? "not supplied" : v);
                info.addView(a.text(txt, 14, absentOne ? SUB : v.isEmpty() ? WARN : INK, !v.isEmpty()));
            }
            boolean stack=a.narrowText() || a.bodyWidth()<360*a.getResources().getConfiguration().fontScale;
            if (stack) r.setOrientation(LinearLayout.VERTICAL);
            r.addView(info, stack?a.lp():a.weight());
            if (!pos.isEmpty()) {
                int[] e = WiresScreen.endsAt(a.passportWires, pos);
                String link=stack?" ›":"";
                if (e[1]==0) a.addBadge(r,a.badge("Not in the table"+link,WARN,WARN_BG));
                else a.addBadge(r,a.badge("communications "+e[0]+"/"+e[1]+link,e[0]==e[1]?OK:ACCENT,e[0]==e[1]?OK_BG:ACCENT_BG));
                if (!stack) a.addBadge(r,a.text("›",22,SUB,true));
                r.setMinimumHeight(a.dp(MoreScreen.gloves(a)?64:56));
                r.setOnClickListener(v->{
                    if (!origin.current(a)) return;
                    a.remember(); a.highlightWire=-1; a.highlightPending=false;
                    WiresScreen.openDevice(a,pos);
                });
            }
            LinearLayout.LayoutParams rl = a.lp(); rl.bottomMargin = a.dp(6); c.addView(r, rl);
        }
        LinearLayout r=new ActionRow(a);
        if (Db.b(it, "serial_mode")) a.rowButton(r, "Enter serial numbers", () -> editSerials(a, c, it, no), false);
        if (MoreScreen.engineering(a)) a.rowButton(r, "Data", () -> editPassportItem(a, it), false);
        LinearLayout.LayoutParams lp = a.lp(); lp.topMargin = a.dp(8); c.addView(r, lp);
    }

    static void editSerials(MainActivity a, LinearLayout card, ContentValues it, int no) {
        SerialEditor.open(a,it,0,a::render);
    }

    static void editPassportItem(MainActivity a, ContentValues old) {
        CorrectionForm form=new CorrectionForm(a,CorrectionForm.Kind.PASSPORT,old);
        LinearLayout f = a.form();
        EditText no = a.field(f, "№ (c) The right to be heard", old == null ? "" : s(old, "no"), false, false);
        EditText des = a.field(f, "Symbol", old == null ? "" : s(old, "designation"), false, false);
        EditText name = a.field(f, "Name", old == null ? "" : s(old, "name"), false, true);
        EditText unit = a.field(f, "Unit of measurement", old == null ? "pcs" : s(old, "unit"), false, false);
        EditText qty = a.field(f, "Quantity", old == null ? "1" : fmt(Db.d(old, "qty")), true, false);
        EditText positions = a.field(f, "Positions in the table of compounds, one per copy (JH.K01, JH.K02, HD.K04)", old == null ? "" : s(old, "positions"), false, false);
        CheckBox mode = new CheckBox(a); mode.setText("Plant number provided"); mode.setChecked(old == null || Db.b(old, "serial_mode")); f.addView(mode);
        Spinner verify = MontageScreen.verifySpinner(a,f,old==null?ImportModel.V_NOSRC:s(old,"verify"));
        Long part = old == null ? null : old.getAsLong("part_id");
        ContentValues linked = part == null ? null : a.db.one("parts", part);
        a.label(f, linked == null ? "Not related to the position of the convoy — hand-marked." : "Linked to composition: " + s(linked, "designation") + " " + s(linked, "name"));
        AlertDialog.Builder bld = new AlertDialog.Builder(a).setTitle(old == null ? "Passport item" : s(old, "name")).setView(a.scroll(f))
                .setNegativeButton("Cancel", null).setPositiveButton("Save", null);
        if (old != null) bld.setNeutralButton("Remove", (d, w) -> a.confirm("Remove the passport entry?", s(old, "name") + "\nThe plant numbers entered will be deleted.", "Remove",
                () -> {
                    if (!MoreScreen.autoBackup(a,"before-delete-passport",true)) return;
                    if (form.apply(()->a.db.delete("passport_items",Db.id(old)))) a.render();
                }));
        AlertDialog dlg = bld.create();
        dlg.setOnShowListener(x -> dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                if (str(name).isEmpty() && str(des).isEmpty()) throw new IllegalArgumentException("Name or mark");
                List<String> pos = Wiring.splitPositions(str(positions));
                String q = ImportModel.decimal(str(qty), "Quantity");
                if (q.isEmpty() && !pos.isEmpty()) q = String.valueOf(pos.size());
                if (q.isEmpty()) throw new IllegalArgumentException("Give me the number.");
                ContentValues cv = new ContentValues();
                cv.put("positions", TextUtils.join(", ", pos));
                cv.put("no", str(no)); cv.put("designation", str(des)); cv.put("name", str(name).isEmpty() ? str(des) : str(name));
                cv.put("unit", str(unit).isEmpty() ? "pcs" : str(unit)); cv.put("qty", Double.parseDouble(q));
                cv.put("serial_mode", mode.isChecked() ? 1 : 0); cv.put("verify", MontageScreen.verifyValue(verify));
                if (!form.apply(()->{
                    if (old==null) {
                        cv.put("cabinet_id",a.cabinet); cv.put("sort_order",a.db.passport(a.cabinet).size()+1);
                        long p=a.db.findPartFor(a.cabinet,str(des)); if (p>=0) cv.put("part_id",p);
                        PassportSerials.insert(a.db,cv);
                    } else a.db.editEngineering("passport_items",Db.id(old),cv);
                })) return;
                dlg.dismiss(); a.render();
                if (!pos.isEmpty() && Double.parseDouble(q) != pos.size())
                    a.alert("Check the number.", "Positions: " + pos.size() + ", number: " + q + ". The number of the plant is entered into each copy.");
            } catch (IllegalArgumentException | IllegalStateException ex) { a.toast(ex.getMessage()); }
            catch (android.database.sqlite.SQLiteException ex) { a.toast("Could not maintain passport position."); }
        }));
        form.show(dlg,f);
    }

    static void exportPassportAction(MainActivity a) {
        List<ContentValues> list = a.db.passport(a.cabinet);
        if (list.isEmpty()) { a.alert("Passport empty", "No passport items for export."); return; }
        int pending = 0, notInstalled = 0;
        for (ContentValues p : list) { pending += a.db.serialCounts(p)[2]; if (!a.db.installed(p)) notInstalled++; }
        if (pending > 0 || notInstalled > 0)
            a.confirm("There's some blank data.", "No plant numbers provided: " + pending + "\nNo positions established: " + notInstalled
                    + "\n\nExport the draft?.", "Export",
                    () -> MoreScreen.createFile(a, EXPORT_PASSPORT, "text/csv", fileStem(a) + "-passport.csv"));
        else MoreScreen.createFile(a, EXPORT_PASSPORT, "text/csv", fileStem(a) + "-passport.csv");
    }

    static String passportCsv(MainActivity a) {
        StringBuilder out = new StringBuilder(BOM);
        ContentValues c = a.db.one("cabinets", a.cabinet);
        out.append(Csv.row("Product", s(c, "name"), "Production number", s(c, "serial")));
        out.append(Csv.row("№ (c) The right to be heard", "Symbol", "Name", "Serial number", "Unit of measurement", "Number", "Established/undetermined", "Positions"));
        int i = 0;
        for (ContentValues p : a.db.passport(a.cabinet)) {
            i++;
            String serial;
            if (!Db.b(p, "serial_mode")) serial = "—";
            else {
                Map<Integer, ContentValues> byInst = new HashMap<>();
                for (ContentValues x : a.db.serials(Db.id(p))) byInst.put(x.getAsInteger("inst"), x);
                List<String> parts = new ArrayList<>();
                int n = Db.instances(p);
                for (int k = 1; k <= n; k++) {
                    ContentValues x = byInst.get(k);
                    parts.add(x != null && Db.b(x, "absent") ? "—" : x == null ? "" : s(x, "value"));
                }
                boolean any = false; for (String v : parts) if (!v.isEmpty()) any = true;
                serial = any ? TextUtils.join(", ", parts) : "";
            }
            out.append(Csv.row(s(p, "no").isEmpty() ? "" + i : s(p, "no"), s(p, "designation"), s(p, "name"), serial, s(p, "unit"),
                    fmt(Db.d(p, "qty")), a.db.installed(p) ? "installed" : "not established", s(p, "positions")));
        }
        return out.toString();
    }

    static String partsCsv(MainActivity a) {
        StringBuilder out = new StringBuilder(BOM);
        out.append(Csv.row("Assembly", "Pos.", "Symbol", "Name", "Operation", "Food.", "Required", "Received", "Shortfall", "Installation", "We're still going to install", "Review", "Source"));
        Map<Long, String> names = new HashMap<>();
        for (ContentValues n : a.db.allNodes(a.cabinet)) names.put(Db.id(n), s(n, "name"));
        for (ContentValues p : a.db.allParts(a.cabinet))
            out.append(Csv.row(names.get(p.getAsLong("assembly_id")), s(p, "pos"), s(p, "designation"), s(p, "name"), s(p, "part_type"), s(p, "unit"),
                    fmt(Db.d(p, "required")), fmt(Db.d(p, "received")), fmt(Db.shortage(p)), fmt(Db.d(p, "mounted")), fmt(Db.toMount(p)),
                    ImportModel.verifyLabel(s(p, "verify")), s(p, "source_ref")));
        return out.toString();
    }

    static String wiresCsv(MainActivity a) {
        return wiresCsv(a.db,a.cabinet);
    }
    static String wiresCsv(Db db,long cabinet) {
        java.util.List<ContentValues> wires;
        java.util.Map<String,String> corrections;
        android.database.sqlite.SQLiteDatabase sql=db.getReadableDatabase();
        sql.beginTransactionNonExclusive();
        try {
            wires=db.rows("wires","cabinet_id=?",new String[]{""+cabinet},"id",null);
            corrections=db.onSiteByWire(cabinet);
            sql.setTransactionSuccessful();
        } finally { sql.endTransaction(); }
        StringBuilder out = new StringBuilder(BOM);
        out.append(Csv.row("Harness", "Cable", "Conductor", "Operation", "Place from where", "From", "Conclusion from", "Where did the end come from?", "Start implemented",
                "Place where", "To", "Conclusion to Where", "The End Where", "End accomplished", "Marker sleeves / discharge",
                "Part number", "Note", "Review", "Source", "source_key", "cable_mark", "section", "length", "Changed on site, not on CD"));
        for (ContentValues w : wires) {
            Wiring.State st = Db.state(w);
            out.append(Csv.row(s(w, "harness"), s(w, "cable"), s(w, "core"), Wiring.kindLabel(s(w, "kind")), s(w, "from_place"), s(w, "from_point"),
                    s(w, "from_pin"), s(w, "termin_a"), st.needA ? (st.doneA ? "yes" : "no") : "", s(w, "to_place"), s(w, "to_point"), s(w, "to_pin"),
                    s(w, "termin_b"), st.needB ? (st.doneB ? "yes" : "no") : "", st.sleeves() == 0 ? "" : st.sleevesComplete() ? "yes" : st.sleeves() > 1 ? st.sleevesDone() + " of " + st.sleeves() : "no",
                    s(w, "article"), s(w, "note"), ImportModel.verifyLabel(s(w, "verify")), s(w, "source_ref"),FactoryRevision.csvKey(s(w,"source_key")),s(w,"cable_mark"),s(w,"section"),s(w,"length"),corrections.getOrDefault(Db.wireKey(w),"")));
        }
        return out.toString();
    }

    static String fileStem(MainActivity a) {
        ContentValues c = a.db.one("cabinets", a.cabinet);
        String n = (s(c, "name") + (s(c, "serial").isEmpty() ? "" : "-" + s(c, "serial"))).replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
        return n.isEmpty() ? "cabinet" : n;
    }
}
