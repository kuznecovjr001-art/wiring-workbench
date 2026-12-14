package org.wiringworkbench.android;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Spreadsheet headers and cell types accepted by the portable wire table. */
final class ImportModel {
    private ImportModel() {}

    private static final Map<String, String[]> WIRE_COLS = new LinkedHashMap<>();
    static {
        WIRE_COLS.put("source_key",new String[]{"source_key"});
        WIRE_COLS.put("harness", new String[]{"harness", "жгут"});
        WIRE_COLS.put("cable", new String[]{"cable", "кабель"});
        WIRE_COLS.put("core", new String[]{"core", "жила", "провод", "обозначение", "обозначение_провода", "обозначение_проводов/жил_кабеля"});
        WIRE_COLS.put("from_place", new String[]{"from_place", "место_откуда", "откуда_место"});
        WIRE_COLS.put("from_point", new String[]{"from_device", "from_point", "from", "откуда", "позиция_откуда", "откуда_позиция"});
        WIRE_COLS.put("from_pin", new String[]{"from_pin", "вывод_откуда", "откуда_вывод"});
        WIRE_COLS.put("termin_a", new String[]{"termination_from", "termin_a", "оконцевание_откуда", "откуда_оконцевание"});
        WIRE_COLS.put("to_place", new String[]{"to_place", "место_куда", "куда_место"});
        WIRE_COLS.put("to_point", new String[]{"to_device", "to_point", "to", "куда", "позиция_куда", "куда_позиция"});
        WIRE_COLS.put("to_pin", new String[]{"to_pin", "вывод_куда", "куда_вывод"});
        WIRE_COLS.put("termin_b", new String[]{"termination_to", "termin_b", "оконцевание_куда", "куда_оконцевание"});
        WIRE_COLS.put("cable_mark", new String[]{"cable_mark", "марка", "марка_кабеля", "марка_провода"});
        WIRE_COLS.put("section", new String[]{"section", "сечение", "сечение_мм2", "сечение,_мм2"});
        WIRE_COLS.put("length", new String[]{"length", "длина", "длина_м", "длина,_м"});
        WIRE_COLS.put("article", new String[]{"article", "артикул", "документ", "артикул/документ_на_поставку"});
        WIRE_COLS.put("note", new String[]{"note", "примечание"});
        WIRE_COLS.put("kind", new String[]{"kind", "тип", "тип_операции", "операция"});
        WIRE_COLS.put("verify", new String[]{"verify", "сверка", "статус_сверки"});
        WIRE_COLS.put("source_ref", new String[]{"source_ref", "источник", "кадр"});
    }

    static String normHeader(String h) {
        return h.trim().toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("[\\s\\-]+", "_");
    }

    /** Recognize the same engineering columns in CSV and in the fitter's portable table. */
    static String wireColumn(String header) {
        String key = normHeader(header);
        for (Map.Entry<String, String[]> col : WIRE_COLS.entrySet())
            for (String alias : col.getValue())
                if (normHeader(alias).equals(key)) return col.getKey();
        return null;
    }

    static Boolean parseBool(String raw) {
        String v = Wiring.upper(raw);
        if (v.isEmpty()) return null;
        if (v.equals("1") || v.equals("ДА") || v.equals("TRUE") || v.equals("YES") || v.equals("+") || v.equals("Х") || v.equals("X")) return true;
        if (v.equals("0") || v.equals("НЕТ") || v.equals("FALSE") || v.equals("NO") || v.equals("-") || v.equals("—")) return false;
        return null;
    }

    /** Normalized decimal text ("1,5" -> "1.5"); "" for blank or dash; throws for garbage. */
    static String decimal(String raw, String what) {
        String s = raw == null ? "" : raw.trim().replace(String.valueOf((char) 0xA0), "").replace(" ", "");
        if (s.isEmpty() || s.equals("-") || s.equals("—")) return "";
        s = s.replace(',', '.');
        double d;
        try { d = Double.parseDouble(s); } catch (NumberFormatException e) { throw new IllegalArgumentException(what + " is not a number: “" + raw + "»"); }
        if (!Double.isFinite(d) || d < 0) throw new IllegalArgumentException(what + " must be non-negative and finite: “" + raw + "»");
        return fmt(d);
    }

    static String fmt(double d) {
        if (d == Math.rint(d) && Math.abs(d) < 1e12) return String.valueOf((long) d);
        String s = String.format(Locale.ROOT, "%.6f", d);
        s = s.replaceAll("0+$", "");
        return s.endsWith(".") ? s.substring(0, s.length() - 1) : s;
    }
}
