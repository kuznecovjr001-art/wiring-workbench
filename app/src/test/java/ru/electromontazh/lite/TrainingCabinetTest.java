package ru.electromontazh.lite;

import android.content.ContentValues;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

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

import java.util.ArrayList;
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
        UdxModelManifest connector = UdxModelRepository.manifest(activity, "UD.X071");
        assertNotNull(connector);
        assertEquals(4, connector.nodesOf("3").size());
        assertEquals((byte) 'g', UdxModelRepository.glb(activity, connector).get(0));
        List<ContentValues> connectorParts = activity.db.allParts(cabinet).stream()
                .filter(row -> Db.s(row, "designation").startsWith("TR-X071-")).toList();
        var render = UdxModelRepository.printRender(activity, "UD.X071", "iso", connectorParts);
        assertEquals(900, render.width);
        assertEquals(connector.glbSha256, render.glbSha256);
        assertEquals((byte) 0xff, render.jpeg[0]);

        assertTrue(Printing.hasEnd(wire, Printing.SIDE_B));
        String label = Printing.labelText(wire, Printing.SIDE_B, Printing.T_ADDRESS);
        assertTrue(label, label.contains("UD.X071"));
        assertTrue(label, label.contains("a1"));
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
