package ru.electromontazh.lite;

import android.app.AlertDialog;
import android.content.ContentValues;
import android.net.Uri;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Screens of the cambric marking module: job list, wire-end selection, job card. */
final class PrintScreen {
    private PrintScreen() {}

    static final int PAGE = 80;

    /** One section, three peers: marking jobs, document forms, the passport. */
    static void sectionSwitch(MainActivity a, String active) {
        a.content.addView(a.chips(new String[][]{{"print", "Labeling"}, {"docs", "Documents"}, {"passport", "Data sheet"}}, active, a::openTab));
        a.space(a.content, 6);
    }

    static void renderJobs(MainActivity a) {
        sectionSwitch(a, "print");
        a.title(a.content, "Wire labeling");
        a.printSelection.review();
        a.label(a.content, "Select wire ends, choose stock, then preview and queue the job.");
        a.btn(a.content, a.printSelection.isEmpty() ? "+ New job" : "Continue selection · selected " + a.printSelection.size(), () -> a.push("printSelect"), true);
        String state = Printing.transportState(Printing.USB_T1000, UsbDiagnostics.hostSupported(a));
        // the USB diagnostics is the engineer's: the fitter prints through the CSV table and the printer's own program
        a.item(a.content, R.drawable.ic_printer, "Printer diagnostics", (state.isEmpty() ? "Check the connection and run a test print" : state + ". Export a CSV to use your labeling software."), () -> a.push("usb"));
        List<ContentValues> jobs = Printing.jobs(a.db, a.cabinet);
        java.util.Map<Long,Integer> counts=PrintCounts.forCabinet(a.db,a.cabinet);
        a.caption(a.content, "Jobs · " + jobs.size());
        if (jobs.isEmpty()) a.label(a.content, "There are no jobs yet.");
        SimpleDateFormat time = new SimpleDateFormat("dd.MM HH:mm", Locale.ROOT);
        for (ContentValues job : jobs) {
            long id = Db.id(job);
            int count = counts.getOrDefault(id,0);
            LinearLayout c = a.card(a.content);
            LinearLayout r = a.row();
            r.addView(a.mono("Job no. " + id, 16, MainActivity.INK), a.weight());
            a.addBadge(r, statusBadge(a, Db.s(job, "status")));
            c.addView(r);
            a.label(c, "Markers: " + count + " · " + time.format(new Date(job.getAsLong("created_at"))) + PrintForm.output(job)
                    + (Db.s(job, "material").isEmpty() ? " · no stock selected" : " · " + Db.s(job, "material") + " Ø" + Db.fmt(Db.d(job, "diameter")) + " mm")
                    + (Db.s(job, "note").isEmpty() ? "" : " · " + Db.s(job, "note")));
            c.setOnClickListener(v -> { a.printJob = id; a.push("printJob"); });
            c.setContentDescription("Job " + id + ", " + Printing.statusLabel(Db.s(job, "status")));
        }
    }

    /** The fitter's words for a wire end: «Откуда» / «Куда», not the table's A / B. */
    static String sideWord(String side) { return Printing.SIDE_A.equals(side) ? "From" : "To"; }

    static TextView statusBadge(MainActivity a, String status) {
        boolean good = Printing.CONFIRMED.equals(status), bad = Printing.FAILED.equals(status) || Printing.UNKNOWN.equals(status);
        return a.badge(Printing.statusLabel(status), good ? MainActivity.OK : bad ? MainActivity.WARN : MainActivity.ACCENT,
                good ? MainActivity.OK_BG : bad ? MainActivity.WARN_BG : MainActivity.ACCENT_BG);
    }

    /** "Маркировка этого места": the ends located at the open object, nothing else. */
    static java.util.Set<String> printableEnds(List<ContentValues> wires, Map<Long,Integer> ends) {
        java.util.Set<String> result=new java.util.LinkedHashSet<>();
        for (ContentValues w : wires) {
            Integer mask = ends.get(Db.id(w));
            if (mask == null) continue;
            if ((mask & 1) != 0 && Printing.hasEnd(w, Printing.SIDE_A)) result.add(Db.id(w) + ":" + Printing.SIDE_A);
            if ((mask & 2) != 0 && Printing.hasEnd(w, Printing.SIDE_B)) result.add(Db.id(w) + ":" + Printing.SIDE_B);
        }
        return result;
    }

    static void selectFor(MainActivity a,List<ContentValues> wires,Map<Long,Integer> ends) {
        java.util.Set<String> selected=printableEnds(wires,ends);
        if (selected.isEmpty()) {
            a.toast("No labelable wire ends in this selection.");
            return;
        }
        a.printSelection.clear();
        String scheme=Printing.scheme(a,a.cabinet);
        for (ContentValues wire:wires) for (String side:new String[]{Printing.SIDE_A,Printing.SIDE_B}) {
            String key=Db.id(wire)+":"+side;
            if (selected.contains(key)) a.printSelection.add(wire,side,key,scheme);
        }
        a.printSearch = "";
        a.printPickedOnly=true;
        a.printShown=PAGE;
        a.push("printSelect");
    }

    static void renderSelect(MainActivity a) {
        a.title(a.content, "Select markers");
        a.printSelection.review();
        if (a.printSelection.isEmpty()) a.printPickedOnly=false;
        boolean compact=a.shortWindow() || a.narrowText();
        if (!compact) a.label(a.content,"Select your marker for each end of the wire. Check the address before creating the task.");
        LinearLayout pinned=a.col();
        if (!compact) {
            pinned.setPadding(a.dp(16),a.dp(8),a.dp(16),a.dp(8));
            pinned.setBackground(a.edged(MainActivity.BAR,Gravity.TOP));
        }
        TextView counter=a.text("",15,MainActivity.INK,true);
        pinned.addView(counter);
        LinearLayout actions=a.row();
        CabinetGuard origin=new CabinetGuard(a);
        a.rowButton(actions,"Create job ›",()->{
            if (!origin.current(a)) { a.toast("Open the selected cabinet again"); return; }
            create(a);
        },true);
        a.rowButton(actions,"Clear selection",()->{
            if (!origin.current(a)) return;
            a.printSelection.clear();
            a.render();
        },false);
        LinearLayout.LayoutParams ap=a.lp(); ap.topMargin=a.dp(6); pinned.addView(actions,ap);
        // Keep a scrollable list when system text is large, the keyboard is open or the phone lies sideways.
        (compact?a.content:a.root).addView(pinned,a.lp());
        if (compact) a.space(a.content,8);
        LinearLayout list=a.col();
        EditText search=WiresScreen.searchField(a,"Guide, cable, break, contact",a.printSearch,value->{
            a.printSearch=value;
            list.removeAllViews();
        },()->{ a.printShown=PAGE; fill(a,list,counter); });
        search.setContentDescription("Find a guide to mark");
        a.content.addView(search,a.lp());
        a.space(a.content,8);
        LinearLayout tools=compact && !a.shortWindow()?a.col():a.row();
        Button review=a.button(a.printPickedOnly?"All wires":"Only selected",()->{
            if (!origin.current(a)) return;
            if (a.printSelection.isEmpty()) { a.toast("First select the end of the wire"); return; }
            a.printPickedOnly=!a.printPickedOnly;
            a.printSearch="";
            a.printShown=PAGE;
            a.render();
        },false);
        boolean wide=a.bodyWidth()>=610*a.getResources().getConfiguration().fontScale;
        if (a.printPickedOnly) tools.addView(review,a.lp());
        else if (wide) a.rowButton(tools,review);
        else { a.content.addView(review,a.lp()); a.space(a.content,6); }
        if (!a.printPickedOnly) {
            for (String side:new String[]{Printing.SIDE_A,Printing.SIDE_B}) {
                Button add=a.button("+ "+sideWord(side)+" · all found",()->{
                    if (origin.current(a)) bulk(a,side);
                },false);
                if (tools.getOrientation()==LinearLayout.VERTICAL) {
                    if (tools.getChildCount()>0) a.space(tools,6);
                    tools.addView(add,a.lp());
                } else a.rowButton(tools,add);
            }
        }
        a.content.addView(tools,a.lp()); a.space(a.content,8);
        a.content.addView(list,a.lp());
        fill(a,list,counter);
    }

    private static List<ContentValues> found(MainActivity a) {
        List<ContentValues> out = new ArrayList<>();
        for (ContentValues w : a.db.wires(a.cabinet))
            if ((!a.printPickedOnly || a.printSelection.contains(Db.id(w)+":A") || a.printSelection.contains(Db.id(w)+":B"))
                    && (Printing.hasEnd(w,Printing.SIDE_A) || Printing.hasEnd(w,Printing.SIDE_B))
                    && WiresScreen.searchMatches(w,a.printSearch)) out.add(w);
        // Already chosen wires first (e.g. after "Маркировка этого места"), then natural order.
        out.sort((x, y) -> {
            boolean sx = a.printSelection.contains(Db.id(x) + ":A") || a.printSelection.contains(Db.id(x) + ":B");
            boolean sy = a.printSelection.contains(Db.id(y) + ":A") || a.printSelection.contains(Db.id(y) + ":B");
            return sx != sy ? (sx ? -1 : 1) : Wiring.natCompare(WiresScreen.designation(x), WiresScreen.designation(y));
        });
        return out;
    }

    private static void bulk(MainActivity a, String side) {
        String scheme=Printing.scheme(a,a.cabinet);
        for (ContentValues w:found(a)) if (Printing.hasEnd(w,side))
            a.printSelection.add(w,side,Db.id(w)+":"+side,scheme);
        a.render();
    }

    private static void fill(MainActivity a, LinearLayout list, TextView counter) {
        list.removeAllViews();
        counter.setText("Selected markers: " + a.printSelection.size());
        List<ContentValues> wires = found(a);
        boolean stack=a.bodyWidth()<550*a.getResources().getConfiguration().fontScale;
        CabinetGuard origin=new CabinetGuard(a);
        String query=a.printSearch;
        int n = 0;
        for (ContentValues w : wires) {
            if (n++ >= a.printShown) break;
            LinearLayout c = a.card(list);
            c.addView(a.text(WiresScreen.designation(w), 16, MainActivity.INK, true));
            String cable = Wiring.cableOf(Db.s(w, "cable"), Db.s(w, "core"));
            if (!cable.isEmpty() && !cable.equals(WiresScreen.designation(w))) a.label(c, "cable " + cable);
            LinearLayout r=stack?a.col():a.row();
            for (String side : new String[]{Printing.SIDE_A, Printing.SIDE_B}) {
                if (!Printing.hasEnd(w, side)) continue;
                String key = Db.id(w) + ":" + side;
                boolean on = a.printSelection.contains(key);
                if (a.printPickedOnly && !on) continue;
                Button b = a.toggle(sideWord(side) + " · " + WiresScreen.endText(w, Printing.SIDE_A.equals(side)), on, () -> {});
                b.setOnClickListener(v -> {
                    if (!query.equals(a.printSearch) || !origin.current(a)) return;
                    if (!a.printSelection.remove(key)) a.printSelection.add(w,side,key);
                    if (a.printPickedOnly) {
                        if (a.printSelection.isEmpty()) a.render();
                        else fill(a,list,counter);
                        return;
                    }
                    boolean now = a.printSelection.contains(key);
                    b.setText((now ? "✓ " : "○ ") + sideWord(side) + " · " + WiresScreen.endText(w, Printing.SIDE_A.equals(side)));
                    b.setTextColor(now ? MainActivity.OK : MainActivity.INK);
                    b.setBackground(a.press(now ? a.outlined(MainActivity.OK_BG, Theme.OK_LINE, 10) : a.outlined(MainActivity.ACCENT_BG, Theme.LINE, 10), 10));
                    counter.setText("Selected markers: " + a.printSelection.size());
                });
                int height=a.dp(MoreScreen.gloves(a)?64:56);
                b.setMinHeight(height); b.setMinimumHeight(height);
                b.setTextSize(15);
                if (stack) {
                    if (r.getChildCount()>0) a.space(r,6);
                    r.addView(b,a.lp());
                } else a.rowButton(r,b);
            }
            c.addView(r,a.lp());
        }
        if (wires.isEmpty()) a.label(list, "No matches.");
        else {
            a.label(list, "Showing " + Math.min(a.printShown,wires.size()) + " of " + wires.size());
            if (a.printShown<wires.size()) a.btn(list, "Show more", () -> { a.printShown+=PAGE; fill(a, list, counter); }, false);
        }
    }

    private static void create(MainActivity a) {
        if (a.printSelection.isEmpty()) { a.alert("No markers", "Select at least one wire end."); return; }
        List<Printing.Selection> selection = new ArrayList<>();
        for (String key : a.printSelection) selection.add(Printing.Selection.parse(key));
        try {
            Printing.Created created;
            android.database.sqlite.SQLiteDatabase db=a.db.getWritableDatabase();
            db.beginTransaction();
            try {
                created=a.printSelection.reconcile()
                        ? Printing.createJob(a.db,a.cabinet,selection,Printing.scheme(a,a.cabinet)):null;
                db.setTransactionSuccessful();
            } finally { db.endTransaction(); }
            if (created==null) { a.render(); return; }
            if (created.job < 0) { a.alert("Job was not created", "All selected ends are in active jobs: " + created.skipped + "."); return; }
            a.printSelection.clear();
            a.printSearch=""; a.printShown=PAGE; a.printPickedOnly=false;
            a.printJob = created.job;
            a.page = "print";
            a.push("printJob");
            if (created.skipped > 0) a.alert("Duplicates skipped", "Already in active jobs: " + created.skipped + ". Create a repeat explicitly to label the same end again.");
            else a.done("Label job created", "Job no. " + created.job + " · labeling");
        } catch (Exception e) { a.alert("Job was not created", "" + e.getMessage()); }
    }

    static void renderJob(MainActivity a) {
        a.printForm.begin(a.printJob);
        ContentValues job = a.db.one("print_jobs", a.printJob);
        if (job == null || job.getAsLong("cabinet_id") != a.cabinet) { a.page = "print"; renderJobs(a); return; }
        long id = Db.id(job);
        String status = Db.s(job, "status");
        boolean editable = Printing.DRAFT.equals(status) || Printing.VALIDATED.equals(status);
        List<ContentValues> items = Printing.items(a.db, id);
        LinearLayout head = a.row();
        head.addView(a.text("Job no. " + id, 21, MainActivity.INK, true), a.weight());
        a.addBadge(head, statusBadge(a, status));
        a.content.addView(head);
        a.label(a.content, "Markers: " + items.size() + PrintForm.output(job) + (Db.s(job, "note").isEmpty() ? "" : " · " + Db.s(job, "note")));
        a.label(a.content, "Mark wire and sleeve completion separately in Wiring.");
        java.util.function.BooleanSupplier save = material(a, job, editable);
        Printing.Check check = Printing.validate(a.db, id);
        a.printForm.review(a,check);
        actions(a, job, status, check, save);
        if (editable) a.btn(a.content, "Reorder markers", () -> {
            String[] orders = new String[Printing.SORT_MODES.length];
            for (int i = 0; i < orders.length; i++) orders[i] = Printing.SORT_MODES[i][1];
            a.sheet(new AlertDialog.Builder(a).setTitle("Reorder markers")
                    .setItems(orders, (dialog, which) -> {
                        if (save != null && !save.getAsBoolean()) return;
                        try {
                        PrintGuard.current(a.db,job,()->{
                            Printing.sortItems(a.db,id,Printing.SORT_MODES[which][0]);
                            return null;
                        });
                    } catch (IllegalStateException | android.database.sqlite.SQLiteException e) {
                        a.alert("Order unchanged","Reopen the job and review the current settings.");
                    }
                        a.render();
                    }).setNegativeButton("Cancel", null));
        }, false);
        a.caption(a.content, "Preview");
        a.printForm.preview(a,items.size(),(host,index)->{
            ContentValues item=items.get(index);
            preview(a,host,job,item);
            if (Printing.DRAFT.equals(status) && "pending".equals(Db.s(item, "status")) && a.mayOperate())
                a.btn(host, "Edit marker " + Db.s(item, "sort_order"), () -> MarkerEditor.open(a, job, item), false);
        });
    }

    private static java.util.function.BooleanSupplier material(MainActivity a, ContentValues job, boolean editable) {
        LinearLayout c = a.card(a.content);
        c.addView(a.text("Stock and template", 15, MainActivity.INK, true));
        if (!editable) {
            a.label(c, (Db.s(job, "material").isEmpty() ? "—" : Db.s(job, "material")) + " · Ø " + Db.fmt(Db.d(job, "diameter")) + " mm · " + PrintForm.length(job)
                    + " · " + Printing.label(Printing.CUT_MODES, Db.s(job, "cut_mode")) + " · copies " + Db.s(job, "copies") + " · " + Printing.label(Printing.TEMPLATES, Db.s(job, "template")));
            return null;
        }
        a.label(c, "Loaded stock");
        Spinner kind = new Spinner(a);
        List<String> options = new ArrayList<>(); options.add("— choose —");
        for (String m : Printing.MATERIALS) options.add(m);
        kind.setAdapter(new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, options));
        kind.setSelection(Math.max(0, options.indexOf(Db.s(job, "material"))));
        kind.setContentDescription("Loaded stock");
        c.addView(kind, a.lp());
        EditText diameter = a.field(c, "Stock diameter in mm (from its label)", Db.d(job, "diameter") > 0 ? Db.fmt(Db.d(job, "diameter")) : "", true, false);
        EditText length = a.field(c, "Marker length in mm (blank fits the text)", Db.d(job, "label_length") > 0 ? Db.fmt(Db.d(job, "label_length")) : "", true, false);
        EditText copies = a.field(c, "Copies per marker", Db.s(job, "copies"), true, false);
        a.label(c, "Cutting");
        Spinner cut = new Spinner(a);
        List<String> cuts = new ArrayList<>(); for (String[] m : Printing.CUT_MODES) cuts.add(m[1]);
        cut.setAdapter(new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, cuts));
        for (int i = 0; i < Printing.CUT_MODES.length; i++) if (Printing.CUT_MODES[i][0].equals(Db.s(job, "cut_mode"))) cut.setSelection(i);
        cut.setContentDescription("Cutting mode");
        c.addView(cut, a.lp());
        a.label(c, "Marker template for this panel");
        Spinner template = new Spinner(a);
        List<String> templates = new ArrayList<>(); for (String[] t : Printing.TEMPLATES) templates.add(t[1]);
        template.setAdapter(new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, templates));
        for (int i = 0; i < Printing.TEMPLATES.length; i++) if (Printing.TEMPLATES[i][0].equals(Db.s(job, "template"))) template.setSelection(i);
        template.setContentDescription("Marker text template");
        c.addView(template, a.lp());
        CheckBox checked = new CheckBox(a); checked.setText("I checked the stock diameter on its label"); checked.setTextColor(MainActivity.INK);
        checked.setChecked(Db.b(job, "diameter_checked")); checked.setMinHeight(a.dp(48));
        c.addView(checked);
        a.printForm.bind(a,job,kind,diameter,length,copies,cut,template,checked);
        java.util.function.BooleanSupplier save = () -> {
            try {
                ContentValues cv = new ContentValues();
                cv.put("material", kind.getSelectedItemPosition() == 0 ? "" : options.get(kind.getSelectedItemPosition()));
                String d = ImportModel.decimal(MainActivity.str(diameter), "Diameter"), l = ImportModel.decimal(MainActivity.str(length), "Length");
                String n = MainActivity.str(copies);
                cv.put("diameter", d.isEmpty() ? 0 : Double.parseDouble(d));
                cv.put("label_length", l.isEmpty() ? 0 : Double.parseDouble(l));
                cv.put("copies", n.matches("[0-9]{1,2}") ? Integer.parseInt(n) : 0);
                cv.put("cut_mode", Printing.CUT_MODES[cut.getSelectedItemPosition()][0]);
                cv.put("template", Printing.TEMPLATES[template.getSelectedItemPosition()][0]);
                cv.put("diameter_checked", checked.isChecked() ? 1 : 0);
                PrintGuard.update(a.db,job,cv);
                a.printForm.saved();
                Printing.setScheme(a, a.cabinet, cv.getAsString("template"));
                return true;
            } catch (RuntimeException e) { a.alert("Parameters were not saved", "" + e.getMessage()); return false; }
        };
        a.btn(c, "Save parameters", () -> { if (save.getAsBoolean()) a.render(); }, false);
        return save;
    }

    /** One send per confirmation: the job moves to "sent" first, so a crash or a second tap can never print it twice. */
    private static void sendUsb(MainActivity a, ContentValues job) {
        long id = Db.id(job);
        String media = UsbScreen.media(a);
        if (media.isEmpty()) { a.alert("No stock selected", "Select the installed stock code in USB diagnostics."); return; }
        List<String> texts = new ArrayList<>();
        for (ContentValues item : Printing.items(a.db, id)) texts.add(Db.s(item, "text"));
        List<byte[]> batches;
        try { batches = T1000Job.forJob(texts, Integer.parseInt(Db.s(job, "copies")), Db.s(job, "cut_mode"), Db.d(job, "label_length"), media, T1000Usb.BATCH_BUDGET); }
        catch (IllegalArgumentException e) { a.alert("The job cannot be printed on the T-1000", e.getMessage()); return; }
        a.withPrinter(device -> {
            if (!"printJob".equals(a.page) || a.printJob != id || !a.mayOperate()) return;
            a.confirm("Send job no. " + id + " to the T-1000?", "Markers: " + texts.size() + ", stock " + media + ", batches: " + batches.size()
                            + ".\n\nCheck the loaded stock, ribbon, and printer display. After printing, confirm the result.",
                    "Send once", () -> {
                        if (!a.mayOperate()) { a.render(); return; }
                        if (!Printing.QUEUED.equals(Db.s(a.db.one("print_jobs", id), "status"))) { a.toast("The job is no longer queued."); a.render(); return; }
                        if (UsbScreen.busy()) { a.toast("Printer busy"); return; }
                        if (!"printJob".equals(a.page) || a.printJob!=id || !media.equals(UsbScreen.media(a))) {
                    a.alert("Transfer canceled","The job or stock changed. Review it again."); return;
                }
                if (!PrintGuard.claim(a,job,texts)) return;
                        boolean started = UsbScreen.runPrint(a, id, "Print job no. " + id + "…",
                                () -> T1000Usb.print(a.getApplicationContext(), device, batches), out -> {
                            if (!out.endsWith(T1000Usb.DONE)) {
                                // The original activity may already have closed its database during rotation.
                                try (Db reopened=a.isDestroyed()?new Db(a.getApplicationContext()):null) {
                                    Db db=reopened==null?a.db:reopened;
                                    if (Printing.SENT.equals(Db.s(db.one("print_jobs",id),"status")))
                                        Printing.move(db,id,Printing.UNKNOWN);
                                }
                            }
                            if (!a.isDestroyed() && !a.isFinishing()) {
                                a.render();
                                if (a.mayOperate()) a.alert("Print job no. " + id, out);
                            }
                        });
                        if (!started) Printing.move(a.db,id,Printing.UNKNOWN);
                        a.render();
                    });
        });
    }

    private static void actions(MainActivity a, ContentValues job, String status, Printing.Check check, java.util.function.BooleanSupplier save) {
        long id = Db.id(job);
        LinearLayout c = a.card(a.content);
        c.addView(a.text("Actions", 15, MainActivity.INK, true));
        if (Printing.DRAFT.equals(status) || Printing.VALIDATED.equals(status)) {
            a.btn(c, "Check and queue", () -> {
                // Typed but unsaved parameters count: the fitter should not have to press "Сохранить" first.
                if (save != null && !save.getAsBoolean()) return;
                Printing.Check result;
                try { result=PrintGuard.current(a.db,job,()->Printing.queue(a.db,id)); }
                catch (RuntimeException e) {
                    a.render();
                    a.alert("Job was not queued","Check its status and available device storage.");
                    return;
                }
                if (!result.ok()) a.alert("Job not ready", "• " + TextUtils.join("\n• ", result.errors));
                a.render();
            }, check.ok());
        }
        if (Printing.QUEUED.equals(status)) {
            if (check.ok()) a.btn(c, "Create print CSV", () -> MoreScreen.createFile(a, MainActivity.EXPORT_PRINT, "text/csv", PassportScreen.fileStem(a) + "-labeling-" + id + ".csv"), true);
            // No dead button: direct USB appears only once the protocol passed the owner's test print (audit C24).
            String usb = Printing.transportState(Printing.USB_T1000, UsbDiagnostics.hostSupported(a));
            if (check.ok() && usb.isEmpty()) a.btn(c, "Send to T-1000 over USB…", () -> sendUsb(a, job), false);
            else if (!usb.isEmpty()) a.label(c, "T-1000 USB printing: " + usb + ". Use USB diagnostics for a test print.");
            a.btn(c, "Return to draft", () -> PrintGuard.transition(a,job,Printing.DRAFT), false);
        }
        if (UsbScreen.printing(id)) {
            a.label(c, "USB transfer in progress. Wait for the printer response, then check the markers.");
            return;
        }
        if (Printing.SENT.equals(status) || Printing.UNKNOWN.equals(status)) {
            a.label(c, Printing.SENT.equals(status) ? "Job transferred. Check the markers and confirm the result. A second transfer is blocked."
                    : "Result unknown. Check the printer output before repeating the job.");
            a.btn(c, "Confirm printed", () -> PrintGuard.transition(a,job,Printing.CONFIRMED), true);
            a.btn(c, "Not printed", () -> PrintGuard.transition(a,job,Printing.FAILED), false);
            if (Printing.SENT.equals(status)) a.btn(c, "Result unknown", () -> PrintGuard.transition(a,job,Printing.UNKNOWN), false);
        }
        if (!Printing.ACTIVE.contains(status)) a.btn(c, "Repeat selected markers…", () -> reprint(a, id), false);
        if (Printing.ACTIVE.contains(status)) {
            Button cancel = a.button("Cancel job", () -> a.confirm("Cancel job no. " + id + "?", "The markers become available for a new job. Wiring marks stay associated with the panel.", "Cancel job",
                    () -> PrintGuard.transition(a,job,Printing.CANCELLED)), false);
            cancel.setTextColor(MainActivity.BAD);
            LinearLayout.LayoutParams p = a.lp(); p.topMargin = a.dp(8); c.addView(cancel, p);
        }
    }

    private static void reprint(MainActivity a, long job) {
        List<ContentValues> items = Printing.items(a.db, job);
        String[] labels = new String[items.size()];
        boolean[] checked = new boolean[items.size()];
        for (int i = 0; i < items.size(); i++) labels[i] = Db.s(items.get(i), "sort_order") + ". " + Db.s(items.get(i), "text") + " · " + sideWord(Db.s(items.get(i), "side"));
        a.sheet(new AlertDialog.Builder(a).setTitle("Which markers should be repeated?")
                .setMultiChoiceItems(labels, checked, (d, which, on) -> checked[which] = on)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Create repeat", (d, w) -> {
                    List<Long> ids = new ArrayList<>();
                    for (int i = 0; i < items.size(); i++) if (checked[i]) ids.add(Db.id(items.get(i)));
                    try {
                        Printing.Created created = Printing.reprint(a.db, job, ids);
                        a.printJob = created.job; a.render();
                        if (created.skipped > 0) a.alert("Duplicates skipped", "Already in active jobs: " + created.skipped);
                    } catch (RuntimeException e) { a.alert("Repeat job was not created", "" + e.getMessage()); }
                }));
    }

    /** The preview starts at the nominal sleeve size, then grows to keep all marker text visible. */
    private static void preview(MainActivity a, LinearLayout host, ContentValues job, ContentValues item) {
        double length = Db.d(job, "label_length") > 0 ? Db.d(job, "label_length") : 30, diameter = Db.d(job, "diameter") > 0 ? Db.d(job, "diameter") : 4;
        int width = Math.min(a.dp(320), Math.max(a.dp(120), a.dp((int) Math.round(length * 4)))),
                height = Math.max(a.dp(30), a.dp((int) Math.round(Math.PI * diameter / 2 * 4)));
        TextView label = a.text(Db.s(item, "text"), 15, 0xFF15181D, true);
        label.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
        // Long edits and two- or three-line templates must be readable during the final review.
        label.setGravity(Gravity.CENTER);
        label.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
        label.setMinWidth(width);
        label.setMinHeight(height);
        label.setPadding(a.dp(5), a.dp(4), a.dp(5), a.dp(4));
        label.setBackground(a.outlined(0xFFE9ECEF, 0xFF8A949E, 6));
        label.setContentDescription("Marker " + Db.s(item, "text"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = a.dp(6);
        host.addView(label, lp);
        String status = Db.s(item, "status");
        String here = "";
        boolean custom = false;
        try {
            org.json.JSONObject snapshot = new org.json.JSONObject(Db.s(item, "snapshot_json"));
            here = Printing.point(snapshot, Printing.SIDE_A.equals(Db.s(item, "side")));
            custom = snapshot.optBoolean("text_override");
        } catch (org.json.JSONException ignored) { }
        host.addView(a.text("№" + Db.s(item, "sort_order") + " · " + sideWord(Db.s(item, "side")) + (here.isEmpty() ? "" : " · " + here)
                + (custom ? " · Custom text" : "")
                + ("pending".equals(status) ? "" : " · " + itemStatus(status)), 12, MainActivity.SUB, false));
    }

    private static String itemStatus(String status) {
        switch (status) {
            case "sent": return "transferred";
            case "confirmed": return "printed";
            case "failed": return "not printed";
            case "unknown": return "result unknown";
            default: return status;
        }
    }

    /** Called after the system file picker saved the CSV: only a queued job can become "sent". */
    static void exported(MainActivity a, Uri uri,PendingExports.Target target) throws Exception {
        if (target==null || target.printDigest==null) {
            a.alert("CSV was not created","Choose the export file again.");
            return;
        }
        ContentValues job=a.db.one("print_jobs",target.job);
        if (job == null || !Printing.QUEUED.equals(Db.s(job, "status"))) { a.alert("CSV was not created", "This job was already sent or exported. Create a new job for the markers you want to repeat."); return; }
        if (!PrintGuard.export(a,uri,job,target.printDigest)) return;
        a.toast("CSV saved. Confirm the result after printing.");
        a.render();
    }
}
