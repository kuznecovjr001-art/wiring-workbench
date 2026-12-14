package ru.electromontazh.lite;

import android.content.ContentValues;
import android.content.Context;
import java.io.*;
import java.util.*;
import java.util.zip.*;
import org.json.*;

/** Portable type dependencies of a row snapshot. Packages are immutable original ZIPs, never reconstructed. */
final class BackupTypes {
    private BackupTypes() { }
    static final String PREFIX = "types/";
    static final int MAX_PACKAGES = 128;
    static final long MAX_TOTAL = 512L << 20, MAX_EXPANDED = 150L << 20;

    private static ContentValues cabinet(JSONObject row) {
        ContentValues cv = new ContentValues();
        for (String k : new String[]{"type_code", "variant_code", "revision_code", "package_sha256"})
            cv.put(k, row.isNull(k) ? "" : row.optString(k));
        return cv;
    }
    private static Map<Long, Set<String>> keys(JSONObject root) throws JSONException {
        Map<Long, Set<String>> out = new HashMap<>();
        JSONArray wires = root.getJSONArray("wires");
        for (int i = 0; i < wires.length(); i++) {
            JSONObject w = wires.getJSONObject(i);
            out.computeIfAbsent(w.getLong("cabinet_id"), k -> new HashSet<>()).add(w.optString("source_key"));
        }
        return out;
    }
    private static boolean inCatalog(Context c, ContentValues cab) {
        String type=Db.s(cab,"type_code");
        if (Catalog.TYPE_CUSTOM.equals(type)) return true;
        Catalog.Type known=Catalog.type(c,type.isEmpty()?"26355":type);
        return known!=null && !Catalog.ROUTE_PACKAGE.equals(known.route)
                && known.revision(Db.s(cab,"revision_code"), Db.s(cab,"variant_code"))!=null;
    }
    private static String label(ContentValues c) {
        return Db.s(c, "type_code") + " / " + Db.s(c, "variant_code") + " / " + Db.s(c, "revision_code");
    }
    private static String legacyWarning(ContentValues cab) {
        return "Old version format " + label(cab) + ": use of basic package of route; São- "
                + Db.s(cab, "package_sha256") + " not included in the copy. Reference fields and marks are saved.";
    }
    private static boolean exact(ContentValues c, TypePackage.Pkg p) {
        return p != null && Db.s(c, "type_code").equals(p.type) && Db.s(c, "variant_code").equals(p.variant)
                && Db.s(c, "revision_code").equals(p.revision) && Db.s(c, "package_sha256").equals(p.sha256);
    }

    /** Adds a manifest and returns just the packages actually used by the captured cabinets. */
    static List<TypePackage.Pkg> capture(Context c, JSONObject root) throws IOException, JSONException {
        List<TypePackage.Pkg> available = TypeStore.all(c);
        Map<Long, Set<String>> keys = keys(root);
        Map<String, TypePackage.Pkg> selected = new LinkedHashMap<>();
        Map<String, JSONObject> manifests = new LinkedHashMap<>();
        JSONArray deps = new JSONArray(), warnings = new JSONArray();
        JSONArray cabinets = root.getJSONArray("cabinets");
        long total = 0, expanded = 0;
        for (int i = 0; i < cabinets.length(); i++) {
            JSONObject row = cabinets.getJSONObject(i); ContentValues cab = cabinet(row);
            TypePackage.Pkg p = TypeStore.packageOf(available, cab, keys.getOrDefault(row.getLong("id"), Collections.emptySet()));
            if (TypeStore.boundToTypePackage(cab) && !exact(cab, p))
                throw new IOException("No specific package type " + label(cab) + " SHA-256 " + Db.s(cab, "package_sha256") + " — copy not created");
            if (p == null) {
                if (!inCatalog(c, cab))
                    warnings.put("Cabinet «" + row.optString("name") + "»: type " + label(cab) + " not packed; reference version of the application catalogue/track required");
                continue;
            }
            if (TypeStore.legacyVariantCode(cab)) warnings.put(legacyWarning(cab));
            String name = TypeStore.fileName(p);
            if (!selected.containsKey(name)) {
                long size;
                try (InputStream in = TypeStore.open(c, p)) { size = transfer(in, null, TypeStore.MAX, p.sha256); }
                try (InputStream in = TypeStore.open(c, p)) { expanded += expandedSize(in, MAX_EXPANDED - expanded); }
                total += size;
                if (selected.size() >= MAX_PACKAGES || total > MAX_TOTAL) throw new IOException("Copies packages exceed limit: 128 packages / 512 MB");
                selected.put(name, p);
                manifests.put(name, new JSONObject().put("name", name).put("type", p.type).put("variant", p.variant)
                        .put("revision", p.revision).put("sha256", p.sha256).put("size", size));
            }
            deps.put(new JSONObject().put("cabinet_id", row.getLong("id")).put("name", name));
        }
        root.put("type_packages_version", 1).put("type_packages", new JSONArray(manifests.values()))
                .put("type_dependencies", deps).put("type_missing", warnings);
        return new ArrayList<>(selected.values());
    }
    static void write(Context c, List<TypePackage.Pkg> packages, ZipOutputStream zip) throws IOException {
        for (TypePackage.Pkg p : packages) {
            zip.putNextEntry(new ZipEntry(PREFIX + TypeStore.fileName(p)));
            try (InputStream in = TypeStore.open(c, p)) { transfer(in, zip, TypeStore.MAX, p.sha256); }
            zip.closeEntry();
        }
    }
    private static long transfer(InputStream in, OutputStream out, long max, String sha) throws IOException {
        java.security.MessageDigest md = Photos.sha(); byte[] b = new byte[65536]; long size = 0;
        for (int n; (n = in.read(b)) > 0;) {
            size += n; if (size > max) throw new IOException("Package larger than declared size/limite");
            md.update(b, 0, n); if (out != null) out.write(b, 0, n);
        }
        if (!Photos.hex(md.digest()).equals(sha)) throw new IOException("The reference amount of the package does not match");
        return size;
    }

    /** Bound the expanded batch too, before parsing/storing its packages in the type cache. */
    private static long expandedSize(InputStream in, long limit) throws IOException {
        long total = 0; byte[] buffer = new byte[65536];
        try (ZipInputStream zip = new ZipInputStream(in)) {
            while (zip.getNextEntry() != null) for (int n; (n = zip.read(buffer)) > 0;) {
                total += n;
                if (total > limit) throw new IOException("Unpacked copies of more than 150 MB");
            }
        }
        return total;
    }

    /** Old copies have no embedded packages, but must not import over an immutable revision with another SHA. */
    static void rejectConflicts(Context c, JSONObject root) throws JSONException {
        JSONArray cabinets = root.getJSONArray("cabinets");
        for (int i = 0; i < cabinets.length(); i++) {
            ContentValues cab = cabinet(cabinets.getJSONObject(i));
            String sha = Db.s(cab, "package_sha256");
            if (!TypeStore.boundToTypePackage(cab)) continue;
            TypePackage.Pkg present = TypeStore.find(c, Db.s(cab, "type_code"), Db.s(cab, "variant_code"), Db.s(cab, "revision_code"));
            if (present != null && !sha.equals(present.sha256))
                throw new JSONException("Conflict of package type " + label(cab) + ": other São-");
        }
    }

    /** Rows-only/old copies remain usable, but missing routes must not be reported as a complete restoration. */
    static List<String> missing(Context c, JSONObject root) throws JSONException {
        List<String> warnings = new ArrayList<>(); List<TypePackage.Pkg> available = TypeStore.all(c);
        Map<Long, Set<String>> keys = keys(root); JSONArray cabinets = root.getJSONArray("cabinets");
        for (int i = 0; i < cabinets.length(); i++) {
            JSONObject row = cabinets.getJSONObject(i); ContentValues cab = cabinet(row);
            TypePackage.Pkg p = TypeStore.packageOf(available, cab, keys.getOrDefault(row.getLong("id"), Collections.emptySet()));
            boolean absent = TypeStore.boundToTypePackage(cab) ? !exact(cab,p) : p == null && !inCatalog(c, cab);
            if (p != null && TypeStore.legacyVariantCode(cab)) warnings.add(legacyWarning(cab));
            if (absent) warnings.add("Type package/track " + label(cab) + " for the cabinet «" + row.optString("name") + "» missing or otherwise S");
        }
        return warnings;
    }

    /** Stage the complete checked archive before publication. Caller holds TypeStore.class during publish + DB restore. */
    static final class Restore implements AutoCloseable {
        final Context context;
        final JSONObject root;
        final Map<String, JSONObject> expected = new LinkedHashMap<>();
        final Map<String, File> staged = new LinkedHashMap<>();
        final List<File> added = new ArrayList<>();
        boolean committed, closed;
        long expanded;
        Restore(Context c, JSONObject r) throws JSONException, IOException {
            context = c; root = r;
            if (!r.has("type_packages_version")) {
                if (r.has("type_packages") || r.has("type_dependencies")) throw new IOException("Unknown format of the copy bags");
                return;
            }
            if (r.getInt("type_packages_version") != 1) throw new IOException("Unknown copy package version");
            JSONArray a = r.getJSONArray("type_packages"); long total = 0;
            if (a.length() > MAX_PACKAGES) throw new IOException("Too many bags in copies.");
            for (int i = 0; i < a.length(); i++) {
                JSONObject p = a.getJSONObject(i); String name = p.getString("name"); long size = p.getLong("size");
                if (name.contains("/") || name.contains("\\") || !name.endsWith(TypeStore.EXT)
                        || size <= 0 || size > TypeStore.MAX || expected.put(name, p) != null)
                    throw new IOException("Inmissible/re-packed in copies");
                total += size;
            }
            if (total > MAX_TOTAL) throw new IOException("Copies more than 512 MB");
            r.getJSONArray("type_dependencies"); r.getJSONArray("type_missing");
        }
        void read(String name, InputStream in) throws IOException, JSONException {
            JSONObject m = expected.get(name);
            if (m == null || staged.containsKey(name)) throw new IOException("Refill/refill: " + name);
            File tmp = File.createTempFile("restore-type-", ".part", context.getCacheDir()); staged.put(name, tmp);
            long size;
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                size = transfer(in, out, m.getLong("size"), m.getString("sha256")); out.getFD().sync();
            }
            if (size != m.getLong("size")) throw new IOException("Incomplete package: " + name);
            try (InputStream file = new FileInputStream(tmp)) { expanded += expandedSize(file, MAX_EXPANDED - expanded); }
            TypePackage.Pkg p;
            try (InputStream file = new FileInputStream(tmp)) { p = TypePackage.read(TypeStore.bytes(file), name); }
            if (!p.ok() || !name.equals(TypeStore.fileName(p)) || !p.type.equals(m.getString("type"))
                    || !p.variant.equals(m.getString("variant")) || !p.revision.equals(m.getString("revision")))
                throw new IOException("The contents of the package do not correspond to the manifesto: " + name);
        }
        void publish() throws IOException, JSONException {
            if (!root.has("type_packages_version")) rejectConflicts(context, root);
            if (staged.size() != expected.size()) throw new IOException("No type packages in the copy");
            // Check every conflict before adding anything. An invalid existing file is never overwritten either.
            for (JSONObject p : expected.values()) {
                TypePackage.Pkg same = TypeStore.find(context, p.getString("type"), p.getString("variant"), p.getString("revision"));
                File dest = new File(TypeStore.dir(context), p.getString("name"));
                if (same != null ? !same.sha256.equals(p.getString("sha256")) : dest.exists())
                    throw new IOException("Conflict of package type " + p.getString("name") + ": the version is already with the other contents");
            }
            File dir = TypeStore.dir(context);
            if (!expected.isEmpty() && !dir.isDirectory() && !dir.mkdirs()) throw new IOException("No room for type packages");
            for (Map.Entry<String, JSONObject> e : expected.entrySet()) {
                JSONObject p = e.getValue();
                if (TypeStore.find(context, p.getString("type"), p.getString("variant"), p.getString("revision")) != null) continue;
                File dest = new File(dir, e.getKey());
                if (!staged.get(e.getKey()).renameTo(dest)) throw new IOException("Package not recorded: " + e.getKey());
                added.add(dest); TypeStore.invalidate();
            }
            verifyBindings();
        }
        private void verifyBindings() throws JSONException, IOException {
            if (!root.has("type_packages_version")) return;
            Map<Long, String> deps = new HashMap<>(); JSONArray a = root.getJSONArray("type_dependencies");
            for (int i = 0; i < a.length(); i++) {
                JSONObject d = a.getJSONObject(i);
                if (!expected.containsKey(d.getString("name")) || deps.put(d.getLong("cabinet_id"), d.getString("name")) != null)
                    throw new IOException("Control cabinets damaged");
            }
            Map<Long, Set<String>> keys = keys(root); List<TypePackage.Pkg> available = TypeStore.all(context);
            JSONArray cabinets = root.getJSONArray("cabinets"); Set<String> used = new HashSet<>();
            for (int i = 0; i < cabinets.length(); i++) {
                JSONObject row = cabinets.getJSONObject(i); ContentValues cab = cabinet(row); String name = deps.remove(row.getLong("id"));
                if (name == null && !TypeStore.boundToTypePackage(cab)) continue;
                TypePackage.Pkg p = TypeStore.packageOf(available, cab, keys.getOrDefault(row.getLong("id"), Collections.emptySet()));
                if (name == null || p == null || !expected.get(name).getString("sha256").equals(p.sha256)
                        || TypeStore.boundToTypePackage(cab) && !exact(cab, p))
                    throw new IOException("No specific cabinet bag for the cabinet «" + row.optString("name") + "»");
                used.add(name);
            }
            if (!deps.isEmpty() || used.size() != expected.size()) throw new IOException("De-dependence in copy");
        }
        @Override public void close() throws IOException {
            if (closed) return;
            closed = true;
            List<File> remove = new ArrayList<>(staged.values()); if (!committed) remove.addAll(added);
            IOException failure = null;
            for (File f : remove) if (f.exists() && !f.delete()) failure = new IOException("Temporary package not removed: " + f.getName());
            TypeStore.invalidate();
            if (failure != null) {
                if (!committed) throw failure;
                android.util.Log.w("BackupTypes", "Restored; temporary package cleanup failed", failure);
            }
        }
    }
}
