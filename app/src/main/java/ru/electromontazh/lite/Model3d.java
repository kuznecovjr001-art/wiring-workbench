package ru.electromontazh.lite;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * Where the 3D packages of a type live: files/3d/type/&lt;type&gt;/cabinet and …/udx — each type keeps its own model
 * (docs/NEXT_TASKS_RU.md, п. 8). Earlier versions kept one of each in files/3d/cabinet and files/3d/udx; that package
 * moves to the folder of its type at the first look. The move is one rename: if it fails, the package stays where it
 * was and is read there, and the next look tries again.
 */
final class Model3d {
    static final String ROOT = "3d/type/";
    /** A type code as type.json allows it (letters, digits, -_.), never a path. */
    private static final Pattern CODE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");

    private Model3d() {}

    /** The type a 3D package is the model of: applies_to.type_code, or cabinetType of a package made before the field. */
    static String typeOf(JSONObject meta) {
        JSONObject a = meta.optJSONObject("applies_to");
        String legacy=meta.optString("cabinetType");
        String code=a!=null?a.optString("type_code"):legacy;
        if (meta.has("applies_to") && a==null || meta.has("cabinetType") && !code.equals(legacy)
                || meta.has("type_code") && !code.equals(meta.optString("type_code"))) return "";
        return CODE.matcher(code).matches()?code:"";
    }

    /** The type whose models the context shows: the open cabinet's; with none open, the one type that has models ("" — none). */
    static synchronized String type(Context c) {
        if (c instanceof MainActivity && ((MainActivity) c).db != null && ((MainActivity) c).cabinet >= 0) {
            MainActivity a = (MainActivity) c;
            TypeModel tm = TypeModel.of(a.db, a.cabinet);
            return tm == null ? "" : tm.type;
        }
        move(c, "cabinet", CabinetModelRepository.PACKAGE_JSON);
        move(c, "udx", UdxModelRepository.PACKAGE_JSON);
        String[] kinds = new File(c.getFilesDir(), ROOT).list();
        if (kinds != null && kinds.length == 1) return kinds[0];
        String legacy = typeIn(legacy(c, "cabinet"), CabinetModelRepository.PACKAGE_JSON);
        return legacy.isEmpty() ? typeIn(legacy(c, "udx"), UdxModelRepository.PACKAGE_JSON) : legacy;
    }

    /** Installed folder of one kind ("cabinet", "udx") of a type's model; an interrupted swap there is undone first. */
    static synchronized File dir(Context c, String type, String kind, String meta) {
        move(c, kind, meta);
        File legacy = legacy(c, kind);
        if (!CODE.matcher(type).matches()) return new File(c.getFilesDir(), ROOT + "-/" + kind); // no type: a folder never made
        File dir = new File(c.getFilesDir(), ROOT + type + "/" + kind);
        restore(dir, meta);
        // the move failed: the package of earlier versions is still where it was, and works there
        if (!new File(dir, meta).isFile() && type.equals(typeIn(legacy, meta))) return legacy;
        return dir;
    }

    /** files/3d/cabinet, files/3d/udx: the one package of each kind of earlier versions. */
    static File legacy(Context c, String kind) { return new File(c.getFilesDir(), "3d/" + kind); }

    /** Removes the type's folder when its last package is gone, so no empty type is taken for «the one type with models». */
    static synchronized void prune(Context c, String type) {
        if (!CODE.matcher(type).matches()) return;
        File t = new File(c.getFilesDir(), ROOT + type);
        String[] left = t.list();
        if (left != null && left.length == 0) //noinspection ResultOfMethodCallIgnored
            t.delete();
    }

    /** The package of earlier versions to the folder of its type, once; a swap they left half done is undone first. */
    private static void move(Context c, String kind, String meta) {
        File legacy = legacy(c, kind);
        restore(legacy, meta);
        String type = typeIn(legacy, meta);
        if (!CODE.matcher(type).matches()) return;
        File dir = new File(c.getFilesDir(), ROOT + type + "/" + kind);
        if (dir.exists() || new File(dir.getParentFile(), kind + ".old").exists()) return; // the type has its own: the old one is not used
        //noinspection ResultOfMethodCallIgnored
        dir.getParentFile().mkdirs();
        UdxModelRepository.rename.test(legacy, dir);
    }

    /** A swap interrupted after the installed package was moved aside to &lt;kind&gt;.old: put it back. */
    private static void restore(File dir, String meta) {
        File old = new File(dir.getParentFile(), dir.getName() + ".old");
        if (!dir.exists() && new File(old, meta).isFile()) UdxModelRepository.rename.test(old, dir);
    }

    /** Type of the package installed in this folder, "" when there is none or it cannot be read. */
    private static String typeIn(File dir, String meta) {
        File f = new File(dir, meta);
        if (!f.isFile() || f.length() > 1 << 20) return "";
        try (InputStream in = new FileInputStream(f)) {
            byte[] b = new byte[(int) f.length()];
            for (int off = 0, k; off < b.length; off += k) if ((k = in.read(b, off, b.length - off)) < 0) return "";
            return typeOf(new JSONObject(new String(b, StandardCharsets.UTF_8)));
        } catch (IOException | org.json.JSONException e) { return ""; }
    }
}
