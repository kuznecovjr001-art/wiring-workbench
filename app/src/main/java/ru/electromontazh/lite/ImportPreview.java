package ru.electromontazh.lite;

import java.util.Map;

/** The confirmed diff and the exact cabinet and rows used to calculate it. */
final class ImportPreview {
    final String file;
    final boolean legacy;
    final long cabinet;
    final String uuid;
    final Map<String, Map<String, String>> before;
    final ImportModel.Plan plan;

    ImportPreview(Db db, long cabinet, long node, int request, String file, String text, boolean legacy) {
        this.cabinet = cabinet;
        this.file = file;
        this.legacy = legacy;
        uuid = Db.s(db.one("cabinets", cabinet), "instance_uuid");
        if (uuid.isEmpty()) throw new IllegalStateException("The cabinet is not found.");
        String type = request == MainActivity.REQ_PARTS ? ImportModel.PARTS
                : request == MainActivity.REQ_WIRES ? ImportModel.WIRES : ImportModel.PASSPORT;
        before = db.existing(cabinet, type);
        ImportModel.Parsed parsed = request == MainActivity.REQ_PARTS
                ? ImportModel.parseParts(text, node < 0 ? "" : Db.s(db.one("assemblies", node), "name"))
                : request == MainActivity.REQ_WIRES ? ImportModel.parseWires(text, before) : ImportModel.parsePassport(text);
        plan = parsed.ok() ? ImportModel.plan(parsed, before) : new ImportModel.Plan(parsed);
    }
}
