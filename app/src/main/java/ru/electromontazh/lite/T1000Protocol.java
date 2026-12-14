package ru.electromontazh.lite;

import java.util.Locale;

/**
 * Partex ProMark T-1000 queries and reply parsing, as read from Promark Creator 25.10.2026
 * (docs/printing/PROMARK_T1000_PROTOCOL_RU.md); print jobs are built by T1000Job. VERIFIED gates production
 * printing from marking jobs and flips only after the owner confirms a physical test print.
 */
final class T1000Protocol {
    private T1000Protocol() {}

    /** Owner 26.10.2026: TEST123 printed correctly on the T-1000 XL (device 26, country SW); production printing enabled. */
    static final boolean VERIFIED = true;

    private static final byte[] QUERY_SYSTEM_INFO = {0x1B, 0x61};
    private static final byte[] QUERY_STATUS = {0x1B, 0x62};
    private static final byte[] QUERY_ERROR = {0x1B, 0x63};
    private static final byte[] QUERY_MEMORY = {0x1B, 0x6A};

    static byte[] querySystemInfo() { return guarded(QUERY_SYSTEM_INFO); }
    static byte[] queryStatus() { return guarded(QUERY_STATUS); }
    static byte[] queryError() { return guarded(QUERY_ERROR); }
    static byte[] queryMemory() { return guarded(QUERY_MEMORY); }

    /**
     * Test plan step 2 only: the four read-only queries, sent once each per operator confirmation so the raw
     * replies can be compared with the printer display. Ungated by design, yet they do not make the protocol VERIFIED.
     * Owner's printer 25.10.2026: 1B 62 answered "1B 62" + 8 bytes, so a reply echoes its command.
     */
    static byte[][] queryProbes() { return new byte[][]{QUERY_SYSTEM_INFO.clone(), QUERY_STATUS.clone(), QUERY_ERROR.clone(), QUERY_MEMORY.clone()}; }

    /** True when the reply starts with the command bytes (the framing seen on the owner's printer). */
    static boolean echoes(byte[] command, byte[] reply, int len) {
        if (len < command.length) return false;
        for (int i = 0; i < command.length; i++) if (reply[i] != command[i]) return false;
        return true;
    }

    /** Error codes of the 1B 63 reply, as Promark Creator names them. */
    static String errorName(int code) {
        switch (code) {
            case 0: return "no error";
            case 10: return "print head home sensor";
            case 11: return "print head movement error";
            case 12: return "cutter movement error";
            case 20: return "stock not installed";
            case 21: return "stock depleted";
            case 22: return "stock edge not found";
            case 30: return "ribbon not installed";
            case 31: case 40: return "ribbon depleted";
            case 32: return "stock jam";
            case 33: return "cover open";
            case 50: return "feed error";
            case 60: return "battery level";
            case 65: case 66: return "warm-up temperature error";
            case 70: return "check the size lever";
            default: return "unknown code " + code;
        }
    }

    static final int STANDBY = 0, PRINTING = 1, WARMING = 2;

    /** Reply fields as Creator parses them (docs/printing/PROMARK_T1000_PROTOCOL_RU.md); null for a reply of the wrong shape. */
    static String describe(byte[] r, int len) {
        if (len < 2 || r[0] != 0x1B) return null;
        switch (r[1]) {
            case 0x61: return len < 10 ? null : "device " + (char) r[2] + (char) r[3] + " (T-1000 = 25, XL = 26), region " + (char) r[4] + (char) r[5]
                    + ", ROM " + new String(r, 6, 4, java.nio.charset.StandardCharsets.ISO_8859_1).replace('\0', ' ').trim();
            case 0x62: {
                if (len < 10) return null;
                int s = r[7] & 0xFF;
                return (r[2] != 0 ? "ribbon OK" : "ribbon unrecognized") + " · " + (r[3] == 0 ? "black" : "white") + ", " + (r[4] == 0 ? "long" : "short")
                        + " · ribbon remaining " + (r[6] & 0xFF) + " %"
                        + " · " + (s == STANDBY ? "idle" : s == PRINTING ? "printing" : s == WARMING ? "warming up" : "state " + s) + " · version " + (r[8] & 0xFF);
            }
            case 0x63: return len < 4 ? null : "error: " + errorName(r[2] & 0xFF);
            case 0x6A: return len < 28 ? null : "files in folders " + T1000Protocol.hex(java.util.Arrays.copyOfRange(r, 2, 12));
            default: return null;
        }
    }

    /** Read-only view of the documented bytes for the help screen and test fixtures. */
    static String documented() {
        return "System information request " + hex(QUERY_SYSTEM_INFO) + ", status " + hex(QUERY_STATUS)
                + ", error " + hex(QUERY_ERROR) + ", memory " + hex(QUERY_MEMORY);
    }

    private static byte[] guarded(byte[] command) {
        if (!VERIFIED) throw new IllegalStateException("T-1000 commands are disabled until protocol verification on the printer.");
        return command.clone();
    }

    static String hex(byte[] bytes) {
        StringBuilder b = new StringBuilder();
        for (byte x : bytes) { if (b.length() > 0) b.append(' '); b.append(String.format(Locale.ROOT, "%02X", x & 0xFF)); }
        return b.toString();
    }
}
