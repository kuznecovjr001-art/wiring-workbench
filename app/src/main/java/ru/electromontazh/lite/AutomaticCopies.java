package ru.electromontazh.lite;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;

/** One rotation scope. Never prune the copy being made, even after the clock moves backwards. */
final class AutomaticCopies {
    private static final int LIMIT=15;
    private AutomaticCopies() {}

    static File directory(MainActivity a) {
        File dir=new File(a.getFilesDir(),"autobackup");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    // A wall clock may go backwards. Keep the date legible, but order new files by a sequence
    // stored in their names. The previous naming scheme remains readable without a migration.
    private static long sequence(File file) {
        String name=file.getName();
        int mark=name.lastIndexOf("--");
        if (mark<0 || !name.endsWith(".json") || name.length()-mark>24) return 0;
        try { return Math.max(0,Long.parseLong(name.substring(mark+2,name.length()-5))); }
        catch (NumberFormatException ignored) { return 0; }
    }

    static int newestFirst(File a,File b) {
        int comparison=Long.compare(sequence(b),sequence(a));
        return comparison==0 ? b.getName().compareTo(a.getName()) : comparison;
    }

    static synchronized void write(MainActivity a,String reason,boolean force,long interval) throws Exception {
        if (a.db.cabinets().isEmpty()) return;
        File dir=directory(a);
        File[] older=dir.listFiles(f->f.isFile() && f.getName().endsWith(".json"));
        if (older==null) throw new IOException("Autocopies folder not available");
        long now=System.currentTimeMillis();
        if (!force) for (File file:older) {
            long age=now-file.lastModified();
            if (age>=0 && age<interval && file.length()>0) return;
        }
        String stem=new SimpleDateFormat("yyyyMMdd-HHmmss-SSS",Locale.ROOT).format(new Date(now))+"-"+reason;
        Arrays.sort(older,AutomaticCopies::newestFirst);
        long number=older.length==0 ? 1 : sequence(older[0])+1;
        File target=new File(dir,stem+"--"+number+".json");
        byte[] bytes=a.db.backupJson().getBytes(StandardCharsets.UTF_8);
        File tmp=File.createTempFile("snapshot-",".tmp",dir);
        try {
            try (FileOutputStream stream=new FileOutputStream(tmp)) {
                stream.write(bytes);
                stream.getFD().sync();
            }
            if (!tmp.renameTo(target) || !target.isFile() || target.length()!=bytes.length)
                throw new IOException("Could not write the whole car copy");
        } finally {
            if (tmp.exists() && !tmp.delete()) tmp.deleteOnExit();
        }
        for (int i=older.length-1;i>=LIMIT-1;i--) if (!older[i].delete()) break;
    }
}
