package ru.electromontazh.lite;

import static ru.electromontazh.lite.MainActivity.EXPORT_DOC_DOCX;
import static ru.electromontazh.lite.MainActivity.EXPORT_DOC_PDF;

import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import android.print.PrintManager;
import android.widget.ImageView;
import android.widget.LinearLayout;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** «Документы»: catalog of forms -> parameters (scope, paper, check, page preview) -> Android print / PDF / Word (section 12 of the master task). */
final class DocsScreen {
    private DocsScreen() { }

    /** Page of the chosen form's parameters; the catalog itself is "docs". */
    static final String FORM = "docForm";

    /** Why and when to print each form, in the order of {@link Docs#FORMS} (docs/process/UX_AUDIT_AND_IA_RU.md, E). */
    static final String[] PURPOSE = {
            "Contacts and wires of one break or instrument — at the break-off cabinet",
            "Contacts, wires, contact points and mounting status — for the operation of the control and cabinet",
            "Composition of subassemblies and installation status — for board assembly",
            "Plant No., passport entries, serial numbers - at the end of assembly, draft is allowed",
            "Passport data for one entry — when filling in the passport",
            "Subassembly and compound readiness before delivery of cabinet",
            "A5 short card: checklist and connections - to work outside the cabinet",
            "All cabinet specification and installation status for complete check",
            "Operations, transitions, equipment and TA control for technologist and workplace",
            "Lists of items marked in the \"Construction of the cabinet\" or \"Electromontage\": model, composition, connections",
            "Who, what and when: marks and cancellations, comments, corrections, acceptance check for master and TCI"};

    static String purpose(String form) {
        for (int i = 0; i < Docs.FORMS.length; i++) if (Docs.FORMS[i][0].equals(form)) return PURPOSE[i];
        return "";
    }

    /** Opens the parameters of a form; Back from them returns to the catalog. */
    static void open(MainActivity a, String form, String scope) {
        a.docForm = form; a.docScope = scope; a.docPage = 0;
        if (isObject(scope)) a.docObject = scope;
        if (!"docs".equals(a.page)) a.push("docs");
        a.push(FORM);
    }

    static boolean isObject(String scope) { return scope != null && !scope.isEmpty() && !scope.contains(":"); }

    /** Forms that print one object: the connector sheet, the connection table of the object, the shop card. */
    static boolean objectForm(String form) { return "object".equals(Docs.form(form)[4]) || "FORM-02".equals(form); }

    /** Scope after switching to another form: the chosen connector stays chosen wherever a form can print it. */
    static String scopeFor(MainActivity a, String form) {
        if (objectForm(form)) return isObject(a.docScope) ? a.docScope : a.docObject;
        if ("selection".equals(Docs.form(form)[4])) return Docs.SELECTION + String.join("\n", picked(a));
        return !isObject(a.docScope) && Docs.form(a.docForm)[4].equals(Docs.form(form)[4]) ? a.docScope : "";
    }

    static Docs.Request request(MainActivity a) {
        Docs.Request r = new Docs.Request();
        r.form = a.docForm; r.scope = a.docScope == null ? "" : a.docScope;
        SharedPreferences p = Theme.prefs(a);
        r.paper = p.getString("doc." + r.form + ".paper", "");
        if (p.contains("doc." + r.form + ".land")) r.landscape = p.getBoolean("doc." + r.form + ".land", false);
        r.signatures = p.getBoolean("doc.signatures", true);
        r.sources = p.getBoolean("doc.sources", false);
        r.context = a;
        return r;
    }

    /** Catalog: one line per form — what it is for and when to print it. */
    static void render(MainActivity a) {
        PrintScreen.sectionSwitch(a, "docs");
        a.title(a.content, "Documents");
        a.label(a.content, "Document is built from data from this cabinet; no samples or demo lines are available.");
        // the route card of the tech process is the technologist's form: shown in the engineering mode only
        for (String[] x : Docs.FORMS) if (!"FORM-09".equals(x[0]) || MoreScreen.engineering(a)) a.item(a.content, x[1], purpose(x[0]), () -> open(a, x[0], scopeFor(a, x[0])));
        a.space(a.content, 8);
        List<ContentValues> log = a.db.rows("document_exports", "cabinet_id=?", new String[]{"" + a.cabinet}, "id DESC", "20");
        if (!log.isEmpty()) a.btn(a.content, "Open a document log", () -> showLog(a, log), false);
    }

    static void showLog(MainActivity a, List<ContentValues> log) {
        SimpleDateFormat t = new SimpleDateFormat("dd.MM HH:mm", Locale.ROOT);
        StringBuilder b = new StringBuilder();
        for (ContentValues e : log)
            b.append(t.format(new Date(e.getAsLong("at")))).append(" · ").append(Db.s(e, "form")).append(" · ").append(Db.s(e, "format").toUpperCase(Locale.ROOT))
                    .append(" · ").append(Db.s(e, "paper")).append(" · ").append(e.getAsInteger("pages")).append(" page.\n");
        a.alert("Document log", b.toString().trim());
    }

    /** Parameters of the chosen form: scope, paper, orientation, check and preview; one main action. */
    static void renderForm(MainActivity a) {
        PrintScreen.sectionSwitch(a, "docs");
        Docs.Request r = request(a);
        String[] f = Docs.form(r.form);
        a.title(a.content, f[1]);
        a.label(a.content, purpose(r.form));

        a.caption(a.content, "Area");
        LinearLayout scope = a.card(a.content);
        a.label(scope, scopeText(a, f[4], r.scope));
        if ("selection".equals(f[4])) a.label(scope, "Check the objects with flags in the \"Steak of the Control\" or \"Disconnect\"».");
        else if (!"cabinet".equals(f[4]) || "FORM-02".equals(r.form)) a.btn(scope, "Select a field…", () -> pickScope(a, f[4]), false);

        a.caption(a.content, "Paper and orientation");
        LinearLayout paper = a.card(a.content);
        SharedPreferences p = Theme.prefs(a);
        paper.addView(a.chips(new String[][]{{"A3", "A3"}, {"A4", "A4"}, {"A5", "A5"}}, r.paper(), k -> { p.edit().putString("doc." + r.form + ".paper", k).apply(); a.docPage = 0; a.render(); }));
        a.space(paper, 6);
        paper.addView(a.chips(new String[][]{{"P", "Book"}, {"L", "Album"}}, r.landscape() ? "L" : "P", k -> { p.edit().putBoolean("doc." + r.form + ".land", "L".equals(k)).apply(); a.docPage = 0; a.render(); }));
        a.space(paper, 6);
        paper.addView(a.toggle("Signatures and monitoring", r.signatures, () -> { p.edit().putBoolean("doc.signatures", !r.signatures).apply(); a.render(); }));
        a.space(paper, 4);
        paper.addView(a.toggle("Column \"Source»", r.sources, () -> { p.edit().putBoolean("doc.sources", !r.sources).apply(); a.render(); }));
        a.label(paper, "The settings are remembered for each form.");

        Docs.Doc d = Docs.build(a.db, a.cabinet, r);
        int pages = DocPdf.pages(d);
        a.docShown = d.checksum;
        a.caption(a.content, "Print Check");
        LinearLayout check = a.card(a.content);
        a.label(check, "Pages: " + pages + " · " + d.paper + (d.landscape ? " album" : " bookshop") + " · " + d.status);
        if (d.warnings.isEmpty()) a.label(check, "No comments.");
        for (String w : d.warnings) check.addView(a.text("⚠ " + w, 13, MainActivity.WARN, false));
        a.btn(check, "Form Document", () -> output(a), true);
        a.label(check, "Next choose: Print through the system dialog & / / / / / / / / / / (print: / / / / / / or/or/or/or/or/or/or/or/or/or/or/or/or/or/or/or/or/or/or/or/or/or/or/or/or/or/or/or/or/or/or/or/or/or/or/or/or/or/or/or/or.");

        a.caption(a.content, "Preview");
        LinearLayout prev = a.card(a.content);
        int from = Math.max(0, Math.min(a.docPage, pages - 1)), to = Math.min(pages, from + 2);
        LinearLayout nav = a.row();
        a.rowButton(nav, "‹ Back", () -> { a.docPage = Math.max(0, from - 2); a.render(); }, false);
        nav.addView(a.text("page. " + (from + 1) + (to > from + 1 ? "–" + to : "") + " of " + pages, 13, MainActivity.SUB, true));
        a.rowButton(nav, "Forward", () -> { if (to < pages) { a.docPage = to; a.render(); } }, false);
        prev.addView(nav);
        preview(a, prev, d, from, to);
    }

    /** Print, PDF and Word are secondary: chosen after the main action. */
    static void output(MainActivity a) {
        String[] keys = {"print", "pdf", "docx"};
        a.sheet(new AlertDialog.Builder(a).setTitle("Form Document")
                .setItems(new String[]{"Send to Print", "Save P199", "Save"}, (dlg, i) -> export(a, keys[i]))
                .setNegativeButton("Cancel", null));
    }

    static String scopeText(MainActivity a, String kind, String scope) {
        if ("item".equals(kind)) {
            ContentValues it = scope.startsWith("pi:") ? a.db.one("passport_items", Long.parseLong(scope.substring(3))) : null;
            return it == null ? "First passport position (pick another)" : "Position: " + Db.s(it, "designation") + " · " + Db.s(it, "name");
        }
        if ("assembly".equals(kind)) {
            ContentValues as = scope.startsWith("as:") ? a.db.one("assemblies", Long.parseLong(scope.substring(3))) : null;
            return as == null ? "All assembly of the cabinet" : "Assembly: " + Db.s(as, "name");
        }
        if ("selection".equals(kind)) return scope.length() <= Docs.SELECTION.length() ? "Nothing is chosen." : "Selected: " + scope.substring(Docs.SELECTION.length()).replace("\n", ", ");
        if ("object".equals(kind)) return scope.isEmpty() ? "First item on the list (choice the breaker or instrument))" : "Object: " + scope;
        return scope.isEmpty() || scope.contains(":") ? "The entire cabinet" : "Object: " + scope;
    }

    static void pickScope(MainActivity a, String kind) {
        List<String> keys = new ArrayList<>(), names = new ArrayList<>();
        if ("item".equals(kind)) {
            for (ContentValues it : a.db.passport(a.cabinet)) { keys.add("pi:" + Db.id(it)); names.add(Db.s(it, "designation") + " · " + Db.s(it, "name")); }
        } else if ("assembly".equals(kind)) {
            keys.add(""); names.add("All assembly of the cabinet");
            addAssemblies(a, -1, "", keys, names);
        } else {
            if (!"object".equals(kind)) { keys.add(""); names.add("The entire cabinet"); }
            for (String o : Docs.objects(a.db, a.cabinet)) { keys.add(o); names.add(o); }
        }
        if (keys.isEmpty()) { a.alert("No data", "There are no objects in the cabinet for this form."); return; }
        a.sheet(new AlertDialog.Builder(a).setTitle("Document area").setItems(names.toArray(new String[0]), (dlg, i) -> { a.docScope = keys.get(i); if (isObject(a.docScope)) a.docObject = a.docScope; a.docPage = 0; a.render(); })
                .setNegativeButton("Cancel", null));
    }

    private static void addAssemblies(MainActivity a, long parent, String indent, List<String> keys, List<String> names) {
        for (ContentValues as : a.db.nodes(a.cabinet, parent)) {
            keys.add("as:" + Db.id(as)); names.add(indent + Db.s(as, "name"));
            addAssemblies(a, Db.id(as), indent + "   ", keys, names);
        }
    }

    /** Real pages of the generated PDF, not a screen layout. */
    private static void preview(MainActivity a, LinearLayout p, Docs.Doc d, int from, int to) {
        try {
            byte[] pdf = DocPdf.pdf(d);
            File file = new File(a.getCacheDir(), "doc-preview.pdf");
            try (OutputStream out = new FileOutputStream(file)) { out.write(pdf); }
            try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY); PdfRenderer r = new PdfRenderer(fd)) {
                int width = Math.min(a.getResources().getDisplayMetrics().widthPixels - a.dp(56), a.dp(760));
                for (int i = from; i < to && i < r.getPageCount(); i++) {
                    try (PdfRenderer.Page page = r.openPage(i)) {
                        int h = (int) ((float) width * page.getHeight() / page.getWidth());
                        Bitmap bm = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888);
                        bm.eraseColor(0xFFFFFFFF);
                        page.render(bm, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                        ImageView iv = new ImageView(a);
                        iv.setImageBitmap(bm); iv.setAdjustViewBounds(true);
                        iv.setContentDescription("Page " + (i + 1));
                        iv.setBackground(a.outlined(0xFFFFFFFF, Theme.LINE, 2));
                        iv.setPadding(1, 1, 1, 1);
                        LinearLayout.LayoutParams lp = a.lp(); lp.topMargin = a.dp(8);
                        p.addView(iv, lp);
                    }
                }
            }
        } catch (Throwable e) {
            a.label(p, "Page view not available: " + e.getMessage() + ". Document can be saved in P9 or printed.");
        }
    }

    static String name(MainActivity a, Docs.Doc d) {
        return (PassportScreen.fileStem(a) + "-" + d.form + (d.subtitle.isEmpty() ? "" : "-" + d.subtitle)).replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
    }

    /** One tap from an object card: its sheet straight to the system print dialog (connector sheet or work card). */
    /** The pick of the open cabinet: switching to another cabinet drops the old codes and leaves the mode. */
    static java.util.Set<String> picked(MainActivity a) {
        if (a.pickedCabinet != a.cabinet) { a.picked.clear(); a.picking = false; a.pickedCabinet = a.cabinet; }
        return a.picked;
    }

    /** «Выбрать для печати» or, while picking, the count and the actions on the picked objects. */
    static void pickBar(MainActivity a, LinearLayout p) {
        picked(a);
        if (!a.picking) { a.btn(p, "Select for printing", () -> { a.picking = true; a.render(); }, false); return; }
        LinearLayout c = a.card(p);
        c.addView(a.text("Selected " + a.picked.size(), 16, MainActivity.INK, true));
        LinearLayout r = a.row();
        a.rowButton(r, "Printing of selected", () -> {
            if (a.picked.isEmpty()) a.alert("Nothing is chosen.", "Check objects with flags.");
            else open(a, "FORM-10", Docs.SELECTION + String.join("\n", a.picked));
        }, true);
        a.rowButton(r, "Clear selection", () -> { a.picked.clear(); a.render(); }, false);
        a.rowButton(r, "Done", () -> { a.picking = false; a.render(); }, false);
        c.addView(r, a.lp());
    }

    /** Checkbox of an object row while picking; the row click toggles the same state. */
    static void pickBox(MainActivity a, LinearLayout row, String code) {
        android.widget.CheckBox box = new android.widget.CheckBox(a);
        box.setChecked(a.picked.contains(code));
        box.setContentDescription("Select for printing " + code);
        box.setOnClickListener(v -> toggle(a, code));
        row.addView(box, 0, new LinearLayout.LayoutParams(a.dp(48), a.dp(48)));
    }

    static void toggle(MainActivity a, String code) { if (!picked(a).remove(code)) a.picked.add(code); a.render(); }

    static void printObject(MainActivity a, String code) {
        Docs.Request r = new Docs.Request();
        r.form = UdxScreen.has(code) ? "FORM-01" : "FORM-07"; r.scope = code; r.context = a;
        try { print(a, Docs.build(a.db, a.cabinet, r)); }
        catch (RuntimeException e) { a.alert("Document not formed", "" + e.getMessage()); }
    }

    static void export(MainActivity a, String format) {
        Docs.Doc d = Docs.build(a.db, a.cabinet, request(a));
        if (a.docShown != null && !a.docShown.equals(d.checksum)) {
            a.confirm("Data changed", "After the pre-view, the data or the controls have changed. Update the document and check it again.", "Refresh", a::render);
            return;
        }
        try {
            if ("print".equals(format)) { print(a, d); return; }
            a.docPending = d;
            a.docBytes = "pdf".equals(format) ? DocPdf.pdf(d) : DocDocx.docx(d);
            if ("pdf".equals(format)) MoreScreen.createFile(a, EXPORT_DOC_PDF, "application/pdf", name(a, d) + ".pdf");
            else MoreScreen.createFile(a, EXPORT_DOC_DOCX, "application/vnd.openxmlformats-officedocument.wordprocessingml.document", name(a, d) + ".docx");
        } catch (Exception e) { a.alert("Document not formed", "" + e.getMessage()); }
    }

    static void saved(MainActivity a, Uri uri, String format) throws Exception {
        if (a.docBytes == null || a.docPending == null) throw new IllegalStateException("Document not prepared - reform it");
        try (OutputStream out = a.getContentResolver().openOutputStream(uri, "wt")) { // "wt": a longer old file leaves no tail
            if (out == null) throw new IllegalStateException("Could not open the file.");
            out.write(a.docBytes);
        }
        record(a.db, a.cabinet, a.docPending, format, DocPdf.pages(a.docPending), MoreScreen.fileName(a, uri));
        a.docBytes = null;
        a.toast("Document saved");
        a.render();
    }

    static void record(Db db, long cabinet, Docs.Doc d, String format, int pages, String name) {
        ContentValues cv = new ContentValues();
        cv.put("cabinet_id", cabinet); cv.put("at", System.currentTimeMillis()); cv.put("form", d.form); cv.put("scope", d.subtitle);
        cv.put("paper", d.paper + (d.landscape ? " L" : " P")); cv.put("format", format); cv.put("pages", pages); cv.put("checksum", d.checksum); cv.put("name", name == null ? "" : name);
        db.getWritableDatabase().insert("document_exports", null, cv);
    }

    static PrintAttributes.MediaSize media(Docs.Doc d) {
        PrintAttributes.MediaSize m = "A3".equals(d.paper) ? PrintAttributes.MediaSize.ISO_A3 : "A5".equals(d.paper) ? PrintAttributes.MediaSize.ISO_A5 : PrintAttributes.MediaSize.ISO_A4;
        return d.landscape ? m.asLandscape() : m.asPortrait();
    }

    /**
     * Android Print Framework: the system dialog chooses the printer (Wi-Fi/LAN through Mopria, the built-in or a
     * vendor print service; USB only where such a service supports it), paper, orientation, pages, copies and driver
     * options; «Сохранить как PDF» is always offered. The app never talks to a printer itself.
     */
    private static void print(MainActivity a, Docs.Doc d) {
        PrintManager pm = (PrintManager) a.getSystemService(Context.PRINT_SERVICE);
        if (pm == null) { a.alert("Print not available", "The device does not have a system printing service for the & & & V - V."); return; }
        String job = name(a, d);
        try {
            pm.print(job, new Adapter(d, job + ".pdf"), new PrintAttributes.Builder().setMediaSize(media(d)).build());
            record(a.db, a.cabinet, d, "print", DocPdf.pages(d), job);
        } catch (RuntimeException e) {
            a.alert("Print not started", "System-wide press dialogue not opened: " + e.getMessage() + ". Save P/49 and print it off from another device.");
        }
    }

    /** ISO A3/A4/A5 of the chosen media as {paper, "L"/"P"}; null for other sizes (the document keeps its own paper, the service scales). */
    static String[] paperOf(PrintAttributes.MediaSize m) {
        if (m == null) return null;
        int w = Math.min(m.getWidthMils(), m.getHeightMils()), h = Math.max(m.getWidthMils(), m.getHeightMils());
        String paper = Math.abs(w - 11693) < 60 && Math.abs(h - 16535) < 60 ? "A3" : Math.abs(w - 8268) < 60 && Math.abs(h - 11693) < 60 ? "A4"
                : Math.abs(w - 5827) < 60 && Math.abs(h - 8268) < 60 ? "A5" : null;
        return paper == null ? null : new String[]{paper, m.isPortrait() ? "P" : "L"};
    }

    /** The document follows the paper and orientation chosen in the print dialog; data and checksum stay the same. */
    static boolean relayout(Docs.Doc d, PrintAttributes.MediaSize m) {
        String[] p = paperOf(m);
        if (p == null || (p[0].equals(d.paper) && "L".equals(p[1]) == d.landscape)) return false;
        d.paper = p[0]; d.landscape = "L".equals(p[1]);
        return true;
    }

    /** 0-based pages requested by the print dialog. */
    static boolean[] selected(PageRange[] ranges, int pages) {
        boolean[] s = new boolean[pages];
        for (PageRange r : ranges) {
            if (PageRange.ALL_PAGES.equals(r)) { java.util.Arrays.fill(s, true); continue; }
            for (int i = Math.max(0, r.getStart()); i <= Math.min(pages - 1, r.getEnd()); i++) s[i] = true;
        }
        return s;
    }

    /** Real multi-page PDF of the document, built off the main thread for the pages the dialog asks for. */
    static final class Adapter extends PrintDocumentAdapter {
        final Docs.Doc doc; final String name;
        int pages;
        private final java.util.concurrent.ExecutorService worker = java.util.concurrent.Executors.newSingleThreadExecutor();
        private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        Adapter(Docs.Doc doc, String name) { this.doc = doc; this.name = name; pages = DocPdf.pages(doc); }
        @Override public void onLayout(PrintAttributes old, PrintAttributes now, CancellationSignal cancel, LayoutResultCallback cb, Bundle extras) {
            if (cancel.isCanceled()) { cb.onLayoutCancelled(); return; }
            boolean changed = relayout(doc, now.getMediaSize());
            if (changed) pages = DocPdf.pages(doc);
            cb.onLayoutFinished(new PrintDocumentInfo.Builder(name).setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(pages).build(), changed || old == null);
        }
        @Override public void onWrite(PageRange[] ranges, ParcelFileDescriptor dest, CancellationSignal cancel, WriteResultCallback cb) {
            boolean[] pick = selected(ranges, pages);
            worker.execute(() -> {
                try {
                    byte[] pdf = DocPdf.pdf(doc, i -> i < pick.length && pick[i], cancel::isCanceled);
                    try (FileOutputStream out = new FileOutputStream(dest.getFileDescriptor())) { out.write(pdf); }
                    main.post(() -> cb.onWriteFinished(ranges));
                } catch (java.util.concurrent.CancellationException e) {
                    main.post(cb::onWriteCancelled);
                } catch (Exception e) {
                    main.post(() -> cb.onWriteFailed("Document not formed: " + e.getMessage()));
                }
            });
        }
        @Override public void onFinish() { worker.shutdown(); }
    }
}
