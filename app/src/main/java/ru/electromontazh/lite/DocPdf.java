package ru.electromontazh.lite;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Page layout of a {@link Docs.Doc} by ЕСКД: frame of ГОСТ 2.301/2.104 (20 mm left, 5 mm elsewhere), title block
 * form 2 on the first sheet and form 2а on the next ones (A5: designation and sheet only), lettering ГОСТ 2.304
 * type A (osifont) in the sizes 2.5 / 3.5 / 5 / 7 mm, main and thin lines of ГОСТ 2.303. Table header repeated on
 * every page, long values wrapped (never cut). The same layout drives the PDF file and the Android print adapter.
 */
final class DocPdf {
    private DocPdf() { }

    static final int GRAPHITE = 0xFF000000, STEEL = 0xFF000000, INK = 0xFF000000, SUB = 0xFF4D4D4D, LINE = 0xFF000000, BG = 0xFFFFFFFF, ZEBRA = 0xFFFFFFFF, WHITE = 0xFFFFFFFF;
    /** ГОСТ 2.304: the size of the type is the height of a capital in mm; osifont capitals are 0.737 em. */
    static final float MM = 72f / 25.4f, CAP = 0.737f;
    static float gost(float mm) { return mm * MM / CAP; }
    static final float S25 = gost(2.5f), S35 = gost(3.5f), S5 = gost(5f), S7 = gost(7f);
    static final float TABLE_PT = S25, HEAD_PT = S25, BODY_PT = S25;
    /** ГОСТ 2.303: main line S = 0.5 mm, thin S/3. */
    static final float MAIN = 0.5f * MM, THIN = 0.5f * MM / 3;
    /**
     * «GOST type A» (ASCON, capitals 0.684 em) of the owner's full build — git-ignored local-models/fonts/GOST.TTF packed
     * with -PfullModels, not redistributed; otherwise the free osifont of the APK. Sizes stay true capital heights.
     */
    static final String[][] FONTS = {{"fonts/GOST.TTF", "0.684"}, {"fonts/osifont-lgpl3fe.ttf", "0.737"}};
    /** null (test JVM, missing assets) falls back to the system sans. */
    static Typeface gostFont;
    static String fontFile = "";
    /** Text size factor that keeps the capital height of the loaded font equal to the osifont one the sizes assume. */
    static float fontScale = 1f;
    static void loadFont(android.content.Context c) {
        if (gostFont != null || c == null) return;
        for (String[] f : FONTS) try {
            gostFont = Typeface.createFromAsset(c.getAssets(), f[0]); fontFile = f[0]; fontScale = CAP / Float.parseFloat(f[1]);
            return;
        } catch (RuntimeException e) { gostFont = null; }
    }

    /** Page size in PostScript points. */
    static int[] size(String paper, boolean landscape) {
        int[] p = "A3".equals(paper) ? new int[]{842, 1191} : "A5".equals(paper) ? new int[]{420, 595} : new int[]{595, 842};
        return landscape ? new int[]{p[1], p[0]} : p;
    }
    /** Right edge of the text from the paper edge: 5 mm frame + 5 mm to the text, every format. */
    static float margin(String paper) { return 10 * MM; }

    interface Pen {
        void page(int w, int h);
        void text(String s, float x, float baseline, float size, boolean bold, boolean mono, int color);
        void rect(float l, float t, float r, float b, int fill, int stroke);
        void line(float x1, float y1, float x2, float y2, int color);
        /** Line of a given width (ГОСТ 2.303 main or thin); pens without widths draw it as a plain line. */
        default void line(float x1, float y1, float x2, float y2, int color, float width) { line(x1, y1, x2, y2, color); }
        void marker(float cx, float cy, String status);
        void image(byte[] jpeg, float l, float t, float r, float b);
        void endPage();
    }

    private static final Paint MEASURE = new Paint(Paint.ANTI_ALIAS_FLAG);
    static Paint paint(Paint p, float size, boolean bold, boolean mono) {
        if (gostFont != null) { p.setTextSize(size * fontScale); p.setTypeface(gostFont); p.setFakeBoldText(bold); return p; }
        p.setTextSize(size);
        p.setFakeBoldText(false);
        p.setTypeface(mono ? Typeface.create(Typeface.MONOSPACE, bold ? Typeface.BOLD : Typeface.NORMAL) : Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        return p;
    }
    static float width(String s, float size, boolean bold, boolean mono) { return paint(MEASURE, size, bold, mono).measureText(s); }

    /** Word wrap; a word longer than the line is broken by characters, so nothing is cut off. */
    static List<String> wrap(String text, float max, float size, boolean bold, boolean mono) {
        List<String> out = new ArrayList<>();
        for (String para : (text == null ? "" : text).split("\n", -1)) {
            StringBuilder line = new StringBuilder();
            for (String word : para.split(" ")) {
                String next = line.length() == 0 ? word : line + " " + word;
                if (width(next, size, bold, mono) <= max) { line.setLength(0); line.append(next); continue; }
                if (line.length() > 0) { out.add(line.toString()); line.setLength(0); }
                while (width(word, size, bold, mono) > max && word.length() > 1) {
                    int n = word.length() - 1;
                    while (n > 1 && width(word.substring(0, n), size, bold, mono) > max) n--;
                    out.add(word.substring(0, n)); word = word.substring(n);
                }
                line.append(word);
            }
            out.add(line.toString());
        }
        return out;
    }

    /** Lays out the document on the pen; {@code total} is the page count printed in the footer (0 on the counting pass). */
    static int layout(Docs.Doc d, Pen pen, int total) { return new Run(d, pen, total).go(); }

    private static final class Run {
        final Docs.Doc d; final Pen pen; final int total; final int w, h; final float fl, ft, fr, fb, left, right, top;
        /** Form 2 / 2а fit (185 mm); narrower frames (A5) get the designation and sheet strip only. */
        final boolean full;
        float y, bottom, sx, sy; int page;
        Run(Docs.Doc d, Pen pen, int total) {
            this.d = d; this.pen = pen; this.total = total;
            int[] s = size(d.paper, d.landscape); w = s[0]; h = s[1];
            fl = 20 * MM; ft = 5 * MM; fr = w - 5 * MM; fb = h - 5 * MM;
            left = fl + 5 * MM; right = w - margin(d.paper); top = ft + 5 * MM;
            full = fr - fl >= 185 * MM - 0.5f;
        }
        float stampH() { return full && page == 1 ? 40 : 15; }

        int go() {
            start();
            titleBlock();
            for (Docs.Block b : d.blocks) {
                switch (b.kind) {
                    case Docs.HEADING: heading(b.text); break;
                    case Docs.PARA: para(b.text, BODY_PT, INK); break;
                    case Docs.NOTE: note(b.text); break;
                    case Docs.BIG: big(b.text); break;
                    case Docs.LINES: lines(b.text, Integer.parseInt(b.items[0])); break;
                    case Docs.SIGN: sign(b.items); break;
                    case Docs.TABLE: table(b.table); break;
                    case Docs.IMAGES: images(b); break;
                    default: break;
                }
            }
            finish();
            return page;
        }

        void start() {
            page++;
            pen.page(w, h);
            pen.line(fl, ft, fr, ft, INK, MAIN); pen.line(fl, fb, fr, fb, INK, MAIN);
            pen.line(fl, ft, fl, fb, INK, MAIN); pen.line(fr, ft, fr, fb, INK, MAIN);
            bottom = fb - (stampH() + 7) * MM;
            y = top;
        }

        void finish() {
            fit(d.status + " · " + d.footer(), left, right, fb - (stampH() + 2) * MM, S25, false, SUB, false);
            if (!full) stripStamp(); else if (page == 1) form2(); else form2a();
            pen.endPage();
        }

        // ---------------------------------------------------------------- title block, mm from its top left corner
        float X(float mm) { return sx + mm * MM; }
        float Y(float mm) { return sy + mm * MM; }
        void hl(float yy, float x1, float x2, boolean main) { pen.line(X(x1), Y(yy), X(x2), Y(yy), INK, main ? MAIN : THIN); }
        void vl(float xx, float y1, float y2, boolean main) { pen.line(X(xx), Y(y1), X(xx), Y(y2), INK, main ? MAIN : THIN); }
        /** Text in a cell from x1 to x2 (mm) whose 5 mm row starts at yTop; shrunk to fit, centred or from the left. */
        void cell(String s, float x1, float x2, float yTop, float rowMm, float size, boolean centre) {
            float base = Y(yTop) + (rowMm * MM + size * CAP) / 2;
            fit(s, X(x1) + MM, X(x2) - MM, base, size, false, INK, centre);
        }
        void fit(String s, float x1, float x2, float base, float size, boolean bold, int color, boolean centre) {
            float wd = width(s, size, bold, false), avail = x2 - x1;
            if (wd > avail) { size = Math.max(gost(1.8f), size * avail / wd); wd = width(s, size, bold, false); }
            pen.text(s, centre ? x1 + Math.max(0, (avail - wd) / 2) : x1, base, size, bold, false, color);
        }
        String designation() { return d.designation + "  " + d.form; }
        String sheets() { return total > 0 ? "" + total : ""; }
        /** Left part of forms 2 and 2а: change records above, the caption row from {@code labels} to labels + 5 mm. */
        void changes(float labels, float height) {
            for (float x : new float[]{7, 17, 40, 55, 65}) vl(x, 0, x == 7 ? labels + 5 : height, true);
            for (float yy = 5; yy <= labels; yy += 5) hl(yy, 0, 65, false);
            hl(labels + 5, 0, 65, true);
            String[] head = {"Ezm.", "List", "№ docum.", "Sub-section.", "Date"}; float[] xs = {0, 7, 17, 40, 55, 65};
            for (int i = 0; i < head.length; i++) cell(head[i], xs[i], xs[i + 1], labels, 5, S25, true);
        }
        /** ГОСТ 2.104 form 2 (185 × 40 mm): first sheet of a text document. Signatures stay empty. */
        void form2() {
            sx = fr - 185 * MM; sy = fb - 40 * MM;
            hl(0, 0, 185, true); vl(0, 0, 40, true);
            changes(10, 40);
            String[] roles = {"Rabbi.", "Prov.", "T. Control.", "N. Control.", "Uh-huh."};
            for (int i = 0; i < roles.length; i++) { if (i > 0) hl(15 + 5 * i, 0, 65, false); cell(roles[i], 0, 17, 15 + 5 * i, 5, S25, false); }
            hl(15, 65, 185, true); vl(135, 15, 40, true);
            hl(20, 135, 185, true); hl(25, 135, 185, true); vl(150, 15, 25, true); vl(165, 15, 25, true); vl(140, 20, 25, false); vl(145, 20, 25, false);
            cell(designation(), 65, 185, 0, 15, S5, true);
            cell("Lithuania.", 135, 150, 15, 5, S25, true); cell("List", 150, 165, 15, 5, S25, true); cell("Lists", 165, 185, 15, 5, S25, true);
            cell("" + page, 150, 165, 20, 5, S25, true); cell(sheets(), 165, 185, 20, 5, S25, true);
            List<String> name = wrap(d.title + (d.subtitle.isEmpty() ? "" : "\n" + d.subtitle), 68 * MM, S35, false, false);
            float size = name.size() > 3 ? S25 : S35, lh = size * CAP + 1.5f * MM;
            if (size != S35) name = wrap(d.title + (d.subtitle.isEmpty() ? "" : "\n" + d.subtitle), 68 * MM, size, false, false);
            float ny = Y(15) + (25 * MM - name.size() * lh) / 2 + size * CAP + 0.75f * MM;
            for (int i = 0; i < name.size() && i < 5; i++) fit(name.get(i), X(65) + MM, X(135) - MM, ny + i * lh, size, false, INK, true);
            cell("Formed " + d.generated.substring(0, Math.min(10, d.generated.length())), 135, 185, 25, 7.5f, S25, true);
            cell(d.status, 135, 185, 32.5f, 7.5f, S25, true);
        }
        /** ГОСТ 2.104 form 2а (185 × 15 mm): next sheets. */
        void form2a() {
            sx = fr - 185 * MM; sy = fb - 15 * MM;
            hl(0, 0, 185, true); vl(0, 0, 15, true);
            changes(10, 15);
            vl(175, 0, 15, true); hl(7, 175, 185, true);
            cell(designation(), 65, 175, 0, 15, S5, true);
            cell("List", 175, 185, 0, 7, S25, true); cell("" + page, 175, 185, 7, 8, S25, true);
        }
        /** A5: the 185 mm block does not fit — designation and sheet only, every page. */
        void stripStamp() {
            float wmm = (fr - fl) / MM;
            sx = fl; sy = fb - 15 * MM;
            hl(0, 0, wmm, true); vl(wmm - 10, 0, 15, true); hl(7, wmm - 10, wmm, true);
            cell(designation(), 0, wmm - 10, 0, 15, S5, true);
            cell("List", wmm - 10, wmm, 0, 7, S25, true); cell(page + (total > 0 ? "/" + total : ""), wmm - 10, wmm, 7, 8, S25, true);
        }

        void ensure(float need) { if (y + need > bottom) { finish(); start(); } }

        void titleBlock() {
            float size = "A5".equals(d.paper) ? S35 : S5;
            for (String l : wrap(d.title + (d.subtitle.isEmpty() ? "" : " — " + d.subtitle), right - left, size, false, false)) { y += size + 3; pen.text(l, left, y, size, false, false, INK); }
            y += 8;
            if (d.meta.isEmpty()) return;
            int cols = (right - left) > 480 ? 3 : 2;
            float cw = (right - left) / cols, rowH = 0, y0 = y, lh = S25 + 3;
            List<float[]> rows = new ArrayList<>();
            for (int i = 0; i < d.meta.size(); i += cols) {
                float mh = 0;
                for (int c = 0; c < cols && i + c < d.meta.size(); c++) mh = Math.max(mh, lh + 2 + lh * wrap(d.meta.get(i + c)[1], cw - 10, S25, true, false).size());
                rows.add(new float[]{mh}); rowH += mh + 4;
            }
            pen.rect(left, y0, right, y0 + rowH + 6, WHITE, 0);
            pen.line(left, y0, right, y0, INK, MAIN); pen.line(left, y0 + rowH + 6, right, y0 + rowH + 6, INK, MAIN);
            y += 4;
            for (int i = 0, r = 0; i < d.meta.size(); i += cols, r++) {
                for (int c = 0; c < cols && i + c < d.meta.size(); c++) {
                    float x = left + c * cw + 6;
                    pen.text(d.meta.get(i + c)[0], x, y + lh, S25, false, false, SUB);
                    float ly = y + lh + 2;
                    for (String l : wrap(d.meta.get(i + c)[1], cw - 10, S25, true, false)) { ly += lh; pen.text(l, x, ly, S25, true, false, INK); }
                }
                y += rows.get(r)[0] + 4;
            }
            y = y0 + rowH + 14;
        }

        void heading(String s) {
            ensure(S35 + 10 + 40);
            for (String l : wrap(s, right - left, S35, false, false)) { y += S35 + 3; pen.text(l, left, y, S35, false, false, INK); }
            y += 8;
        }

        void para(String s, float size, int color) {
            for (String l : wrap(s, right - left, size, false, false)) { ensure(size + 3.5f); y += size + 3.5f; pen.text(l, left, y, size, false, false, color); }
            y += 5;
        }

        void note(String s) {
            List<String> ls = wrap(s, right - left - 16, S25, false, false);
            float lh = S25 + 3, hgt = ls.size() * lh + 10;
            ensure(hgt + 4);
            pen.rect(left, y, right, y + hgt, WHITE, 0);
            pen.line(left, y, left, y + hgt, INK, MAIN);
            float ly = y + 4;
            for (String l : ls) { ly += lh; pen.text(l, left + 10, ly - 2, S25, false, false, INK); }
            y += hgt + 8;
        }

        void big(String s) {
            float size = "A5".equals(d.paper) ? S5 : S7;
            ensure(size + 16);
            y += size + 4;
            pen.text(s, left, y, size, true, true, GRAPHITE);
            y += 12;
        }

        void lines(String title, int n) {
            ensure(16 + n * 20f);
            y += S25 + 3; pen.text(title, left, y, S25, true, false, INK); y += 4;
            for (int i = 0; i < n; i++) { y += 20; pen.line(left, y, right, y, INK, THIN); }
            y += 8;
        }

        void sign(String[] roles) {
            float gap = 10, cw = (right - left - gap * (roles.length - 1)) / roles.length, hgt = 60;
            ensure(hgt + 6);
            for (int i = 0; i < roles.length; i++) {
                float x = left + i * (cw + gap);
                pen.rect(x, y, x + cw, y + hgt, WHITE, 0);
                pen.text(roles[i], x + 6, y + S25 + 4, S25, true, false, INK);
                pen.line(x + 6, y + 34, x + cw - 6, y + 34, INK, THIN);
                pen.text("signature 1/ IFI", x + 6, y + 34 + S25 + 1, S25, false, false, SUB);
                pen.text("date .", x + 6, y + hgt - 3, S25, false, false, SUB);
            }
            y += hgt + 8;
        }

        /** Renders keep their aspect ratio; a row of pictures and its captions never splits across pages. */
        void images(Docs.Block b) {
            int n = b.images.size(), cols = Math.max(1, Math.min(b.columns, n));
            float gap = 10, cw = (right - left - gap * (cols - 1)) / cols, maxH = b.maxHeight > 0 ? b.maxHeight : (bottom - top) * 0.45f;
            for (int i = 0; i < n; i += cols) {
                float rowH = 0;
                for (int j = i; j < Math.min(n, i + cols); j++) {
                    UdxModelRepository.Render x = b.images.get(j);
                    float ih = Math.min(maxH, cw * x.height / x.width);
                    rowH = Math.max(rowH, ih + 4 + (S25 + 2.5f) * wrap(b.items[j], cw, S25, false, false).size());
                }
                ensure(rowH + 6);
                for (int j = i; j < Math.min(n, i + cols); j++) {
                    UdxModelRepository.Render x = b.images.get(j);
                    float cx = left + (j - i) * (cw + gap), ih = Math.min(maxH, cw * x.height / x.width), iw = ih * x.width / x.height, ix = cx + (cw - iw) / 2;
                    pen.image(x.jpeg, ix, y, ix + iw, y + ih);
                    pen.rect(cx, y, cx + cw, y + ih, 0, LINE);
                    float ty = y + ih + 4;
                    for (String l : wrap(b.items[j], cw, S25, false, false)) { ty += S25 + 2.5f; pen.text(l, cx, ty - 2, S25, false, false, SUB); }
                }
                y += rowH + 8;
            }
        }

        void table(Docs.Table t) {
            float sum = 0; for (float f : t.widths) sum += f;
            float[] cw = new float[t.widths.length];
            for (int i = 0; i < cw.length; i++) cw[i] = (right - left) * t.widths[i] / sum;
            float pad = 3f, lh = TABLE_PT + 2.6f;
            List<List<String>> head = new ArrayList<>(); int hl = 1;
            for (int i = 0; i < cw.length; i++) { List<String> l = wrap(t.head[i], cw[i] - 2 * pad, HEAD_PT, true, false); head.add(l); hl = Math.max(hl, l.size()); }
            float headH = hl * (HEAD_PT + 2.4f) + 2 * pad;
            boolean first = true; int n = 0;
            for (String[] row : t.rows) {
                List<List<String>> cells = new ArrayList<>(); int ll = 1;
                for (int i = 0; i < cw.length; i++) {
                    float avail = cw[i] - 2 * pad - (i == t.status ? 8 : 0);
                    List<String> l = wrap(i < row.length ? row[i] : "", avail, TABLE_PT, false, t.mono[i]); cells.add(l); ll = Math.max(ll, l.size());
                }
                float rh = ll * lh + 2 * pad;
                float maxRow = bottom - top - headH - 2;
                if (rh > maxRow) rh = maxRow; // shortcut: a single cell longer than a page is clipped at the page; never seen in real data
                if (first) { ensure(headH + rh); header(t, cw, head, headH, pad); first = false; }
                else if (y + rh > bottom) { finish(); start(); header(t, cw, head, headH, pad); }
                float x = left;
                pen.rect(left, y, right, y + rh, (n++ % 2 == 1) ? ZEBRA : WHITE, 0);
                for (int i = 0; i < cw.length; i++) {
                    float tx = x + pad, ty = y + pad;
                    if (i == t.status) { pen.marker(tx + 3, ty + lh / 2 + 0.5f, i < row.length ? row[i] : ""); tx += 8; }
                    for (String l : cells.get(i)) { ty += lh; if (ty > y + rh) break; pen.text(l, tx, ty - 2.4f, TABLE_PT, false, t.mono[i], INK); }
                    x += cw[i];
                }
                grid(cw, y, y + rh);
                y += rh;
            }
            y += 8;
        }

        void header(Docs.Table t, float[] cw, List<List<String>> head, float headH, float pad) {
            pen.rect(left, y, right, y + headH, BG, 0);
            float x = left;
            for (int i = 0; i < cw.length; i++) {
                float ty = y + pad;
                for (String l : head.get(i)) { ty += HEAD_PT + 2.4f; pen.text(l, x + pad, ty - 2, HEAD_PT, true, false, GRAPHITE); }
                x += cw[i];
            }
            grid(cw, y, y + headH);
            pen.line(left, y, right, y, INK, MAIN); pen.line(left, y + headH, right, y + headH, INK, MAIN);
            y += headH;
        }

        void grid(float[] cw, float t, float b) {
            float x = left;
            pen.line(left, t, right, t, LINE, THIN); pen.line(left, b, right, b, LINE, THIN);
            for (float c : cw) { pen.line(x, t, x, b, LINE, x == left ? MAIN : THIN); x += c; }
            pen.line(right, t, right, b, LINE, MAIN);
        }
    }

    /** Collects what would be drawn; used for the page count and by tests. */
    static final class Recorder implements Pen {
        final List<List<String>> pages = new ArrayList<>();
        float minSize = Float.MAX_VALUE, maxX, maxY; int w, h;
        @Override public void page(int w, int h) { this.w = w; this.h = h; pages.add(new ArrayList<>()); }
        @Override public void text(String s, float x, float b, float size, boolean bold, boolean mono, int color) {
            pages.get(pages.size() - 1).add(s); minSize = Math.min(minSize, size);
            maxX = Math.max(maxX, x + width(s, size, bold, mono)); maxY = Math.max(maxY, b);
        }
        @Override public void rect(float l, float t, float r, float b, int fill, int stroke) { }
        @Override public void line(float x1, float y1, float x2, float y2, int color) { }
        @Override public void marker(float cx, float cy, String status) { }
        @Override public void image(byte[] jpeg, float l, float t, float r, float b) { pages.get(pages.size() - 1).add("[image]"); maxX = Math.max(maxX, r); maxY = Math.max(maxY, b); }
        @Override public void endPage() { }
    }

    private static final class PdfPen implements Pen {
        final PdfDocument doc = new PdfDocument();
        final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG), shape = new Paint(Paint.ANTI_ALIAS_FLAG);
        final java.util.function.IntPredicate include; final java.util.function.BooleanSupplier cancelled;
        PdfDocument.Page current; Canvas c; int n, written;
        PdfPen(java.util.function.IntPredicate include, java.util.function.BooleanSupplier cancelled) { this.include = include; this.cancelled = cancelled; }
        /** Pages outside the requested range are laid out (numbering stays X / Y of the whole document) but not written. */
        @Override public void page(int w, int h) {
            if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException("Print canceled");
            int index = n++;
            if (!include.test(index)) { current = null; c = null; return; }
            current = doc.startPage(new PdfDocument.PageInfo.Builder(w, h, ++written).create());
            c = current.getCanvas();
            c.drawColor(WHITE);
        }
        @Override public void text(String s, float x, float b, float size, boolean bold, boolean mono, int color) {
            if (c == null) return;
            paint(text, size, bold, mono).setColor(color); c.drawText(s, x, b, text);
        }
        @Override public void rect(float l, float t, float r, float b, int fill, int stroke) {
            if (c == null) return;
            shape.setStyle(Paint.Style.FILL); shape.setColor(fill); c.drawRect(l, t, r, b, shape);
            if (stroke != 0) { shape.setStyle(Paint.Style.STROKE); shape.setStrokeWidth(0.6f); shape.setColor(stroke); c.drawRect(l, t, r, b, shape); }
        }
        @Override public void line(float x1, float y1, float x2, float y2, int color) { line(x1, y1, x2, y2, color, THIN); }
        @Override public void line(float x1, float y1, float x2, float y2, int color, float width) {
            if (c == null) return;
            shape.setStyle(Paint.Style.STROKE); shape.setStrokeWidth(width); shape.setColor(color); c.drawLine(x1, y1, x2, y2, shape);
        }
        /** Status shape for black-and-white print: filled = verified, ring = not verified, dash = no data, cross = source error. */
        @Override public void marker(float cx, float cy, String status) {
            if (c == null) return;
            shape.setColor(INK); shape.setStrokeWidth(0.8f);
            if (status.startsWith(Docs.VERIFIED)) { shape.setStyle(Paint.Style.FILL); c.drawCircle(cx, cy, 2.6f, shape); }
            else if (Docs.UNVERIFIED.equals(status)) { shape.setStyle(Paint.Style.STROKE); c.drawCircle(cx, cy, 2.4f, shape); }
            else if (Docs.NO_DATA.equals(status)) { shape.setStyle(Paint.Style.STROKE); c.drawLine(cx - 2.6f, cy, cx + 2.6f, cy, shape); }
            else { shape.setStyle(Paint.Style.STROKE); c.drawLine(cx - 2.4f, cy - 2.4f, cx + 2.4f, cy + 2.4f, shape); c.drawLine(cx - 2.4f, cy + 2.4f, cx + 2.4f, cy - 2.4f, shape); }
        }
        /** Embedded at 300 dpi of its printed size: sharp on paper without inflating the PDF. */
        @Override public void image(byte[] jpeg, float l, float t, float r, float b) {
            if (c == null) return;
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true; android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
            int target = Math.max(1, Math.round((r - l) / 72f * 300f)), sample = 1;
            while (o.outWidth / (sample * 2) >= target) sample *= 2;
            android.graphics.BitmapFactory.Options d = new android.graphics.BitmapFactory.Options(); d.inSampleSize = sample;
            android.graphics.Bitmap bm = android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, d);
            if (bm == null) return;
            if (bm.getWidth() > target * 1.15f) {
                android.graphics.Bitmap s = android.graphics.Bitmap.createScaledBitmap(bm, target, Math.max(1, Math.round((float) target * bm.getHeight() / bm.getWidth())), true);
                if (s != bm) bm.recycle();
                bm = s;
            }
            Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
            c.drawBitmap(bm, null, new android.graphics.RectF(l, t, r, b), p);
            bm.recycle();
        }
        @Override public void endPage() { if (current != null) doc.finishPage(current); current = null; c = null; }
    }

    static int pages(Docs.Doc d) { Recorder r = new Recorder(); return layout(d, r, 0); }

    static byte[] pdf(Docs.Doc d) throws java.io.IOException { return pdf(d, i -> true, () -> false); }

    /** Only pages accepted by {@code include} (0-based); {@code cancelled} is checked before every page. */
    static byte[] pdf(Docs.Doc d, java.util.function.IntPredicate include, java.util.function.BooleanSupplier cancelled) throws java.io.IOException {
        int total = pages(d);
        PdfPen pen = new PdfPen(include, cancelled);
        try {
            layout(d, pen, total);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            pen.doc.writeTo(out);
            return out.toByteArray();
        } finally { pen.doc.close(); }
    }
}
