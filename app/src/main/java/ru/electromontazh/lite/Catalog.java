package ru.electromontazh.lite;

import android.content.ContentValues;
import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Local library of cabinet models. A type and its revisions are immutable bundled facts
 * (assets/catalog/catalog.json + CSV files); an instance copies one revision once and keeps
 * its own marks. Nothing here is downloaded or inferred.
 */
final class Catalog {
    private Catalog() {}

    static final String TYPE_CUSTOM = "custom";
    /** A type that came as a package (TypeStore): its route, data and marks are in the package, none in the code. */
    static final String ROUTE_PACKAGE = "package";

    static final class Revision {
        final String code, title, note, parts, wires, format;
        final boolean byDefault;
        final String cabinetPlace;
        /** Subtype for a car (empty — the base type) and the package of this revision; null for catalog.json. */
        final String variant;
        final TypePackage.Pkg pkg;
        Revision(JSONObject o) {
            code = o.optString("code"); title = o.optString("title"); note = o.optString("note");
            cabinetPlace = o.optString("cabinet_place");
            parts = o.optString("parts"); wires = o.optString("wires"); format = o.optString("wires_format", "csv");
            byDefault = o.optBoolean("default"); variant = ""; pkg = null;
        }
        Revision(TypePackage.Pkg p) {
            cabinetPlace = "";
            code = p.revision; note = p.revisionNote; parts = ""; wires = ""; format = p.wiresFormat; byDefault = false;
            variant = p.variant; pkg = p;
            title = (p.variant.isEmpty() ? "" : "Subtype " + p.variant + (p.variantName.isEmpty() ? "" : " · " + p.variantName) + " · ")
                    + (p.revisionTitle.isEmpty() ? "Revision " + p.revision : p.revisionTitle);
        }
    }

    static final class Type {
        final String code, designation, name, route;
        /** Asset path of the type's work route ({@link CabinetProfile}); empty — none. */
        final String profile;
        final boolean synthetic;
        final List<Revision> revisions = new ArrayList<>();
        Type(JSONObject o) {
            code = o.optString("code"); designation = o.optString("designation"); name = o.optString("name");
            route = o.optString("route", "generic"); synthetic = o.optBoolean("synthetic"); profile = o.optString("profile");
        }
        Type(TypePackage.Pkg p) {
            code = p.type; designation = p.designation; name = p.name; route = ROUTE_PACKAGE; synthetic = p.synthetic; profile = "";
        }
        Revision revision(String code) { return revision(code, ""); }
        /** A package revision is also told by its subtype; a catalog.json revision has none. */
        Revision revision(String code, String variant) {
            for (Revision r : revisions) if (r.code.equals(code) && (r.pkg == null || r.variant.equals(variant == null ? "" : variant))) return r;
            return null;
        }
        Revision defaultRevision() {
            for (Revision r : revisions) if (r.byDefault) return r;
            return revisions.isEmpty() ? null : revisions.get(0);
        }
    }

    private static List<Type> cached;
    /** The APK's catalog of built-in types; a sale build (`-Psale`) has none — its types come as package files. */
    static String CATALOG = "catalog/catalog.json";

    /** Types of catalog.json and of the packages on this tablet; a package type replaces the catalog.json type of its code. */
    static List<Type> types(Context context) {
        List<Type> builtIn = builtIn(context);
        List<TypePackage.Pkg> packages = TypeStore.all(context);
        if (packages.isEmpty()) return builtIn;
        java.util.Map<String, Type> fromPackages = new java.util.LinkedHashMap<>();
        for (TypePackage.Pkg p : packages) {
            Type t = fromPackages.get(p.type);
            if (t == null) fromPackages.put(p.type, t = new Type(p));
            t.revisions.add(new Revision(p));
        }
        List<Type> out = new ArrayList<>();
        for (Type t : builtIn) if (!fromPackages.containsKey(t.code)) out.add(t);
        out.addAll(fromPackages.values());
        return Collections.unmodifiableList(out);
    }

    private static synchronized List<Type> builtIn(Context context) {
        if (cached != null) return cached;
        String text;
        try { text = asset(context, CATALOG); }
        catch (java.io.FileNotFoundException e) { return cached = Collections.emptyList(); } // the sale build: no built-in types
        catch (Exception e) { throw new IllegalStateException("Model catalogue damaged: " + e.getMessage(), e); }
        try {
            JSONObject root = new JSONObject(text);
            if (!"electromontazh-catalog".equals(root.optString("format"))) throw new IllegalStateException("Unknown Catalogue Format");
            List<Type> out = new ArrayList<>();
            JSONArray types = root.getJSONArray("types");
            for (int i = 0; i < types.length(); i++) {
                Type type = new Type(types.getJSONObject(i));
                JSONArray revs = types.getJSONObject(i).getJSONArray("revisions");
                for (int j = 0; j < revs.length(); j++) type.revisions.add(new Revision(revs.getJSONObject(j)));
                if (type.code.isEmpty() || type.revisions.isEmpty()) throw new IllegalStateException("An empty model in the catalogue");
                out.add(type);
            }
            cached = Collections.unmodifiableList(out);
            return cached;
        } catch (Exception e) {
            throw new IllegalStateException("Model catalogue damaged: " + e.getMessage(), e);
        }
    }

    static Type type(Context context, String code) {
        for (Type t : types(context)) if (t.code.equals(code)) return t;
        return null;
    }

    /** «ОБР-Б · Ревизия 1» — the type's designation and the revision: what the fitter must see on every instance. */
    static String label(Context context, ContentValues cabinet) {
        String typeCode = Db.s(cabinet, "type_code"), rev = Db.s(cabinet, "revision_code");
        if (TYPE_CUSTOM.equals(typeCode)) return "Custom cabinet · imported CSV data";
        Type type = type(context, typeCode);
        if (type == null) return "Model " + typeCode + " · not in the directory of this version";
        Revision revision = type.revision(rev, Db.s(cabinet, "variant_code"));
        return type.designation + " · " + (revision == null ? "custom table · no revision" : revision.title);
    }

    /** Parsed revision files; ok() is false when the bundled data is damaged. */
    static ImportModel.Parsed[] parse(Context context, Revision revision) throws Exception {
        if (revision.pkg != null) return TypePackage.tables(revision.pkg);
        if ("factory".equals(revision.format))
            return new ImportModel.Parsed[]{new ImportModel.Parsed(ImportModel.PARTS), FactoryRevision.parse(asset(context,revision.wires))};
        ImportModel.Parsed parts = ImportModel.parseParts(asset(context, revision.parts), "");
        String wiresText = asset(context, revision.wires);
        ImportModel.Parsed wires = "excel".equals(revision.format) ? ImportModel.parseExcelBaseline(wiresText) : ImportModel.parseWires(wiresText);
        return new ImportModel.Parsed[]{parts, wires};
    }

    /** New independent instance: one transaction per table pair; a failed load leaves no half cabinet. */
    static long instantiate(Db db, Context context, Type type, Revision revision, String name, String serial) throws Exception {
        if (revision.pkg != null) return TypeStore.createInstance(db, revision.pkg, name, serial);
        ImportModel.Parsed[] data = parse(context, revision);
        if (!data[0].ok() || !data[1].ok()) throw new IllegalStateException("Version files damaged: " + revision.title);
        long id;
        // one transaction: a process killed half-way leaves no half cabinet (audit 07.11.2026, С8)
        android.database.sqlite.SQLiteDatabase d = db.getWritableDatabase();
        d.beginTransaction();
        try {
            id = db.createGenericCabinet(name, serial, type.code, revision.code);
            db.applyRevisionBundle(id, ImportModel.plan(data[0], db.existing(id, ImportModel.PARTS)),
                    ImportModel.plan(data[1], db.existing(id, ImportModel.WIRES)), revision.parts, revision.wires);
            d.setTransactionSuccessful();
        } finally { d.endTransaction(); }
        // a failed nested step rolls the whole transaction back without an exception
        if (db.one("cabinets", id) == null) throw new IllegalStateException("Cabinet not created: " + revision.title);
        TypeStore.sync(context, db, id); // its own transaction; the cabinet stays usable without it
        return id;
    }

    static String asset(Context context, String path) throws Exception {
        try (InputStream in = context.getAssets().open(path); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192]; int n;
            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            return Csv.decode(out.toByteArray());
        }
    }
}
