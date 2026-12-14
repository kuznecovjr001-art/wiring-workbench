package org.wiringworkbench.android;

import android.content.Context;
import android.net.Uri;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Read-only, per-export URI. Only the selected recipient receives temporary access. */
public final class ShareProvider extends androidx.core.content.FileProvider {
    static Uri publish(Context c, String html) throws IOException {
        File dir = new File(c.getCacheDir(), "shared-tables");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Could not prepare the file.");
        File[] old = dir.listFiles();
        if (old != null) for (File f : old) if (f.lastModified() < System.currentTimeMillis()-7L*86400000) f.delete();
        File f = new File(dir, UUID.randomUUID() + ".html");
        try (OutputStream out = new FileOutputStream(f)) { out.write(html.getBytes(StandardCharsets.UTF_8)); }
        return getUriForFile(c,c.getPackageName()+".tables",f,"Wiring_Workbench.html");
    }
}
