package ru.electromontazh.lite;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * Evidence photos of the engineering verification. The real type comes from the file signature (a PNG or HEIC is not
 * renamed to .jpg), size is limited, and the stored name is the SHA-256 of the bytes, so a backup restored on another
 * tablet brings back the same file and a repeated restore never duplicates it. Pure Java: no Android types.
 */
final class Photos {
    private Photos() { }

    /** A phone camera photo is 2–8 MB; larger files are refused rather than silently truncated. */
    static final long MAX_BYTES = 15L * 1024 * 1024;
    static final String DIR = "photos";

    /** {mime, extension} from the first bytes; null for anything that is not a supported image. */
    static String[] sniff(byte[] head, int n) {
        if (n >= 3 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8 && (head[2] & 0xFF) == 0xFF) return new String[]{"image/jpeg", "jpg"};
        if (n >= 8 && (head[0] & 0xFF) == 0x89 && head[1] == 'P' && head[2] == 'N' && head[3] == 'G' && head[4] == 0x0D && head[5] == 0x0A && head[6] == 0x1A && head[7] == 0x0A) return new String[]{"image/png", "png"};
        if (n >= 12 && head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F' && head[8] == 'W' && head[9] == 'E' && head[10] == 'B' && head[11] == 'P') return new String[]{"image/webp", "webp"};
        if (n >= 12 && head[4] == 'f' && head[5] == 't' && head[6] == 'y' && head[7] == 'p') {
            String brand = new String(head, 8, 4, java.nio.charset.StandardCharsets.US_ASCII).toLowerCase(Locale.ROOT);
            if (brand.startsWith("hei") || brand.startsWith("hev") || brand.equals("mif1") || brand.equals("msf1")) return new String[]{"image/heic", "heic"};
        }
        return null;
    }

    static String extension(String mime) {
        switch (mime == null ? "" : mime) {
            case "image/png": return "png";
            case "image/webp": return "webp";
            case "image/heic": return "heic";
            default: return "jpg";
        }
    }

    /** Result of a copy into the app: absolute path, mime, size, sha256 hex. */
    static final class Stored { String path, mime, sha256; long size; }

    /**
     * Copies a picked image into {@code dir} under its content hash. Throws with a message for the operator when the
     * file is not an image or too large; a partial temp file is always removed, an existing identical photo is reused.
     */
    static Stored store(InputStream in, File dir) throws IOException {
        return store(in,dir,null);
    }

    interface ImageCheck { void check(File tmp) throws IOException; }

    static Stored store(InputStream in,File dir,ImageCheck validate) throws IOException {
        if (in == null) throw new IOException("Could not open photo");
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("No room for photo");
        File tmp = File.createTempFile("photo-", ".part", dir);
        try {
            MessageDigest md = sha();
            byte[] head = new byte[16]; int headN = 0; long size = 0;
            byte[] buf = new byte[65536];
            try (OutputStream out = new FileOutputStream(tmp)) {
                for (int n; (n = in.read(buf)) > 0; ) {
                    if (headN < head.length) { int k = Math.min(n, head.length - headN); System.arraycopy(buf, 0, head, headN, k); headN += k; }
                    size += n;
                    if (size > MAX_BYTES) throw new IOException("Photos More " + (MAX_BYTES >> 20) + " MB - Reduce Size");
                    md.update(buf, 0, n); out.write(buf, 0, n);
                }
            }
            String[] type = sniff(head, headN);
            if (type == null) throw new IOException("File is not like a photo (JPEG, P/75, WebP, ***IC))");
            Stored s = new Stored();
            s.sha256 = hex(md.digest()); s.mime = type[0]; s.size = size;
            if (validate!=null) validate.check(tmp);
            s.path=install(tmp,dir,s.sha256+"."+type[1],s.sha256,s.mime);
            return s;
        } finally {
            if (tmp.exists() && !tmp.delete()) tmp.deleteOnExit();
        }
    }

    /**
     * {sha256, mime} of an evidence file that can go into a full copy; otherwise an IOException naming why not —
     * missing, too large, unreadable, not an image, or bytes that no longer match the hash in its name (QA-L03).
     */
    static String[] check(File f) throws IOException {
        if (!f.isFile()) throw new IOException("file not on device");
        if (f.length() > MAX_BYTES) throw new IOException("greater than " + (MAX_BYTES >> 20) + " MB");
        MessageDigest md = sha();
        byte[] head = new byte[16], buf = new byte[65536]; int headN = 0;
        try (InputStream in = new java.io.FileInputStream(f)) {
            for (int n; (n = in.read(buf)) > 0; ) {
                if (headN < head.length) { int k = Math.min(n, head.length - headN); System.arraycopy(buf, 0, head, headN, k); headN += k; }
                md.update(buf, 0, n);
            }
        } catch (IOException e) { throw new IOException("doesn't read: " + e.getMessage()); }
        String[] type = sniff(head, headN);
        if (type == null) throw new IOException("damaged: not image");
        String sha = hex(md.digest()), stem = f.getName().replaceFirst("\\..*$", "");
        if (stem.matches("[0-9a-f]{64}") && !stem.equals(sha)) throw new IOException("damaged: the contents do not match the reference amount");
        return new String[]{sha, type[0]};
    }

    /** Never claim a pre-existing, unreadable file as evidence or overwrite it during repair. */
    static synchronized String install(File tmp,File dir,String name,String digest,String mime) throws IOException {
        if (!safeName(name)) throw new IOException("The Unacceptable Name of the Photo");
        String stem=name.split("\\.",2)[0];
        if (stem.matches("[0-9a-f]{64}") && !stem.equals(digest))
            throw new IOException("Photo name not in line with reference amount");
        String suffix="."+extension(mime);
        for (int i=0;i<64;i++) {
            String candidate=i==0 ? name : digest+(i==1?"":".recovered-"+(i-1))+suffix;
            if (i==1 && candidate.equals(name)) continue;
            File file=new File(dir,candidate);
            if (!file.exists()) {
                try { java.nio.file.Files.move(tmp.toPath(),file.toPath()); }
                catch (java.nio.file.FileAlreadyExistsException occupied) { /* Check the winning file. */ }
            }
            if (matches(file,digest)) return file.getAbsolutePath();
            if (!tmp.exists()) throw new IOException("Could not check the saved photo");
        }
        throw new IOException("Could not choose a free name for the photo");
    }

    private static boolean matches(File file,String digest) {
        try { return digest.equals(check(file)[0]); }
        catch (IOException unreadable) { return false; }
    }

    // A missing reference keeps its original basename for the journal and the next export.
    // The marker directory is never created and cannot be a valid attachment destination.
    static boolean unavailable(String path) {
        File parent=new File(path).getParentFile();
        return parent!=null && ".missing".equals(parent.getName());
    }

    static String localReference(String recorded,File dir,boolean portable) {
        File original=new File(recorded);
        String name=original.getName();
        if (!safeName(name)) throw new IllegalArgumentException("Unacceptable photo name in copy");
        File local=new File(dir,name);
        String prefix=name.split("\\.",2)[0];
        if (prefix.matches("[0-9a-f]{64}")) {
            if (!local.exists() || matches(local,prefix)) return local.getAbsolutePath();
        } else if (!portable && local.equals(original) && local.isFile()) {
            // An automatic snapshot taken on this device can still refer to its own legacy photo.
            return local.getAbsolutePath();
        }
        return new File(new File(dir,".missing"),name).getAbsolutePath();
    }

    /** How a journal row's photo stands on this device: "" none, "отсутствует" when the file is not here (QA-L06), else "да". */
    static String state(String path) { return path == null || path.isEmpty() ? "" : new File(path).isFile() ? "yes" : "missing"; }

    /** A name produced by {@link #store} or an older «inspection-…jpg»; never a path (backup restore safety). */
    static boolean safeName(String name) { return name != null && name.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,120}") && !name.contains(".."); }

    static MessageDigest sha() {
        try { return MessageDigest.getInstance("SHA-256"); } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder(b.length * 2);
        for (byte x : b) s.append(String.format(Locale.ROOT, "%02x", x));
        return s.toString();
    }
}
