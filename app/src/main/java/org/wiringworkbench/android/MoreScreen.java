package org.wiringworkbench.android;

import android.content.Intent;
import android.net.Uri;
import java.io.*;
import java.nio.charset.StandardCharsets;

final class MoreScreen {
    static final int MAX_FILE_BYTES=8*1024*1024;
    static final String[][] THEMES = {{Theme.MODE_SYSTEM, "system"}, {Theme.MODE_LIGHT, "light"}, {Theme.MODE_DARK, "dark"}};
    static String themeName(MainActivity a) { for (String[] t : THEMES) if (t[0].equals(Theme.mode(a))) return t[1]; return THEMES[0][1]; }
    static void cycleTheme(MainActivity a) {
        int i = 0; while (i < THEMES.length && !THEMES[i][0].equals(Theme.mode(a))) i++;
        Theme.prefs(a).edit().putString("theme", THEMES[(i + 1) % THEMES.length][0]).apply();
        a.recreate();
    }
    static boolean gloves(MainActivity a) { return Theme.prefs(a).getBoolean("large", false); }
    static void toggleGloves(MainActivity a) { Theme.prefs(a).edit().putBoolean("large", !gloves(a)).apply(); a.recreate(); }
    static boolean keepScreen(MainActivity a) { return Theme.prefs(a).getBoolean("keepScreenOn", false); }
    static void toggleKeepScreen(MainActivity a) {
        boolean keep = !keepScreen(a);
        Theme.prefs(a).edit().putBoolean("keepScreenOn", keep).apply();
        if (keep) a.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else a.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        a.toast(keep ? "The screen stays on while the app is open." : "The screen times out normally.");
        a.render();
    }

    static void createFile(MainActivity a, int req, String mime, String name) {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT); intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(mime); intent.putExtra(Intent.EXTRA_TITLE, name);
        try {
            a.exports.start(req,a.cabinet,a.printJob,
                    req==MainActivity.EXPORT_PRINT?PrintGuard.digest(a.db,a.printJob):null);
        } catch (RuntimeException e) {
            a.alert("Job not ready","Open the queue and check the markers again.");
            return;
        }
        try { a.startActivityForResult(intent, req); } catch (Exception e) { a.exports.take(req); a.alert("No file save provider is available.", "" + e.getMessage()); }
    }
    static byte[] read(MainActivity a, Uri uri) throws Exception {
        try (InputStream in = a.getContentResolver().openInputStream(uri); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (in == null) throw new IllegalStateException("Could not open the file.");
            byte[] buf = new byte[8192]; int n; long total = 0;
            while ((n = in.read(buf)) != -1) { total += n; if (total > MAX_FILE_BYTES) throw new IllegalStateException("The file exceeds 8 MB."); out.write(buf, 0, n); }
            return out.toByteArray();
        }
    }
    static void write(MainActivity a, Uri uri, String data) throws Exception {
        try (OutputStream out = a.getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new IllegalStateException("Could not create the file.");
            out.write(data.getBytes(StandardCharsets.UTF_8)); out.flush();
        }
    }
}
