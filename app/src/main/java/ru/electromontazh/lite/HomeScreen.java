package ru.electromontazh.lite;

import android.app.AlertDialog;
import android.content.ContentValues;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

import static ru.electromontazh.lite.MainActivity.*;

/** Home screen: list of cabinets, creating and editing a cabinet. */
final class HomeScreen {
    private HomeScreen() {}

    // ================================================================ home: cabinets

    static void renderHome(MainActivity a) {
        a.title(a.content, "Cabinets");
        a.label(a.content, "Your records stay on this device unless you export or share them.");
        a.btn(a.content, "+ New cabinet", () -> addCabinet(a), true);
        a.space(a.content, 14);
        List<ContentValues> items = a.db.cabinets();
        if (items.isEmpty()) {
            LinearLayout l = a.card(a.content); a.title(l, "Create your first cabinet");
            a.label(l, "Choose a type and revision to load the parts and wiring. Try the Training Control Cabinet to explore the workflow.");
        }
        for (ContentValues c : items) {
            long cid = Db.id(c);
            a.db.beginWorkSnapshot(cid);
            LinearLayout l = a.card(a.content);
            LinearLayout head = a.row();
            head.addView(a.text(s(c, "name"), 17, INK, true), a.weight());
            CabinetWork.Progress progress = CabinetWork.cabinetProgress(a.db, cid);
            head.addView(a.mono(progress.percentText(), 22, progress.complete() ? OK : INK));
            l.addView(head);
            l.addView(a.text((s(c, "serial").isEmpty() ? "No serial number" : "Serial " + s(c, "serial")) + " · " + Catalog.label(a, c), 13, SUB, false));
            a.space(l, 10);
            l.addView(a.bar(progress.done(), progress.total(), progress.complete() ? OK : ACCENT), a.lp());
            a.space(l, 8);
            Db.Summary sm = a.db.summary(cid);
            if (sm.parts + sm.wires + sm.passportItems == 0) a.label(l, "No data loaded");
            a.label(l, "Cabinet assembly · " + progress.label());
            if (sm.passportItems > 0) a.stat(l, "Equipment serial numbers", sm.serialsDone, sm.serialsNeeded, "");
            if (sm.toVerify > 0) { LinearLayout r = a.row(); r.addView(a.badge("Rows to verify: " + sm.toVerify, WARN, WARN_BG)); l.addView(r); }
            l.setOnClickListener(v -> openCabinet(a, cid));
            l.setContentDescription(s(c, "name") + ", assembly progress " + progress.percentText());
        }
        a.db.beginWorkSnapshot(-1);
        a.caption(a.content, "Application");
        a.item(a.content, R.drawable.ic_settings, "Settings, catalog and help", "Appearance, glove mode and engineering tools", () -> a.push("settings"));
        a.item(a.content, R.drawable.ic_help, "Quick start", "Learn how to assemble, wire and review a cabinet", () -> a.push("help"));
    }

    static void openCabinet(MainActivity a, long id) {
        a.resetForCabinet(id);
        String fix = TypeStore.sync(a, a.db, id);
        a.render();
        if (fix != null) a.toast(fix);
    }

    /**
     * Model → revision → physical instance in one dialog. Defaults: the first type and its default revision.
     * A copy reuses an existing instance's data with zero marks; "own CSV" starts an empty instance.
     */
    static void addCabinet(MainActivity a) {
        List<Catalog.Type> types = Catalog.types(a);
        List<ContentValues> existing = a.db.cabinets();
        LinearLayout f = a.form();
        a.caption(f, "1 · Type");
        android.widget.RadioGroup models = new android.widget.RadioGroup(a);
        List<String> modelCodes = new ArrayList<>();
        for (Catalog.Type t : types) { modelCodes.add(t.code); addRadio(a, models, (t.code.startsWith("FACTORY-") ? t.name : t.designation + " — " + t.name) + (t.synthetic ? " (training data)" : "")); }
        modelCodes.add(Catalog.TYPE_CUSTOM); addRadio(a, models, "Empty cabinet · import your own CSV tables");
        for (ContentValues c : existing) { modelCodes.add("copy:" + Db.id(c)); addRadio(a, models, "Copy: " + s(c, "name") + (s(c, "serial").isEmpty() ? "" : " · serial " + s(c, "serial")) + " · start with no progress"); }
        f.addView(models, a.lp());
        a.caption(f, "2 · Revision");
        android.widget.RadioGroup revisions = new android.widget.RadioGroup(a);
        f.addView(revisions, a.lp());
        TextView revisionNote = a.label(f, "");
        a.caption(f, "3 · Cabinet");
        EditText name = a.field(f, "Cabinet name", types.isEmpty() ? "" : types.get(0).name, false, false);
        EditText serial = a.field(f, "Cabinet serial number (optional)", "", false, false);
        a.label(f, "Each cabinet has its own progress and print history. Imported rows keep their verification status.");
        Runnable refresh = () -> {
            String code = modelCodes.get(checkedIndex(models));
            revisions.removeAllViews();
            Catalog.Type type = Catalog.type(a, code);
            if (type == null) {
                revisionNote.setText(code.startsWith("copy:") ? "Copy the selected cabinet's revision, parts, and connections into a fresh record."
                        : "After creating the cabinet, turn on Engineering mode in Menu → Application settings. Then choose Menu → More → Data imports.");
                return;
            }
            Catalog.Revision def = type.defaultRevision();
            for (Catalog.Revision r : type.revisions) {
                android.widget.RadioButton rb = addRadio(a, revisions, r.title);
                if (r == def) rb.setChecked(true);
            }
            if (str(name).isEmpty() || isCatalogName(a, str(name))) name.setText(type.name);
            describeRevision(a, revisionNote, type, def);
        };
        models.setOnCheckedChangeListener((g, id) -> refresh.run());
        revisions.setOnCheckedChangeListener((g, id) -> {
            Catalog.Type type = Catalog.type(a, modelCodes.get(checkedIndex(models)));
            int r = checkedIndex(revisions);
            if (type != null && r < type.revisions.size()) describeRevision(a, revisionNote, type, type.revisions.get(r));
        });
        ((android.widget.RadioButton) models.getChildAt(0)).setChecked(true);
        AlertDialog dlg = new AlertDialog.Builder(a).setTitle("New cabinet").setView(a.scroll(f)).setNegativeButton("Cancel", null).setPositiveButton("Create", null).create();
        dlg.setOnShowListener(x -> dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (str(name).isEmpty()) { a.toast("Enter a cabinet name"); return; }
            String code = modelCodes.get(checkedIndex(models));
            try {
                long id;
                if (code.startsWith("copy:")) id = a.db.cloneCabinet(Long.parseLong(code.substring(5)), str(name), str(serial));
                else if (Catalog.TYPE_CUSTOM.equals(code)) id = a.db.createGenericCabinet(str(name), str(serial), Catalog.TYPE_CUSTOM, "");
                else {
                    Catalog.Type type = Catalog.type(a, code);
                    int r = checkedIndex(revisions);
                    Catalog.Revision revision = r < type.revisions.size() ? type.revisions.get(r) : type.defaultRevision();
                    id = Catalog.instantiate(a.db, a, type, revision, str(name), str(serial));
                }
                dlg.dismiss();
                openCabinet(a, id);
            } catch (Exception err) {
                a.alert("Could not create cabinet", err.getMessage() == null ? err.toString() : err.getMessage());
            }
        }));
        a.sheet(dlg);
    }

    static int checkedIndex(android.widget.RadioGroup group) {
        View checked = group.findViewById(group.getCheckedRadioButtonId());
        return checked == null ? 0 : Math.max(0, group.indexOfChild(checked));
    }

    static boolean isCatalogName(MainActivity a, String value) {
        for (Catalog.Type t : Catalog.types(a)) if (t.name.equals(value)) return true;
        return false;
    }

    static android.widget.RadioButton addRadio(MainActivity a, android.widget.RadioGroup group, String label) {
        android.widget.RadioButton rb = new android.widget.RadioButton(a);
        rb.setId(View.generateViewId()); rb.setText(label); rb.setTextColor(INK); rb.setTextSize(15); rb.setMinHeight(a.dp(48));
        group.addView(rb, new android.widget.RadioGroup.LayoutParams(-1, -2));
        return rb;
    }

    /** Counts come from parsing the bundled files, so the preview is exactly the data that will be created. */
    static void describeRevision(MainActivity a, TextView note, Catalog.Type type, Catalog.Revision revision) {
        String counts;
        try {
            ImportModel.Parsed[] data = Catalog.parse(a, revision);
            int check = 0;
            for (ImportModel.Parsed p : data) for (ImportModel.Row r : p.rows) if (!ImportModel.V_OK.equals(r.get("verify"))) check++;
            counts = "Parts list: " + data[0].rows.size() + " parts · connections: " + data[1].rows.size() + " · rows to verify: " + check;
        } catch (Exception e) { counts = "Cannot read revision files: " + e.getMessage(); }
        note.setText(revision.note + "\n" + counts + (type.synthetic ? "\nFictional training data only." : ""));
    }

    static void editCabinet(MainActivity a) {
        ContentValues c = a.db.one("cabinets", a.cabinet);
        LinearLayout f = a.form();
        EditText name = a.field(f, "Cabinet name", s(c, "name"), false, false);
        EditText serial = a.field(f, "Cabinet serial number (optional)", s(c, "serial"), false, false);
        EditText note = a.field(f, "Note", s(c, "note"), false, true);
        a.sheet(new AlertDialog.Builder(a).setTitle("Cabinet").setView(a.scroll(f)).setNegativeButton("Cancel", null).setPositiveButton("Save", (d, w) -> {
            if (str(name).isEmpty()) { a.toast("Enter a cabinet name"); return; }
            ContentValues cv = new ContentValues(); cv.put("name", str(name)); cv.put("serial", str(serial)); cv.put("note", str(note));
            a.db.update("cabinets", a.cabinet, cv); a.render();
        }));
    }
}
