package ru.electromontazh.lite;

import android.content.ContentValues;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.util.List;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "en")
public class TrainingCabinetTest {
    private ActivityController<MainActivity> controller;
    private MainActivity activity;

    @Before public void openApp() {
        controller = Robolectric.buildActivity(MainActivity.class).setup();
        activity = controller.get();
    }

    @After public void closeApp() {
        controller.close();
    }

    private long createCabinet() throws Exception {
        TypePackage.Pkg pack;
        try (var stream = activity.getAssets().open("types/TRAIN-D1_r1.cabinet.zip")) {
            pack = TypePackage.read(stream.readAllBytes(), "TRAIN-D1_r1.cabinet.zip");
        }
        assertTrue(pack.errors.toString(), pack.errors.isEmpty());
        assertTrue(pack.synthetic);
        Catalog.Type type = Catalog.type(activity, "TRAIN-D1");
        assertNotNull("Training Control Cabinet is offered on the home screen", type);
        long cabinet = Catalog.instantiate(activity.db, activity, type, type.defaultRevision(), "Training Cabinet", "DEMO-01");
        activity.resetForCabinet(cabinet);
        return cabinet;
    }

    @Test public void opensEnglishCabinetAndWiringViews() throws Exception {
        assertTrue(screen().contains("Cabinets"));
        assertTrue(screen().contains("New cabinet"));
        HomeScreen.addCabinet(activity);
        var dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull(dialog);
        List<String> options = new ArrayList<>();
        collectText(dialog.getWindow().getDecorView(), options);
        assertTrue(options.toString(), options.stream().anyMatch(text -> text.contains("Training Control Cabinet (training data)")));
        assertTrue(options.toString(), options.stream().anyMatch(text -> text.contains("connections: 13")));
        dialog.dismiss();
        long cabinet = createCabinet();
        activity.page = "desk";
        activity.render();
        assertTrue(screen().contains("Training Cabinet"));
        assertTrue(screen().contains("Assembly"));
        assertTrue(screen().contains("Wiring"));
        assertTrue(screen().contains("3D model"));
        assertTrue(screen().contains("Labeling"));
        WiresScreen.openDevice(activity, "UD.X071");
        assertTrue(screen().contains("UD.X071"));
        assertTrue(screen().contains("W109"));
        assertEquals(13, activity.db.wires(cabinet).size());
        assertFalse("The English views should contain no Russian text",
                screen().matches("(?s).*[А-Яа-яЁё].*"));
    }

    @Test public void exercisesModelsContactRoutesAndPrintPreparation() throws Exception {
        long cabinet = createCabinet();
        CabinetProfile route = CabinetProfile.of(activity, activity.db, cabinet);
        assertEquals(5, route.stages.size());
        ContentValues wire = activity.db.wires(cabinet).stream()
                .filter(row -> "W109".equals(Db.s(row, "core"))).findFirst().orElseThrow();
        assertEquals("UD.X071", Db.s(wire, "to_point"));
        assertEquals("a1", Db.s(wire, "to_pin"));
        assertEquals(3, route.stageOf(wire, true));
        assertEquals(4, route.stageOf(wire, false));

        assertTrue(CabinetModelRepository.available(activity));
        CabinetModelRepository.installBundled(activity);
        CabinetSceneManifest scene = CabinetModelRepository.scene(activity);
        var model = CabinetModelRepository.glb(activity, scene);
        assertEquals((byte) 'g', model.get(0));
        assertEquals(5, scene.nodes.size());
        assertTrue(scene.nodes.values().stream().allMatch(node -> "STRUCTURE".equals(node.group) && node.designation.isEmpty()));
        assertTrue(Equipment.build(activity.db, cabinet).zoneOf.containsKey("UD.X071"));
        assertNotNull(TypeModel.of(activity.db, cabinet).stepPlaces().get("UD.X071"));
        assertNull(UdxModelRepository.manifest(activity, "UD.X071"));
        assertNull(UdxModelRepository.packageVersion(activity));
        List<ContentValues> connectorParts = activity.db.allParts(cabinet).stream()
                .filter(row -> Db.s(row, "designation").startsWith("TR-X071-")).toList();
        assertEquals(3, connectorParts.size());
        assertThrows(UdxModelRepository.Missing.class,
                () -> UdxModelRepository.printRender(activity, "UD.X071", "iso", connectorParts));
        Docs.Request request = new Docs.Request();
        request.context = activity;
        Docs.Doc document = new Docs.Doc();
        assertTrue(Docs.renders(request, document, "UD.X071", connectorParts, "iso").isEmpty());
        assertTrue("Optional connector views must not block printing", document.warnings.isEmpty());
        assertTrue(document.blocks.isEmpty());

        assertTrue(Printing.hasEnd(wire, Printing.SIDE_B));
        String label = Printing.labelText(wire, Printing.SIDE_B, Printing.T_ADDRESS);
        assertTrue(label, label.contains("UD.X071"));
        assertTrue(label, label.contains("a1"));
    }

    @Test public void eachPanelIsSearchableAndMovesOutwardWithoutHidingOtherPanels() throws Exception {
        createCabinet();
        CabinetModelRepository.installBundled(activity);
        CabinetSceneManifest scene = CabinetModelRepository.scene(activity);
        CabinetTree tree = CabinetScreen.tree(activity, scene);
        assertEquals(5, tree.roots.size());
        assertEquals(1, tree.find("left side", 10).size());
        assertEquals(5, tree.unstaged().size());
        var buffer = CabinetModelRepository.glb(activity, scene).duplicate().order(java.nio.ByteOrder.LITTLE_ENDIAN);
        buffer.position(12);
        byte[] chunk = new byte[buffer.getInt()];
        buffer.position(20);
        buffer.get(chunk);
        JSONObject gltf = new JSONObject(new String(chunk, StandardCharsets.UTF_8));
        JSONArray nodes = gltf.getJSONArray("nodes");
        var bounds = new LinkedHashMap<String, float[]>();
        for (int n = 0; n < nodes.length(); n++) {
            JSONObject panel = nodes.getJSONObject(n);
            float[] b = new float[6];
            for (int i = 0; i < 3; i++) {
                double center = panel.getJSONArray("translation").getDouble(i);
                double half = panel.getJSONArray("scale").getDouble(i) / 2;
                b[i] = (float) (center - half);
                b[i + 3] = (float) (center + half);
            }
            bounds.put(panel.getString("name"), b);
        }
        assertTrue(ExplodePlan.flatShell(scene));
        ExplodePlan plan = ExplodePlan.build(scene, bounds::get);
        assertTrue(plan.hidden.isEmpty());
        assertEquals(5, plan.moves.size());
        for (var move : plan.moves) {
            assertArrayEquals(new float[3], ExplodePlan.offsetAt(move, 0), 1e-6f);
            float[] step = ExplodePlan.offsetAt(move, 1);
            String face = scene.nodes.get(move.node).name;
            switch (face) {
                case "Back shell" -> assertTrue(step[2] < 0);
                case "Left side" -> assertTrue(step[0] < 0);
                case "Right side" -> assertTrue(step[0] > 0);
                case "Top cap" -> assertTrue(step[1] > 0);
                case "Base" -> assertTrue(step[1] < 0);
                default -> fail("Unexpected panel " + face);
            }
            assertEquals(0.5f, move.progress(0.5f), 1e-6f);
        }
    }

    @Test public void explicitConnectorImportAndRemovalDoNotChangeWiringOrTheFrame() throws Exception {
        long cabinet = createCabinet();
        CabinetModelRepository.installBundled(activity);
        CabinetSceneManifest frame = CabinetModelRepository.scene(activity);
        // Reuse the public box as a transport fixture. No connector geometry is stored in this test or the APK.
        var data = CabinetModelRepository.glb(activity, frame).duplicate();
        data.rewind();
        byte[] box = new byte[data.remaining()];
        data.get(box);
        String code = "UD.X071";
        var files = new LinkedHashMap<String, byte[]>();
        files.put(code + ".glb", box);
        JSONObject manifest = new JSONObject().put("schema", "TRAIN-D1-udx-model-manifest-v1")
                .put("connector", code).put("glb", code + ".glb").put("glbSha256", UdxModelRepository.sha256(box))
                .put("glbBytes", box.length).put("completeness", "schematic").put("layoutStatus", "transport-test")
                .put("components", new JSONArray()).put("nodes", new JSONArray());
        files.put(code + ".manifest.json", manifest.toString().getBytes(StandardCharsets.UTF_8));
        JSONArray index = new JSONArray();
        for (var entry : files.entrySet()) {
            index.put(new JSONObject().put("name", entry.getKey()).put("bytes", entry.getValue().length)
                    .put("sha256", UdxModelRepository.sha256(entry.getValue())));
        }
        JSONObject meta = new JSONObject().put("schema", "TRAIN-D1-udx-3d-package-v1")
                .put("cabinetType", "TRAIN-D1").put("version", "transport-test").put("files", index);
        files.put("udx3d.json", meta.toString().getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (var entry : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        assertNull(UdxModelRepository.manifest(activity, code));
        UdxModelRepository.importPackage(activity, new ByteArrayInputStream(bytes.toByteArray()));
        assertEquals("transport-test", UdxModelRepository.packageVersion(activity));
        assertNotNull(UdxModelRepository.manifest(activity, code));
        assertArrayEquals(box, UdxModelRepository.raw(activity, code + ".glb"));
        assertNull(UdxModelRepository.manifest(activity, "UD.X072"));
        UdxModelRepository.removePackage(activity);
        assertNull(UdxModelRepository.manifest(activity, code));
        assertEquals(frame.glbSha256, CabinetModelRepository.scene(activity).glbSha256);
        assertEquals(13, activity.db.wires(cabinet).size());
    }

    @Test public void recordsProgressNotesAndBacksUpTheCabinet() throws Exception {
        long cabinet = createCabinet();
        ContentValues wire = activity.db.wires(cabinet).get(0);
        long id = Db.id(wire);
        activity.db.markWire(cabinet, id, "done_a", true);
        assertTrue(Db.state(activity.db.one("wires", id)).doneA);
        wire = activity.db.one("wires", id);
        assertTrue(FieldRecords.saveWire(activity.db, cabinet, wire, "0.432", "Training observation"));
        assertEquals("Training observation", Db.s(activity.db.one("wires", id), "field_note"));
        assertEquals(3, activity.db.passport(cabinet).size());
        assertFalse("A partially assembled cabinet needs acceptance checks", Acceptance.reasons(activity.db, activity, cabinet).isEmpty());

        JSONObject report = new JSONObject(MasterReport.json(activity, activity.db, cabinet));
        assertEquals("TRAIN-D1", report.getJSONObject("cabinet").getString("type_code"));
        assertTrue(report.getJSONObject("progress").getInt("done") > 0);
        String backup = activity.db.backupJson();
        assertTrue(backup.contains("TRAIN-D1"));
        assertTrue(backup.contains("Training observation"));
    }

    private String screen() {
        List<String> labels = new ArrayList<>();
        collectText(activity.getWindow().getDecorView(), labels);
        return String.join("\n", labels);
    }

    private static void collectText(View view, List<String> labels) {
        if (view instanceof TextView text) labels.add(text.getText().toString());
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) collectText(group.getChildAt(i), labels);
        }
    }
}
