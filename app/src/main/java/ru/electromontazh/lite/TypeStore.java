package ru.electromontazh.lite;

import android.content.ContentValues;
import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Cabinet type packages on this tablet (docs/CABINET_PACKAGE_RU.md): the ones inside the APK ({@code assets/types/})
 * and the ones the engineer installed from a file ({@code files/types/}). A file is checked in full before it is
 * written, and written whole or not at all. A revision never changes: the same revision with other content is refused.
 */
final class TypeStore {
    private TypeStore() { }

    static final String DIR = "types", EXT = ".cabinet.zip";
    static final long MAX = TypePackage.MAX_TOTAL;

    static File dir(Context c) { return new File(c.getFilesDir(), DIR); }

    /** One file per type, subtype and revision; '@' is not allowed in the codes, so the name is unambiguous. */
    static String fileName(TypePackage.Pkg p) { return p.type + "@" + p.variant + "@" + p.revision + EXT; }

    private static String cacheKey = "";
    private static List<TypePackage.Pkg> cache = Collections.emptyList();

    /** Every package known here, in file-name order; an installed one replaces the built-in one of the same name. */
    static synchronized List<TypePackage.Pkg> all(Context c) {
        File[] files = dir(c).listFiles((d, n) -> n.endsWith(EXT));
        String[] bundled = bundledNames(c);
        StringBuilder key = new StringBuilder(dir(c).getAbsolutePath()).append('|').append(String.join(",", bundled));
        if (files != null) { Arrays.sort(files); for (File f : files) key.append('|').append(f.getName()).append(':').append(f.length()).append(':').append(f.lastModified()); }
        if (key.toString().equals(cacheKey)) return cache;
        Map<String, TypePackage.Pkg> out = new java.util.TreeMap<>();
        for (String n : bundled) {
            try (InputStream in = c.getAssets().open(DIR + "/" + n)) { put(out, read(bytes(in), n)); }
            catch (IOException e) { android.util.Log.w("TypeStore", "built-in package " + n + " not read", e); }
        }
        if (files != null) for (File f : files) {
            try (InputStream in = new java.io.FileInputStream(f)) { put(out, read(bytes(in), f.getName())); }
            catch (IOException e) { android.util.Log.w("TypeStore", "installed package " + f.getName() + " not read", e); }
        }
        cacheKey = key.toString();
        cache = Collections.unmodifiableList(new ArrayList<>(out.values()));
        return cache;
    }

    /** The base package of a type and revision on this tablet (inside the APK or installed), or null. */
    static TypePackage.Pkg bundled(Context c, String type, String revision) { return find(c, type, "", revision); }

    /**
     * The package a cabinet follows: the one of its type, subtype and revision. A cabinet made before its revision had a
     * code, or a car variant of an earlier version, takes the base revision it shares most connection keys with, else
     * the revision that says it replaces the cabinet's code (type.json revision.replaces). A SHA-bound cabinet requires its exact package.
     */
    static TypePackage.Pkg packageOf(Context c, Db db, long cabinet) {
        ContentValues cab = db.one("cabinets", cabinet);
        if (cab == null) return null;
        List<TypePackage.Pkg> available = all(c);
        for (TypePackage.Pkg p : available) if (p.type.equals(Db.s(cab, "type_code"))
                && p.variant.equals(Db.s(cab, "variant_code")) && p.revision.equals(Db.s(cab, "revision_code"))
                && (!boundToTypePackage(cab) || p.sha256.equals(Db.s(cab, "package_sha256")))) return p;
        if (boundToTypePackage(cab)) return null; // a restored bound instance never falls back to another package
        Set<String> keys = new HashSet<>();
        if (Db.s(cab, "revision_code").isEmpty() || !Db.s(cab, "variant_code").isEmpty())
            for (ContentValues w : db.wires(cabinet)) keys.add(Db.s(w, "source_key"));
        return packageOf(available, cab, keys);
    }

    /** Old VariantPackage accepted codes the current type ZIP cannot express. Its SHA names that old archive. */
    static boolean legacyVariantCode(ContentValues cab) { return !TypePackage.validVariantCode(Db.s(cab, "variant_code")); }

    static boolean boundToTypePackage(ContentValues cab) {
        return !Db.s(cab, "package_sha256").isEmpty() && !legacyVariantCode(cab);
    }

    /** Also used with captured backup rows: dependency selection never rereads the live database. */
    static TypePackage.Pkg packageOf(List<TypePackage.Pkg> available, ContentValues cab, Set<String> keys) {
        String type = Db.s(cab, "type_code"), revision = Db.s(cab, "revision_code"), variant = Db.s(cab, "variant_code");
        List<TypePackage.Pkg> mine = new ArrayList<>();
        for (TypePackage.Pkg p : available) if (p.type.equals(type)) mine.add(p);
        String sha = Db.s(cab, "package_sha256");
        for (TypePackage.Pkg p : mine) if (p.revision.equals(revision) && p.variant.equals(variant)
                && (!boundToTypePackage(cab) || sha.equals(p.sha256))) return p;
        if (boundToTypePackage(cab)) return null;
        TypePackage.Pkg best = null;
        if (revision.isEmpty() || !variant.isEmpty()) {
            int most = 0;
            for (TypePackage.Pkg p : mine) {
                int n = 0;
                if (p.variant.isEmpty()) for (ImportModel.Row r : p.wires.rows) if (keys.contains(r.key)) n++;
                if (n > most) { most = n; best = p; }
            }
        }
        if (best == null) for (TypePackage.Pkg p : mine) if (p.variant.isEmpty() && p.replaces.contains(revision)) return p;
        return best;
    }

    /** A document of the cabinet's package by its role (qa/tp.json …): empty for a cabinet of no package or a package without it. */
    static org.json.JSONObject doc(Db db, long cabinet, String role) {
        CabinetProfile r = cabinet < 0 ? null : CabinetWork.route(db, cabinet);
        return r == null || r.pkg == null ? new org.json.JSONObject() : r.pkg.doc(role);
    }

    /** The same for the open cabinet of the screen; empty without one. */
    static org.json.JSONObject doc(Context c, String role) {
        return c instanceof MainActivity ? doc(((MainActivity) c).db, ((MainActivity) c).cabinet, role) : new org.json.JSONObject();
    }

    /** Null when done or the cabinet has no package; otherwise words for the fitter: the cabinet stays usable without its fixes. */
    static String sync(Context c, Db db, long cabinet) {
        if (cabinet < 0) return null;
        try {
            TypePackage.Pkg p = packageOf(c, db, cabinet);
            if (p != null) db.syncWithPackage(cabinet, p);
            return null;
        } catch (RuntimeException e) {
            android.util.Log.w("TypeStore", "cabinet not synced with its package", e);
            return "Could not sync the cabinet with its type package: " + (e.getMessage() == null ? e : e.getMessage()) + ". Ask an engineer to check the revision.";
        }
    }

    private static void put(Map<String, TypePackage.Pkg> out, TypePackage.Pkg p) {
        if (p.ok()) out.put(fileName(p), p); else android.util.Log.w("TypeStore", p.fileName + ": " + p.errors);
    }

    private static TypePackage.Pkg read(byte[] zip, String name) throws IOException {
        TypePackage.Pkg p = TypePackage.read(zip, name);
        p.files.keySet().removeIf(f -> f.startsWith("3d/")); // the model is not kept in memory; it is extracted for the viewer
        return p;
    }

    static synchronized void invalidate() { cacheKey = ""; }

    /** Raw immutable package, not the reduced in-memory view (which omits embedded 3D). */
    static InputStream open(Context c, TypePackage.Pkg p) throws IOException {
        File f = new File(dir(c), fileName(p));
        return f.isFile() ? new java.io.FileInputStream(f) : c.getAssets().open(DIR + "/" + p.fileName);
    }

    private static String[] bundledNames;

    /** The packages inside the APK: they do not change while it runs, and listing assets on every route read is slow. */
    private static String[] bundledNames(Context c) {
        if (bundledNames != null) return bundledNames;
        try { String[] n = c.getAssets().list(DIR); if (n == null) return new String[0]; Arrays.sort(n); return bundledNames = Arrays.stream(n).filter(x -> x.endsWith(EXT)).toArray(String[]::new); }
        catch (IOException e) { return new String[0]; }
    }

    static TypePackage.Pkg find(Context c, String type, String variant, String revision) {
        for (TypePackage.Pkg p : all(c)) if (p.type.equals(type) && p.variant.equals(variant == null ? "" : variant) && p.revision.equals(revision)) return p;
        return null;
    }

    /** Checks and installs. The same file again changes nothing; the same revision with other content is refused. */
    static synchronized TypePackage.Pkg install(Context c, byte[] zip, String name) throws IOException {
        TypePackage.Pkg p = TypePackage.read(zip, name);
        if (!p.ok()) throw new IOException("Package contains errors:\n• " + String.join("\n• ", p.errors.subList(0, Math.min(10, p.errors.size())))
                + (p.errors.size() > 10 ? "\nmore " + (p.errors.size() - 10) : ""));
        TypePackage.Pkg same = find(c, p.type, p.variant, p.revision);
        if (same != null) {
            if (same.sha256.equals(p.sha256)) return same;
            throw new IOException("Revision “" + p.revision + "” of type " + p.type + (p.variant.isEmpty() ? "" : ", variant " + p.variant)
                    + " already exists with different content. Use a new revision code for a corrected package.");
        }
        File d = dir(c), f = new File(d, fileName(p)), tmp = new File(d, fileName(p) + ".tmp");
        if (!d.isDirectory() && !d.mkdirs()) throw new IOException("Could not create the package folder.");
        try (FileOutputStream out = new FileOutputStream(tmp)) { out.write(zip); out.getFD().sync(); }
        if (!tmp.renameTo(f)) { tmp.delete(); throw new IOException("Could not save the package."); }
        return p;
    }

    /** What the engineer sees before installing: type, subtype, revision, stages and data, all from the checked file. */
    static String report(TypePackage.Pkg p) {
        StringBuilder b = new StringBuilder();
        b.append(p.designation).append(" — ").append(p.name);
        if (!p.variant.isEmpty()) b.append("\nVariant: ").append(p.variant).append(p.variantName.isEmpty() ? "" : " · " + p.variantName)
                .append(p.baseRevision.isEmpty() ? "" : " · base revision: " + p.baseRevision);
        b.append("\nRevision: ").append(p.revisionTitle.isEmpty() ? p.revision : p.revisionTitle).append(p.revisionDate.isEmpty() ? "" : " · " + p.revisionDate);
        if (p.synthetic) b.append("\nFictional training data. Not for production use.");
        b.append("\nStages: ").append(p.stages.size()).append(" · progress markers: ").append(p.marks.size())
                .append(" · parts: ").append(p.parts.rows.size()).append(" · wires: ").append(p.wires.rows.size());
        for (TypePackage.Stage s : p.stages) b.append("\n  ").append(s.n).append(". ").append(s.title);
        b.append("\nSHA-256: ").append(p.sha256, 0, 12).append("…");
        if (!p.errors.isEmpty()) { b.append("\n\nPackage errors:"); for (String e : p.errors.subList(0, Math.min(10, p.errors.size()))) b.append("\n• ").append(e); }
        b.append("\n\nInstalling adds this revision to the catalog. Existing cabinets and progress stay unchanged.");
        return b.toString();
    }

    /** New instance from a package in one transaction: either the whole cabinet is there, or nothing is. */
    static long createInstance(Db db, TypePackage.Pkg p, String name, String serial) {
        if (!p.ok()) throw new IllegalArgumentException("Package contains errors");
        android.database.sqlite.SQLiteDatabase d = db.getWritableDatabase();
        d.beginTransaction();
        try {
            long id = db.createGenericCabinet(name, serial, p.type, p.revision);
            ContentValues cv = new ContentValues();
            cv.put("variant_code", p.variant); cv.put("package_sha256", p.sha256);
            if (p.files.containsKey("step_places.csv")) cv.put("step_places", Csv.decode(p.files.get("step_places.csv")));
            cv.put("note", "Package " + p.fileName + " SHA256 " + p.sha256);
            db.update("cabinets", id, cv);
            // the tree first: the composition then finds its nodes by name (Db.findOrCreateNode)
            Map<String, Long> nodes = new HashMap<>();
            for (TypePackage.Node n : p.nodes) {
                Long parent = n.parent.isEmpty() ? null : nodes.get(ImportModel.normKey(n.parent));
                nodes.put(ImportModel.normKey(n.name), db.addNode(id, parent == null ? -1 : parent, n.name, n.order, n.prefixes, n.hint));
            }
            db.applyRevisionBundle(id, ImportModel.plan(p.parts, db.existing(id, ImportModel.PARTS)), ImportModel.plan(p.wires, db.existing(id, ImportModel.WIRES)),
                    p.fileName + "/parts.csv", p.fileName + "/wires.csv");
            if (p.passport != null) db.applyImport(id, ImportModel.plan(p.passport, db.existing(id, ImportModel.PASSPORT)), false, p.fileName + "/passport.csv");
            d.setTransactionSuccessful();
            return id;
        } finally { d.endTransaction(); }
    }

    /** A cabinet moved to another revision of its package, worked out before anything is written (docs/CABINET_PACKAGE_RU.md). */
    static final class Update {
        final TypePackage.Pkg to;
        private ContentValues source;
        private Map<String,Map<String,String>> sourceParts, sourceWires, sourcePassport;
        private List<ContentValues> marks, serials;
        ImportModel.Plan parts, wires, passport;
        final List<String> removedParts = new ArrayList<>(), removedWires = new ArrayList<>();
        /** Stored wire key → the new revision's row of the same core under another key (a revision of another source). */
        final Map<String, ImportModel.Row> moved = new LinkedHashMap<>();
        /** What happens, by tags: marks that are reset come first. */
        final List<String> lines = new ArrayList<>();
        final List<String> problems = new ArrayList<>();
        int resets, kept;
        Update(TypePackage.Pkg to) { this.to = to; }
        boolean ok() { return problems.isEmpty(); }
    }

    /** Other revisions of the cabinet's own type and subtype on this tablet; none for a cabinet not made from a package. */
    static List<TypePackage.Pkg> updates(Context c, Db db, long cabinet) {
        ContentValues cab = db.one("cabinets", cabinet);
        List<TypePackage.Pkg> out = new ArrayList<>();
        if (cab == null || Db.s(cab, "package_sha256").isEmpty()) return out;
        for (TypePackage.Pkg p : all(c))
            if (p.type.equals(Db.s(cab, "type_code")) && p.variant.equals(Db.s(cab, "variant_code")) && !p.revision.equals(Db.s(cab, "revision_code"))) out.add(p);
        return out;
    }

    /**
     * Dry run of the move: rows are matched by their key, so every mark stays where its row stays the same; a mark whose
     * end (contact) or wire type changed is reset; rows the new revision no longer has are removed. Nothing is written.
     */
    static Update plan(Context c, Db db, long cabinet, TypePackage.Pkg to) {
        Update u = new Update(to);
        ContentValues cab = db.one("cabinets", cabinet);
        if (cab == null || Db.s(cab, "package_sha256").isEmpty() || !to.type.equals(Db.s(cab, "type_code")) || !to.variant.equals(Db.s(cab, "variant_code"))) {
            u.problems.add("The package must match the current cabinet type and variant."); return u;
        }
        if (to.revision.equals(Db.s(cab, "revision_code"))) { u.problems.add("The cabinet already uses revision " + to.revision); return u; }
        if (!to.ok()) { u.problems.add("Package contains errors"); return u; }
        ImportModel.Parsed[] t = TypePackage.tables(to);
        Map<String, Map<String, String>> ep = db.existing(cabinet, ImportModel.PARTS), ew = db.existing(cabinet, ImportModel.WIRES);
        Map<String, Map<String, String>> es = t[2] == null ? null : db.existing(cabinet, ImportModel.PASSPORT);
        u.source = cab;
        u.sourceParts = ep; u.sourceWires = ew; u.sourcePassport = es;
        u.marks = marks(db,cabinet);
        if (es != null) u.serials = serials(db,cabinet);
        u.parts = ImportModel.plan(t[0], ep);
        u.wires = ImportModel.plan(t[1], ew);
        moves(u, ew);
        if (t[2] != null) u.passport = ImportModel.plan(t[2], es);
        List<String> reset = new ArrayList<>(), other = new ArrayList<>();
        for (ImportModel.Plan p : new ImportModel.Plan[]{u.parts, u.wires, u.passport}) {
            if (p == null) continue;
            String type = p.parsed.type;
            boolean wire = ImportModel.WIRES.equals(type);
            Map<String, Map<String, String>> old = ImportModel.PARTS.equals(type) ? ep : wire ? ew : es;
            for (ImportModel.Row r : p.conflicts) u.problems.add(label(type, values(r.f, null)) + " — cannot match this row to the previous revision. Check the source document.");
            for (ImportModel.Row r : p.changed) {
                if (ImportModel.SOURCE_ONLY.equals(r.changed)) { u.kept++; continue; }
                Map<String, String> o = old.get(r.key);
                ContentValues was = values(o, null), now = values(o, r.f);
                StringBuilder b = new StringBuilder(label(type, was));
                int before = u.resets;
                if (wire) {
                    if (ImportModel.intersects(r.changed, ImportModel.END_A)) b.append(" · end A ").append(Db.endText(was, true)).append(" → ").append(Db.endText(now, true)).append(reset(u, o, "done_a", ", end A mark will reset"));
                    if (ImportModel.intersects(r.changed, ImportModel.END_B)) b.append(" · end B ").append(Db.endText(was, false)).append(" → ").append(Db.endText(now, false)).append(reset(u, o, "done_b", ", end B mark will reset"));
                    if (r.changed.contains("kind")) b.append(" · type ").append(Db.s(was,"kind")).append(" → ").append(Db.s(now,"kind"));
                    describeSleeves(u,b,o,r.f);
                }
                StringBuilder fields = new StringBuilder();
                for (String f : r.changed) {
                    if (wire && (ImportModel.END_A.contains(f) || ImportModel.END_B.contains(f) || f.equals("kind")) || ImportModel.SOURCE_ONLY.contains(f)) continue;
                    fields.append(fields.length() == 0 ? "" : "; ").append(ImportModel.LABELS.containsKey(f) ? ImportModel.LABELS.get(f) : f)
                            .append(" «").append(Db.s(was, f)).append("» → «").append(r.get(f)).append("»");
                }
                if (fields.length() > 0) b.append(" · ").append(fields);
                (u.resets > before ? reset : other).add(b.toString());
            }
            Set<String> keys = new HashSet<>();
            for (ImportModel.Row r : p.parsed.rows) keys.add(r.key);
            if (wire) for (Map.Entry<String, ImportModel.Row> m : u.moved.entrySet()) {
                Map<String, String> o = old.get(m.getKey());
                ContentValues was = values(o, null), now = values(o, m.getValue().f);
                StringBuilder b = new StringBuilder(label(type, was)).append(" · same conductor with a new row identifier");
                int before = u.resets;
                if (!sameContact(o, m.getValue().f, "from")) b.append(" · end A ").append(Db.endText(was, true)).append(" → ").append(Db.endText(now, true)).append(reset(u, o, "done_a", ", end A mark will reset"));
                if (!sameContact(o, m.getValue().f, "to")) b.append(" · end B ").append(Db.endText(was, false)).append(" → ").append(Db.endText(now, false)).append(reset(u, o, "done_b", ", end B mark will reset"));
                if (!ImportModel.sameValue("kind",o.get("kind"),m.getValue().get("kind")))
                    b.append(" · type ").append(o.get("kind")).append(" → ").append(m.getValue().get("kind"));
                describeSleeves(u,b,o,m.getValue().f);
                if (u.resets > before) reset.add(b.toString());
                else if (Db.state(was).done() > 0) other.add(b.append(", marks will carry over").toString());
            }
            for (ImportModel.Row r : p.added) other.add(label(type, values(r.f, null)) + " · new row");
            for (Map.Entry<String, Map<String, String>> e : old.entrySet()) {
                if (keys.contains(e.getKey()) || wire && u.moved.containsKey(e.getKey())) continue;
                ContentValues was = values(e.getValue(), null);
                String l = label(type, was) + " · missing from the new revision";
                if (wire) {
                    if (FieldRecords.hasRecord(was)) u.problems.add(l+" · "+FieldRecords.REMOVE_NOTICE);
                    u.removedWires.add(e.getKey());
                    int before = u.resets;
                    for (String m : new String[]{"done_a", "done_b", "sleeve_done", "sleeve_b_done"}) reset(u, e.getValue(), m, "");
                    if (u.resets > before) reset.add(l + ", will be removed with its marks. Check the physical conductor."); else other.add(l + ", removed");
                } else if (ImportModel.PARTS.equals(type)) {
                    u.removedParts.add(e.getKey());
                    other.add(l + (Db.d(was, "mounted") > 0 || Db.d(was, "received") > 0 ? ", will be removed along with recorded receipt or installation quantities" : ", removed"));
                } else other.add(l + ", retained in the equipment passport with its serial numbers");
            }
        }
        // «Установлено» / «Сборка выполнена» on an object the new revision has no mark for: kept, but no longer counted
        TypePackage.Pkg from = find(c, to.type, to.variant, Db.s(cab, "revision_code"));
        Set<String> was = new HashSet<>(), now = new HashSet<>();
        if (from != null) for (TypePackage.Mark m : from.marks) was.add(m.code);
        for (TypePackage.Mark m : to.marks) now.add(m.code);
        for (ContentValues m : u.marks)
            if (was.contains(Db.s(m, "object_code")) && !now.contains(Db.s(m, "object_code")))
                other.add("Mark «" + Db.s(m, "object_code") + "» · no longer counted in this revision; history is retained");
        for (ImportModel.Plan p : new ImportModel.Plan[]{u.parts, u.wires, u.passport}) if (p != null) u.kept += p.unchanged.size();
        u.lines.addAll(reset);
        u.lines.addAll(other);
        return u;
    }

    private static List<ContentValues> marks(Db db,long cabinet) {
        return db.rows("object_marks","cabinet_id=? AND installed=1",new String[]{"" + cabinet},"object_code",null);
    }

    private static List<ContentValues> serials(Db db,long cabinet) {
        return db.rows("serials","item_id IN (SELECT id FROM passport_items WHERE cabinet_id=?)",new String[]{"" + cabinet},"id",null);
    }

    /** One transaction: the cabinet is on the new revision with its marks carried over, or nothing changed. */
    static void apply(Db db, long cabinet, Update u) {
        if (!u.ok()) throw new IllegalStateException(String.join("\n", u.problems));
        String f = u.to.fileName;
        android.database.sqlite.SQLiteDatabase d = db.getWritableDatabase();
        d.beginTransaction();
        try {
            ContentValues cab = db.one("cabinets", cabinet);
            if (cab == null || !cab.equals(u.source)
                    || !u.sourceParts.equals(db.existing(cabinet,ImportModel.PARTS))
                    || !u.sourceWires.equals(db.existing(cabinet,ImportModel.WIRES))
                    || !u.marks.equals(marks(db,cabinet))
                    || (u.sourcePassport != null && (!u.sourcePassport.equals(db.existing(cabinet,ImportModel.PASSPORT))
                        || !u.serials.equals(serials(db,cabinet)))))
                throw new IllegalStateException("The cabinet or its progress changed. Review the revision again.");
            db.removeImported(cabinet, ImportModel.WIRES, u.removedWires, f + "/wires.csv");
            db.removeImported(cabinet, ImportModel.PARTS, u.removedParts, f + "/parts.csv");
            for (Map.Entry<String, ImportModel.Row> m : u.moved.entrySet()) db.moveWire(cabinet, m.getKey(), m.getValue(), f + "/wires.csv");
            db.applyImport(cabinet, u.parts, true, f + "/parts.csv");
            db.applyImport(cabinet, u.wires, true, f + "/wires.csv");
            if (u.passport != null) db.applyImport(cabinet, u.passport, true, f + "/passport.csv");
            ContentValues cv = new ContentValues();
            cv.put("revision_code", u.to.revision); cv.put("package_sha256", u.to.sha256);
            cv.put("step_places", u.to.files.containsKey("step_places.csv") ? Csv.decode(u.to.files.get("step_places.csv")) : "");
            // Only refresh the generated provenance. Anything the operator added must survive the update.
            String note=Db.s(cab,"note"), marker=" SHA256 "+Db.s(cab,"package_sha256");
            int end=note.indexOf(marker);
            if (end>6 && note.startsWith("Package ") && !note.substring(0,end).contains("\n"))
                cv.put("note","Package "+f+" SHA256 "+u.to.sha256+note.substring(end+marker.length()));
            db.update("cabinets", cabinet, cv);
            d.setTransactionSuccessful();
        } finally { d.endTransaction(); }
    }

    /** What the engineer reads before «Применить»: the marks that are reset by tags, then the other changes. */
    static String report(Update u) {
        StringBuilder b = new StringBuilder("Revision ").append(u.to.revisionTitle.isEmpty() ? u.to.revision : u.to.revisionTitle)
                .append(" · SHA-256: ").append(u.to.sha256, 0, 12).append("…");
        if (!u.ok()) { b.append("\n\nCannot apply this revision:"); for (String p : u.problems) b.append("\n• ").append(p); return b.toString(); }
        b.append("\n\nMarks to reset: ").append(u.resets).append(" · rows unchanged or with source-only changes: ").append(u.kept).append(" (marks kept)");
        if (!u.moved.isEmpty()) b.append("\nConductors with new row identifiers: ").append(u.moved.size()).append(" · endpoint marks carry over only for unchanged contacts");
        if (u.lines.isEmpty()) b.append("\nNo changes to recorded assembly tasks are listed.");
        for (String l : u.lines) b.append("\n• ").append(l);
        b.append("\n\nReview changes before applying this revision.");
        return b.toString();
    }

    /**
     * A revision of another source keys its rows otherwise (photo: the core; Excel table: the sheet row): a stored wire
     * whose key the new revision lacks is the new row of the same core, when that core is named once on each side. It
     * keeps its marks (owner's decision 11.11.2026); an end whose contact changed loses its mark, as in plan().
     */
    private static void moves(Update u, Map<String, Map<String, String>> old) {
        Map<String, Integer> was = new HashMap<>(), now = new HashMap<>();
        Map<String, ImportModel.Row> added = new HashMap<>();
        Set<String> keys = new HashSet<>();
        for (Map<String, String> o : old.values()) was.merge(ImportModel.conductor(o), 1, Integer::sum);
        for (ImportModel.Row r : u.wires.parsed.rows) { now.merge(ImportModel.conductor(r.f), 1, Integer::sum); keys.add(r.key); }
        for (ImportModel.Row r : u.wires.added) added.put(ImportModel.conductor(r.f), r);
        for (Map.Entry<String, Map<String, String>> e : old.entrySet()) {
            String c = ImportModel.conductor(e.getValue());
            ImportModel.Row r = added.get(c);
            if (r != null && !keys.contains(e.getKey()) && was.get(c) == 1 && now.get(c) == 1) u.moved.put(e.getKey(), r);
        }
        u.wires.added.removeAll(u.moved.values());
    }

    /** One end as the fitter connects it — device and terminal; the place and the device's leading «-» are notation. */
    static boolean sameContact(Map<String,String> a,Map<String,String> b,String end) {
        return point(a.get(end+"_point")).equals(point(b.get(end+"_point")))
                && trimmed(a.get(end+"_pin")).equals(trimmed(b.get(end+"_pin")));
    }

    private static String point(String value) {
        String text=trimmed(value);
        return text.startsWith("-") ? text.substring(1).trim() : text;
    }

    private static String trimmed(String value) { return value==null ? "" : value.trim(); }

    private static void describeSleeves(Update u,StringBuilder b,Map<String,String> old,Map<String,String> update) {
        SleeveTransfer transfer=SleeveTransfer.preview(old,update);
        u.resets+=transfer.removed;
        b.append(transfer.notice());
    }

    /** Counts the mark when it is set and returns the words for it. */
    private static String reset(Update u, Map<String, String> old, String mark, String words) {
        if (!"1".equals(old.get(mark))) return "";
        u.resets++;
        return words;
    }

    private static ContentValues values(Map<String, String> base, Map<String, String> over) {
        ContentValues cv = new ContentValues();
        for (Map.Entry<String, String> e : base.entrySet()) cv.put(e.getKey(), e.getValue());
        if (over != null) for (Map.Entry<String, String> e : over.entrySet()) cv.put(e.getKey(), e.getValue());
        return cv;
    }

    /** A row as the fitter names it: a wire by designation and both ends, a composition or passport row by position and name. */
    static String label(String type, ContentValues r) {
        if (ImportModel.WIRES.equals(type)) return Db.designation(r) + " (" + Db.endText(r, true) + " → " + Db.endText(r, false) + ")";
        String pos = Db.s(r, ImportModel.PARTS.equals(type) ? "pos" : "no"), what = (Db.s(r, "designation") + " " + Db.s(r, "name")).trim();
        return (pos.isEmpty() ? "" : "Pos. " + pos + " · ") + what;
    }

    static byte[] bytes(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] buf = new byte[65536]; long total = 0;
        for (int n; (n = in.read(buf)) > 0; ) { total += n; if (total > MAX) throw new IOException("File exceeds 150 MB."); out.write(buf, 0, n); }
        return out.toByteArray();
    }
}
