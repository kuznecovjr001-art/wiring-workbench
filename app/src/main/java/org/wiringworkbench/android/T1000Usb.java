package org.wiringworkbench.android;

import android.content.Context;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * USB transport for the ProMark T-1000. The owner's diagnostic report (20.10.2026) shows Nisca "MARK Printer"
 * VID 0x09C2 PID 0x0024, one Printer-class interface 7/1/2 (bidirectional) with bulk OUT 0x01 and IN 0x82.
 * It does only two things: standard USB Printer class requests (GET_DEVICE_ID, GET_PORT_STATUS — answered by the
 * USB controller, nothing reaches the print engine) and the operator-confirmed read-only queries of test plan step 2.
 * 25.10.2026 the printer reported MFG:Nisca; CMD:NPRM; MDL:Cable I.D. Mk2600 and answered 1B 62 with an echo + 8 bytes.
 * print() sends T1000Job batches the way Promark Creator does: no batch while the printer reports an error or prints,
 * one batch written, status and error polled until standby. Nothing is ever resent automatically.
 */
final class T1000Usb {
    private T1000Usb() {}

    static final int VENDOR = 0x09C2, PRODUCT = 0x0024;
    static final int TIMEOUT_MS = 2000;
    private static final int CLASS_IN = 0xA1; // device-to-host | class | interface
    private static final int GET_DEVICE_ID = 0, GET_PORT_STATUS = 1;

    static boolean matches(int vendorId, int productId) { return vendorId == VENDOR && productId == PRODUCT; }

    /**
     * IEEE 1284 Device ID: 2-byte big-endian length that counts itself, then "KEY:value;" pairs.
     * Some firmware writes the length little-endian, so the plausible one wins; text is clamped to what arrived.
     */
    static Map<String, String> parseDeviceId(byte[] buf, int received) {
        Map<String, String> out = new LinkedHashMap<>();
        if (buf == null || received < 2) return out;
        int big = ((buf[0] & 0xFF) << 8) | (buf[1] & 0xFF), little = ((buf[1] & 0xFF) << 8) | (buf[0] & 0xFF);
        int len = big >= 2 && big <= received ? big : little >= 2 && little <= received ? little : received;
        String text = new String(buf, 2, len - 2, StandardCharsets.ISO_8859_1);
        for (String pair : text.split(";")) {
            int colon = pair.indexOf(':');
            if (colon > 0) out.put(pair.substring(0, colon).trim(), pair.substring(colon + 1).trim());
        }
        return out;
    }

    /** GET_PORT_STATUS bits of the USB Printer class 1.1; the rest are reserved. */
    static String portStatus(int b) {
        return ((b & 0x20) != 0 ? "out of stock" : "stock present") + " · " + ((b & 0x10) != 0 ? "selected (online)" : "unselected (offline)")
                + " · " + ((b & 0x08) != 0 ? "no errors" : "ERROR") + String.format(Locale.ROOT, " (0x%02X)", b & 0xFF);
    }

    /** Hex plus printable ASCII, so an unknown reply can be compared with the printer display by eye. */
    static String dump(byte[] b, int len) {
        byte[] part = java.util.Arrays.copyOf(b, Math.max(0, Math.min(len, b.length)));
        StringBuilder ascii = new StringBuilder();
        for (byte x : part) ascii.append(x >= 0x20 && x < 0x7F ? (char) x : '.');
        return T1000Protocol.hex(part) + "  |" + ascii + "|";
    }

    interface Reader { int read(byte[] buf, int offset, int length, int timeoutMs); }

    /**
     * One reply may span several bulk packets: keep reading while packets arrive full, a short packet ends it.
     * Returns the bytes read, or -1 when nothing arrived within TIMEOUT_MS.
     */
    static int readReply(Reader in, byte[] buf, int maxPacket) {
        int total = 0;
        while (total < buf.length) {
            int r = in.read(buf, total, buf.length - total, total == 0 ? TIMEOUT_MS : 300);
            if (r <= 0) break;
            total += r;
            if (r % maxPacket != 0) break;
        }
        return total == 0 ? -1 : total;
    }

    /**
     * Opens the device, claims the Printer interface and runs the identification requests; with poll it also
     * writes each read-only query once and reads its reply, stopping at the first partial write or silence.
     * Blocking (up to ~20 s): call off the UI thread.
     * Returns a plain-text log for the screen and the report. Never retries.
     */
    static String probe(Context context, String path, boolean poll) {
        StringBuilder log = new StringBuilder();
        Link link = Link.open(context, path, log);
        if (link == null) return log.toString();
        UsbDeviceConnection connection = link.c; UsbInterface iface = link.iface; UsbEndpoint out = link.out, in = link.in;
        try {
            byte[] id = new byte[1024];
            int n = connection.controlTransfer(CLASS_IN, GET_DEVICE_ID, 0, (iface.getId() << 8) | iface.getAlternateSetting(), id, id.length, TIMEOUT_MS);
            if (n < 0) log.append("Printer ID (IEEE 1284): no response\n");
            else {
                log.append("Printer ID (IEEE 1284), ").append(n).append(" bytes:\n");
                for (Map.Entry<String, String> kv : parseDeviceId(id, n).entrySet()) log.append("  ").append(kv.getKey()).append(": ").append(kv.getValue()).append('\n');
                log.append("  raw: ").append(dump(id, n)).append('\n');
            }
            byte[] st = new byte[1];
            n = connection.controlTransfer(CLASS_IN, GET_PORT_STATUS, 0, iface.getId(), st, 1, TIMEOUT_MS);
            log.append("Port status: ").append(n == 1 ? portStatus(st[0]) : "no response").append('\n');
            if (!poll) return log.toString();
            if (out == null || in == null) return log.append("No bulk OUT/IN pair. No requests were sent.").toString();
            UsbEndpoint pipe = in;
            Reader reader = (b, off, len, timeout) -> connection.bulkTransfer(pipe, b, off, len, timeout);
            for (byte[] cmd : T1000Protocol.queryProbes()) {
                int w = connection.bulkTransfer(out, cmd, cmd.length, TIMEOUT_MS);
                log.append("Sent ").append(T1000Protocol.hex(cmd)).append(": ").append(w).append(" of ").append(cmd.length).append(" bytes\n");
                if (w != cmd.length) return log.append("The transfer did not complete. The result is unknown. Check the printer before retrying.").toString();
                byte[] reply = new byte[4096];
                int r = readReply(reader, reply, in.getMaxPacketSize());
                if (r < 0) return log.append("No response after ").append(TIMEOUT_MS / 1000).append(" s. Remaining requests were not sent.\n").toString();
                log.append("Response, ").append(r).append(" bytes: ").append(dump(reply, r)).append('\n')
                        .append(!T1000Protocol.echoes(cmd, reply, r) ? "  response without command echo. Frame unrecognized."
                                : "  " + (T1000Protocol.describe(reply, r) == null ? "unexpected Creator response length" : T1000Protocol.describe(reply, r))).append('\n');
            }
            return log.toString();
        } catch (RuntimeException e) {
            return log.append("USB error: ").append(e.getMessage()).toString();
        } finally {
            link.close();
        }
    }

    /** Claimed Printer interface of the attached device; open() explains in the log why it is null. */
    static final class Link {
        UsbDeviceConnection c; UsbInterface iface; UsbEndpoint out, in;
        boolean t1000;

        static Link open(Context context, String path, StringBuilder log) {
            UsbManager manager = (UsbManager) context.getSystemService(Context.USB_SERVICE);
            UsbDevice device = manager == null ? null : manager.getDeviceList().get(path);
            if (device == null) { log.append("Device disconnected."); return null; }
            if (!manager.hasPermission(device)) { log.append("Android has not granted device access."); return null; }
            log.append("Device ").append(UsbDiagnostics.hex4(device.getVendorId())).append(':').append(UsbDiagnostics.hex4(device.getProductId()))
                    .append(matches(device.getVendorId(), device.getProductId()) ? " — matches the T-1000 profile" : " — does not match the T-1000 profile").append('\n');
            Link l = new Link();
            l.t1000 = matches(device.getVendorId(), device.getProductId());
            for (int i = 0; i < device.getInterfaceCount() && l.iface == null; i++)
                if (device.getInterface(i).getInterfaceClass() == UsbConstants.USB_CLASS_PRINTER) l.iface = device.getInterface(i);
            if (l.iface == null) { log.append("No Printer-class interface."); return null; }
            for (int e = 0; e < l.iface.getEndpointCount(); e++) {
                UsbEndpoint ep = l.iface.getEndpoint(e);
                if (ep.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK) continue;
                if (ep.getDirection() == UsbConstants.USB_DIR_OUT) l.out = ep; else l.in = ep;
            }
            l.c = manager.openDevice(device);
            if (l.c == null) { log.append("Could not open the device. It is busy or disconnected."); return null; }
            if (!l.c.claimInterface(l.iface, true)) { l.c.close(); log.append("Could not claim the interface. Another application is using it."); return null; }
            return l;
        }

        void close() { c.releaseInterface(iface); c.close(); }
    }

    interface Port {
        int write(byte[] b, int off, int len);
        /** Reply bytes starting with the command echo, or null on silence. */
        byte[] query(byte[] cmd, int replyLength);
    }

    /** Creator: buffer 12032 for the T-1000 (24064 for XL), a batch carries under a quarter of it in T1000Job.contentLength units. */
    static final int BATCH_BUDGET = 12032 / 4;
    private static final int CHUNK = 16384; // Android's limit for one bulk transfer; Creator writes a batch in one call
    static final int PRINT_TIMEOUT_MS = 180_000, POLL_MS = 500; // Creator's print loop ticks every 500 ms
    static final byte[] STATUS = {0x1B, 0x62}, ERROR = {0x1B, 0x63};
    static final String DONE = "All batches transferred without a printer error. Check the markers.";

    /** Opens the printer and runs printBatches. Blocking for minutes: call off the UI thread. */
    static String print(Context context, String path, java.util.List<byte[]> batches) {
        StringBuilder log = new StringBuilder();
        Link link = Link.open(context, path, log);
        if (link == null) return log.toString();
        try {
            if (!link.t1000) return log.append("Print canceled because the VID:PID is not for a T-1000.").toString();
            if (batches.isEmpty()) return log.append("No markers. Printing did not start.").toString();
            if (link.out == null || link.in == null) return log.append("No bulk OUT/IN pair. Printing did not start.").toString();
            Port port = new Port() {
                @Override public int write(byte[] b, int off, int len) { return link.c.bulkTransfer(link.out, b, off, len, TIMEOUT_MS); }
                @Override public byte[] query(byte[] cmd, int n) {
                    if (write(cmd, 0, cmd.length) != cmd.length) return null;
                    byte[] reply = new byte[512];
                    for (int attempt = 0; attempt < 4; attempt++) { // a reply that does not echo the command is skipped, as Creator does
                        int r = readReply((b, off, len, t) -> link.c.bulkTransfer(link.in, b, off, len, t), reply, link.in.getMaxPacketSize());
                        if (r < 0) return null;
                        if (r >= n && T1000Protocol.echoes(cmd, reply, r)) return java.util.Arrays.copyOf(reply, n);
                    }
                    return null;
                }
            };
            if (printBatches(port, batches, log, ms -> { try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } })) log.append(DONE);
            return log.toString();
        } catch (RuntimeException e) {
            return log.append("USB error: ").append(e.getMessage()).append(" — result unknown.").toString();
        } finally {
            link.close();
        }
    }

    interface Sleeper { void sleep(int ms); }

    /**
     * Creator's order: the printer must idle without error, one batch is written, then status and error are polled until
     * standby. Stops at the first problem and says whether the batch may already be printing. Nothing is resent.
     * @return true when every batch finished without an error
     */
    static boolean printBatches(Port port, java.util.List<byte[]> batches, StringBuilder log, Sleeper sleeper) {
        for (int k = 0; k < batches.size(); k++) {
            String name = "Batch " + (k + 1) + " of " + batches.size();
            byte[] st = port.query(STATUS, 10), er = port.query(ERROR, 4);
            if (st == null || er == null) { log.append(name).append(": no status response from the printer. Batch not sent.\n"); return false; }
            if (er[2] != 0) { log.append(name).append(": ").append(T1000Protocol.describe(er, 4)).append(" — not sent. Clear the condition and try again.\n"); return false; }
            if (st[7] == T1000Protocol.PRINTING) { log.append(name).append(": printer busy (").append(T1000Protocol.describe(st, 10)).append("). Batch not sent.\n"); return false; }
            byte[] b = batches.get(k);
            for (int off = 0; off < b.length; ) {
                int w = port.write(b, off, Math.min(CHUNK, b.length - off));
                if (w <= 0) {
                    log.append(name).append(": transfer stopped at byte ").append(off).append(" of ").append(b.length)
                            .append(off == 0 ? " — likely not sent.\n" : " — result unknown. Check the printer before retrying.\n");
                    return false;
                }
                off += w;
            }
            log.append(name).append(": sent ").append(b.length).append(" bytes.\n");
            boolean busy = false;
            for (int waited = 0, idle = 0; ; waited += POLL_MS) {
                if (waited >= PRINT_TIMEOUT_MS) { log.append(name).append(": the printer did not return to idle after ").append(PRINT_TIMEOUT_MS / 1000).append(" s. Result unknown.\n"); return false; }
                sleeper.sleep(POLL_MS);
                st = port.query(STATUS, 10); er = port.query(ERROR, 4);
                if (st == null || er == null) { log.append(name).append(": connection lost while printing. Result unknown.\n"); return false; }
                if (er[2] != 0) { log.append(name).append(": ").append(T1000Protocol.describe(er, 4)).append(" — result unknown. Check the markers.\n"); return false; }
                if (st[7] != T1000Protocol.STANDBY) { busy |= st[7] == T1000Protocol.PRINTING; continue; } // warming: wait
                if (busy || ++idle >= 6) break; // shortcut: a job too short to be seen printing counts as done after ~3 s idle
            }
            log.append(name).append(busy ? ": printed and printer idle.\n" : ": the printer did not report printing. Check the markers.\n");
        }
        return true;
    }
}
