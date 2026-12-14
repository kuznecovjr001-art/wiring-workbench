package ru.electromontazh.lite;

import static org.junit.Assert.*;

import android.hardware.usb.UsbConstants;
import java.util.Collections;
import org.junit.Test;

/** T-1000 command fixtures stay locked; the USB report is read-only and hides the serial by default. */
public class HardwareSafetyTest {

    @Test public void verifiedProtocolAfterOwnersTestPrint() {
        assertTrue("owner printed TEST123 on 26.10.2026", T1000Protocol.VERIFIED);
        assertEquals("1B 62", T1000Protocol.hex(T1000Protocol.queryStatus()));
        assertEquals("1B 63", T1000Protocol.hex(T1000Protocol.queryError()));
        assertEquals("", Printing.transportState(Printing.USB_T1000, true));
        assertEquals("This device does not support USB Host (OTG).", Printing.transportState(Printing.USB_T1000, false));
    }

    @Test public void readOnlyQueriesAreTheOnlyUngatedCommands() {
        StringBuilder sent = new StringBuilder();
        for (byte[] q : T1000Protocol.queryProbes()) sent.append(T1000Protocol.hex(q)).append(';');
        assertEquals("1B 61;1B 62;1B 63;1B 6A;", sent.toString());
    }

    @Test public void t1000IsRecognisedByOwnersReport() {
        assertTrue(T1000Usb.matches(0x09C2, 0x0024));
        assertFalse(T1000Usb.matches(0x09C2, 0x0025));
    }

    private static byte[] deviceId(String text, boolean littleEndian) {
        byte[] body = text.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        byte[] b = new byte[body.length + 2 + 5]; // trailing garbage past the declared length must be ignored
        int len = body.length + 2;
        b[littleEndian ? 1 : 0] = (byte) (len >> 8); b[littleEndian ? 0 : 1] = (byte) len;
        System.arraycopy(body, 0, b, 2, body.length);
        b[b.length - 1] = 'X';
        return b;
    }

    @Test public void ieee1284DeviceIdParsesBothByteOrders() {
        String id = "MFG:Nisca;MDL:Cable I.D. Mk26;CMD:ESC;CLS:PRINTER;";
        for (boolean little : new boolean[]{false, true}) {
            byte[] b = deviceId(id, little);
            java.util.Map<String, String> m = T1000Usb.parseDeviceId(b, b.length);
            assertEquals("Nisca", m.get("MFG"));
            assertEquals("Cable I.D. Mk26", m.get("MDL"));
            assertEquals("ESC", m.get("CMD"));
            assertEquals(4, m.size());
        }
        assertTrue(T1000Usb.parseDeviceId(new byte[]{0}, 1).isEmpty());
        byte[] cut = deviceId(id, false); // reply shorter than its declared length: keep what arrived
        assertEquals("Nisca", T1000Usb.parseDeviceId(cut, 12).get("MFG"));
    }

    @Test public void portStatusBitsFollowUsbPrinterClass() {
        assertEquals("stock present · selected (online) · no errors (0x18)", T1000Usb.portStatus(0x18));
        assertEquals("out of stock · unselected (offline) · ERROR (0x20)", T1000Usb.portStatus(0x20));
        assertEquals("1B 62 41 00  |.bA.|", T1000Usb.dump(new byte[]{0x1B, 0x62, 0x41, 0, 9}, 4));
    }

    @Test public void replyEchoMatchesOwnersPrinter() {
        byte[] reply = {0x1B, 0x62, 0x01, 0, 0, 0, 0x24, 0, 0x02, 0}; // usb-diagnostika 25.10.2026
        assertTrue(T1000Protocol.echoes(new byte[]{0x1B, 0x62}, reply, reply.length));
        assertFalse(T1000Protocol.echoes(new byte[]{0x1B, 0x63}, reply, reply.length));
        assertFalse(T1000Protocol.echoes(new byte[]{0x1B, 0x62}, reply, 1));
        // Creator's ParseStatusInformation on the same bytes: ribbon valid, black, long, 36 % left, Standby, version 2
        assertEquals("ribbon OK · black, long · ribbon remaining 36 % · idle · version 2", T1000Protocol.describe(reply, reply.length));
        assertEquals("error: cover open", T1000Protocol.describe(new byte[]{0x1B, 0x63, 33, 0}, 4));
        assertNull("short reply is not guessed", T1000Protocol.describe(reply, 6));
    }

    /** Fake printer: states[i] is the state reported by the i-th status query, errors likewise (last value repeats). */
    private static final class FakePrinter implements T1000Usb.Port {
        final int[] states, errors; int s, e, written, writeLimit = Integer.MAX_VALUE;
        FakePrinter(int[] states, int[] errors) { this.states = states; this.errors = errors; }
        @Override public int write(byte[] b, int off, int len) { int w = Math.min(len, writeLimit - written); written += Math.max(0, w); return w <= 0 ? -1 : w; }
        @Override public byte[] query(byte[] cmd, int n) {
            byte[] r = new byte[n]; r[0] = cmd[0]; r[1] = cmd[1];
            if (cmd[1] == 0x62) { r[2] = 1; r[7] = (byte) states[Math.min(s++, states.length - 1)]; } else r[2] = (byte) errors[Math.min(e++, errors.length - 1)];
            return r;
        }
    }

    private static final T1000Usb.Sleeper NO_WAIT = ms -> { };

    @Test public void printWaitsForTheRunAndReportsIt() {
        FakePrinter p = new FakePrinter(new int[]{0, 2, 1, 1, 0}, new int[]{0});
        StringBuilder log = new StringBuilder();
        assertTrue(T1000Usb.printBatches(p, java.util.Arrays.asList(new byte[100], new byte[20]), log, NO_WAIT));
        assertEquals(120, p.written);
        assertTrue(log.toString(), log.toString().contains("Batch 1 of 2: printed"));
    }

    @Test public void printerErrorBeforeSendingSendsNothing() {
        FakePrinter p = new FakePrinter(new int[]{0}, new int[]{33});
        StringBuilder log = new StringBuilder();
        assertFalse(T1000Usb.printBatches(p, java.util.Collections.singletonList(new byte[10]), log, NO_WAIT));
        assertEquals(0, p.written);
        assertTrue(log.toString().contains("cover open — not sent"));
    }

    @Test public void brokenTransferOrErrorDuringPrintIsUnknownAndNeverResent() {
        FakePrinter cut = new FakePrinter(new int[]{0}, new int[]{0}); cut.writeLimit = 16384;
        StringBuilder log = new StringBuilder();
        assertFalse(T1000Usb.printBatches(cut, java.util.Arrays.asList(new byte[20000], new byte[5]), log, NO_WAIT));
        assertEquals("second batch is not sent after an unknown first", 16384, cut.written);
        assertTrue(log.toString().contains("result unknown"));
        FakePrinter jam = new FakePrinter(new int[]{0, 1}, new int[]{0, 0, 32});
        log.setLength(0);
        assertFalse(T1000Usb.printBatches(jam, java.util.Collections.singletonList(new byte[5]), log, NO_WAIT));
        assertTrue(log.toString().contains("stock jam — result unknown"));
    }

    @Test public void replyReaderJoinsFullPacketsAndStopsOnShortOne() {
        int[][] packets = {{64}, {64}, {10}, {99}};
        int[] call = {0};
        T1000Usb.Reader r = (b, off, len, t) -> call[0] < packets.length ? packets[call[0]++][0] : -1;
        assertEquals(138, T1000Usb.readReply(r, new byte[4096], 64));
        assertEquals("the packet after the short one is not read", 3, call[0]);
        assertEquals(-1, T1000Usb.readReply((b, off, len, t) -> -1, new byte[16], 64));
        int[] full = {0};
        assertEquals("a reply of exactly one packet keeps its bytes after the follow-up times out", 64,
                T1000Usb.readReply((b, off, len, t) -> full[0]++ == 0 ? 64 : -1, new byte[4096], 64));
    }

    @Test public void documentedBytesMatchStaticResearch() {
        String doc = T1000Protocol.documented();
        assertTrue(doc.contains("status 1B 62"));
        assertTrue(doc.contains("error 1B 63"));
        assertTrue(doc.contains("System information request 1B 61"));
        assertTrue(doc.contains("memory 1B 6A"));
        assertEquals("00 FF 1B", T1000Protocol.hex(new byte[]{0, (byte) 0xFF, 0x1B}));
    }

    private static UsbDiagnostics.Device printer() {
        UsbDiagnostics.Device d = new UsbDiagnostics.Device();
        d.path = "/dev/bus/usb/001/002"; d.vendorId = 0x1234; d.productId = 0xABCD; d.permission = true;
        d.manufacturer = "Vendor"; d.product = "Label printer"; d.serial = "SER-42";
        UsbDiagnostics.Iface f = new UsbDiagnostics.Iface(); f.cls = UsbConstants.USB_CLASS_PRINTER; f.subclass = 1; f.protocol = 2;
        UsbDiagnostics.Endpoint out = new UsbDiagnostics.Endpoint(); out.address = 0x01; out.direction = UsbConstants.USB_DIR_OUT; out.type = UsbConstants.USB_ENDPOINT_XFER_BULK; out.maxPacket = 64;
        UsbDiagnostics.Endpoint in = new UsbDiagnostics.Endpoint(); in.address = 0x82; in.direction = UsbConstants.USB_DIR_IN; in.type = UsbConstants.USB_ENDPOINT_XFER_BULK; in.maxPacket = 64;
        f.endpoints.add(out); f.endpoints.add(in); d.interfaces.add(f);
        return d;
    }

    @Test public void reportListsDescriptorsAndHidesSerialUnlessAsked() {
        String hidden = UsbDiagnostics.report(true, "Test phone", Collections.singletonList(printer()), false);
        assertTrue(hidden.contains("VID:PID 0x1234:0xABCD"));
        assertTrue(hidden.contains("EP 0x01 OUT BULK max 64"));
        assertTrue(hidden.contains("EP 0x82 IN BULK max 64"));
        assertTrue(hidden.contains("Printer (7/1/2)"));
        assertTrue(hidden.contains("Verify print readiness"));
        assertTrue(hidden.contains("protocol verified"));
        assertFalse(hidden.contains("SER-42"));
        assertTrue(UsbDiagnostics.report(true, "Test phone", Collections.singletonList(printer()), true).contains("SER-42"));
    }

    @Test public void reportWithoutHostSaysSo() {
        String r = UsbDiagnostics.report(false, "Phone", Collections.emptyList(), false);
        assertTrue(r.contains("Unsupported"));
        assertTrue(r.contains("Devices: 0"));
    }

    @Test public void themeTextPairsMeetWcagAa() {
        Theme.palette(true); // static palette: other tests may have loaded the light one
        int[][] pairs = {{Theme.INK, Theme.BG}, {Theme.INK, Theme.SURFACE}, {Theme.INK, Theme.ELEVATED}, {Theme.SUB, Theme.BG}, {Theme.SUB, Theme.SURFACE},
                {Theme.SUB, Theme.ELEVATED}, {Theme.ON_STEEL, Theme.STEEL}, {Theme.STEEL, Theme.ELEVATED}, {Theme.OK, Theme.OK_BG}, {Theme.WARN, Theme.WARN_BG},
                {Theme.BAD, Theme.BAD_BG}, {Theme.INK, Theme.INFO_BG}, {Theme.SUB, Theme.BAR}, {Theme.ACCENT_INK, Theme.ACCENT}, {Theme.ON_STEEL, Theme.STEEL}};
        for (int[] p : pairs) assertTrue(Integer.toHexString(p[0]) + " on " + Integer.toHexString(p[1]), Theme.contrast(p[0], p[1]) >= 4.5);
    }

    /** Signal red and glass in both themes: white on the red button, text on glass over the brightest and darkest backdrop. */
    @Test public void signalRedAndGlassMeetWcagAaInBothThemes() {
        for (boolean dark : new boolean[]{true, false}) {
            Theme.palette(dark);
            assertTrue("button text", Theme.contrast(Theme.ACCENT_INK, Theme.ACCENT) >= 4.5);
            assertTrue("red plate against the page (non-text 3:1)", Theme.contrast(Theme.ACCENT, Theme.BG) >= 3);
            assertTrue("error text", Theme.contrast(Theme.BAD, Theme.BAD_BG) >= 4.5 && Theme.contrast(Theme.BAD, Theme.SURFACE) >= 4.5);
            for (int behind : new int[]{0xFFFFFFFF, 0xFF000000, Theme.BG}) {
                int glass = over(Theme.GLASS, behind);
                assertTrue((dark ? "dark" : "light") + " ink on glass over " + Integer.toHexString(behind), Theme.contrast(Theme.INK, glass) >= 4.5);
                assertTrue((dark ? "dark" : "light") + " sub on glass over " + Integer.toHexString(behind), Theme.contrast(Theme.SUB, glass) >= 4.5);
            }
        }
        Theme.palette(true);
    }

    private static int over(int argb, int behind) {
        float k = (argb >>> 24) / 255f; int out = 0xFF000000;
        for (int shift = 0; shift <= 16; shift += 8) out |= Math.round(((argb >> shift) & 0xFF) * k + ((behind >> shift) & 0xFF) * (1 - k)) << shift;
        return out;
    }
}
