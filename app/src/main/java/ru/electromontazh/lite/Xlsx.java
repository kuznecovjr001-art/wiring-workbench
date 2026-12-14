package ru.electromontazh.lite;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * The smallest workbook Excel and LibreOffice open: sheets of text cells (inline strings), a bold first row by style,
 * no formulas, no dependency (docs/references/OSS_CANDIDATES_2026-10-26.md: Apache POI ≈ 13 MB was rejected).
 */
final class Xlsx {
    private Xlsx() { }

    static final class Sheet {
        final String name; final List<String[]> rows = new ArrayList<>();
        Sheet(String name, String... head) { this.name = name; rows.add(head); }
        Sheet row(String... cells) { rows.add(cells); return this; }
    }

    static byte[] write(List<Sheet> sheets) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(out)) {
            StringBuilder types = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                    + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                    + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
                    + "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>");
            StringBuilder book = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets>");
            StringBuilder rels = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");
            for (int i = 1; i <= sheets.size(); i++) {
                types.append("<Override PartName=\"/xl/worksheets/sheet").append(i).append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
                book.append("<sheet name=\"").append(esc(sheetName(sheets.get(i - 1).name))).append("\" sheetId=\"").append(i).append("\" r:id=\"rId").append(i).append("\"/>");
                rels.append("<Relationship Id=\"rId").append(i).append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet").append(i).append(".xml\"/>");
            }
            rels.append("<Relationship Id=\"rId").append(sheets.size() + 1).append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/></Relationships>");
            put(z, "[Content_Types].xml", types.append("</Types>").toString());
            put(z, "_rels/.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                    + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>");
            put(z, "xl/workbook.xml", book.append("</sheets></workbook>").toString());
            put(z, "xl/_rels/workbook.xml.rels", rels.toString());
            put(z, "xl/styles.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
                    + "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font><font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>"
                    + "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill></fills>"
                    + "<borders count=\"1\"><border/></borders><cellStyleXfs count=\"1\"><xf/></cellStyleXfs>"
                    + "<cellXfs count=\"2\"><xf xfId=\"0\"/><xf xfId=\"0\" fontId=\"1\" applyFont=\"1\"/></cellXfs></styleSheet>");
            for (int i = 0; i < sheets.size(); i++) {
                StringBuilder s = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>");
                List<String[]> rows = sheets.get(i).rows;
                for (int r = 0; r < rows.size(); r++) {
                    s.append("<row r=\"").append(r + 1).append("\">");
                    String[] cells = rows.get(r);
                    for (int c = 0; c < cells.length; c++)
                        s.append("<c r=\"").append(column(c)).append(r + 1).append("\" t=\"inlineStr\"").append(r == 0 ? " s=\"1\"" : "")
                                .append("><is><t xml:space=\"preserve\">").append(esc(cells[c] == null ? "" : cells[c])).append("</t></is></c>");
                    s.append("</row>");
                }
                put(z, "xl/worksheets/sheet" + (i + 1) + ".xml", s.append("</sheetData></worksheet>").toString());
            }
        }
        return out.toByteArray();
    }

    /** A, B, … Z, AA, AB … */
    static String column(int i) { StringBuilder b = new StringBuilder(); for (int n = i + 1; n > 0; n = (n - 1) / 26) b.insert(0, (char) ('A' + (n - 1) % 26)); return b.toString(); }

    /** Excel refuses a sheet name over 31 characters or with []:*?/\ in it. */
    static String sheetName(String n) { String s = n.replaceAll("[\\[\\]:*?/\\\\]", " "); return s.length() > 31 ? s.substring(0, 31) : s; }

    /** XML text; control characters other than tab and line breaks are dropped (they make the file unreadable). */
    static String esc(String v) {
        StringBuilder b = new StringBuilder(v.length());
        for (char ch : v.toCharArray()) {
            if (ch == '&') b.append("&amp;"); else if (ch == '<') b.append("&lt;"); else if (ch == '>') b.append("&gt;"); else if (ch == '"') b.append("&quot;");
            else if (ch >= 0x20 || ch == '\t' || ch == '\n' || ch == '\r') b.append(ch);
        }
        return b.toString();
    }

    private static void put(ZipOutputStream z, String name, String text) throws IOException {
        z.putNextEntry(new ZipEntry(name)); z.write(text.getBytes(StandardCharsets.UTF_8)); z.closeEntry();
    }
}
