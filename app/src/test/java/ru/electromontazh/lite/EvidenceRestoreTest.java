package ru.electromontazh.lite;

import android.content.Context;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipInputStream;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class) @Config(sdk=34)
public class EvidenceRestoreTest {
    private static final byte[] IMAGE={(byte)255,(byte)216,(byte)255,(byte)224,0,16};
    private Context context;
    private Path src,dst;
    private Db db,to;
    private long cabinet;

    @Before public void setup() throws Exception {
        context=RuntimeEnvironment.getApplication();
        src=Files.createTempDirectory(context.getCacheDir().toPath(),"source");
        dst=Files.createTempDirectory(context.getCacheDir().toPath(),"target");
        db=new Db(context,null);
        to=new Db(context,"restored-photos.db");
        cabinet=db.createGenericCabinet("Стенд","14",Catalog.TYPE_CUSTOM,"");
    }
    @After public void close() { db.close(); to.close(); }

    private static ByteArrayInputStream stream(byte[] data) { return new ByteArrayInputStream(data); }
    private static byte[] zip(Db from,Path pictures) throws Exception {
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        from.writeBackup(out,pictures.toFile());
        return out.toByteArray();
    }
    private String restored() { return Db.s(to.notes(cabinet,"X1").get(0),"photo"); }
    private static byte[] other() { byte[] b=IMAGE.clone(); b[5]=20; return b; }

    @Test public void anIncompleteBackupCannotPickAnUnrelatedPhotoWithTheSameLegacyName() throws Exception {
        String name="inspection-3-17000.jpg";
        db.addNote(cabinet,"X1",src.resolve(name).toString());
        Files.write(dst.resolve(name),other());
        byte[] backup=zip(db,src);
        List<String> missing=to.restoreZip(stream(backup),dst.toFile());
        assertEquals(java.util.Collections.singletonList(name),missing);
        assertEquals("missing",Photos.state(restored()));
        assertArrayEquals(other(),Files.readAllBytes(dst.resolve(name)));
        byte[] again=zip(to,dst);
        try (ZipInputStream in=new ZipInputStream(stream(again))) {
            JSONObject data=new JSONObject(Db.zipRows(in));
            assertEquals(0,data.getJSONArray("photo_files").length());
            assertEquals(name,data.getJSONArray("photo_missing").getJSONObject(0).getString("name"));
        }
        assertEquals(missing,to.restoreZip(stream(again),dst.toFile()));
        assertEquals("missing",Photos.state(restored()));
    }

    @Test public void omittedHashNamedPhotoMayOnlyBeRelinkedAfterVerification() throws Exception {
        Photos.Stored p=Photos.store(stream(IMAGE),dst.toFile());
        String name=new File(p.path).getName();
        db.addNote(cabinet,"X1",src.resolve(name).toString());
        byte[] backup=zip(db,src);
        assertTrue(to.restoreZip(stream(backup),dst.toFile()).isEmpty());
        assertEquals(p.path,restored());
        Files.write(dst.resolve(name),other());
        assertEquals(1,to.restoreZip(stream(backup),dst.toFile()).size());
        assertEquals("missing",Photos.state(restored()));
        assertArrayEquals(other(),Files.readAllBytes(dst.resolve(name)));
    }

    @Test public void aCorruptLocalFileCannotBlockRecoveryOrBeOverwritten() throws Exception {
        Photos.Stored p=Photos.store(stream(IMAGE),src.toFile());
        String name=new File(p.path).getName();
        db.addNote(cabinet,"X1",p.path);
        byte[] backup=zip(db,src);
        Path broken=Files.write(dst.resolve(name),new byte[0]);
        assertTrue(to.restoreZip(stream(backup),dst.toFile()).isEmpty());
        String first=restored();
        assertNotEquals(broken.toString(),first);
        assertArrayEquals(IMAGE,Files.readAllBytes(new File(first).toPath()));
        assertEquals(p.sha256,Photos.check(new File(first))[0]);
        assertTrue(to.restoreZip(stream(backup),dst.toFile()).isEmpty());
        assertEquals(first,restored());
        assertEquals(0,Files.size(broken));
        assertEquals(2,dst.toFile().list().length);
    }

    @Test public void importingAgainDoesNotReuseCorruptHashTarget() throws Exception {
        Photos.Stored p=Photos.store(stream(IMAGE),src.toFile());
        Path wrong=Files.write(new File(p.path).toPath(),other());
        Photos.Stored fixed=Photos.store(stream(IMAGE),src.toFile());
        assertNotEquals(p.path,fixed.path);
        assertArrayEquals(other(),Files.readAllBytes(wrong));
        assertArrayEquals(IMAGE,Files.readAllBytes(new File(fixed.path).toPath()));
        assertEquals(fixed.path,Photos.store(stream(IMAGE),src.toFile()).path);
        assertEquals(2,src.toFile().list().length);
    }
}
