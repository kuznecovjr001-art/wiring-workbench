package ru.electromontazh.lite;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Whole-cabinet 3D test package (docs/3d/cabinet/CAB3D_PACKAGE_CONTRACT.md): cabinet3d.json, cabinet.glb and
 * cabinet.scene.json, imported by the owner (Инженер → Данные шкафа) into the app's private files. Not in the public
 * APK: the model comes from the factory STEP whose redistribution is not cleared. The owner's own full build
 * (`gradlew -PfullModels`, files in git-ignored local-models/) carries the same ZIP as an asset ({@link #BUNDLED});
 * it is installed through the same checked import. Separate from the UD.X package.
 */
final class CabinetModelRepository {
    static final String PACKAGE_JSON = "cabinet3d.json", GLB = "cabinet.glb", SCENE = "cabinet.scene.json";
    static final String STATUS = "TEST_PREVIEW";
    // Owner-authorized CAB3D-T1 r3 test only; see CAB3D_R3_CLAUDE_HANDOFF.md. UD.X limits stay separate.
    static final long MAX_GLB = 100_000_000L, MAX_PACKAGE = 100L << 20;
    private static final List<String> FILES = Arrays.asList(PACKAGE_JSON, GLB, SCENE);

    private CabinetModelRepository() {}
    private static final Object WRITERS=new Object();

    /** Installed package of the context's type (Model3d: files/3d/type/<type>/cabinet); an interrupted swap is undone there. */
    static File packageDir(Context c) { return Model3d.dir(c, Model3d.type(c), "cabinet", PACKAGE_JSON); }

    /** Work out availability without unzipping a cabinet on the UI thread.
     * An already installed package owns its folder, including when it is a different revision. */
    static boolean available(MainActivity a) {
        if (installed(a)) return true;
        if (a.cabinet<0 || new File(packageDir(a),PACKAGE_JSON).exists()) return false;
        TypeModel tm=TypeModel.of(a.db,a.cabinet);
        if (tm==null || !bundledMayFit(a,tm.type) || !bundled(a)) return false;
        try (InputStream in=a.getAssets().open("3d/cabinet/bundled.json")) {
            java.io.ByteArrayOutputStream data=new java.io.ByteArrayOutputStream();
            byte[] buf=new byte[1024];
            for(int n;(n=in.read(buf))>0;) data.write(buf,0,n);
            return TypeModel.acceptsModel(a,new JSONObject(data.toString("UTF-8")),"cabinet",false);
        } catch (IOException|JSONException ignored) { return false; }
    }

    static boolean installed(Context c) {
        File f = new File(packageDir(c), PACKAGE_JSON);
        if (!f.isFile()) return false;
        return TypeModel.acceptsModel(c,json(f),"cabinet",false);
    }

    private static long readAt = -1;
    private static File readFile;
    private static JSONObject read = new JSONObject();

    /** cabinet3d.json, read again only when it is another file or it changed (installed() is asked on every render). */
    private static synchronized JSONObject json(File f) {
        if (f.lastModified() != readAt || !f.equals(readFile)) {
            try { read = new JSONObject(new String(readSmall(f), StandardCharsets.UTF_8)); } catch (Exception e) { read = new JSONObject(); }
            readAt = f.lastModified(); readFile = f;
        }
        return read;
    }

    /** The package inside the owner's full APK (git-ignored asset); absent in a build from git. */
    static final String BUNDLED = "3d/cabinet/cabinet3d.zip";

    static boolean bundled(Context c) {
        try (InputStream in = c.getAssets().open(BUNDLED)) { return in != null; } catch (IOException e) { return false; }
    }

    /** Installs the bundled package with the full import checks (size, SHA-256, links). Off the main thread: ~90 МБ. */
    static String installBundled(Context c) throws IOException {
        synchronized (WRITERS) {
            try (InputStream in = c.getAssets().open(BUNDLED)) { return receivePackage(c,in,true); }
        }
    }

    /**
     * Type the bundled package is the model of, learnt at its first install by this APK; null — not learnt yet. A
     * cabinet of another type never unpacks it again (it went to its own type's folder and never shows here).
     */
    static String bundledType(Context c) {
        android.content.SharedPreferences p = Theme.prefs(c);
        return p.getLong("bundled3d_apk", -1) == apk(c) ? p.getString("bundled3d_type", null) : null;
    }

    static void rememberBundled(Context c, String type) { Theme.prefs(c).edit().putLong("bundled3d_apk", apk(c)).putString("bundled3d_type", type).apply(); }

    /** The bundled package may be this type's model: not learnt yet, or learnt as this type. */
    static boolean bundledMayFit(Context c, String type) { String t = bundledType(c); return t == null || t.equals(type); }

    private static long apk(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).lastUpdateTime; }
        catch (android.content.pm.PackageManager.NameNotFoundException e) { return 0; }
    }

    /** "version · status" of the installed package, or null when none is installed. */
    static String packageVersion(Context c) {
        File f = new File(packageDir(c), PACKAGE_JSON);
        if (!f.isFile()) return null;
        try {
            JSONObject p = new JSONObject(new String(readSmall(f), StandardCharsets.UTF_8));
            return p.optString("version", "?") + " · " + p.optString("status", "?");
        } catch (Exception e) { return "?"; }
    }

    static CabinetSceneManifest scene(Context c) throws UdxModelRepository.Missing {
        File f = new File(packageDir(c), SCENE);
        if (!f.isFile()) throw new UdxModelRepository.Missing("3D cabinet not installed (also 3D cabinet model)).");
        try {
            byte[] metadata=readSmall(new File(f.getParentFile(),PACKAGE_JSON));
            JSONObject meta=new JSONObject(new String(metadata,StandardCharsets.UTF_8));
            if (!TypeModel.acceptsModel(c,meta,"cabinet",false))
                throw new UdxModelRepository.Missing("Model not suitable for the type, performance or version of the cabinet.");
            return CabinetAssets.scene(metadata,readSmall(f));
        }
        catch (IOException | JSONException e) { throw new UdxModelRepository.Missing("The description of the cabinet model is damaged - import the package again."); }
    }

    static ByteBuffer glb(Context c, CabinetSceneManifest m) throws UdxModelRepository.Missing {
        return CabinetAssets.open(new File(packageDir(c),GLB),m);
    }

    /**
     * Streams the ZIP into a temporary folder (SHA-256 counted on the way, the GLB never sits in the Java heap), checks
     * names, sizes, hashes, both JSON files and their links, and only then replaces the installed package; any problem
     * leaves the previous package untouched.
     * @return a one-line summary for the operator
     */
    static String importPackage(Context c, InputStream in) throws IOException {
        synchronized (WRITERS) { return receivePackage(c,in,false); }
    }

    private static String receivePackage(Context c,InputStream in,boolean bundled) throws IOException {
        File tmp = new File(c.getFilesDir(), "3d/cabinet.tmp");
        UdxModelRepository.deleteTree(tmp);
        if (!tmp.mkdirs()) throw new IOException("Could not create package folder");
        try {
            String done = receive(c, in, tmp);
            // the package goes to its own type's folder: the model of another type stays as it is
            File dir;
            String type;
            try { type = Model3d.typeOf(new JSONObject(new String(readSmall(new File(tmp, PACKAGE_JSON)), StandardCharsets.UTF_8))); }
            catch (JSONException e) { throw new IOException("Package description damaged: " + e.getMessage()); }
            synchronized (Model3d.class) {
                dir=Model3d.dir(c,type,"cabinet",PACKAGE_JSON);
                if (bundled && new File(dir,PACKAGE_JSON).exists()) {
                    rememberBundled(c,type);
                    return "A fixed model of the cabinet is retained";
                }
                //noinspection ResultOfMethodCallIgnored
                dir.getParentFile().mkdirs();
                swap(dir,tmp);
                if (bundled) rememberBundled(c,type);
                synchronized (CabinetModelRepository.class) { readAt = -1; }
            }
            return done;
        } finally { UdxModelRepository.deleteTree(tmp); }
    }

    private static String receive(Context c, InputStream in, File tmp) throws IOException {
        Map<String, String> sha = new HashMap<>();
        Map<String, Long> size = new HashMap<>();
        long total = 0;
        try (ZipInputStream zip = new ZipInputStream(in)) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                String name = e.getName();
                if (e.isDirectory() || !FILES.contains(name)) throw new IOException("Unremovable or unacceptable file in a package: " + name);
                if (sha.containsKey(name)) throw new IOException("File repeated in package: " + name);
                MessageDigest d = UdxModelRepository.sha256();
                long n = 0;
                try (FileOutputStream out = new FileOutputStream(new File(tmp, name))) {
                    byte[] buf = new byte[65536];
                    for (int k; (k = zip.read(buf)) > 0; ) {
                        n += k; total += k;
                        if (total > MAX_PACKAGE) throw new IOException("Package larger " + (MAX_PACKAGE >> 20) + " M &amp; B");
                        if (GLB.equals(name) && n > MAX_GLB) throw new IOException("More Model " + (MAX_GLB / 1_000_000) + " MB - Test limit exceeded");
                        d.update(buf, 0, k); out.write(buf, 0, k);
                    }
                }
                sha.put(name, UdxModelRepository.hex(d.digest())); size.put(name, n);
            }
        }
        for (String f : FILES) if (!sha.containsKey(f)) throw new IOException("Not in the bag " + f + " — this isn't a 3D cabinet bag");
        CabinetSceneManifest scene;
        String version;
        try {
            JSONObject p = new JSONObject(new String(readSmall(new File(tmp, PACKAGE_JSON)), StandardCharsets.UTF_8));
            // the format of the package is the type's (model.json models): a schema or type no package here takes is refused
            if (!TypeModel.acceptsModel(c,p,"cabinet",true)) throw new IOException("Unknown package format or type of cabinet whose model the application does not know: " + p.optString("schema") + " · " + p.optString("cabinetType"));
            if (!STATUS.equals(p.optString("status"))) throw new IOException("Package status " + p.optString("status") + " not supported by this version of the annex");
            version = p.getString("version");
            JSONArray list = p.getJSONArray("files");
            Set<String> listed = new HashSet<>();
            for (int i = 0; i < list.length(); i++) {
                JSONObject f = list.getJSONObject(i);
                String name = f.getString("name");
                if (!sha.containsKey(name) || PACKAGE_JSON.equals(name) || !listed.add(name)) throw new IOException("The package is not in the same way as it was described.");
                if (f.getLong("bytes") != size.get(name) || !sha.get(name).equals(f.getString("sha256"))) throw new IOException("File damaged " + name);
            }
            if (listed.size() != FILES.size() - 1) throw new IOException("The package is not in the same way as it was described.");
            scene = CabinetSceneManifest.parse(new String(readSmall(new File(tmp, SCENE)), StandardCharsets.UTF_8));
            scene.checkType(p);
        } catch (JSONException x) { throw new IOException("Package description damaged: " + x.getMessage()); }
        if (!GLB.equals(scene.glb) || scene.glbBytes != size.get(GLB) || !sha.get(GLB).equals(scene.glbSha256))
            throw new IOException("The description of the scene is not part of the model of the package.");
        CabinetAssets.checkHeader(new File(tmp,GLB));
        int shown = 0;
        for (CabinetSceneManifest.Node n : scene.nodes.values()) if (n.inScene) shown++;
        return "Control cabinet model installed · version " + version + " · of the model: " + shown + " · status: Test, not checked";
    }

    private static void swap(File dir, File tmp) throws IOException {
        // the previous package is only moved aside; it is deleted after the new one is in place, restored otherwise
        File old = new File(dir.getParentFile(), "cabinet.old");
        if (!dir.exists() && old.exists()) throw new IOException("The old package has not been recovered from " + old.getName() + " — new not installed");
        UdxModelRepository.deleteTree(old);
        if (dir.exists() && !UdxModelRepository.rename.test(dir, old)) throw new IOException("Could not replace package: previous one retained");
        if (!UdxModelRepository.rename.test(tmp, dir)) {
            if (old.exists() && !UdxModelRepository.rename.test(old, dir)) throw new IOException("Package not installed; old saved in " + old.getName());
            throw new IOException("Could not install package: previous one left");
        }
        UdxModelRepository.deleteTree(old);
    }

    /** Removes the model of the context's type; other types keep theirs. */
    static void removePackage(Context c) {
        synchronized (Model3d.class) {
            String type = Model3d.type(c);
            File dir = packageDir(c);
            UdxModelRepository.deleteTree(dir);
            UdxModelRepository.deleteTree(new File(dir.getParentFile(), "cabinet.old"));
            Model3d.prune(c, type);
        }
    }

    /** JSON files of the package (a scene of a few thousand nodes is well under the GLB limit). */
    private static byte[] readSmall(File f) throws IOException {
        if (f.length() > (PACKAGE_JSON.equals(f.getName()) ? 1L << 20 : 16L << 20)) throw new IOException("too big a file " + f.getName());
        byte[] b = new byte[(int) f.length()];
        try (InputStream in = new FileInputStream(f)) {
            for (int off = 0, k; off < b.length; off += k) if ((k = in.read(b, off, b.length - off)) < 0) throw new IOException("cut " + f.getName());
        }
        return b;
    }
}
