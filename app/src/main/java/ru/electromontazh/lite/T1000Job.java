package ru.electromontazh.lite;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Print-job bytes for the ProMark T-1000 (command language Nisca NPRM). Layout, tables and order follow the vendor's
 * own job builder in Promark Creator, read 25.10.2026 and checked byte for byte against its output
 * (docs/printing/PROMARK_T1000_PROTOCOL_RU.md, fixtures in T1000JobTest). Not yet confirmed by a physical print.
 * One batch = clear buffer, marker template, each marker (copies, lines, page end), then cut settings and print.
 * Horizontal text, no frame. Defaults copy the owner's printer panel (26.10.2026): 3 mm at 50 %, narrow spacing, auto length.
 */
final class T1000Job {
    private T1000Job() {}

    /** Consumable code printed on the cassette/box → printer media id (Creator's table for the T-1000). */
    static final String[][] MEDIA = {
            {"PO-01", "00"}, {"PO-02", "01"}, {"PO-03", "02"}, {"PO-04", "03"}, {"PO-05", "04"}, {"PO-06", "05"}, {"PO-068", "06"},
            {"PKZ20", "06"}, {"PO-07", "07"}, {"PO-08", "08"}, {"POZ01", "10"}, {"POZ02", "11"}, {"POZ03", "12"}, {"POZ04", "13"},
            {"POZ05", "14"}, {"POZ06", "15"}, {"POZ07", "16"}, {"POZ08", "17"}, {"PHM20024", "20"}, {"PHM20032", "21"},
            {"PHM20048", "22"}, {"PO-06Q", "22"}, {"PHM20064", "23"}, {"PO-068Q", "23"}, {"PKZ20Q", "23"}, {"PHZ20024", "30"},
            {"HS224", "30"}, {"PHZ20032", "31"}, {"HS232", "31"}, {"PHZ20048", "32"}, {"HS248", "32"}, {"PHZ20064", "33"},
            {"HS264", "33"}, {"PHZF20024", "40"}, {"PHZF20032", "41"}, {"PHZF20048", "42"}, {"PHZF20064", "43"}, {"PP+046", "50"},
            {"PP+063", "51"}, {"PP+090", "52"}, {"PP+100", "53"}, {"PP+110", "54"}, {"PPA+090", "55"}, {"PPAZ+090", "55"},
            {"PROMARK-PL060", "60"}, {"PROMARK-PL090", "61"}, {"PROMARK-PL120", "62"}, {"PROMARK-PLL33", "70"}};

    static final String SEP_NONE = "none", SEP_HALF = "half", SEP_LINE = "line", SEP_DOTTED = "dotted";
    static final int MAX_MARKER_COPIES = 100, MAX_LINES = 3;
    /** Font heights the T-1000 accepts, mm. */
    static final String[] FONTS = {"1.3", "2", "3", "6"};

    /** One batch per call: the caller splits long jobs (see split). */
    static final class Settings {
        String media = "PO-01";
        String fontMm = "3";       // owner's printer setting 26.10.2026: 3 mm at 50 % width
        boolean narrow = true;
        boolean narrowSpacing = true;
        double lengthMm;           // 0 = printer sizes the marker to its text
        String separator = SEP_HALF;
        boolean cutEachSet;        // full cut after every set instead of only at the end
        int setCopies = 1;         // whole-set repeats in this print command, 1..99
    }

    static final class Marker {
        final String[] lines; final int copies;
        Marker(String text, int copies) { this.lines = text.split("\n", -1); this.copies = copies; }
    }

    /**
     * Text the batch carries: Creator's units (2 + lines + characters per marker), except that a non-ASCII character
     * counts its 6 bytes, so a Cyrillic batch cannot outgrow the 12032-byte buffer the way Creator's count would allow.
     */
    static int contentLength(Marker m) {
        int n = 2 + m.lines.length;
        for (String l : m.lines) for (int i = 0; i < l.length(); i++) n += l.charAt(i) < 0x80 ? 1 : 6;
        return n;
    }

    /** @throws IllegalArgumentException with a message for the fitter when the settings or text cannot be printed. */
    static byte[] batch(List<Marker> markers, Settings s) {
        if (markers.isEmpty()) throw new IllegalArgumentException("No markers to print.");
        String media = mediaId(s.media);
        int lines = markers.get(0).lines.length;
        for (Marker m : markers) {
            if (m.lines.length != lines) throw new IllegalArgumentException("Markers in one job must have the same number of lines.");
            if (m.copies < 1) throw new IllegalArgumentException("A marker needs at least one copy.");
        }
        if (lines > MAX_LINES) throw new IllegalArgumentException("Up to " + MAX_LINES + " lines per marker.");
        if (lines == 2 && "6".equals(s.fontMm)) throw new IllegalArgumentException("The 6 mm font does not fit on two lines.");
        if (lines == 3 && !"1.3".equals(s.fontMm)) throw new IllegalArgumentException("Three lines require the 1.3 mm font.");
        if (s.lengthMm != 0 && (s.lengthMm < 8 || s.lengthMm >= 1000)) throw new IllegalArgumentException("Marker length: at least 8 mm, or 0 to fit the text.");
        if (s.setCopies < 1 || s.setCopies > 99) throw new IllegalArgumentException("Enter 1 to 99 set repeats.");
        boolean transparent = s.media.endsWith("Q");
        Bytes b = new Bytes();
        b.esc('D');                                                    // clear the printer's job buffer
        b.esc('F', '0').esc('K', '0').esc('G', '1').esc('S', fontByte(s.fontMm, s.narrow)).esc('G', '0' + lines).esc('P', s.narrowSpacing ? '0' : '1');
        if (s.lengthMm == 0) b.esc('Y');                               // auto length
        else b.esc('N').ascii(String.format(Locale.ROOT, "%06.2f", s.lengthMm).replace(".", "")).esc('T', '0').esc('U', '0');
        for (Marker m : markers)
            for (int left = m.copies; left > 0; left -= MAX_MARKER_COPIES) {
                b.esc('R').ascii(String.format(Locale.ROOT, "%03d", Math.min(left, MAX_MARKER_COPIES)));
                for (int i = 0; i < m.lines.length; i++) { if (i > 0) b.esc('C'); text(b, m.lines[i]); }
                b.esc('E');                                            // marker end
            }
        b.esc('J', '0', '3', '0', 0).esc('J', '0', '2', '0', 0);      // centre line, underline: off
        b.esc('J', '2', '0').raw(halfCut(s.separator));
        b.esc('J', '2', '1', s.cutEachSet ? '1' : '0', 0);
        b.esc('O').ascii(media).raw('2', 0x01, 0xF5);                 // length correction 0 %
        b.esc('J', '0', '5', transparent ? '0' : '1', 0);
        b.esc('I').ascii(media).ascii(String.format(Locale.ROOT, "%02d", s.setCopies));
        return b.toByteArray();
    }

    /** Markers grouped so each batch stays under the printer's buffer budget (Creator: buffer / 4 characters). */
    static List<List<Marker>> split(List<Marker> markers, int budget) {
        List<List<Marker>> out = new ArrayList<>();
        List<Marker> cur = new ArrayList<>();
        int used = 0;
        for (Marker m : markers) {
            int len = contentLength(m);
            if (!cur.isEmpty() && used + len >= budget) { out.add(cur); cur = new ArrayList<>(); used = 0; }
            cur.add(m); used += len;
        }
        if (!cur.isEmpty()) out.add(cur);
        return out;
    }

    /**
     * Batches for a marking job. "full" (separate sleeves) prints each marker as its own run with a full cut after every
     * copy; "half" and "none" print one strip with half cuts or nothing between markers and a full cut at the end.
     */
    static List<byte[]> forJob(List<String> texts, int copies, String cutMode, double lengthMm, String media, int budget) {
        T1000Job.Settings s = new T1000Job.Settings();
        s.media = media; s.lengthMm = lengthMm;
        if (texts.isEmpty()) throw new IllegalArgumentException("No markers to print.");
        if (copies < 1 || copies > 99) throw new IllegalArgumentException("Enter 1 to 99 copies.");
        List<byte[]> out = new ArrayList<>();
        List<Marker> markers = new ArrayList<>();
        int maxLines = 1;
        boolean separate = "full".equals(cutMode);
        for (String text : texts) {
            Marker marker = new Marker(text, separate ? 1 : copies);
            if (marker.lines.length > MAX_LINES) throw new IllegalArgumentException("Up to three lines per marker.");
            maxLines = Math.max(maxLines, marker.lines.length);
            markers.add(marker);
        }
        if (separate) {
            s.separator = SEP_NONE; s.cutEachSet = true; s.setCopies = copies;
            for (Marker marker : markers) {
                s.fontMm = marker.lines.length == 3 ? "1.3" : "3";
                s.narrow = marker.lines.length != 3;
                out.add(batch(java.util.Collections.singletonList(marker), s));
            }
            return out;
        }
        // NPRM specifies one layout per strip. An explicit blank line preserves the final cut and marker order.
        s.fontMm = maxLines == 3 ? "1.3" : "3";
        s.narrow = maxLines != 3;
        s.separator = "half".equals(cutMode) ? SEP_HALF : SEP_NONE;
        for (int i = 0; i < markers.size(); i++) {
            Marker m = markers.get(i);
            String padded = texts.get(i);
            for (int n = m.lines.length; n < maxLines; n++) padded += "\n";
            Marker ready = new Marker(padded, copies);
            if (contentLength(ready) >= budget) throw new IllegalArgumentException("A marker exceeds the printer buffer.");
            markers.set(i, ready);
        }
        for (List<Marker> part : split(markers, budget)) out.add(batch(part, s));
        return out;
    }

    static String mediaId(String code) {
        for (String[] m : MEDIA) if (m[0].equals(code)) return m[1];
        throw new IllegalArgumentException("Unknown stock code: " + code);
    }

    static int fontByte(String mm, boolean narrow) {
        switch (mm) {
            case "1.3": if (narrow) break; return '6';
            case "2": return narrow ? '0' : '1';
            case "3": return narrow ? '2' : '3';
            case "6": return narrow ? '4' : '5';
            default: break;
        }
        throw new IllegalArgumentException("Font " + mm + " mm" + (narrow ? " narrow" : "") + " is unsupported on T-1000.");
    }

    private static int[] halfCut(String sep) {
        switch (sep) {
            case SEP_HALF: return new int[]{'1', 0};
            case SEP_NONE: return new int[]{'0', '0'};
            case SEP_LINE: return new int[]{'0', '1'};
            case SEP_DOTTED: return new int[]{'0', '2'};
            default: throw new IllegalArgumentException("Unknown separator: " + sep);
        }
    }

    /** Printable ASCII as is; other characters as ESC J 1 + 2-byte Promark code; an empty line prints one space. */
    static void text(Bytes b, String line) {
        if (line.isEmpty()) { b.raw(' '); return; }
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == 'і') c = 'i'; else if (c == 'І') c = 'I';     // Ukrainian і prints as Latin, as in Creator
            if (c >= 0x20 && c < 0x7F) { b.raw(c); continue; }
            int code = code(c);
            if (code < 0) throw new IllegalArgumentException(String.format(Locale.ROOT, "T-1000 cannot print “%c” (U+%04X)", c, (int) c));
            b.esc('J', '1', code >> 8, code & 0xFF, 0);
        }
    }

    static int code(char c) {
        if (c == '²') return 0x0404;
        if (c == '→') return 0x0409; // shortcut: glyph identified in Creator's symbol font, not mapped by Creator itself; confirm on the first print
        int i = CODES.indexOf(c);
        while (i >= 0 && (i & 1) != 0) i = CODES.indexOf(c, i + 1); // match only the character half of a pair
        return i < 0 ? -1 : CODES.charAt(i + 1);
    }

    /** Pairs (character, Promark code) produced by Creator's converter, minus the codes it blocks on the T-1000. */
    private static final String CODES = ""
            + "¡¤¢¨£©¥ªª\u009Fµ¦º ¿£"
            + "À̀Á́Â̂Ã̃Ä\u0098Å\u0099Æ¢Ç\u009E"
            + "È̄É\u009AÊ̅Ë̆Í̇Î̈Ï̉Ñ\u009D"
            + "ÓȥÔ̊Õ̋Ö\u009BÙ̌Ú̍Û̎Ü\u009C"
            + "ß¥à\u0083á\u0080â\u0081ã̏ä\u0082å\u0084æ¡"
            + "ç\u0097è\u0088é\u0085ê\u0086ë\u0087ì\u008Cí\u0089î\u008A"
            + "ï\u008Bñ\u0096ò\u0090óȵô\u008Eõ̐ö\u008Fù\u0094"
            + "ú\u0091û\u0092ü\u0093ÿ\u0095ĄȠąȰĆȡćȱ"
            + "ĘȢęȲŁȣłȳŃȤńȴŒ̑œ̒"
            + "ŚȦśȶŸ̓ŹȧźȷŻȨżȸƒ¬"
            + "Ω§ЁĦЃ̘Є̙Ї̚АĠБġВĢ"
            + "ГģДĤЕĥЖħЗĨИĩЙĪКī"
            + "ЛĬМĭНĮОįПİРıСĲТĳ"
            + "УĴФĵХĶЦķЧĸШĹЩĺЪĻ"
            + "ЫļЬĽЭľЮĿЯŀаŐбőвŒ"
            + "гœдŔеŕжŗзŘиřйŚкś"
            + "лŜмŝнŞоşпŠрšсŢтţ"
            + "уŤфťхŦцŧчŨшũщŪъū"
            + "ыŬьŭэŮюůяŰёŖѓ̛є̜"
            + "ї̝₧«№̞";

    static final class Bytes extends ByteArrayOutputStream {
        Bytes raw(int... v) { for (int x : v) write(x); return this; }
        Bytes esc(int... v) { write(0x1B); return raw(v); }
        Bytes ascii(String s) { for (int i = 0; i < s.length(); i++) write(s.charAt(i)); return this; }
    }
}
