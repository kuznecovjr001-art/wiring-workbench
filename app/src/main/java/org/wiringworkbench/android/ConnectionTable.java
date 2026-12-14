package org.wiringworkbench.android;

import android.content.ContentValues;
import android.database.sqlite.SQLiteDatabase;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class ConnectionTable {
    static final String[][] FIELDS = {
        {"core","Conductor","Жила"}, {"from_point","From","Откуда"}, {"from_pin","Contact A","Контакт А"}, {"to_point","To","Куда"}, {"to_pin","Contact B","Контакт Б"},
        {"cable","Cable","Кабель"}, {"from_place","Location A","Место А"}, {"to_place","Location B","Место Б"}, {"termin_a","Termination A","Оконцевание А"}, {"termin_b","Termination B","Оконцевание Б"},
        {"harness","Harness","Жгут"}, {"cable_mark","Cable type","Марка кабеля"}, {"section","Cross-section","Сечение"}, {"length","Length","Длина"}, {"article","Part number","Артикул"},
        {"note","Description","Примечание"}, {"kind","Operation","Тип"}, {"verify","Review","Сверка"}, {"source_ref","Source","Источник"}, {"source_key","Row key","Ключ строки"},
        {"previous_length","Reference length, m","Длина из предыдущей ТЭ, м"}, {"measured_m","Measured length, m","Фактическая длина, м"}, {"field_note","Wire note","Замечание к жиле"},
        {"done_a","End A connected","Подключено А"}, {"done_b","End B connected","Подключено Б"}, {"sleeve_done","Marker fitted","Кембрик установлен"},
        {"sleeve_b_done","End B marker fitted","Кембрик второго конца"}
    };
    static final int MAX_ROWS = 20000;
    final String name, fileHash;
    // Origin is for traceability. Only the digest of the bytes actually received identifies a saved table.
    private String sourceSha="";
    String serial="";
    boolean fresh;
    private boolean previewedAsNew;
    String title() { return (serial.isEmpty()?"":"№ "+serial+" · ")+name; }
    final List<ContentValues> rows;
    int unknownOperations;
    long existingId=-1;
    static boolean unknown(ContentValues wire) { return Wiring.parseKind(Db.s(wire,"kind"))==null; }
    private final Map<String,String> notes=new LinkedHashMap<>();
    ConnectionTable(String name, String hash, List<ContentValues> rows) { this.name=name; this.fileHash=hash; this.rows=rows; }

    // Already installed files keep their local work even if old inputs no longer pass the current parser.
    static ConnectionTable openOrRead(Db db,byte[] bytes,String filename) {
        String digest=BundledAssets.sha256(bytes);
        List<ContentValues> found=db.rows("cabinets","digest=?",new String[]{digest},null,"1");
        if (found.isEmpty()) {
            ConnectionTable incoming=read(bytes,filename);
            incoming.previewedAsNew=true;
            return incoming;
        }
        ContentValues cabinet=found.get(0);
        long id=Db.id(cabinet);
        ConnectionTable installed=new ConnectionTable(Db.s(cabinet,"name"),digest,db.endpointRows(id));
        installed.serial=Db.s(cabinet,"serial");
        installed.existingId=id;
        for (ContentValues row:installed.rows) if (unknown(row)) installed.unknownOperations++;
        return installed;
    }

    static ConnectionTable read(byte[] bytes, String filename) {
        String text = Csv.decode(bytes);
        String title = filename;
        String source="",serial="";
        if (text.trim().startsWith("{")) return WorkCopy.decode(bytes,text.trim());
        List<List<String>> cells;
        Map<String,String> notes=new LinkedHashMap<>();
        Set<Integer> previousRows=new HashSet<>();
        boolean localCopy=false;
        if (text.replace("\uFEFF","").trim().startsWith("<")) {
            Document doc = Jsoup.parse(text);
            Elements marked = doc.select("table[data-wiring]");
            if (marked.size()>1) throw new IllegalArgumentException("This file contains multiple connection tables. Choose a file for one panel.");
            Element table = marked.isEmpty() ? doc.selectFirst("table") : marked.first();
            if (table == null) throw new IllegalArgumentException("No connection table found in the HTML file.");
            if (table.hasAttr("data-name") && !table.attr("data-name").trim().isEmpty()) title = table.attr("data-name");
            localCopy="1".equals(table.attr("data-wiring")) && "1".equals(table.attr("data-records"));
            if ("1".equals(table.attr("data-wiring")) && table.hasAttr("data-serial"))
                serial=WorkCopy.number(table.attr("data-serial"));
            if ("1".equals(table.attr("data-wiring")) && table.hasAttr("data-source-sha")) {
                source=table.attr("data-source-sha");
                if (!source.matches("[a-fA-F0-9]{64}"))
                    throw new IllegalArgumentException("The source table identifier is invalid. Check the copy.");
            }
            if ("1".equals(table.attr("data-records"))) {
                for (Element tr:doc.select("table[data-point-notes] tr")) {
                    Elements pair=tr.children();
                    if (pair.size()!=2 || pair.get(0).wholeText().isEmpty()
                            || notes.size()>=4*MAX_ROWS
                            || notes.put(pair.get(0).wholeText(),pair.get(1).wholeText())!=null)
                        throw new IllegalArgumentException("Check the location notes.");
                }
            }
            cells = new ArrayList<>();
            for (Element tr : table.select("tr")) {
                if (tr.closest("table") != table) continue;
                List<String> line = new ArrayList<>();
                for (Element cell : tr.children()) {
                    if (!cell.normalName().matches("th|td")) continue;
                    if ((!cell.attr("colspan").isEmpty() && !"1".equals(cell.attr("colspan"))) ||
                        (!cell.attr("rowspan").isEmpty() && !"1".equals(cell.attr("rowspan"))))
                        throw new IllegalArgumentException("Use a table without merged cells.");
                    line.add(cells.isEmpty() && cell.hasAttr("data-field") ? cell.attr("data-field") : cell.wholeText());
                }
                if (!line.isEmpty()) {
                    if (tr.hasAttr("data-previous")) previousRows.add(cells.size());
                    cells.add(line);
                }
                if (cells.size()>MAX_ROWS+1) throw new IllegalArgumentException("Too many rows.");
            }
        } else cells = Csv.parse(text);
        return parse(bytes,title,source,serial,cells,notes,previousRows,localCopy);
    }

    static ConnectionTable parse(byte[] bytes,String title,String source,String serial,List<List<String>> cells,
                                 Map<String,String> notes,Set<Integer> previousRows,boolean localCopy) {
        if (title.length()>4096) throw new IllegalArgumentException("The table name is too long.");
        for (String note:notes.values()) if (note.length()>FieldRecords.MAX_NOTE)
            throw new IllegalArgumentException("A location note is too long.");
        int unknown=0;
        if (cells.size()<2 || cells.size()>MAX_ROWS+1) throw new IllegalArgumentException("Use a table with 1 to 20,000 connections.");
        List<String> columns = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String header : cells.get(0)) {
            if (isMeasurementReportHeader(header, cells.get(0)))
                throw new IllegalArgumentException("This is a measurement report. Import a connection table instead.");
            String field = field(header);
            if (field!=null && !seen.add(field)) throw new IllegalArgumentException("Duplicate column “"+header+"”");
            columns.add(field);
        }
        if ((!seen.contains("core") && !seen.contains("cable")) || (!seen.contains("from_point") && !seen.contains("to_point")))
            throw new IllegalArgumentException("Include Conductor or Cable and at least one of From or To.");
        List<ContentValues> wires = new ArrayList<>();
        for (int r=1;r<cells.size();r++) {
            List<String> line=cells.get(r);
            if (line.size()!=columns.size()) throw new IllegalArgumentException("The number of cells in row "+(r+1)+" does not match the header.");
            ContentValues wire=new ContentValues();
            for (int i=0;i<line.size();i++) {
                String key=columns.get(i), value=line.get(i);
                if (key==null) continue;
                int max="field_note".equals(key) || "source_ref".equals(key)?FieldRecords.MAX_NOTE:4096;
                if (value.length()>max) throw new IllegalArgumentException("A field is too long in row "+(r+1));
                if (isMark(key)) {
                    Boolean mark=ImportModel.parseBool(value);
                    if (mark==null && !value.isEmpty()) throw new IllegalArgumentException("Unknown completion mark in row "+(r+1));
                    wire.put(key,Boolean.TRUE.equals(mark)?1:0);
                } else wire.put(key,value);
            }
            if (wire.containsKey("previous_length")) {
                String previous=Db.s(wire,"previous_length");
                if (!previous.isEmpty() && (!"0".equals(Db.s(wire,"length")) || !previous.matches("[0-9]+(?:[.,][0-9]+)?")))
                    throw new IllegalArgumentException("Check the reference length in row "+(r+1));
                if (previous.isEmpty() && !(previousRows.contains(r) && "0".equals(Db.s(wire,"length"))))
                    wire.remove("previous_length");
            }
            if (wire.containsKey("measured_m")) {
                String value=FieldRecords.length(Db.s(wire,"measured_m"));
                if (value==null) throw new IllegalArgumentException("Check the measurement in row "+(r+1));
                wire.put("measured_m",value);
            }
            boolean sourcedEnds = !Db.s(wire,"source_ref").isEmpty()
                    && (!Db.s(wire,"from_point").isEmpty() || !Db.s(wire,"to_point").isEmpty());
            if (!sourcedEnds && Db.s(wire,"core").trim().isEmpty() && Db.s(wire,"cable").trim().isEmpty())
                throw new IllegalArgumentException("Missing identifier in row "+(r+1));
            String kind=Wiring.parseKind(Db.s(wire,"kind"));
            if (kind==null) {
                if (!localCopy) throw new IllegalArgumentException("Unknown operation in row "+(r+1));
                // Legacy records stay readable, including their original kind and marks. Do not infer completion.
                unknown++;
            } else wire.put("kind",Wiring.detectKind(kind,Db.s(wire,"core"),Db.s(wire,"from_point"),Db.s(wire,"to_point")));
            wires.add(wire);
        }
        ConnectionTable result=new ConnectionTable(title,BundledAssets.sha256(bytes),wires);
        result.unknownOperations=unknown;
        result.sourceSha=source.toUpperCase(Locale.ROOT);
        result.serial=serial;
        if (!notes.isEmpty()) {
            Set<String> valid=new HashSet<>();
            for (String point:EndpointIndex.build(wires).keySet()) {
                valid.add(point);
                valid.add(EndpointIndex.base(point));
            }
            if (!valid.containsAll(notes.keySet())) throw new IllegalArgumentException("A note refers to an unknown location.");
            result.notes.putAll(notes);
        }
        return result;
    }

    private static boolean isMeasurementReportHeader(String header, List<String> headers) {
        String normalized = ImportModel.normHeader(header);
        if (!"measured_length,_m".equals(normalized)
                && !"фактическая_длина,_м".equals(normalized)) return false;
        return headers.stream().map(ImportModel::normHeader)
                .anyMatch(name -> "row_key".equals(name) || "ключ_строки".equals(name));
    }

    static String field(String header) {
        String h=ImportModel.normHeader(header);
        for (String[] f:FIELDS) {
            if (f[0].equals(h) || ImportModel.normHeader(f[1]).equals(h) || ImportModel.normHeader(f[2]).equals(h)) return f[0];
        }
        return ImportModel.wireColumn(header);
    }
    static boolean isMark(String key) { return key.equals("done_a") || key.equals("done_b") || key.equals("sleeve_done") || key.equals("sleeve_b_done"); }

    String source() { return sourceSha.isEmpty()?fileHash:sourceSha; }

    static boolean hasSerial(Db db,String source,String number) {
        for (ContentValues other:db.rows("cabinets","source_sha=? COLLATE NOCASE",new String[]{source},null,null))
            if (number.equalsIgnoreCase(Db.s(other,"serial"))) return true;
        return false;
    }

    long install(Db db) {
        SQLiteDatabase sql=db.getWritableDatabase();
        sql.beginTransaction();
        try {
            List<ContentValues> found=db.rows("cabinets","digest=?",new String[]{fileHash},null,"1");
            if (existingId>0 && (found.isEmpty() || Db.id(found.get(0))!=existingId))
                throw new IllegalStateException("The saved table changed. Select the file again.");
            if (previewedAsNew && !found.isEmpty())
                throw new IllegalStateException("The file was opened in another window. Select it again to see the saved marks.");
            if (fresh && hasSerial(db,source(),serial))
                throw new IllegalStateException("Panel no. "+serial+" already exists for this table. Find it in the connection tables list.");
            if (!found.isEmpty()) return Db.id(found.get(0));
            ContentValues cab=new ContentValues();
            cab.put("name",name); cab.put("serial",serial); cab.put("digest",fileHash); cab.put("source_sha",source());
            long id=sql.insertOrThrow("cabinets",null,cab);
            for (ContentValues wire:rows) {
                ContentValues copy=new ContentValues(wire); copy.put("cabinet_id",id);
                sql.insertOrThrow("wires",null,copy);
            }
            for (Map.Entry<String,String> note:notes.entrySet()) db.setPointNote(id,note.getKey(),note.getValue());
            sql.setTransactionSuccessful();
            return id;
        } finally { sql.endTransaction(); }
    }

    static String escape(String v) {
        return v.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&#39;");
    }
    static String html(String name,List<ContentValues> rows) {
        return backup(name,rows,null);
    }

    // Only the explicit local copy includes measurements and site notes.
    static String backup(String name,List<ContentValues> rows,Map<String,String> notes) {
        return backup(name,rows,notes,"","");
    }

    static String backup(String name,List<ContentValues> rows,Map<String,String> notes,String sourceSha,String serial) {
        if (notes==null) for (ContentValues row:rows) if (unknown(row))
            throw new IllegalArgumentException("Review the operation type for "+WiresScreen.designation(row)+
                    ". Save an HTML copy with measurements to retain the original records.");
        String title=escape(name);
        String display=serial.isEmpty()?title:"№ "+escape(serial)+" · "+title;
        StringBuilder b=new StringBuilder("<!doctype html><html lang=en><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>");
        b.append("<title>").append(display).append(" · Wiring Workbench</title><style>")
         .append("body{margin:1rem;background:#15181d;color:#f0f2f3;font:16px system-ui}h1{font-size:1.45rem}input{font:inherit;padding:.8rem;width:min(100%,32rem);box-sizing:border-box}section{overflow:auto;margin-top:1rem}table{border-collapse:collapse;background:#20252b}th,td{text-align:left;border:1px solid #515860;padding:.6rem;white-space:pre-wrap}th{color:#ffd4b3}footer{margin-top:1rem;color:#b5bdc6}@media(max-width:600px){table,tbody,tr,td{display:block}thead{display:none}tr{margin:.8rem 0;padding:.5rem;border:1px solid #565b60}td{border:0;padding:.2rem;overflow-wrap:anywhere}td:before{content:attr(data-label) ' · ';color:#bec5cb}td:empty{display:none}}[hidden]{display:none}</style>")
         .append("<h1>").append(display).append("</h1>");
        boolean origin=sourceSha.matches("[a-fA-F0-9]{64}");
        if (origin) b.append("<p>Source table fingerprint · ").append(sourceSha,0,12).append("</p>");
        b.append("<label>Search connections<br><input id=q type=search placeholder='Conductor, connector, or contact'></label><section><table data-wiring='1' data-records='")
         .append(notes==null?0:1).append("'");
        if (origin) b.append(" data-source-sha='").append(sourceSha).append("'");
        if (!serial.isEmpty()) b.append(" data-serial='").append(escape(serial)).append("'");
        b.append(" data-name=\"").append(title).append("\"><thead><tr>");
        List<String[]> columns=new ArrayList<>();
        for (String[] f:FIELDS) {
            if (notes==null && ("measured_m".equals(f[0]) || "field_note".equals(f[0]))) continue;
            boolean show=Arrays.asList("core","from_point","from_pin","to_point","to_pin").contains(f[0]) || isMark(f[0]);
            boolean lengthField="length".equals(f[0]) || "previous_length".equals(f[0]);
            for (ContentValues w:rows) {
                if (show || !Db.s(w,f[0]).isEmpty() || (lengthField && w.containsKey("raw_length"))) {
                    show=true;
                    break;
                }
            }
            if (show) { columns.add(f); b.append("<th data-field='").append(f[0]).append("'>").append(f[1]).append("</th>"); }
        }
        b.append("</tr></thead><tbody>");
        for (ContentValues w:rows) {
            b.append(w.containsKey("raw_length")?"<tr data-previous>":"<tr>");
            for (String[] f:columns) {
                String value=isMark(f[0]) ? (Db.b(w,f[0])?"Yes":"No") : Db.s(w,f[0]);
                if ("length".equals(f[0]) && w.containsKey("raw_length")) value=Db.s(w,"raw_length");
                b.append("<td data-label='").append(f[1]).append("'>").append(escape(value)).append("</td>");
            }
            b.append("</tr>");
            if (b.length()>MoreScreen.MAX_FILE_BYTES) throw tooLarge();
        }
        b.append("</tbody></table></section>");
        if (notes!=null && !notes.isEmpty()) {
            b.append("<h2>Location notes</h2><section><table data-point-notes><tbody>");
            for (Map.Entry<String,String> e:notes.entrySet())
                b.append("<tr><td data-label='Location'>").append(escape(e.getKey()))
                    .append("</td><td data-label='Note'>").append(escape(e.getValue())).append("</td></tr>");
            b.append("</tbody></table></section>");
        }
        String result=b.append("<footer>Wiring Workbench · ").append("Ilya Mikhailovich Pakhmutov")
            .append("</footer><script>document.getElementById('q').oninput=function(){const q=this.value.toLowerCase().trim();for(const r of document.querySelectorAll('table[data-wiring] tbody tr'))r.hidden=!Array.from(r.cells,c=>c.textContent).join(' ').toLowerCase().includes(q)}</script></html>").toString();
        if (result.getBytes(StandardCharsets.UTF_8).length>MoreScreen.MAX_FILE_BYTES) throw tooLarge();
        return result;
    }
    private static IllegalArgumentException tooLarge() {
        return new IllegalArgumentException("The portable HTML limit is 8 MB. Use Save work for a compact copy.");
    }
}
