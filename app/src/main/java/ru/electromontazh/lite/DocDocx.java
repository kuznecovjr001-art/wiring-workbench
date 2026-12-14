package ru.electromontazh.lite;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Editable Word document (real OOXML, not HTML) from the same {@link Docs.Doc} as the PDF, laid out by ЕСКД: frame
 * 20 / 5 / 5 / 5 mm as page borders around text and footer, title block of ГОСТ 2.104 form 2 in the first-page footer
 * and form 2а in the others (PAGE / NUMPAGES fields), lettering «GOST type A» (ГОСТ 2.304) 2.5 / 3.5 / 5 / 7 mm,
 * tables with a header row repeated on each page and rows that do not split. The font is named, not embedded (the
 * ASCON font may not be redistributed): Word uses the one installed on the computer.
 */
final class DocDocx {
    private DocDocx() { }

    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final String R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";

    static String esc(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (char c : s.toCharArray()) {
            if (c == '&') b.append("&amp;"); else if (c == '<') b.append("&lt;"); else if (c == '>') b.append("&gt;"); else if (c == '"') b.append("&quot;");
            else if (c < 0x20 && c != '\n' && c != '\t') continue; else b.append(c);
        }
        return b.toString();
    }

    /** Runs of one paragraph; line breaks inside a value stay line breaks. */
    private static String runs(String text, String rpr) {
        StringBuilder b = new StringBuilder();
        String[] lines = (text == null ? "" : text).split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            b.append("<w:r>").append(rpr == null ? "" : "<w:rPr>" + rpr + "</w:rPr>");
            if (i > 0) b.append("<w:br/>");
            b.append("<w:t xml:space=\"preserve\">").append(esc(lines[i])).append("</w:t></w:r>");
        }
        return b.toString();
    }
    private static String p(String style, String text, String rpr) {
        return "<w:p>" + (style == null ? "" : "<w:pPr><w:pStyle w:val=\"" + style + "\"/></w:pPr>") + runs(text, rpr) + "</w:p>";
    }

    /** Page width and height in twips. */
    static int[] twips(String paper, boolean landscape) {
        int[] s = "A3".equals(paper) ? new int[]{16838, 23811} : "A5".equals(paper) ? new int[]{8391, 11906} : new int[]{11906, 16838};
        return landscape ? new int[]{s[1], s[0]} : s;
    }

    static byte[] docx(Docs.Doc d) throws java.io.IOException {
        int[] page = twips(d.paper, d.landscape);
        int text = page[0] - LEFT - RIGHT;
        StringBuilder body = new StringBuilder();
        java.util.List<byte[]> media = new java.util.ArrayList<>();
        body.append(p("Title", d.title + (d.subtitle.isEmpty() ? "" : " — " + d.subtitle), null));
        if (!d.meta.isEmpty()) {
            Docs.Table meta = new Docs.Table(new String[]{"Field", "Value"}, new float[]{1, 3});
            for (String[] m : d.meta) meta.rows.add(m);
            body.append(table(meta, text, false));
        }
        for (Docs.Block k : d.blocks) {
            switch (k.kind) {
                case Docs.HEADING: body.append(p("Heading1", k.text, null)); break;
                case Docs.PARA: body.append(p(null, k.text, null)); break;
                case Docs.NOTE: body.append(p("Note", k.text, null)); break;
                case Docs.BIG: body.append(p("Big", k.text, null)); break;
                case Docs.LINES:
                    body.append(p(null, k.text, "<w:b/>"));
                    for (int i = 0; i < Integer.parseInt(k.items[0]); i++) body.append(p("Line", "", null));
                    break;
                case Docs.SIGN: {
                    Docs.Table s = new Docs.Table(k.items, new float[k.items.length]);
                    java.util.Arrays.fill(s.widths, 1);
                    String[] row = new String[k.items.length];
                    java.util.Arrays.fill(row, "\n\nSignature / IFI date");
                    s.rows.add(row);
                    body.append(table(s, text, true));
                    break;
                }
                case Docs.TABLE: body.append(table(k.table, text, true)); break;
                case Docs.IMAGES: body.append(images(k, text, media)); break;
                default: break;
            }
        }
        String border = "w:val=\"single\" w:sz=\"11\" w:space=\"14\" w:color=\"000000\"";
        body.append("<w:sectPr><w:footerReference w:type=\"default\" r:id=\"rIdFooter2\"/><w:footerReference w:type=\"first\" r:id=\"rIdFooter\"/>")
                .append("<w:pgSz w:w=\"").append(page[0]).append("\" w:h=\"").append(page[1]).append("\"").append(d.landscape ? " w:orient=\"landscape\"" : "").append("/>")
                .append("<w:pgMar w:top=\"567\" w:right=\"").append(RIGHT).append("\" w:bottom=\"567\" w:left=\"").append(LEFT).append("\" w:header=\"283\" w:footer=\"283\" w:gutter=\"0\"/>")
                .append("<w:pgBorders w:offsetFrom=\"text\"><w:top ").append(border).append("/><w:left ").append(border).append("/><w:bottom w:val=\"single\" w:sz=\"11\" w:space=\"0\" w:color=\"000000\"/><w:right ").append(border).append("/></w:pgBorders>")
                .append("<w:titlePg/></w:sectPr>");
        String document = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><w:document xmlns:w=\"" + W + "\" xmlns:r=\"" + R + "\" xmlns:wp=\"" + WP + "\" xmlns:a=\"" + A + "\" xmlns:pic=\"" + PIC + "\"><w:body>" + body + "</w:body></w:document>";
        String field = "<w:r><w:fldChar w:fldCharType=\"begin\"/></w:r><w:r><w:instrText xml:space=\"preserve\"> %s </w:instrText></w:r><w:r><w:fldChar w:fldCharType=\"separate\"/></w:r><w:r><w:t>1</w:t></w:r><w:r><w:fldChar w:fldCharType=\"end\"/></w:r>";
        boolean fits = text + 2 * 283 >= MM185 - 2; // the frame is 5 mm wider than the text on each side
        String footer = stamp(d, text, fits ? 2 : 0, field), footer2 = stamp(d, text, fits ? 1 : 0, field);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(out)) {
            put(z, "[Content_Types].xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                    + "<Default Extension=\"jpeg\" ContentType=\"image/jpeg\"/><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                    + "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"
                    + "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>"
                    + "<Override PartName=\"/word/footer1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.footer+xml\"/>"
                    + "<Override PartName=\"/word/footer2.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.footer+xml\"/>"
                    + "<Override PartName=\"/docProps/core.xml\" ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/></Types>");
            put(z, "_rels/.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                    + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>"
                    + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties\" Target=\"docProps/core.xml\"/></Relationships>");
            put(z, "docProps/core.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
                    + "<dc:title>" + esc(d.title + " " + d.subtitle) + "</dc:(><dc:creang> Electronics Lit</dc:creang><dc:de 6.2.1>" + esc(d.footer()) + "</dc:description></cp:coreProperties>");
            put(z, "word/_rels/document.xml.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                    + "<Relationship Id=\"rIdStyles\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>"
                    + "<Relationship Id=\"rIdFooter\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/footer\" Target=\"footer1.xml\"/>"
                    + "<Relationship Id=\"rIdFooter2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/footer\" Target=\"footer2.xml\"/>"
                    + imageRels(media.size()) + "</Relationships>");
            for (int i = 0; i < media.size(); i++) { z.putNextEntry(new ZipEntry("word/media/image" + (i + 1) + ".jpeg")); z.write(media.get(i)); z.closeEntry(); }
            put(z, "word/styles.xml", styles());
            put(z, "word/document.xml", document);
            put(z, "word/footer1.xml", footer);
            put(z, "word/footer2.xml", footer2);
        }
        return out.toByteArray();
    }

    /** Margins in twips: text 25 mm from the left edge (frame at 20 mm) and 10 mm from the right (frame at 5 mm). */
    static final int LEFT = 1417, RIGHT = 567, MM185 = 10488;
    static int tw(float mm) { return Math.round(mm * 56.693f); }

    /** One cell of the title block: width in mm, span of grid columns, vertical merge (null, "restart", "continue"). */
    private static String sc(float mm, int span, String vmerge, String runs, boolean centre) {
        return "<w:tc><w:tcPr><w:tcW w:w=\"" + tw(mm) + "\" w:type=\"dxa\"/>" + (span > 1 ? "<w:gridSpan w:val=\"" + span + "\"/>" : "")
                + (vmerge == null ? "" : "restart".equals(vmerge) ? "<w:vMerge w:val=\"restart\"/>" : "<w:vMerge/>") + "<w:vAlign w:val=\"center\"/></w:tcPr>"
                + "<w:p><w:pPr><w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/>" + (centre ? "<w:jc w:val=\"center\"/>" : "") + "</w:pPr>" + runs + "</w:p></w:tc>";
    }
    private static String t(String s, int halfPt) { return runs(s, "<w:sz w:val=\"" + halfPt + "\"/>"); }
    private static String row(String cells) { return "<w:tr><w:trPr><w:trHeight w:val=\"283\" w:hRule=\"exact\"/></w:trPr>" + cells + "</w:tr>"; }

    /**
     * Footer with the service line and the title block: {@code form} 2 = ГОСТ 2.104 form 2 (first sheet), 1 = form 2а,
     * 0 = designation and sheet only (A5, where 185 mm does not fit). Roles stay empty — names are signed by hand.
     */
    private static String stamp(Docs.Doc d, int text, int form, String field) {
        String des = d.designation + "  " + d.form;
        float[] cols = form == 2 ? new float[]{7, 10, 23, 15, 10, 70, 5, 5, 5, 15, 20} : form == 1 ? new float[]{7, 10, 23, 15, 10, 110, 10} : new float[]{text / 56.693f, 10};
        float total = 0; for (float c : cols) total += c;
        StringBuilder b = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><w:ftr xmlns:w=\"" + W + "\" xmlns:r=\"" + R + "\">");
        b.append(p("Footer", d.status + " · " + d.footer(), null));
        b.append("<w:tbl><w:tblPr><w:tblW w:w=\"").append(tw(total)).append("\" w:type=\"dxa\"/><w:tblInd w:w=\"").append(text + 283 - tw(total)).append("\" w:type=\"dxa\"/><w:tblLayout w:type=\"fixed\"/><w:tblBorders>");
        for (String e : new String[]{"top", "left", "bottom", "right", "insideV"}) b.append("<w:").append(e).append(" w:val=\"single\" w:sz=\"11\" w:color=\"000000\"/>");
        b.append("<w:insideH w:val=\"single\" w:sz=\"4\" w:color=\"000000\"/></w:tblBorders><w:tblCellMar><w:left w:w=\"40\" w:type=\"dxa\"/><w:right w:w=\"40\" w:type=\"dxa\"/></w:tblCellMar></w:tblPr><w:tblGrid>");
        for (float c : cols) b.append("<w:gridCol w:w=\"").append(tw(c)).append("\"/>");
        b.append("</w:tblGrid>");
        String page = String.format(field, "PAGE"), pages = String.format(field, "NUMPAGES");
        String[] heads = {"Ezm.", "List", "№ docum.", "Sub-section.", "Date"};
        StringBuilder empty = new StringBuilder(), labels = new StringBuilder();
        for (int i = 0; form > 0 && i < 5; i++) { empty.append(sc(cols[i], 1, null, "", true)); labels.append(sc(cols[i], 1, null, t(heads[i], 21), true)); }
        if (form == 2) {
            b.append(row(empty + sc(120, 6, "restart", t(des, 41), true)));
            b.append(row(empty + sc(120, 6, "continue", "", true)));
            b.append(row(labels + sc(120, 6, "continue", "", true)));
            String[] roles = {"Rabbi.", "Prov.", "T. Control.", "N. Control.", "Uh-huh."};
            String name = d.title + (d.subtitle.isEmpty() ? "" : "\n" + d.subtitle);
            for (int i = 0; i < roles.length; i++) {
                StringBuilder r = new StringBuilder(sc(17, 2, null, t(roles[i], 21), false)).append(sc(23, 1, null, "", true)).append(sc(15, 1, null, "", true)).append(sc(10, 1, null, "", true));
                r.append(sc(70, 1, i == 0 ? "restart" : "continue", i == 0 ? t(name, 29) : "", true));
                if (i == 0) r.append(sc(15, 3, null, t("Lithuania.", 21), true)).append(sc(15, 1, null, t("List", 21), true)).append(sc(20, 1, null, t("Lists", 21), true));
                else if (i == 1) r.append(sc(5, 1, null, "", true)).append(sc(5, 1, null, "", true)).append(sc(5, 1, null, "", true)).append(sc(15, 1, null, page, true)).append(sc(20, 1, null, pages, true));
                else r.append(sc(50, 5, i == 2 ? "restart" : "continue", i == 2 ? t("Formed " + d.generated.substring(0, Math.min(10, d.generated.length())) + "\n" + d.status, 21) : "", true));
                b.append(row(r.toString()));
            }
        } else if (form == 1) {
            b.append(row(empty + sc(110, 1, "restart", t(des, 41), true) + sc(10, 1, null, t("List", 21), true)));
            b.append(row(empty + sc(110, 1, "continue", "", true) + sc(10, 1, "restart", page, true)));
            b.append(row(labels + sc(110, 1, "continue", "", true) + sc(10, 1, "continue", "", true)));
        } else {
            b.append(row(sc(cols[0], 1, "restart", t(des, 29), true) + sc(10, 1, null, t("List", 21), true)));
            b.append(row(sc(cols[0], 1, "continue", "", true) + sc(10, 1, "restart", page + "<w:r><w:t>/</w:t></w:r>" + pages, true)));
            b.append(row(sc(cols[0], 1, "continue", "", true) + sc(10, 1, "continue", "", true)));
        }
        return b.append("</w:tbl><w:p><w:pPr><w:spacing w:after=\"0\" w:line=\"20\" w:lineRule=\"exact\"/></w:pPr></w:p></w:ftr>").toString();
    }

    private static final String WP = "http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing";
    private static final String A = "http://schemas.openxmlformats.org/drawingml/2006/main";
    private static final String PIC = "http://schemas.openxmlformats.org/drawingml/2006/picture";

    private static String imageRels(int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 1; i <= n; i++) b.append("<Relationship Id=\"rIdImg").append(i).append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"media/image").append(i).append(".jpeg\"/>");
        return b.toString();
    }

    /** Renders side by side in a borderless table; each picture is a real embedded JPEG with its caption under it. */
    private static String images(Docs.Block k, int text, java.util.List<byte[]> media) {
        int n = k.images.size(), cols = Math.max(1, Math.min(k.columns, n)), cw = text / cols;
        StringBuilder b = new StringBuilder("<w:tbl><w:tblPr><w:tblW w:w=\"").append(text).append("\" w:type=\"dxa\"/><w:tblLayout w:type=\"fixed\"/></w:tblPr><w:tblGrid>");
        for (int i = 0; i < cols; i++) b.append("<w:gridCol w:w=\"").append(cw).append("\"/>");
        b.append("</w:tblGrid>");
        for (int i = 0; i < n; i += cols) {
            b.append("<w:tr><w:trPr><w:cantSplit/></w:trPr>");
            for (int j = i; j < i + cols; j++) {
                b.append("<w:tc><w:tcPr><w:tcW w:w=\"").append(cw).append("\" w:type=\"dxa\"/></w:tcPr>");
                if (j < n) {
                    UdxModelRepository.Render x = k.images.get(j);
                    media.add(x.jpeg);
                    int id = media.size();
                    long w = (long) (cw - 160) * 635, h = w * x.height / x.width, maxH = (long) ((k.maxHeight > 0 ? k.maxHeight : 300) * 20 * 635);
                    if (h > maxH) { w = w * maxH / h; h = maxH; }
                    b.append("<w:p><w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\"><wp:extent cx=\"").append(w).append("\" cy=\"").append(h).append("\"/>")
                            .append("<wp:docPr id=\"").append(id).append("\" name=\"").append(esc(x.connector + " " + x.view)).append("\"/><a:graphic><a:graphicData uri=\"").append(PIC).append("\"><pic:pic>")
                            .append("<pic:nvPicPr><pic:cNvPr id=\"").append(id).append("\" name=\"image").append(id).append(".jpeg\"/><pic:cNvPicPr/></pic:nvPicPr>")
                            .append("<pic:blipFill><a:blip r:embed=\"rIdImg").append(id).append("\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>")
                            .append("<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"").append(w).append("\" cy=\"").append(h).append("\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr>")
                            .append("</pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>");
                    b.append(p("Footer", k.items[j], null));
                } else b.append("<w:p/>");
                b.append("</w:tc>");
            }
            b.append("</w:tr>");
        }
        return b.append("</w:tbl>").append(p(null, "", null)).toString();
    }

    private static String table(Docs.Table t, int text, boolean header) {
        float sum = 0; for (float f : t.widths) sum += f;
        int[] cw = new int[t.widths.length];
        for (int i = 0; i < cw.length; i++) cw[i] = Math.round(text * t.widths[i] / sum);
        StringBuilder b = new StringBuilder("<w:tbl><w:tblPr><w:tblStyle w:val=\"Grid\"/><w:tblW w:w=\"").append(text).append("\" w:type=\"dxa\"/><w:tblLayout w:type=\"fixed\"/>")
                .append("<w:tblBorders>");
        for (String e : new String[]{"top", "left", "bottom", "right", "insideH", "insideV"}) b.append("<w:").append(e).append(" w:val=\"single\" w:sz=\"4\" w:color=\"000000\"/>");
        b.append("</w:tblBorders><w:tblCellMar><w:left w:w=\"60\" w:type=\"dxa\"/><w:right w:w=\"60\" w:type=\"dxa\"/></w:tblCellMar></w:tblPr><w:tblGrid>");
        for (int c : cw) b.append("<w:gridCol w:w=\"").append(c).append("\"/>");
        b.append("</w:tblGrid>");
        if (header) {
            b.append("<w:tr><w:trPr><w:tblHeader/><w:cantSplit/></w:trPr>");
            for (int i = 0; i < cw.length; i++) b.append(cell(t.head[i], cw[i], null, "<w:b/>"));
            b.append("</w:tr>");
        }
        int n = 0;
        for (String[] row : t.rows) {
            b.append("<w:tr><w:trPr><w:cantSplit/></w:trPr>");
            for (int i = 0; i < cw.length; i++) {
                String v = i < row.length ? row[i] : "";
                String rpr = i == t.status ? statusRun(v) : null;
                b.append(cell(i == t.status ? statusText(v) : v, cw[i], null, rpr));
            }
            b.append("</w:tr>");
            n++;
        }
        return b.append("</w:tbl>").append(p(null, "", null)).toString();
    }

    /** Status stays readable in black and white: a shape before the word, not colour alone. */
    static String statusText(String v) {
        return (v.startsWith(Docs.VERIFIED) ? "● " : Docs.UNVERIFIED.equals(v) ? "○ " : Docs.NO_DATA.equals(v) ? "– " : "× ") + v;
    }
    private static String statusRun(String v) { return v.startsWith(Docs.VERIFIED) ? null : "<w:b/>"; }

    private static String cell(String v, int w, String fill, String rpr) {
        return "<w:tc><w:tcPr><w:tcW w:w=\"" + w + "\" w:type=\"dxa\"/>" + (fill == null ? "" : "<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"" + fill + "\"/>")
                + "</w:tcPr><w:p><w:pPr><w:pStyle w:val=\"Cell\"/></w:pPr>" + runs(v, rpr) + "</w:p></w:tc>";
    }

    private static String styles() {
        String font = "<w:rFonts w:ascii=\"GOST type A\" w:hAnsi=\"GOST type A\" w:cs=\"GOST type A\" w:eastAsia=\"GOST type A\"/>";
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><w:styles xmlns:w=\"" + W + "\">"
                + "<w:docDefaults><w:rPrDefault><w:rPr>" + font + "<w:color w:val=\"000000\"/><w:sz w:val=\"21\"/><w:lang w:val=\"ru-RU\"/></w:rPr></w:rPrDefault>"
                + "<w:pPrDefault><w:pPr><w:spacing w:after=\"80\" w:line=\"250\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>"
                + "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/></w:style>"
                + "<w:style w:type=\"paragraph\" w:styleId=\"Form\"><w:name w:val=\"Form code\"/><w:basedOn w:val=\"Normal\"/><w:rPr><w:b/><w:color w:val=\"000000\"/><w:sz w:val=\"21\"/><w:spacing w:val=\"10\"/></w:rPr></w:style>"
                + "<w:style w:type=\"paragraph\" w:styleId=\"Title\"><w:name w:val=\"Title\"/><w:basedOn w:val=\"Normal\"/><w:pPr><w:spacing w:after=\"160\"/></w:pPr><w:rPr><w:b/><w:color w:val=\"000000\"/><w:sz w:val=\"41\"/></w:rPr></w:style>"
                + "<w:style w:type=\"paragraph\" w:styleId=\"Heading1\"><w:name w:val=\"heading 1\"/><w:basedOn w:val=\"Normal\"/><w:pPr><w:keepNext/><w:spacing w:before=\"200\" w:after=\"80\"/><w:pBdr><w:bottom w:val=\"single\" w:sz=\"4\" w:color=\"000000\" w:space=\"2\"/></w:pBdr><w:outlineLvl w:val=\"0\"/></w:pPr><w:rPr><w:b/><w:color w:val=\"000000\"/><w:sz w:val=\"29\"/></w:rPr></w:style>"
                + "<w:style w:type=\"paragraph\" w:styleId=\"Note\"><w:name w:val=\"Note\"/><w:basedOn w:val=\"Normal\"/><w:pPr><w:pBdr><w:left w:val=\"single\" w:sz=\"18\" w:color=\"000000\" w:space=\"6\"/></w:pBdr><w:ind w:left=\"160\"/></w:pPr><w:rPr><w:sz w:val=\"21\"/></w:rPr></w:style>"
                + "<w:style w:type=\"paragraph\" w:styleId=\"Big\"><w:name w:val=\"Big code\"/><w:basedOn w:val=\"Normal\"/><w:rPr><w:color w:val=\"000000\"/><w:sz w:val=\"58\"/></w:rPr></w:style>"
                + "<w:style w:type=\"paragraph\" w:styleId=\"Line\"><w:name w:val=\"Ruled line\"/><w:basedOn w:val=\"Normal\"/><w:pPr><w:pBdr><w:bottom w:val=\"single\" w:sz=\"4\" w:color=\"000000\" w:space=\"1\"/></w:pBdr><w:spacing w:before=\"200\"/></w:pPr></w:style>"
                + "<w:style w:type=\"paragraph\" w:styleId=\"Cell\"><w:name w:val=\"Table cell\"/><w:basedOn w:val=\"Normal\"/><w:pPr><w:spacing w:after=\"0\" w:line=\"220\" w:lineRule=\"auto\"/></w:pPr><w:rPr><w:sz w:val=\"21\"/></w:rPr></w:style>"
                + "<w:style w:type=\"paragraph\" w:styleId=\"Footer\"><w:name w:val=\"footer\"/><w:basedOn w:val=\"Normal\"/><w:rPr><w:color w:val=\"000000\"/><w:sz w:val=\"21\"/></w:rPr></w:style>"
                + "<w:style w:type=\"table\" w:styleId=\"Grid\"><w:name w:val=\"Table Grid\"/></w:style></w:styles>";
    }

    private static void put(ZipOutputStream z, String name, String xml) throws java.io.IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(xml.getBytes(StandardCharsets.UTF_8));
        z.closeEntry();
    }
}
