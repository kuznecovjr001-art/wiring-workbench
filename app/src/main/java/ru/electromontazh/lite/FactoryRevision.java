package ru.electromontazh.lite;

import android.content.ContentValues;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Reads signed, packaged production data without altering the source's numeric strings. */
final class FactoryRevision {
    private FactoryRevision() {}
    private static final Pattern ROW_KEY=Pattern.compile("t[0-9]+-v[0-9]+(?:-[a-zA-Z0-9]+)*\\|(?:[0-9]+|delta)\\|[0-9]+");
    static boolean rowKey(String key) {
        return key!=null && ROW_KEY.matcher(key.startsWith("W|")?key.substring(2):key).matches();
    }

    static String csvKey(String key) {
        return !key.startsWith("W|") && rowKey(key) ? "W|"+key : key;
    }
    static boolean hasLengthUnit(String sourceRef) {
        return !sourceRef.contains("\nЕдиница длины в ТЭ не указана.")
                && !sourceRef.contains("\nLength unit not specified.")
                && !sourceRef.contains("\nLength unit not specified in the source table.");
    }
    /** Render a previously generated default name using the current catalog spelling. */
    static void displayName(ContentValues cabinet) {
        String code = Db.s(cabinet,"type_code");
        if (!code.startsWith("FACTORY-")) return;
        String number = code.substring("FACTORY-".length());
        String name = Db.s(cabinet,"name");
        if (name.equals("Шкаф типа " + number) || name.equals("Шкаф тип " + number))
            cabinet.put("name","Cabinet type " + number);
    }
    static ImportModel.Parsed parse(String data) {
        List<List<String>> lines = Csv.parse(data);
        List<String> header = lines.get(0);
        ImportModel.Parsed parsed = new ImportModel.Parsed(ImportModel.WIRES);
        parsed.compare.addAll(ImportModel.WIRE_CONTENT);
        parsed.compare.add("source_ref");
        Set<String> keys = new HashSet<>();
        for (int i=1;i<lines.size();i++) {
            List<String> line = lines.get(i);
            if(line.size()!=header.size()) throw new IllegalArgumentException("Wrong line "+i);
            ImportModel.Row row = new ImportModel.Row(i+1);
            for(int c=0;c<header.size();c++) row.f.put(header.get(c),line.get(c));
            String key=row.f.remove("source_key");
            if(key==null || !key.startsWith("W|") || !keys.add(key)) throw new IllegalArgumentException("Wrong Line Key "+i);
            row.key=key;
            row.f.put("kind",Wiring.detectKind(row.get("kind"),row.get("core"),row.get("from_point"),row.get("to_point")));
            parsed.rows.add(row);
        }
        return parsed;
    }
}
