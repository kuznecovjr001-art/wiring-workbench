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

/** Optional connector models are read only from a compatible package imported by the user. */
final class UdxModelRepository {
    static final long MAX_GLB = 6L << 20, MAX_PACKAGE = 64L << 20;
    static final String PACKAGE_JSON = "udx3d.json";
    /** Supported designators indicate the connector type, not whether a model is present. */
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
            throw new IOException("The model manifest does not match the connector or cabinet type: " + name);
        return m;
    }

    /** Direct buffer with the verified GLB; throws when the file is absent, too large or not the one the manifest names. */
    static ByteBuffer glb(Context c, UdxModelManifest m) throws Missing {
        byte[] data;
        try { data = read(c, m.glb); }
        catch (IOException e) { throw new Missing("Model unavailable. Import a compatible offline connector model package."); }
        if (data.length > MAX_GLB) throw new Missing("The model is too big to be viewed on the phone.");
        if (data.length != m.glbBytes || !m.glbSha256.equals(sha256(data))) throw new Missing("The model file does not match its manifest.");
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
        if (m == null) throw new Missing("No connector model has been imported for " + code + ".");
        String mismatch = configMismatch(m, parts);
        if (mismatch != null) throw new Missing("The parts list for " + code + " does not match the model: " + mismatch + ". The view will not be printed.");
        JSONObject r, v;
        byte[] img;
        try {
            r = new JSONObject(new String(read(c, code + ".renders.json"), StandardCharsets.UTF_8));
            v = r.getJSONObject("views").getJSONObject(view);
            if (!code.equals(r.getString("connector")) || !(code+"_print_"+view+".jpg").equals(v.getString("file")))
                throw new Missing("The image does not match this connector or view.");
            img = read(c, v.getString("file"));
        } catch (IOException | org.json.JSONException e) {
            throw new Missing("No print view is available. Import a package that includes print images.");
        }
        try {
            if (!m.glbSha256.equals(r.getString("glbSha256"))) throw new Missing("The image for " + code + " was generated from a different model.");
            if (!sha256(img).equals(v.getString("sha256"))) throw new Missing("Render file " + v.getString("file") + " damaged.");
            return new Render(code, view, m.glbSha256, v.getString("sha256"), r.optString("renderer"), img, v.getInt("width"), v.getInt("height"));
        } catch (org.json.JSONException e) { throw new Missing("The print view manifest for " + code + " is invalid."); }
    }

    /** Null when every BOM line of the connector is in the model with the same quantity (the model fits this configuration). */
    static String configMismatch(UdxModelManifest m, List<ContentValues> parts) {
        if (parts.size() != m.components.size()) return "parts list entries: " + parts.size() + ", model entries: " + m.components.size();
        java.util.Set<String> used=new java.util.HashSet<>();
        for (ContentValues p : parts) {
            if (!used.add(Db.s(p,"pos"))) return "duplicate position "+Db.s(p,"pos");
            if (!Double.isFinite(Db.d(p,"required"))) return "no quantity for position "+Db.s(p,"pos");
            UdxModelManifest.Component x = UdxModelManifest.verified(m, p);
            if (x == null) return "no matching model entry for position " + Db.s(p, "pos") + " " + Db.s(p, "designation");
            if (Math.abs(x.quantity - Db.d(p, "required")) > 1e-9) return "pos. " + x.pos + ": " + Db.fmt(Db.d(p, "required")) + " required, " + Db.fmt(x.quantity) + " in the model";
        }
        return null;
    }

    /** Raw file of an imported model for checks and reports. */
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
                if (!name.equals(PACKAGE_JSON) && !name.matches(FILE)) throw new IOException("Unexpected file in the connector package: " + name);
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
        if (meta == null) throw new IOException("Missing " + PACKAGE_JSON + ". Choose a connector model package.");
        int models = 0;
        String version;
        try {
            JSONObject p = new JSONObject(new String(meta, StandardCharsets.UTF_8));
            // connector models of a type: its model.json lists their package format (models)
            if (!TypeModel.acceptsModel(c,p,"udx",true)) throw new IOException("Unknown package format or other type of cabinet: " + p.optString("schema") + " · " + p.optString("cabinetType"));
            version = p.optString("version", "?");
            JSONArray list = p.getJSONArray("files");
            java.util.Set<String> listed=new java.util.HashSet<>();
            if (list.length() != files.size() - 1) throw new IOException("The file count does not match the package manifest.");
            for (int i = 0; i < list.length(); i++) {
                JSONObject f = list.getJSONObject(i);
                String filename=f.getString("name");
                if (PACKAGE_JSON.equals(filename) || !listed.add(filename)) throw new IOException("Invalid file entry: " + filename);
                byte[] data = files.get(filename);
                if (data == null) throw new IOException("No file " + f.getString("name"));
                if (data.length != f.getLong("bytes") || !sha256(data).equals(f.getString("sha256"))) throw new IOException("File damaged " + f.getString("name"));
            }
            java.util.Set<String> owned=new java.util.HashSet<>();
            for (Map.Entry<String, byte[]> e : files.entrySet()) {
                if (!e.getKey().endsWith(".manifest.json")) continue;
                UdxModelManifest m = checkedManifest(e.getValue(),e.getKey(),Model3d.typeOf(p));
                byte[] g = files.get(m.glb);
                if (g == null || g.length != m.glbBytes || !sha256(g).equals(m.glbSha256)) throw new IOException("The model for " + m.connector + " does not match its manifest.");
                if (g.length > MAX_GLB) throw new IOException("Model " + m.connector + " too big");
                owned.add(m.glb);
                models++;
            }
            for (Map.Entry<String, byte[]> e : files.entrySet()) {
                if (!e.getKey().endsWith(".renders.json")) continue;
                JSONObject r = new JSONObject(new String(e.getValue(), StandardCharsets.UTF_8));
                String code=r.getString("connector");
                if (!e.getKey().equals(code+".renders.json")) throw new IOException("The print images belong to a different connector.");
                byte[] man = files.get(code + ".manifest.json");
                if (man == null || !UdxModelManifest.parse(new String(man, StandardCharsets.UTF_8)).glbSha256.equals(r.getString("glbSha256")))
                    throw new IOException("The print images for " + r.getString("connector") + " do not match the model in this package.");
                JSONObject views = r.getJSONObject("views");
                for (java.util.Iterator<String> it = views.keys(); it.hasNext(); ) {
                    String view=it.next();
                    JSONObject v = views.getJSONObject(view);
                    if (!(code+"_print_"+view+".jpg").equals(v.getString("file")))
                        throw new IOException("The view does not match connector " + code);
                    owned.add(v.getString("file"));
                    byte[] img = files.get(v.getString("file"));
                    if (img == null || !sha256(img).equals(v.getString("sha256"))) throw new IOException("Corrupt print image: " + v.getString("file"));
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
        return "Connector models installed: " + models + " · package version " + version;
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

    /** Never substitute an APK asset for a missing connector, manifest, or print render. */
    private static synchronized byte[] read(Context c,String name) throws IOException {
        java.util.regex.Matcher file=java.util.regex.Pattern.compile(FILE).matcher(name);
        if (!file.matches() && !name.equals(PACKAGE_JSON)) throw new IOException("Invalid connector model file name.");
        File dir=packageDir(c), metadata=new File(dir,PACKAGE_JSON);
        if (metadata.isFile() && (PACKAGE_JSON.equals(name) || new File(dir,file.group(1)+".manifest.json").isFile())) {
            byte[] index=readFile(metadata);
            try {
                JSONObject meta=new JSONObject(new String(index,StandardCharsets.UTF_8));
                if (!TypeModel.acceptsModel(c,meta,"udx",false))
                    throw new IOException("The connector model does not apply to this cabinet variant.");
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
        throw new IOException("No imported connector package contains this file.");
    }

    private static byte[] readFile(File f) throws IOException { try (InputStream in = new FileInputStream(f)) { return readAll(in); } }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        return out.toByteArray();
    }
}
