package ru.electromontazh.lite;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import static ru.electromontazh.lite.CabinetModelRepository.*;

/** The installer and the viewer must agree about exactly which bytes describe each cabinet. */
final class CabinetAssets {
    private CabinetAssets() {}

    static void checkHeader(File file) throws IOException {
        byte[] head=new byte[12];
        try (DataInputStream in=new DataInputStream(new FileInputStream(file))) { in.readFully(head); }
        ByteBuffer b=ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
        if (b.getInt()!=0x46546C67 || b.getInt()!=2 || b.getInt()!=file.length())
            throw new IOException("110.GLB is the wrong file title or size gl04/");
    }

    private static void listed(JSONArray files,String name,long size,String sha) throws JSONException,IOException {
        for (int i=0;i<files.length();i++) {
            JSONObject ref=files.getJSONObject(i);
            if (name.equals(ref.getString("name")) && size==ref.getLong("bytes")
                    && sha.equals(ref.getString("sha256"))) return;
        }
        throw new IOException("File damaged " + name);
    }

    static CabinetSceneManifest scene(byte[] metadata,byte[] scene) throws IOException,JSONException {
        JSONObject p=new JSONObject(new String(metadata,StandardCharsets.UTF_8));
        JSONArray files=p.getJSONArray("files");
        if (!STATUS.equals(p.optString("status")) || files.length()!=2)
            throw new IOException("The package has changed its composition or status");
        listed(files,SCENE,scene.length,UdxModelRepository.sha256(scene));
        CabinetSceneManifest m=CabinetSceneManifest.parse(new String(scene,StandardCharsets.UTF_8));
        m.checkType(p);
        if (!GLB.equals(m.glb)) throw new IOException("The name of the model file does not match the package");
        listed(files,GLB,m.glbBytes,m.glbSha256);
        return m;
    }

    /** Hash the mapped file directly. No second 100 MB copy in the Java heap. */
    static ByteBuffer open(File file,CabinetSceneManifest model) throws UdxModelRepository.Missing {
        if (!file.isFile()) throw new UdxModelRepository.Missing("No cabinet model file -- import the package again.");
        try (RandomAccessFile r=new RandomAccessFile(file,"r"); FileChannel ch=r.getChannel()) {
            if (ch.size()>=12 && ch.size()==model.glbBytes && ch.size()<=MAX_GLB) {
                ByteBuffer data=ch.map(FileChannel.MapMode.READ_ONLY,0,model.glbBytes);
                MessageDigest digest=UdxModelRepository.sha256();
                digest.update(data.asReadOnlyBuffer());
                if (UdxModelRepository.hex(digest.digest()).equals(model.glbSha256)) return data;
            }
            throw new UdxModelRepository.Missing("The cabinet model file is damaged or not matched with the description. Import the package again.");
        } catch (IOException e) {
            throw new UdxModelRepository.Missing("Could not read the model of the cabinet. Check the package.");
        }
    }

    /** Only the activity still asking for this cabinet can consume the result. */
    static final class Load {
        final String key;
        ByteBuffer data;
        UdxModelRepository.Missing failure;

        Load(MainActivity a,CabinetSceneManifest m,String key) {
            this.key=key;
            final File file=new File(packageDir(a),GLB);
            new Thread(() -> {
                try { data=open(file,m); }
                catch (UdxModelRepository.Missing e) { failure=e; }
                catch (RuntimeException|OutOfMemoryError unavailable) {
                    failure=new UdxModelRepository.Missing("Could not check the model. Close other applications and repeat.");
                }
                a.runOnUiThread(() -> {
                    if (a.cabinetLoad==this && !a.isDestroyed() && !a.isFinishing()) {
                        ready=true;
                        a.render();
                        if (CabinetScreen.PAGE.equals(a.page)) CabinetScreen.revealSelection(a);
                    }
                });
            },"cabinet3d-check").start();
        }

        // The worker publishes both fields in a UI callback. Never take bytes before that callback.
        boolean ready;
    }

    static ByteBuffer forViewer(MainActivity a,CabinetSceneManifest m,String key) throws UdxModelRepository.Missing {
        if (a.cabinetLoad==null || !key.equals(a.cabinetLoad.key)) a.cabinetLoad=new Load(a,m,key);
        Load request=a.cabinetLoad;
        if (!request.ready) return null;
        a.cabinetLoad=null;
        if (request.failure!=null) throw request.failure;
        return request.data;
    }

    static boolean supports3d(android.content.Context c) {
        android.app.ActivityManager am=c.getSystemService(android.app.ActivityManager.class);
        android.content.pm.ConfigurationInfo info=am==null ? null : am.getDeviceConfigurationInfo();
        return info!=null && info.reqGlEsVersion>=0x30000;
    }
}
