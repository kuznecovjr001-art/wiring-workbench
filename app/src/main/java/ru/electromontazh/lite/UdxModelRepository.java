package ru.electromontazh.lite;

import android.content.ContentValues;
import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * UD.X071–UD.X082 3D assets. The manifests ship in assets/3d/udx/; the GLB files are derived from vendor STEP whose
 * redistribution is not cleared, so they come either in a locally built APK (git-ignored assets) or in an offline
 * package the owner imports (Ещё → 3D-модели UD.X), stored in the app's private files. An imported package wins.
 */
final class UdxModelRepository {
    /** Connector models inside the APK (the owner's full build only): read when the installed package has none. */
    static final String DIR = "3d/udx/";
    static final long MAX_GLB = 6L << 20, MAX_PACKAGE = 64L << 20;
    static final String PACKAGE_JSON = "udx3d.json";
    /** Connectors with a 3D model: UD.X071–082 (НПО «Каскад» STEP) and the control-unit connectors LA.A01.Xn (WAIN STEP). */
    static final String CODE = "UD\\.X0(7[1-9]|8[0-2])|LA\\.A01\\.X[0-9]{1,2}";
    private static final String FILE = "(" + CODE + ")(\\.glb|\\.manifest\\.json|\\.renders\\.json|_print_(front|iso)\\.jpg)";

    /** A GLB that could not be used, with the reason shown to the operator. */
    static final class Missing extends Exception { Missing(String why) { super(why); } }

    private UdxModelRepository() {}

    static boolean isUdx(String code) { return code != null && code.matches(CODE); }

    /** Installed package of the context's type (Model3d: files/3d/type/<type>/udx); an interrupted swap is undone there. */
    static File packageDir(Context c) { return Model3d.dir(c, Model3d.type(c), "udx", PACKAGE_JSON); }
    /** Folder rename; a test replaces it to simulate a failing file system. */
    static java.util.function.BiPredicate<File, File> rename = File::renameTo;

    static UdxModelManifest manifest(Context c, String code) {
        if (!isUdx(code)) return null;
        try { return checkedManifest(read(c, code + ".manifest.json"), code + ".manifest.json", Model3d.type(c)); }
        catch (Exception e) { return null; }
    }

    private static UdxModelManifest checkedManifest(byte[] bytes,String name,String type) throws IOException,org.json.JSONException {
        String json=new String(bytes,StandardCharsets.UTF_8);
        UdxModelManifest m=UdxModelManifest.parse(json);
        if (!isUdx(m.connector) || !name.equals(m.connector+".manifest.json") || !(m.connector+".glb").equals(m.glb)
                || (!type.isEmpty() && !(type+"-udx-model-manifest-v1").equals(new JSONObject(json).getString("schema"))))
            throw new IOException("Description 3D does not correspond to the type of control or breakout cabinet " + name);
        return m;
    }

    /** Direct buffer with the verified GLB; throws when the file is absent, too large or not the one the manifest names. */
    static ByteBuffer glb(Context c, UdxModelManifest m) throws Missing {
        byte[] data;
        try { data = read(c, m.glb); }
        catch (IOException e) { throw new Missing("Model unavailable. Import a compatible offline connector model package."); }
        if (data.length > MAX_GLB) throw new Missing("The model is too big to be viewed on the phone.");
        if (data.length != m.glbBytes || !m.glbSha256.equals(sha256(data))) throw new Missing("Model file damaged or not matched description.");
        ByteBuffer b = ByteBuffer.allocateDirect(data.length).order(ByteOrder.nativeOrder());
        b.put(data).flip();
        return b;
    }

    /** A print render of one view, proven to come from the installed model of this connector. */
    static final class Render {
        final String connector, view, glbSha256, imageSha256, renderer;
        final byte[] jpeg; final int width, height;
        Render(String connector, String view, String glbSha256, String imageSha256, String renderer, byte[] jpeg, int width, int height) {
            this.connector = connector; this.view = view; this.glbSha256 = glbSha256; this.imageSha256 = imageSha256; this.renderer = renderer;
            this.jpeg = jpeg; this.width = width; this.height = height;
        }
    }

    /**
     * Render "front" or "iso" for printing. Missing explains why there is none: no render files, render made from another
     * model build, damaged image, or a model built for another composition of the connector than this cabinet's BOM.
     */
    static Render printRender(Context c, String code, String view, List<ContentValues> parts) throws Missing {
        UdxModelManifest m = manifest(c, code);
        if (m == null) throw new Missing("3D models for " + code + " no.");
        String mismatch = configMismatch(m, parts);
        if (mismatch != null) throw new Missing("Model " + code + " built for other fitters: " + mismatch + ". Rander's not printed.");
        JSONObject r, v;
        byte[] img;
        try {
            r = new JSONObject(new String(read(c, code + ".renders.json"), StandardCharsets.UTF_8));
            v = r.getJSONObject("views").getJSONObject(view);
            if (!code.equals(r.getString("connector")) || !(code+"_print_"+view+".jpg").equals(v.getString("file")))
                throw new Missing("Rander is a different kind of breakup or species.");
            img = read(c, v.getString("file"));
        } catch (IOException | org.json.JSONException e) {
            throw new Missing("No print band in this assembly - import 3D version 2026.10.15-2 or newer.");
        }
        try {
            if (!m.glbSha256.equals(r.getString("glbSha256"))) throw new Missing("Rander " + code + " not made from the model, update 3D.");
            if (!sha256(img).equals(v.getString("sha256"))) throw new Missing("Render file " + v.getString("file") + " damaged.");
            return new Render(code, view, m.glbSha256, v.getString("sha256"), r.optString("renderer"), img, v.getInt("width"), v.getInt("height"));
        } catch (org.json.JSONException e) { throw new Missing("Description of the rendezvous " + code + " damaged."); }
    }

    /** Null when every BOM line of the connector is in the model with the same quantity (the model fits this configuration). */
    static String configMismatch(UdxModelManifest m, List<ContentValues> parts) {
        if (parts.size() != m.components.size()) return "line of composition " + parts.size() + ", in the model " + m.components.size();
        java.util.Set<String> used=new java.util.HashSet<>();
        for (ContentValues p : parts) {
            if (!used.add(Db.s(p,"pos"))) return "repeat "+Db.s(p,"pos");
            if (!Double.isFinite(Db.d(p,"required"))) return "no number for entry "+Db.s(p,"pos");
            UdxModelManifest.Component x = UdxModelManifest.verified(m, p);
            if (x == null) return "no line of the position. " + Db.s(p, "pos") + " " + Db.s(p, "designation");
            if (Math.abs(x.quantity - Db.d(p, "required")) > 1e-9) return "pos. " + x.pos + ": " + Db.fmt(Db.d(p, "required")) + " of the United Nations, " + Db.fmt(x.quantity) + " in the model";
        }
        return null;
    }

    /** Raw file of a model (package first, then APK) — for checks and reports. */
    static byte[] raw(Context c, String name) throws IOException { return read(c, name); }

    /** Version of the imported package, or null when none is installed. */
    static String packageVersion(Context c) {
        File f = new File(packageDir(c), PACKAGE_JSON);
        if (!f.isFile()) return null;
        try { return new JSONObject(new String(readFile(f), StandardCharsets.UTF_8)).optString("version", "?"); }
        catch (Exception e) { return "?"; }
    }

    /**
     * Checks a package completely in memory (names, sizes, SHA256 of every file, each manifest against its GLB) and
     * only then replaces the installed one; any problem leaves the previous package untouched.
     * @return a one-line summary for the operator
     */
    static synchronized String importPackage(Context c, InputStream in) throws IOException {
        Map<String, byte[]> files = new HashMap<>();
        long total = 0;
        try (ZipInputStream zip = new ZipInputStream(in)) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                if (e.isDirectory()) continue;
                String name = e.getName();
                if (!name.equals(PACKAGE_JSON) && !name.matches(FILE)) throw new IOException("Unremovable or unacceptable file in a package: " + name);
                if (files.containsKey(name)) throw new IOException("File repeated in package: " + name);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[65536];
                for (int n; (n = zip.read(buf)) > 0; ) {
                    total += n;
                    if (total > MAX_PACKAGE) throw new IOException("Package larger " + (MAX_PACKAGE >> 20) + " MB");
                    out.write(buf, 0, n);
                }
                files.put(name, out.toByteArray());
            }
        }
        byte[] meta = files.get(PACKAGE_JSON);
        if (meta == null) throw new IOException("Not in the bag " + PACKAGE_JSON + " — it's not a package of 3D models");
        int models = 0;
        String version;
        try {
            JSONObject p = new JSONObject(new String(meta, StandardCharsets.UTF_8));
            // connector models of a type: its model.json lists their package format (models)
            if (!TypeModel.acceptsModel(c,p,"udx",true)) throw new IOException("Unknown package format or other type of cabinet: " + p.optString("schema") + " · " + p.optString("cabinetType"));
            version = p.optString("version", "?");
            JSONArray list = p.getJSONArray("files");
            java.util.Set<String> listed=new java.util.HashSet<>();
            if (list.length() != files.size() - 1) throw new IOException("The package is not in the same way as it was described.");
            for (int i = 0; i < list.length(); i++) {
                JSONObject f = list.getJSONObject(i);
                String filename=f.getString("name");
                if (PACKAGE_JSON.equals(filename) || !listed.add(filename)) throw new IOException("Wrong File List: " + filename);
                byte[] data = files.get(filename);
                if (data == null) throw new IOException("No file " + f.getString("name"));
                if (data.length != f.getLong("bytes") || !sha256(data).equals(f.getString("sha256"))) throw new IOException("File damaged " + f.getString("name"));
            }
            java.util.Set<String> owned=new java.util.HashSet<>();
            for (Map.Entry<String, byte[]> e : files.entrySet()) {
                if (!e.getKey().endsWith(".manifest.json")) continue;
                UdxModelManifest m = checkedManifest(e.getValue(),e.getKey(),Model3d.typeOf(p));
                byte[] g = files.get(m.glb);
                if (g == null || g.length != m.glbBytes || !sha256(g).equals(m.glbSha256)) throw new IOException("Model " + m.connector + " not in line with your description");
                if (g.length > MAX_GLB) throw new IOException("Model " + m.connector + " too big");
                owned.add(m.glb);
                models++;
            }
            for (Map.Entry<String, byte[]> e : files.entrySet()) {
                if (!e.getKey().endsWith(".renders.json")) continue;
                JSONObject r = new JSONObject(new String(e.getValue(), StandardCharsets.UTF_8));
                String code=r.getString("connector");
                if (!e.getKey().equals(code+".renders.json")) throw new IOException("Randers are from another breakup.");
                byte[] man = files.get(code + ".manifest.json");
                if (man == null || !UdxModelManifest.parse(new String(man, StandardCharsets.UTF_8)).glbSha256.equals(r.getString("glbSha256")))
                    throw new IOException("Randers " + r.getString("connector") + " made from a model of this package");
                JSONObject views = r.getJSONObject("views");
                for (java.util.Iterator<String> it = views.keys(); it.hasNext(); ) {
                    String view=it.next();
                    JSONObject v = views.getJSONObject(view);
                    if (!(code+"_print_"+view+".jpg").equals(v.getString("file")))
                        throw new IOException("The view of the breakup does not match " + code);
                    owned.add(v.getString("file"));
                    byte[] img = files.get(v.getString("file"));
                    if (img == null || !sha256(img).equals(v.getString("sha256"))) throw new IOException("Rander damaged " + v.getString("file"));
                }
            }
            for (String file:files.keySet()) if ((file.endsWith(".glb") || file.endsWith(".jpg")) && !owned.contains(file))
                throw new IOException("File has no description in the package: "+file);
        } catch (org.json.JSONException x) { throw new IOException("Package description damaged: " + x.getMessage()); }
        if (models == 0) throw new IOException("There are no models in the package.");
        // the package goes to its own type's folder: the models of another type stay as they are
        File dir, tmp = new File(c.getFilesDir(), "3d/udx.tmp");
        try { dir = Model3d.dir(c, Model3d.typeOf(new JSONObject(new String(files.get(PACKAGE_JSON), StandardCharsets.UTF_8))), "udx", PACKAGE_JSON); }
        catch (org.json.JSONException x) { throw new IOException("Package description damaged: " + x.getMessage()); }
        //noinspection ResultOfMethodCallIgnored
        dir.getParentFile().mkdirs();
        deleteTree(tmp);
        if (!tmp.mkdirs()) throw new IOException("Could not create package folder");
        for (Map.Entry<String, byte[]> e : files.entrySet())
            try (FileOutputStream out = new FileOutputStream(new File(tmp, e.getKey()))) { out.write(e.getValue()); }
        // the previous package is only moved aside; it is deleted after the new one is in place, restored otherwise
        File old = new File(dir.getParentFile(), "udx.old");
        if (!dir.exists() && old.exists()) { deleteTree(tmp); throw new IOException("The old package has not been recovered from " + old.getName() + " — new not installed"); }
        deleteTree(old);
        if (dir.exists() && !rename.test(dir, old)) { deleteTree(tmp); throw new IOException("Could not replace package: previous one retained"); }
        if (!rename.test(tmp, dir)) {
            deleteTree(tmp);
            if (old.exists() && !rename.test(old, dir)) throw new IOException("Package not installed; old saved in " + old.getName());
            throw new IOException("Could not install package: previous one left");
        }
        deleteTree(old);
        return "Models established: " + models + " · package version " + version;
    }

    /** Removes the connector models of the context's type; other types keep theirs. */
    static synchronized void removePackage(Context c) {
        String type = Model3d.type(c);
        File dir = packageDir(c);
        deleteTree(dir); deleteTree(new File(dir.getParentFile(), "udx.old")); deleteTree(new File(c.getFilesDir(), "3d/udx.tmp"));
        Model3d.prune(c, type);
    }

    static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    static String sha256(byte[] data) { MessageDigest d = sha256(); d.update(data); return hex(d.digest()); }

    static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    static String hex(byte[] digest) {
        StringBuilder s = new StringBuilder();
        for (byte x : digest) s.append(String.format("%02x", x));
        return s.toString();
    }

    /**
     * Imported package first, then the APK's own assets — per connector: a connector described in the package takes
     * all its files from there (a model and its renders never mix two builds); connectors the package does not
     * contain (an older package without LA.A01.X) keep using the files of the APK.
     */
    private static synchronized byte[] read(Context c,String name) throws IOException {
        java.util.regex.Matcher file=java.util.regex.Pattern.compile(FILE).matcher(name);
        if (!file.matches() && !name.equals(PACKAGE_JSON)) throw new IOException("File 3D wrong name");
        File dir=packageDir(c), metadata=new File(dir,PACKAGE_JSON);
        // An older installation can contain orphaned assets. A connector without its own manifest
        // belongs entirely to the APK. A missing file of an installed connector is never filled from it.
        if (metadata.isFile() && (PACKAGE_JSON.equals(name) || new File(dir,file.group(1)+".manifest.json").isFile())) {
            byte[] index=readFile(metadata);
            try {
                JSONObject meta=new JSONObject(new String(index,StandardCharsets.UTF_8));
                if (!TypeModel.acceptsModel(c,meta,"udx",false))
                    throw new IOException("The breakup model isn't right for this cabinet performance.");
                if (PACKAGE_JSON.equals(name)) return index;
                JSONArray contents=meta.getJSONArray("files");
                for (int i=0;i<contents.length();i++) {
                    JSONObject entry=contents.getJSONObject(i);
                    if (!name.equals(entry.getString("name"))) continue;
                    byte[] bytes=readFile(new File(dir,name));
                    if (entry.getLong("bytes")!=bytes.length || !sha256(bytes).equals(entry.getString("sha256")))
                        throw new IOException("File damaged "+name);
                    return bytes;
                }
                throw new IOException("The package has no file "+name);
            } catch (org.json.JSONException invalid) { throw new IOException("Package description damaged",invalid); }
        }
        try (InputStream in=c.getAssets().open(DIR+name)) { return readAll(in); }
    }

    private static byte[] readFile(File f) throws IOException { try (InputStream in = new FileInputStream(f)) { return readAll(in); } }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        return out.toByteArray();
    }
}
