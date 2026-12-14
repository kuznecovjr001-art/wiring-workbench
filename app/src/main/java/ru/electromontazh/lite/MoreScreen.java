package ru.electromontazh.lite;

import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static ru.electromontazh.lite.MainActivity.*;

/** "Ещё" tab: menu, settings, files, import, backups and automatic local copies. */
final class MoreScreen {
    private MoreScreen() {}

    // ================================================================ menu, files, import

    private static void exportFieldRecords(MainActivity a) {
        createFile(a, EXPORT_FIELD, "text/csv", PassportScreen.fileStem(a) + "-measurements-and-notes.csv");
    }

    static void options(MainActivity a, View anchor) {
        PopupMenu p = new PopupMenu(a, anchor);
        if (a.cabinet >= 0) {
            if (a.node >= 0 && engineering(a)) {
                p.getMenu().add("Node Data").setOnMenuItemClickListener(i -> { MontageScreen.editNode(a, a.db.one("assemblies", a.node)); return true; });
                p.getMenu().add("Add Set").setOnMenuItemClickListener(i -> { MontageScreen.editPart(a, null); return true; });
                p.getMenu().add("Add connection").setOnMenuItemClickListener(i -> { WiresScreen.editWire(a, null); return true; });
            }
            if (a.cabinet > 0) p.getMenu().add(FieldRecords.EXPORT_LABEL).setOnMenuItemClickListener(i -> {
                exportFieldRecords(a);
                return true;
            });
            p.getMenu().add("Cabinets").setOnMenuItemClickListener(i -> { a.cabinet = -1; a.node = -1; a.page = "home"; a.navigation.clear(); a.render(); return true; });
        }
        if (engineering(a)) p.getMenu().add("Engineering tools…").setOnMenuItemClickListener(i -> { engineer(a); return true; });
        p.getMenu().add("Application settings").setOnMenuItemClickListener(i -> { a.push("settings"); return true; });
        p.getMenu().add("Quick start").setOnMenuItemClickListener(i -> { a.push("help"); return true; });
        p.getMenu().add("About and license").setOnMenuItemClickListener(i -> { a.push("about"); return true; });
        p.show();
    }

    /** Engineering tools, kept out of the installer's flow (docs/process/UX_AUDIT_AND_IA_RU.md, D «Инженер»). */
    static void engineer(MainActivity a) {
        List<String> names = new ArrayList<>(); List<Runnable> actions = new ArrayList<>();
        if (a.cabinet >= 0) {
            names.add("Verification: connectors, fields and source conflicts"); actions.add(() -> a.push("engineering"));
            names.add("Cabinet data: imports, reports and backups"); actions.add(() -> a.openTab("more"));
            names.add("Edit device locations on the 2D layout"); actions.add(() -> { a.mapEdit = true; a.openTab("map"); });
            // the undo strip covers the fitter's last marks; the full journal is for reviewing a shift
            names.add("Installation log"); actions.add(() -> a.push("journal"));
        }
        // with a cabinet open, import and copies live in «Данные шкафа»; without one they are only here
        if (a.cabinet < 0) {
            names.add("Save a full backup"); actions.add(() -> backupToFile(a));
            names.add("Restore from file"); actions.add(() -> openFile(a, IMPORT_BACKUP));
            names.add("Automatic backups"); actions.add(() -> showAutoBackups(a));
        }
        // a type package adds a cabinet type to the catalog; cabinets and their marks are not touched
        names.add("Install cabinet type package (.cabinet.zip)"); actions.add(() -> openFile(a, MainActivity.IMPORT_TYPE));
        names.add("T-1000 USB diagnostics"); actions.add(() -> a.push("usb"));
        a.sheet(new AlertDialog.Builder(a).setTitle("Engineering tools")
                .setItems(names.toArray(new String[0]), (d, i) -> actions.get(i).run()).setNegativeButton("Close", null));
    }

    static void backupToFile(MainActivity a) {
        createFile(a, EXPORT_BACKUP, "application/zip", "electromontazh-backup-" + new SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(new Date()) + ".zip");
    }

    /** Full copy with photos as a streamed ZIP; says plainly when some evidence could not be included (QA-L03). */
    static void exportBackup(MainActivity a, Uri uri) throws Exception { backupSaved(a, writeBackup(a, uri)); }

    /** The file work of {@link #exportBackup}: no UI, runs off the main thread. */
    static Db.BackupResult writeBackup(MainActivity a, Uri uri) throws Exception {
        try (OutputStream out = a.getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new IllegalStateException("Could not create the file.");
            return a.db.writeBackup(out, a.photoDir());
        }
    }

    static void backupSaved(MainActivity a, Db.BackupResult r) {
        if (r.missing.isEmpty() && r.typeWarnings.isEmpty()) {
            a.toast("Full backup copy saved, photo: " + r.photos + ", type-suppliers: " + r.packages); return;
        }
        StringBuilder s = new StringBuilder();
        for (Map.Entry<String, String> e : r.missing.entrySet()) s.append("\n• Photo ").append(e.getKey()).append(" — ").append(e.getValue());
        for (String warning : r.typeWarnings) s.append("\n• ").append(warning);
        a.alert("Copy Incomplete", "All records saved, photo: " + r.photos + ", type-suppliers: " + r.packages
                + ". Not in (copy marked incomplete)):" + s);

    }

    /** A ZIP copy is described from its rows and restored as a stream after confirmation; an older JSON copy as before. */
    static void importBackup(MainActivity a,Uri uri) {
        a.background("Checking a copy of the data on the device…","Can't open a copy.",
                ()->RestoreReview.read(a,uri),(screen,preview)->preview.show(screen));
    }

    /** Every secondary function of the open cabinet in one place; each line performs a real action. */
    /**
     * «Данные шкафа» in the order of the work: the instance, data exchange, 3D packages, then the one destructive action.
     * Each group is one row; its variants open in a sheet. Documents, journal, help and settings are not repeated here:
     * they are the «Маркировка» tab and the ⋮ menu.
     */
    static void renderMore(MainActivity a) {
        a.title(a.content, "More");
        ContentValues c = a.db.one("cabinets", a.cabinet);
        a.caption(a.content, "Cabinet");
        a.item(a.content, R.drawable.ic_id, "Cabinet name and serial number", Catalog.label(a, c), () -> HomeScreen.editCabinet(a));
        List<TypePackage.Pkg> revisions = engineering(a) ? TypeStore.updates(a, a.db, a.cabinet) : java.util.Collections.emptyList();
        if (!revisions.isEmpty()) {
            List<String> names = new ArrayList<>(); List<Runnable> open = new ArrayList<>();
            for (TypePackage.Pkg p : revisions) { names.add("Revision " + p.revision + (p.revisionTitle.isEmpty() ? "" : " · " + p.revisionTitle)); open.add(() -> previewUpdate(a, p)); }
            a.item(a.content, R.drawable.ic_import, "Update Type Package", "Review source changes and the progress carried forward", () -> a.choose("Type package version", names, open));
        }
        a.caption(a.content, "Data exchange");
        String stem = PassportScreen.fileStem(a);
        a.item(a.content, R.drawable.ic_export, "Export reports", "Assembly, passport, parts, wiring and discrepancy reports", () -> a.choose("Export reports",
                java.util.Arrays.asList("Assembly summary · CSV", "Equipment passport · CSV", "Parts list · CSV", "Connections and marks · CSV", "Discrepancy report · JSON"),
                java.util.Arrays.asList(() -> createFile(a, EXPORT_PROGRESS, "text/csv", stem + "-assembly.csv"), () -> PassportScreen.exportPassportAction(a),
                        () -> createFile(a, EXPORT_PARTS, "text/csv", stem + "-parts.csv"), () -> createFile(a, EXPORT_WIRES, "text/csv", stem + "-connections.csv"),
                        () -> createFile(a, EXPORT_ERRORS, "application/json", stem + "-discrepancies.json"))));
        if (a.cabinet > 0) a.item(a.content, R.drawable.ic_export, FieldRecords.EXPORT_LABEL, "Measurements and observations CSV",
                () -> exportFieldRecords(a));
        a.item(a.content, R.drawable.ic_export, "Supervisor report", "Progress by stage, time and open notes · JSON",
                () -> createFile(a, EXPORT_REPORT, "application/json", stem + "-supervisor-report-" + new SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(new Date()) + ".json"));
        if (MasterLink.available(a)) { // only the shop floor's network build (-PlanExchange)
            String master = MasterLink.address(a);
            a.item(a.content, R.drawable.ic_export, "Send report to the network master", master.isEmpty() ? "No address for master program - engineer is entering" : "as at " + master, () -> sendReport(a));
            if (engineering(a)) a.item(a.content, R.drawable.ic_settings, "Address of Master Program", master.isEmpty() ? "not specified" : master, () -> editMasterAddress(a));
        }
        List<String> imports = new ArrayList<>(java.util.Arrays.asList("Parts, wiring and passport · CSV"));
        List<Runnable> importActions = new ArrayList<>(java.util.Arrays.<Runnable>asList(() -> importMenu(a)));
        a.item(a.content, R.drawable.ic_import, "Data imports", "Review table changes before applying them", () -> a.choose("Data imports", imports, importActions));
        a.item(a.content, R.drawable.ic_backup, "Backups", "Save, restore and manage local backups", () -> a.choose("Backups",
                java.util.Arrays.asList("Save a full backup", "Restore from file", "Automatic backups"),
                java.util.Arrays.asList(() -> backupToFile(a), () -> openFile(a, IMPORT_BACKUP), () -> showAutoBackups(a))));
        a.label(a.content, "Files are stored through system selection of location. Nothing is sent automatically.");
        a.caption(a.content, "3D models");
        String cabinet3d = CabinetModelRepository.packageVersion(a);
        boolean modelAvailable=CabinetModelRepository.available(a);
        if (modelAvailable) a.btn(a.content,cabinet3d==null ? "Show integrated model" : "Open 3D cabinet model",
                ()->CabinetScreen.open(a),true);
        List<String> whole = new ArrayList<>(java.util.Collections.singletonList("Import cabinet 3D package (.zip)…"));
        List<Runnable> wholeActions = new ArrayList<>(java.util.Collections.<Runnable>singletonList(() -> openFile(a, MainActivity.IMPORT_CABINET_3D)));
        if (cabinet3d != null) { whole.add("Remove 3D bag of cabinet"); wholeActions.add(() -> a.confirm("Remove 3D bag of cabinet?", "The control cabinet model will be removed from the device. The cabinet and the 3D unit of the.", "Remove",
                () -> { UdxScreen.release(a); CabinetModelRepository.removePackage(a); a.render(); })); }
        String modelDescription=cabinet3d!=null
                ? (modelAvailable ? "Package installed "+cabinet3d+" · details not verified" : "Check the compatibility of the package")
                : modelAvailable ? "The model is attached to the application. The package is unpacked at the first opening."
                : "There's no appropriate package for this cabinet.";
        a.item(a.content,R.drawable.ic_tab_map,"3D cabinet model (test))",modelDescription,
                ()->a.choose("Cabinet 3D model",whole,wholeActions));
        String version = UdxModelRepository.packageVersion(a);
        List<String> udx = new ArrayList<>(java.util.Collections.singletonList("Import connector 3D package (.zip)…"));
        List<Runnable> udxActions = new ArrayList<>(java.util.Collections.<Runnable>singletonList(() -> openFile(a, MainActivity.IMPORT_3D)));
        if (version != null) { udx.add("Remove 3D package"); udxActions.add(() -> a.confirm("Remove 3D package?", "The 3D Model tab will return to the files of this assembly or show \"Model is in preparation.\" The cabinet data remain unchanged.", "Remove",
                () -> { UdxScreen.release(a); UdxModelRepository.removePackage(a); a.render(); })); }
        a.item(a.content, R.drawable.ic_tab_map, "3D models of separations .", version == null ? "Offline pack not installed: C1 factory models are transferred by the owner"
                : "Offline pack, version installed " + version, () -> a.choose("3D models .", udx, udxActions));
        a.space(a.content, 16);
        Button delete = a.button("Remove cabinet", () -> a.confirm("Remove entire cabinet?", "All its positions, connections, marks, factory numbers and printing tasks will be removed.", "Remove", () -> {
            if (!autoBackup(a, "before-delete", true)) return;
            a.db.deleteCabinet(a.cabinet); a.cabinet = -1; a.node = -1; a.page = "home"; a.navigation.clear(); a.render();
        }), false);
        delete.setTextColor(BAD); delete.setBackground(a.outlined(BAD_BG, Theme.BAD_LINE, 14));
        a.content.addView(delete, a.lp());
    }

    /** Copyright and terms once on first launch; always available in "О программе и права". */
    static void showNotice(MainActivity a) {
        a.sheet(new AlertDialog.Builder(a).setTitle("Electromontazh").setMessage(Info.notice()).setCancelable(false)
                .setPositiveButton("OK", (d, w) -> Theme.prefs(a).edit().putBoolean("noticeShown", true).apply()));
    }

    // Quick modes, shared by the header buttons and the settings screen.
    static boolean keepScreen(MainActivity a) { return Theme.prefs(a).getBoolean("keepScreenOn", false); }
    static boolean gloves(MainActivity a) { return Theme.prefs(a).getBoolean("large", false); }
    /** Off by default: the fitter sees assembly, wiring, 3D and marking; checks, imports and schemes need this switch. */
    /** The report over the network to the PC program's receiver; the same file as «Отчёт мастеру». */
    static void sendReport(MainActivity a) {
        String master = MasterLink.address(a);
        if (master.isEmpty()) { a.alert("Report to the network master", "No address specified for the master program. The engineer is using it: \"Another."); return; }
        long cabinet = a.cabinet;
        a.background("Sending the report to the master…", "Report not sent", () -> MasterLink.send(master, MasterReport.json(a, a.db, cabinet)), (screen, r) -> screen.toast("Report accepted by Master's Program"));
    }

    static void editMasterAddress(MainActivity a) {
        LinearLayout f = a.form();
        EditText address = a.field(f, "The address of the master &apos; s PC (e.g. 10. 0.0.5 or 10. 0.0.5:8765)", MasterLink.address(a), false, false);
        a.sheet(new AlertDialog.Builder(a).setTitle("Address of Master Program").setView(a.scroll(f)).setNegativeButton("Cancel", null).setPositiveButton("Save", (d, w) -> {
            String typed = address.getText().toString().trim(), url = MasterLink.normalize(typed);
            if (!typed.isEmpty() && url == null) { a.toast("Need a view address 10. 0.0.5:8765"); return; }
            Theme.prefs(a).edit().putString(MasterLink.PREF, url == null ? "" : url).apply(); a.render();
        }));
    }

    static boolean engineering(android.content.Context a) { return Theme.prefs(a).getBoolean("engineering", false); }
    /** FLAG_KEEP_SCREEN_ON only for this window: Android's own lock settings are never touched. */
    static void toggleKeepScreen(MainActivity a) {
        boolean keep = !keepScreen(a);
        Theme.prefs(a).edit().putBoolean("keepScreenOn", keep).apply();
        if (keep) a.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else a.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        a.toast(keep ? "The screen stays on while the app is open." : "The screen times out normally.");
        a.render();
    }
    static void toggleGloves(MainActivity a) { Theme.prefs(a).edit().putBoolean("large", !gloves(a)).apply(); a.recreate(); }
    static final String[][] THEMES = {{Theme.MODE_SYSTEM, "system"}, {Theme.MODE_LIGHT, "light"}, {Theme.MODE_DARK, "dark"}};
    static String themeName(MainActivity a) { for (String[] t : THEMES) if (t[0].equals(Theme.mode(a))) return t[1]; return THEMES[0][1]; }
    /** One tap: system -> light -> dark -> system. */
    static void cycleTheme(MainActivity a) {
        int i = 0; while (i < THEMES.length && !THEMES[i][0].equals(Theme.mode(a))) i++;
        Theme.prefs(a).edit().putString("theme", THEMES[(i + 1) % THEMES.length][0]).apply();
        a.recreate();
    }

    /** Theme, keep-screen-on and large mode. Theme and size need the activity rebuilt, state is saved. */
    static void renderPreferences(MainActivity a) {
        a.caption(a.content, "Fitting and comfort");
        LinearLayout c = a.card(a.content);
        a.label(c, "Theme");
        String mode = Theme.mode(a);
        c.addView(a.chips(new String[][]{{Theme.MODE_SYSTEM, "Like in the system"}, {Theme.MODE_LIGHT, "Light"}, {Theme.MODE_DARK, "Dark"}}, mode,
                k -> { Theme.prefs(a).edit().putString("theme", k).apply(); a.recreate(); }));
        a.space(c, 8);
        c.addView(a.toggle("The screen won't go out while it's running.", keepScreen(a), () -> toggleKeepScreen(a)), a.lp());
        a.space(c, 6);
        c.addView(a.toggle("Large mode (gloves))", gloves(a), () -> toggleGloves(a)), a.lp());
        a.label(c, "Large mode increases text and buttons on all screens.");
        a.space(c, 6);
        c.addView(a.toggle("Engineering mode", engineering(a), () -> { Theme.prefs(a).edit().putBoolean("engineering", !engineering(a)).apply(); a.render(); }), a.lp());
        a.label(c, "Open verification, process routes, diagrams, imports and backups.");
    }

    static final String PARTEX_LINKS = "T-800 and T-1000 drivers for Windows: https://promark.partex.us/Download\n"
            + "Partex downloads: https://www.partex.us/support/download/cid%2C00u\n"
            + "Promark Creator for Windows: https://promark.partex.us/Download\n"
            + "Promark Creator tutorials: https://promark.partex.us/Tutorial";

    /** Catalog, formats, printer facts and app facts; reachable with or without an open cabinet. */
    static void renderSettings(MainActivity a) {
        a.title(a.content, "Reference and help");
        renderPreferences(a);
        LinearLayout docs = a.card(a.content);
        a.btn(docs, "Quick start", () -> a.push("help"), false);
        a.btn(docs, "About and license", () -> a.push("about"), false);
        if (engineering(a)) {
            a.caption(a.content, "Model Catalogue");
            for (Catalog.Type t : Catalog.types(a)) {
                LinearLayout c = a.card(a.content);
                c.addView(a.text(t.designation, 17, INK, true));
                a.label(c, t.name);
                if (t.synthetic) { LinearLayout r = a.row(); r.addView(a.badge("Synthetic data", WARN, WARN_BG)); c.addView(r); }
                for (Catalog.Revision r : t.revisions) {
                    a.space(c, 6);
                    c.addView(a.text(r.title + (r.byDefault ? " · default" : ""), 14, INK, true));
                    a.label(c, r.note);
                    if (r.pkg != null) a.label(c, "Package " + r.pkg.fileName + " · SHA-256 " + r.pkg.sha256.substring(0, 12) + "…");
                }
            }
            a.label(a.content, "The versions are unchangeable: a new copy receives a copy of the selected version. The cabinet from the type package is transferred to another version of its type: \"An update of the type package\" — the marks are moved in strings, the contact is removed, the list is shown before the record is recorded.");
            a.caption(a.content, "Formats CSV");
            LinearLayout csv = a.card(a.content);
            a.label(csv, CSV_HELP);
            a.caption(a.content, "Ever since the first time,");
            LinearLayout printer = a.card(a.content);
            a.label(printer, "Select wire ends, choose sleeve stock and preview the job before printing or exporting CSV.");
            a.label(printer, "Diagnostic queries: " + T1000Protocol.documented());
            TextView links = a.text(PARTEX_LINKS, 13, ACCENT, false);
            links.setAutoLinkMask(android.text.util.Linkify.WEB_URLS); links.setLinkTextColor(ACCENT); links.setTextIsSelectable(true);
            printer.addView(links);
            a.btn(printer, "USB diagnostics", () -> a.push("usb"), false);
        }
        a.caption(a.content, "Annex");
        LinearLayout about = a.card(a.content);
        String version = "";
        try { version = a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionName; } catch (android.content.pm.PackageManager.NameNotFoundException ignored) { }
        a.label(about, "Electromontazh " + version + " · database schema " + Db.VERSION + " · works without network and accounts.");
        a.label(about, Info.COPYRIGHT + " · Apache License 2.0");
        a.label(about, "Marks mean the installation performed, not the electrical inspection or acceptance check of the TCI.");
    }

    /** Stage-by-stage montage summary for the owner's records (no QC or acceptance fields). */
    static String progressCsv(MainActivity a) {
        StringBuilder out = new StringBuilder(BOM);
        ContentValues c = a.db.one("cabinets", a.cabinet);
        out.append(Csv.row("Product", s(c, "name"), "Serial number", s(c, "serial"), "Revision", Catalog.label(a, c)));
        out.append(Csv.row("STEP/ knot", "Complete", "Total", "Assembly progress", "Remaining"));
        a.db.beginWorkSnapshot(a.cabinet);
        try {
            CabinetProfile prof = CabinetWork.route(a.db, a.cabinet);
            if (prof != null) {
                for (int i = 1; i <= prof.stages.size(); i++) {
                    CabinetWork.Progress p = CabinetWork.progress(a.db, a.cabinet, i);
                    out.append(Csv.row(DeskScreen.stageTitle(a, i), "" + p.done(), "" + p.total(), p.percentText(), p.label()));
                }
            } else for (ContentValues n : a.db.nodes(a.cabinet, -1)) {
                CabinetWork.Progress p = CabinetWork.nodeProgress(a.db, a.cabinet, n);
                out.append(Csv.row(s(n, "name"), "" + p.done(), "" + p.total(), p.percentText(), p.label()));
            }
            CabinetWork.Progress all = CabinetWork.cabinetProgress(a.db, a.cabinet);
            out.append(Csv.row("Full cabinet", "" + all.done(), "" + all.total(), all.percentText(), all.label()));
        } finally { a.db.endWorkSnapshot(); }
        out.append(Csv.row("Note", "Percentage of installation operations noted; not electrical or non-admission inspection of TCI."));
        return out.toString();
    }

    static final String CSV_HELP = "Use UTF-8 or Windows-1251. Start with a header row and a comma, semicolon or tab separator.\n\n"
            + "Parts: assembly; position; designation; name; unit; required; passport; source_ref.\n\n"
            + "Wiring: core; cable; from_device; from_pin; to_device; to_pin; section; length; source_ref.\n\n"
            + "Passport: no; designation; name; unit; qty; serial; positions; source_ref. Use serial=1 when a serial number is required.\n\n"
            + "Review new and changed rows before applying the import. Keep row identifiers stable when you revise a table.";


    static void importMenu(MainActivity a) {
        String[] items = {"Parts list" + (a.node >= 0 ? " — in knot " + s(a.db.one("assemblies", a.node), "name") + ", if not specified" : ""), "Wiring table", "Passport items"};
        a.sheet(new AlertDialog.Builder(a).setTitle("Import CSV").setItems(items, (d, w) -> openFile(a, w == 0 ? REQ_PARTS : w == 1 ? REQ_WIRES : REQ_PASSPORT))
                .setNegativeButton("Cancel", null));
    }

    /** Photo for a verification record: picked by the system, copied into the app, never sent anywhere. */
    static void openImage(MainActivity a) {
        if (!PhotoAttachment.prepare(a)) return;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT); intent.addCategory(Intent.CATEGORY_OPENABLE); intent.setType("image/*");
        try { a.startActivityForResult(intent, MainActivity.IMPORT_PHOTO); } catch (Exception e) {
            PhotoAttachment.clear(a);
            a.alert("No photo selection application", "" + e.getMessage());
        }
    }

    static void openFile(MainActivity a, int req) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT); intent.addCategory(Intent.CATEGORY_OPENABLE); intent.setType("*/*");
        try { a.startActivityForResult(intent, req); } catch (Exception e) { a.alert("No application to select files", "" + e.getMessage()); }
    }
    static void createFile(MainActivity a, int req, String mime, String name) {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT); intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(mime); intent.putExtra(Intent.EXTRA_TITLE, name);
        try {
            a.exports.start(req,a.cabinet,a.printJob,
                    req==MainActivity.EXPORT_PRINT?PrintGuard.digest(a.db,a.printJob):null);
        } catch (RuntimeException e) {
            a.alert("Job not ready","Open the queue and check the markers again.");
            return;
        }
        try { a.startActivityForResult(intent, req); } catch (Exception e) { a.exports.take(req); a.alert("No file save provider is available.", "" + e.getMessage()); }
    }
    static byte[] read(MainActivity a, Uri uri) throws Exception { return read(a, uri, 30L << 20); }
    static byte[] read(MainActivity a, Uri uri, long max) throws Exception {
        try (InputStream in = a.getContentResolver().openInputStream(uri); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (in == null) throw new IllegalStateException("Could not open the file.");
            byte[] buf = new byte[8192]; int n; long total = 0;
            while ((n = in.read(buf)) != -1) { total += n; if (total > max) throw new IllegalStateException("File More " + (max >> 20) + " MB"); out.write(buf, 0, n); }
            return out.toByteArray();
        }
    }
    static void write(MainActivity a, Uri uri, String data) throws Exception {
        try (OutputStream out = a.getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new IllegalStateException("Could not create the file.");
            out.write(data.getBytes(StandardCharsets.UTF_8)); out.flush();
        }
    }
    static String fileName(MainActivity a, Uri uri) {
        try (Cursor c = a.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) {}
        String last = uri.getLastPathSegment();
        return last == null ? "import.csv" : last;
    }



    /** Type package: checked in full and shown first; installing writes only the package file, no cabinet changes. */
    static void previewType(MainActivity a, byte[] zip, String file) {
        TypePackage.Pkg p;
        try { p = TypePackage.read(zip, file); }
        catch (java.io.IOException e) { a.alert("Type not accepted", "Nothing's changed.\n" + e.getMessage()); return; }
        AlertDialog.Builder b = new AlertDialog.Builder(a).setTitle("Type package " + p.type + " · verification").setMessage(TypeStore.report(p)).setNegativeButton("Close", null);
        if (p.ok()) b.setPositiveButton("Set", (x, y) -> {
            try { TypeStore.install(a, zip, file); a.toast("Type " + p.type + " · revision " + p.revision + " established"); a.render(); }
            catch (java.io.IOException e) { a.alert("Type not installed", "Nothing's changed.\n" + e.getMessage()); }
        });
        a.sheet(b);
    }

    /** Another revision of the cabinet's own package: the dry run by tags first, then one transaction after a backup. */
    static void previewUpdate(MainActivity a, TypePackage.Pkg p) {
        TypeStore.Update u = TypeStore.plan(a, a.db, a.cabinet, p);
        AlertDialog.Builder b = new AlertDialog.Builder(a).setTitle("Revision " + p.revision + " · verification").setMessage(TypeStore.report(u)).setNegativeButton("Close", null);
        if (u.ok()) b.setPositiveButton("Apply", (x, y) -> {
            try {
                if (!autoBackup(a, "before-revision", true)) return;
                TypeStore.apply(a.db, a.cabinet, u);
                a.toast("The cabinet is on the version " + p.revision + (u.resets > 0 ? " · denoted: " + u.resets : ""));
                a.render();
            } catch (Exception e) { a.alert("Version not updated", "Data not changed.\n" + e.getMessage()); }
        });
        a.sheet(b);
    }

    /** Validates the whole file, shows the dry run and only then writes in one transaction. */
    static void readImport(MainActivity a, int request, Uri uri) {
        if (a.cabinet < 0) { a.alert("Imports", "Open the cabinet first."); return; }
        long cabinet = a.cabinet, node = a.node;
        a.background("Checking the file…", "Import not implemented", () -> {
            byte[] raw = read(a, uri);
            return new ImportPreview(a.db, cabinet, node, request, fileName(a, uri), Csv.decode(raw), Csv.legacy(raw));
        }, MoreScreen::showImport);
    }

    static void previewImport(MainActivity a, int request, String file, String text) {
        if (a.cabinet < 0) { a.alert("Imports", "Open the cabinet first."); return; }
        showImport(a, new ImportPreview(a.db, a.cabinet, a.node, request, file, text, false));
    }

    private static void showImport(MainActivity a, ImportPreview preview) {
        String file = preview.file;
        boolean legacy = preview.legacy;
        ImportModel.Plan plan = preview.plan;
        ImportModel.Parsed parsed = plan.parsed;
        if (!parsed.ok()) {
            StringBuilder b = new StringBuilder("File Not Imported, Data Not Changed. Error: " + parsed.errorCount + "\n\n");
            for (String e : parsed.errors) b.append("• ").append(e).append('\n');
            if (parsed.errorCount > parsed.errors.size()) b.append("and then ").append(parsed.errorCount - parsed.errors.size());
            a.alert("Errors in " + file, b.toString());
            return;
        }
        StringBuilder b = new StringBuilder();
        if (legacy) b.append("File not in U-08-8, read asinfo-1251. Check the Russian letters in the modifications below: if they are replaced by \"paints\", press \"Cancel\" and save the file in U-08-8.\n\n");
        b.append("File records: ").append(parsed.rows.size()).append('\n');
        b.append("New: ").append(plan.added.size()).append('\n');
        b.append("No change: ").append(plan.unchanged.size()).append('\n');
        b.append("Changed in file: ").append(plan.changed.size()).append('\n');
        if (ImportModel.WIRES.equals(parsed.type))
            b.append("CSV updates the connections. The installation marks are not transcribed from the report. Use a full copy to transfer.\n");
        if (!plan.conflicts.isEmpty()) b.append("Conflict of lines (not applicable)): ").append(plan.conflicts.size()).append('\n');
        if (!plan.missing.isEmpty()) b.append("It's in the app, not in the file: ").append(plan.missing.size()).append(" (will remain unchanged)\n");
        if (!plan.notes.isEmpty()) { b.append("\nChanges:\n"); for (String n : plan.notes) b.append("• ").append(n).append('\n'); }
        if (!parsed.warnings.isEmpty()) {
            b.append("\nWarnings (").append(parsed.warningCount).append("):\n");
            for (String w : parsed.warnings) b.append("• ").append(w).append('\n');
        }
        b.append("\nNew records will be granted status «").append(ImportModel.verifyLabel(parsed.rows.isEmpty() ? "check" : parsed.rows.get(0).get("verify")))
                .append("», check the data against the reference document before mounting.");
        if (plan.added.isEmpty() && plan.changed.isEmpty()) { a.alert((plan.conflicts.isEmpty() ? "Nothing to import: " : "Imports stopped, string conflicts: ") + file, b.toString()); return; }
        AlertDialog.Builder bld = new AlertDialog.Builder(a).setTitle("File Check: " + file).setMessage(b.toString()).setNegativeButton("Cancel", null);
        if (!plan.added.isEmpty()) bld.setPositiveButton("Add new (" + plan.added.size() + ")", (d, w) -> applyImport(a, preview, false));
        if (!plan.changed.isEmpty()) bld.setNeutralButton("Add and update Changed", (d, w) -> applyImport(a, preview, true));
        a.sheet(bld);
    }

    private static void applyImport(MainActivity a, ImportPreview preview, boolean update) {
        if (a.cabinet != preview.cabinet) { a.alert("Imports", "Another cabinet is open. Repeat import."); return; }
        ImportModel.Plan plan = preview.plan;
        a.background("I keep the autocopy and the changes…", "Import not implemented", () -> {
            try { writeAutoBackup(a, "before-import", true); }
            catch (Exception e) { throw new IllegalStateException("Could not create autocopy. Data not changed. " + e.getMessage()); }
            return a.db.applyPreview(preview, update);
        }, (screen, o) -> {
            screen.alert("Imports completed", "Added: " + o.added + "\nUpdated: " + o.updated + "\nNo change: " + o.unchanged
                    + (o.resetMarks > 0 ? "\nDemarked due to change of contact: " + o.resetMarks : "")
                    + (o.provenance > 0 ? "\nOnly source modified (marks retained)): " + o.provenance : "")
                    + (!plan.conflicts.isEmpty() ? "\nNo conflicts of lines applied: " + plan.conflicts.size() : "")
                    + (!update && !plan.changed.isEmpty() ? "\nChanged lines intact: " + plan.changed.size() : ""));
            screen.render();
        });
    }

    static void confirmRestore(MainActivity a, String json, String file) {
        try { Db.requireStandalone(json); }
        catch (Exception e) { a.alert("I need a full copy.", e.getMessage()); return; }
        confirmRestore(a, json, file, () -> a.db.restoreJsonWithTypes(json, a.photoDir()));
    }

    /** {@code restore} reports missing journal photos and type dependencies separately (QA-L06, N3). */
    static void confirmRestore(MainActivity a, String json, String file, java.util.concurrent.Callable<Db.RestoreResult> restore) {
        try {
            String notice=RestoreReview.message(a.db,Db.checkBackup(json));
            a.confirm("Reset «"+file+"»?",notice,"Re-establish",()->restoreConfirmed(a,restore));
        } catch (Exception e) { a.alert("It's not a backup copy.",""+e.getMessage()); }
    }

    static void restoreConfirmed(MainActivity a,java.util.concurrent.Callable<Db.RestoreResult> restore) {
        a.background("Rebuilding base…", () -> {
                try { writeAutoBackup(a, "before-restore", true); }
                catch (Exception e) { throw new IllegalStateException("Autocopies not created - recovery stopped, data not changed.\n" + (e.getMessage() == null ? e : e.getMessage())); }
                return restore.call();
            }, (screen, missing) -> {
                screen.resetForCabinet(-1); screen.page = "home"; screen.render();
                if (missing.missingPhotos.isEmpty() && missing.missingTypes.isEmpty()) screen.toast("Base restored");
                else screen.alert("Recovery incomplete", "Re-established: No photo or type dependence; routes/documents may not be accessible:\n"
                        + String.join("\n", missing.missingTypes) + (missing.missingPhotos.isEmpty() ? "" : "\nPhoto:\n" + String.join("\n", missing.missingPhotos)));
            });
    }

    // ================================================================ automatic local copies

    static File autoDir(MainActivity a) { return AutomaticCopies.directory(a); }

    /** Internal copies on the device: periodically and before every risky operation; last 15 kept. */
    /**
     * Automatic JSON copy. Written to a temporary file and renamed, so a cut copy never counts as the newest one.
     * A forced copy (before a destructive step) that fails tells the fitter and returns false: the caller stops.
     */
    static boolean autoBackup(MainActivity a, String reason, boolean force) {
        try { writeAutoBackup(a, reason, force); return true; }
        catch (Exception e) {
            // the periodic copy never blocks the work; a copy before a destructive step does
            if (force) a.alert("Autocopies not created", "Stopped, data not changed.\n" + (e.getMessage() == null ? e.toString() : e.getMessage()));
            return !force;
        }
    }

    /** The file work of {@link #autoBackup}, without UI: callable off the main thread; one copy at a time. */
    static void writeAutoBackup(MainActivity a, String reason, boolean force) throws Exception {
        AutomaticCopies.write(a,reason,force,AUTO_BACKUP_INTERVAL);
    }

    static void showAutoBackups(MainActivity a) {
        File[] files = autoDir(a).listFiles((d, n) -> n.endsWith(".json"));
        if (files == null || files.length == 0) { a.alert("Autocopies", "No autocopies are available, they are created every 6 hours and before import, rehabilitation and disposal."); return; }
        Arrays.sort(files,AutomaticCopies::newestFirst);
        Map<String, File> map = new LinkedHashMap<>();
        for (File f : files) map.put(f.getName().replace(".json", "") + " · " + (f.length() / 1024 + 1) + " KB", f);
        String[] names = map.keySet().toArray(new String[0]);
        a.sheet(new AlertDialog.Builder(a).setTitle("Autocopies (news above))").setItems(names, (d, w) -> {
            importBackup(a,Uri.fromFile(map.get(names[w])));
        }).setNegativeButton("Close", null));
    }
}
