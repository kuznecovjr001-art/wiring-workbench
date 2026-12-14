package ru.electromontazh.lite;

import android.widget.LinearLayout;
import java.util.List;

/** USB Host diagnostics for the ProMark T-1000: read-only descriptor list plus the button-only link check (T1000Usb). */
final class UsbScreen {
    private UsbScreen() {}

    static void render(MainActivity a) {
        a.title(a.content, "USB diagnostics");
        a.label(a.content, "Подключение: телефон USB-C (OTG) → кабель USB-C↔USB-B 2.0 → ProMark T-1000 с собственным питанием. Компьютер и Wi-Fi не нужны.");
        boolean host = UsbDiagnostics.hostSupported(a);
        LinearLayout state = a.card(a.content);
        a.label(state, UsbDiagnostics.phone());
        state.addView(a.text(host ? "✓ USB Host (OTG) supported" : "✕ USB Host (OTG) unsupported on this device", 15, host ? MainActivity.OK : MainActivity.WARN, true));
        state.addView(a.text("Direct printing: " + (T1000Protocol.VERIFIED ? "protocol verified" : "disabled pending printer verification"), 14, MainActivity.INK, false));
        a.label(state, "The device list reads descriptors. Connection tests and printer queries require a separate action.");
        List<UsbDiagnostics.Device> devices = UsbDiagnostics.scan(a);
        LinearLayout actions = a.row();
        a.rowButton(actions, "Refresh", a::render, false);
        a.rowButton(actions, "Save report", () -> MoreScreen.createFile(a, MainActivity.EXPORT_USB, "text/plain", "usb-diagnostika.txt"), true);
        a.content.addView(actions); a.space(a.content, 8);
        a.content.addView(a.toggle("Include the serial number in the report", a.usbShowSerial, () -> { a.usbShowSerial = !a.usbShowSerial; a.render(); }), a.lp());
        a.caption(a.content, "Devices · " + devices.size());
        if (devices.isEmpty()) a.label(a.content, host ? "No USB devices found. Check the data cable, printer power, and USB Host support, then refresh." : "Use the wiring tools and CSV labeling when USB Host is unavailable.");
        for (UsbDiagnostics.Device d : devices) {
            LinearLayout c = a.card(a.content);
            c.addView(a.text("VID:PID " + UsbDiagnostics.hex4(d.vendorId) + ":" + UsbDiagnostics.hex4(d.productId), 17, MainActivity.INK, true));
            a.label(c, d.path + " · class " + UsbDiagnostics.className(d.cls) + " · configurations " + d.configurations);
            if (d.permission) {
                a.label(c, "Manufacturer: " + (d.manufacturer.isEmpty() ? "—" : d.manufacturer) + " · product: " + (d.product.isEmpty() ? "—" : d.product));
                a.label(c, "Serial number: " + (d.serial.isEmpty() ? "—" : a.usbShowSerial ? d.serial : "hidden"));
            } else {
                a.label(c, "Grant USB permission to read names and descriptors.");
                String path = d.path;
                a.btn(c, "Grant printer access", () -> { if (!UsbDiagnostics.requestPermission(a, path)) a.toast("Device disconnected"); }, true);
            }
            if (!d.error.isEmpty()) c.addView(a.text(d.error, 13, MainActivity.WARN, false));
            for (UsbDiagnostics.Iface f : d.interfaces) {
                c.addView(a.text("Interface " + f.id + " · " + UsbDiagnostics.className(f.cls) + " (" + f.cls + "/" + f.subclass + "/" + f.protocol + ")", 14, MainActivity.INK, true));
                for (UsbDiagnostics.Endpoint e : f.endpoints)
                    a.label(c, String.format(java.util.Locale.ROOT, "EP 0x%02X %s %s · packet %d", e.address & 0xFF,
                            e.direction == android.hardware.usb.UsbConstants.USB_DIR_IN ? "IN" : "OUT", UsbDiagnostics.type(e.type), e.maxPacket));
            }
            if (d.printerClass()) { LinearLayout r = a.row(); r.addView(a.badge("PRINTER-CLASS INTERFACE", MainActivity.ACCENT, MainActivity.ACCENT_BG)); c.addView(r); }
            if (d.raw != null) a.label(c, "Descriptors read: " + d.raw.length + " bytes (see the report).");
            if (d.permission && d.printerClass()) { linkCheck(a, c, d.path); if (T1000Usb.matches(d.vendorId, d.productId)) testPrint(a, c, d.path); }
        }
        if (!a.usbProbe.isEmpty()) {
            a.caption(a.content, "Connection test · included in report");
            android.widget.TextView log = a.text(a.usbProbe, 13, MainActivity.INK, false);
            log.setTypeface(android.graphics.Typeface.MONOSPACE); log.setTextIsSelectable(true);
            a.card(a.content).addView(log);
        }
        a.caption(a.content, "What to include in a diagnostic report");
        a.label(a.content, "1. Connect the powered printer and refresh.\n2. Grant USB access when prompted.\n3. Save the report. The serial number stays hidden unless enabled.\n4. Record the printer status displayed at the time of the test.\n5. For a connection test, read the printer ID, run the queries, and save the updated report.");
    }

    private static volatile boolean busy;
    private static long printing = -1;

    static boolean printing(long id) { return printing == id && busy; }
    static boolean runPrint(MainActivity a,long id,String toast,java.util.function.Supplier<String> task,
                            java.util.function.Consumer<String> done) {
        if (busy) return false;
        printing=id;
        boolean started=run(a,toast,task,result -> {
            printing=-1;
            done.accept(result);
            MainActivity current=MainActivity.activeOwner();
            if (current!=null && current!=a && "printJob".equals(current.page) && current.printJob==id)
                current.render();
        });
        if (!started) printing=-1;
        return started;
    }

    static boolean busy() { return busy; }

    /** Test plan step 2: identification is harmless (USB class requests); the query poll needs a confirmation every time. */
    private static void linkCheck(MainActivity a, LinearLayout c, String path) {
        a.label(c, "Read printer ID requests standard USB Printer information including model, command languages, and port status.");
        a.btn(c, "Read printer ID", () -> run(a, path, false), false);
        a.btn(c, "Query printer (4 requests)…", () -> a.confirm("Send status queries?",
                "Send one request each for printer information, status, error details, and memory. Check the printer display and save a diagnostic report afterward.",
                "Send once", () -> run(a, path, true)), false);
    }

    private static void run(MainActivity a, String path, boolean status) {
        run(a, status ? "Querying printer…" : "Reading printer ID…", () -> T1000Usb.probe(a, path, status));
    }

    /** @return false when another USB exchange is running and nothing was started. */
    static boolean run(MainActivity a, String toast, java.util.function.Supplier<String> work) {
        return run(a,toast,work, result -> { if (!a.isDestroyed() && !a.isFinishing() && "usb".equals(a.page)) a.render(); });
    }

    static boolean run(MainActivity a, String toast, java.util.function.Supplier<String> work, java.util.function.Consumer<String> done) {
        if (!a.mayOperate()) { a.render(); return false; }
        if (busy) { a.toast("Printer busy"); return false; }
        busy = true;
        a.toast(toast);
        new Thread(() -> {
            String log;
            try { log = work.get(); } catch (RuntimeException e) { log = "Error: " + e.getMessage() + " — result unknown."; }
            String result = log;
            a.runOnUiThread(() -> { busy = false; a.usbProbe = result; done.accept(result); });
        }, "t1000-usb").start();
        return true;
    }

    static final String PREF_MEDIA = "t1000_media";

    static String media(MainActivity a) { return Theme.prefs(a).getString(PREF_MEDIA, "PHZ20032"); }

    /** Test plan step 4: one TEST123 sleeve on the loaded consumable, only after the operator confirms. */
    private static void testPrint(MainActivity a, LinearLayout c, String path) {
        c.addView(a.text("Test print", 15, MainActivity.INK, true));
        a.label(c, "Choose the stock code shown on the printer (for example, PHZ 3.2 mm = PHZ20032). Labeling uses the same setting.");
        android.widget.Spinner sp = new android.widget.Spinner(a);
        java.util.List<String> codes = new java.util.ArrayList<>(); codes.add("— stock code —");
        for (String[] m : T1000Job.MEDIA) codes.add(m[0]);
        sp.setAdapter(new android.widget.ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, codes));
        sp.setSelection(Math.max(0, codes.indexOf(media(a))));
        sp.setContentDescription("Stock installed in the printer");
        sp.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> v, android.view.View view, int pos, long id) {
                Theme.prefs(a).edit().putString(PREF_MEDIA, pos == 0 ? "" : codes.get(pos)).apply();
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> v) { }
        });
        c.addView(sp, a.lp());
        a.btn(c, "Test print TEST123…", () -> {
            String m = media(a);
            if (m.isEmpty()) { a.toast("Select the stock code first."); return; }
            a.confirm("Print one TEST123 marker?", "Stock " + m + ", 3 mm font at 50%, narrow spacing, length from text, one copy, and a final cut.\n\n"
                    + "Check the stock, ribbon, cover, and printer display. After the test, inspect the marker and save the report.",
                    "Print once", () -> run(a, "Printing TEST123…", () -> T1000Usb.print(a, path, T1000Job.forJob(java.util.Collections.singletonList("TEST123"), 1, "none", 0, m, T1000Usb.BATCH_BUDGET))));
        }, false);
    }
}
