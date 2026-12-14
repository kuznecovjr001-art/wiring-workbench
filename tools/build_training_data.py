#!/usr/bin/env python3
"""Build the fictional training cabinet, diagrams, and original GLB models."""
import argparse
import csv
import hashlib
import io
import json
import math
from pathlib import Path
import struct
import zipfile


TYPE = "TRAIN-D1"
CONNECTOR = "UD.X071"
TOOL = "tools/build_training_data.py"
DEMO_NOTE = "Fictional training equipment. Use the data to explore the app."
ZONES = {"panel": "Mounting panel", "door": "Door controls", "roof": "Top connector"}
# Designator, assembly zone, display name, model designation, centre X/Y in metres, width, height.
DEVICES = [
    ("Q1", "panel", "Circuit breaker", "TR-Q1", -.147, .544, .074, .089),
    ("PS1", "panel", "24 V power supply", "TR-PS1", -.031, .544, .102, .093),
    ("K1", "panel", "Control relay", "TR-K1", .089, .544, .062, .083),
    ("F1", "panel", "Fuse holder", "TR-F1", .159, .544, .037, .081),
    ("X1", "panel", "Signal terminal strip", "TR-X1", -.086, .316, .195, .061),
    ("PE1", "panel", "Bonding bar", "TR-PE1", .134, .316, .083, .039),
    ("S1", "door", "Start pushbutton", "TR-S1", .452, .551, .038, .038),
    ("S2", "door", "Stop pushbutton", "TR-S2", .534, .551, .038, .038),
    ("H1", "door", "Status indicator", "TR-H1", .616, .551, .035, .035),
    (CONNECTOR, "roof", "Four-contact connector", "TR-X071", .124, .741, .122, .06),
]
GROUPS = [
    ("STRUCTURE", "Enclosure"), ("PANEL", "Mounting panel"), ("DOOR", "Door controls"),
    ("UDX_TOP", "Top connector"), ("HARNESS", "Cable routing"),
]
PALETTE = {
    "steel": (.44, .54, .62), "light": (.72, .79, .84), "zinc": (.48, .55, .58),
    "black": (.035, .052, .07), "white": (.83, .86, .86), "blue": (.068, .27, .47),
    "teal": (.025, .48, .42), "red": (.68, .065, .053), "amber": (.84, .43, .06),
    "copper": (.58, .34, .075), "duct": (.15, .20, .24), "green": (.14, .47, .24),
}


def json_bytes(data):
    return (json.dumps(data, ensure_ascii=False, indent=2) + "\n").encode()


def csv_bytes(headers, rows, delimiter=";"):
    output = io.StringIO(newline="")
    writer = csv.writer(output, delimiter=delimiter, lineterminator="\n")
    writer.writerow(headers.split(";"))
    writer.writerows(rows)
    return output.getvalue().encode()


def digest(data):
    return hashlib.sha256(data).hexdigest()


def manifest_entries(files, key="name"):
    return [{key: name, "bytes": len(data), "sha256": digest(data)} for name, data in sorted(files.items())]


def archive(files):
    output = io.BytesIO()
    with zipfile.ZipFile(output, "w") as zipped:
        for name, data in sorted(files.items()):
            entry = zipfile.ZipInfo(name, (2026, 12, 14, 0, 0, 0))
            entry.create_system = 3
            entry.external_attr = 0o100644 << 16
            zipped.writestr(entry, data)
    return output.getvalue()


class Model:
    def __init__(self):
        self.nodes = []
        self.labels = []

    def shape(self, name, group, center, size, material, *, mesh="box", target="", designator="", angle=0):
        label = f"N{len(self.nodes) + 1:03}"
        n = {"name": label, "mesh": (list(PALETTE).index(material) * 2) + (mesh == "cylinder"),
             "translation": center, "scale": size}
        if angle:
            n["rotation"] = [0, math.sin(angle / 2), 0, math.cos(angle / 2)]
        self.nodes.append(n)
        self.labels.append({"node": label, "path": f"{TYPE}/{group}/{label}", "edgeId": label[1:],
                            "productId": designator or label, "name": name, "group": group,
                            "select": target or label, "designation": designator,
                            "designationStatus": "NAME_MATCH" if designator else "",
                            "inScene": True, "reason": "", "poseRisk": []})
        return label

    def glb(self):
        # Shared meshes with face normals keep repeat parts small.
        faces = [
            ((0, 0, 1), [(-.5, -.5, .5), (.5, -.5, .5), (.5, .5, .5), (-.5, .5, .5)]),
            ((0, 0, -1), [(.5, -.5, -.5), (-.5, -.5, -.5), (-.5, .5, -.5), (.5, .5, -.5)]),
            ((1, 0, 0), [(.5, -.5, .5), (.5, -.5, -.5), (.5, .5, -.5), (.5, .5, .5)]),
            ((-1, 0, 0), [(-.5, -.5, -.5), (-.5, -.5, .5), (-.5, .5, .5), (-.5, .5, -.5)]),
            ((0, 1, 0), [(-.5, .5, .5), (.5, .5, .5), (.5, .5, -.5), (-.5, .5, -.5)]),
            ((0, -1, 0), [(-.5, -.5, -.5), (.5, -.5, -.5), (.5, -.5, .5), (-.5, -.5, .5)]),
        ]
        box = [(normal, corner) for normal, corners in faces for i in (0, 1, 2, 0, 2, 3) for corner in [corners[i]]]
        cylinder = []
        for i in range(24):
            a, b = [2 * math.pi * j / 24 for j in (i, i + 1)]
            na, nb = (round(math.cos(a), 8) or 0, round(math.sin(a), 8) or 0, 0), (round(math.cos(b), 8) or 0, round(math.sin(b), 8) or 0, 0)
            af, ab = (na[0] / 2, na[1] / 2, .5), (na[0] / 2, na[1] / 2, -.5)
            bf, bb = (nb[0] / 2, nb[1] / 2, .5), (nb[0] / 2, nb[1] / 2, -.5)
            cylinder.extend([(na, ab), (nb, bb), (nb, bf), (na, ab), (nb, bf), (na, af)])
            cylinder.extend(((0, 0, 1), p) for p in ((0, 0, .5), af, bf))
            cylinder.extend(((0, 0, -1), p) for p in ((0, 0, -.5), bb, ab))
        binary = bytearray()
        accessors, views = [], []

        def vectors(order, kind):
            values = [entry[order] for entry in kind]
            start = len(binary)
            for value in values:
                binary.extend(struct.pack("<3f", *value))
            views.append({"buffer": 0, "byteOffset": start, "byteLength": len(binary) - start, "target": 34962})
            accessors.append({"bufferView": len(views) - 1, "componentType": 5126, "count": len(values),
                              "type": "VEC3", "min": list(map(min, zip(*values))), "max": list(map(max, zip(*values)))})
            return len(accessors) - 1

        attributes = [{"POSITION": vectors(1, shape), "NORMAL": vectors(0, shape)} for shape in (box, cylinder)]
        materials = [{"name": name, "pbrMetallicRoughness": {"baseColorFactor": [*color, 1.0],
                     "metallicFactor": .13 if name in ("steel", "zinc", "copper") else 0,
                     "roughnessFactor": .58}} for name, color in PALETTE.items()]
        meshes = [{"primitives": [{"attributes": a, "material": mat}]} for mat in range(len(PALETTE)) for a in attributes]
        data = {"asset": {"version": "2.0", "generator": TOOL}, "scene": 0,
                "scenes": [{"nodes": list(range(len(self.nodes)))}], "nodes": self.nodes,
                "meshes": meshes, "materials": materials, "accessors": accessors, "bufferViews": views,
                "buffers": [{"byteLength": len(binary)}]}
        payload = json.dumps(data, separators=(",", ":")).encode()
        payload += b" " * (-len(payload) % 4)
        return (struct.pack("<4sIIII", b"glTF", 2, 28 + len(payload) + len(binary), len(payload), 0x4E4F534A)
                + payload + struct.pack("<II", len(binary), 0x004E4942) + binary)


def cabinet_model():
    m = Model()
    for name, center, size, material in [
        ("Back shell", (0, .37, -.12), (.55, .70, .028), "steel"),
        ("Left side", (-.275, .37, -.016), (.023, .70, .22), "steel"),
        ("Right side", (.275, .37, -.016), (.023, .70, .22), "steel"),
        ("Top cap", (0, .721, -.014), (.57, .025, .25), "steel"),
        ("Base", (0, .019, -.014), (.57, .028, .25), "steel"),
        ("Open door", (.519, .37, .165), (.47, .664, .019), "steel"),
        ("Door return flange", (.754, .37, .143), (.016, .664, .037), "light"),
        ("Door nameplate", (.52, .634, .18), (.205, .031, .005), "black"),
        ("Door handle", (.707, .362, .197), (.022, .103, .024), "black"),
        ("Door window", (.528, .365, .179), (.251, .179, .006), "duct"),
        ("Door window insert", (.528, .365, .184), (.217, .145, .005), "blue"),
    ]:
        m.shape(name, "STRUCTURE", center, size, material)
    m.shape("Mounting plate", "PANEL", (0, .374, -.089), (.485, .624, .015), "light")
    for x in (-.234, .234):
        for y in (.08, .67):
            m.shape("Panel fixing", "PANEL", (x, y, -.075), (.013, .013, .011), "zinc", mesh="cylinder")
    for y in (.544, .316):
        m.shape("DIN rail", "PANEL", (0, y, -.063), (.448, .028, .015), "zinc")
    for y in (.438, .192):
        origin = m.shape("Slotted wiring duct", "HARNESS", (0, y, -.042), (.446, .038, .042), "duct")
        for i in range(30):
            m.shape("Duct slot", "HARNESS", (-.212 + .0146 * i, y, -.019), (.004, .028, .004), "black", target=origin)
    for code, zone, name, _, x, y, w, h in DEVICES:
        group = {"panel": "PANEL", "door": "DOOR", "roof": "UDX_TOP"}[zone]
        z = {"panel": -.009, "door": .193, "roof": .005}[zone]
        color = {"Q1": "white", "PS1": "blue", "K1": "duct", "F1": "white", "PE1": "green",
                 "X1": "zinc", "S1": "teal", "S2": "red", "H1": "amber"}.get(code, "black")
        body = m.shape(f"{code} | {name}", group, (x, y, z), (w, h, .065 if zone == "panel" else .042),
                       color, mesh="cylinder" if zone == "door" else "box", designator=code)
        if zone == "panel":
            m.shape("Faceplate", group, (x, y + .003, z + .035), (w * .79, h * .53, .007),
                    "teal" if code == "PS1" else "black", target=body)
            for stripe in range(5 if code == "X1" else 3):
                px = x + w * (stripe - (2 if code == "X1" else 1)) / (6 if code == "X1" else 4)
                for side in (-1, 1):
                    m.shape("Terminal", group, (px, y + side * h * .35, z + .036),
                            (.008, .008, .008), "copper", mesh="cylinder", target=body)
        if zone == "door":
            m.shape("Button bezel", group, (x, y, z - .008), (w * 1.24, h * 1.24, .012),
                    "black", mesh="cylinder", target=body)
    g = m.glb()
    scene = json_bytes({"schema": f"{TYPE}-cabinet-scene-v1", "glb": "cabinet.glb", "glbBytes": len(g),
                        "glbSha256": digest(g), "units": "m", "upAxis": "+Y", "frontAxis": "+Z",
                        "originOffsetMm": [0, 0, 0],
                        "groups": [{"id": key, "label": title, "defaultVisible": True} for key, title in GROUPS],
                        "nodes": m.labels})
    files = {"cabinet.glb": g, "cabinet.scene.json": scene}
    index = {"schema": f"{TYPE}-cabinet-3d-package-v1", "cabinetType": TYPE, "version": "training-1",
             "status": "TEST_PREVIEW", "applies_to": {"type_code": TYPE, "variant_code": ""},
             "builder": {"script": TOOL}, "files": manifest_entries(files)}
    return {**files, "cabinet3d.json": json_bytes(index)}, json_bytes(index)


def connector_model():
    m = Model()
    h = m.shape("Shell", "housing", (0, 0, 0), (.126, .083, .035), "steel")
    i = m.shape("Insulating insert", "inserts", (0, 0, .023), (.091, .059, .019), "black")
    pins, slots = [], []
    for slot, x, y in (("a", -.025, .014), ("b", .025, .014), ("c", -.025, -.014), ("d", .025, -.014)):
        name = m.shape(f"Contact {slot}", "contacts", (x, y, .037), (.011, .011, .025), "copper", mesh="cylinder")
        pins.append(name)
        slots.append({"node": name, "pos": "3", "group": "contacts", "slot": slot, "placement": "slot_from_pin_letters"})
    g = m.glb()
    meta = {"schema": f"{TYPE}-udx-model-manifest-v1", "connector": CONNECTOR, "glb": f"{CONNECTOR}.glb",
            "glbSha256": digest(g), "glbBytes": len(g), "completeness": "exact",
            "layoutStatus": "synthetic", "evidence": DEMO_NOTE, "housing": "Training connector shell",
            "summary": "Four signal contacts, a1 through d1.", "contactAxis": "+Z",
            "components": [{"pos": str(p), "bomCode": code, "designation": code, "unit": "pcs",
                            "geometryStatus": "exact", "quantity": qty, "sceneNodes": qty}
                           for p, code, qty in [(1, "TR-X071-H", 1), (2, "TR-X071-I", 1), (3, "TR-X071-P", 4)]],
            "nodes": [{"node": h, "pos": "1", "group": "housing"},
                      {"node": i, "pos": "2", "group": "inserts", "slot": "abcd", "placement": "slot_from_pin_letters"}, *slots]}
    return {f"{CONNECTOR}.glb": g, f"{CONNECTOR}.manifest.json": json_bytes(meta)}


def training_tables():
    parts, marks, places = [], [], []
    for stage, (zone, title) in enumerate(ZONES.items(), 1):
        marks.append((zone.upper(), title, "assembly", stage, title, "Training assembly", "panel",
                      "", "", title, "", zone))
    positions = dict.fromkeys(ZONES, 0)
    for code, zone, name, designation, x, y, w, h in DEVICES:
        stage = list(ZONES).index(zone) + 1
        assembly = ZONES[zone]
        positions[zone] += 1
        pos = str(positions[zone])
        parts.append((assembly, "", pos, designation, name, "device", "pcs", 1,
                      "no", "", "ok", f"TRAIN-BOM:{stage}.{pos}", "", ""))
        marks.append((code, f"{code} | {name}", "install", stage, "", "", "connector" if code == CONNECTOR else "device",
                      f"P|{assembly.upper()}|{pos}|{designation}", zone.upper(), name, code, zone))
        if zone == "door":
            px, py = (x - .285) / .47, (.702 - y) / .664
        elif zone == "roof":
            px, py = .71, .47
        else:
            px, py = (x + .2425) / .485, (.686 - y) / .624
        places.append((code, zone, round(px, 4), round(py, 4), name, round(min(w / .485, .85), 4),
                       round(min(h / .624, .85), 4), ""))
    for pos, part, designation, qty in [(1, "Connector shell", "TR-X071-H", 1),
                                       (2, "Insulating insert", "TR-X071-I", 1),
                                       (3, "Signal contact", "TR-X071-P", 4)]:
        parts.append((CONNECTOR, "Top connector", pos, designation, part, "part", "pcs", qty,
                      "no", "", "ok", f"TRAIN-BOM:X071.{pos}", "", ""))
    hops = [
        ("W101", "Q1", "2", "PS1", "L", 340, "Power"),
        ("W102", "Q1", "4", "PS1", "N", 345, "Power"),
        ("W103", "PS1", "+", "F1", "1", 275, "Control"),
        ("W104", "F1", "2", "X1", "1", 370, "Control"),
        ("W105", "X1", "1", "S1", "13", 525, "Control"),
        ("W106", "S1", "14", "K1", "A1", 530, "Control"),
        ("W107", "S2", "21", "K1", "A2", 548, "Control"),
        ("W108", "K1", "14", "H1", "+", 536, "Control"),
        ("W109", "X1", "2", CONNECTOR, "a1", 442, "Signal"),
        ("W110", "X1", "3", CONNECTOR, "b1", 459, "Signal"),
        ("W111", "X1", "4", CONNECTOR, "c1", 481, "Signal"),
        ("W112", "X1", "5", CONNECTOR, "d1", 492, "Signal"),
        ("PE1", "PE1", "1", "PS1", "PE", 295, "PE"),
    ]
    zones = {code: ZONES[zone] for code, zone, *_ in DEVICES}
    wires = [("H1" if usage != "Signal" else "H2", core, core, zones[start], start, pin_a, "ferrule",
              zones[end], end, pin_b, "crimp" if end == CONNECTOR else "ferrule", "1.0" if usage in ("Power", "PE") else "0.5",
              "PE" if usage == "PE" else "normal", "ok", f"TRAIN-WIRING:{number}", "", f"{length / 1000:.3f}", 4, 5, "4 5")
             for number, (core, start, pin_a, end, pin_b, length, usage) in enumerate(hops, 1)]
    passport = [(1, "TR-Q1", "Circuit breaker", "pcs", 1, "no", "Q1", "", "TRAIN-BOM:1.1"),
                (2, "TR-PS1", "24 V power supply", "pcs", 1, "yes", "PS1", "", "TRAIN-BOM:1.2"),
                (3, "TR-X071", "Four-contact connector", "pcs", 1, "yes", CONNECTOR, "", "TRAIN-BOM:3.1")]
    return {
        "parts.csv": csv_bytes("assembly;parent;position;designation;name;type;unit;required;passport;note;verify;source_ref;stage;object", parts),
        "wires.csv": csv_bytes("harness;cable;core;from_place;from_device;from_pin;termination_from;to_place;to_device;to_pin;termination_to;section;kind;verify;source_ref;note;length;stage_a;stage_b;sleeve_stages", wires),
        "passport.csv": csv_bytes("no;designation;name;unit;qty;serial;positions;verify;source_ref", passport),
        "objects.csv": csv_bytes("code;title;kind;stage;node;note;card;part;parent;name;model;zone", marks),
        "model/step_places.csv": csv_bytes("device;panel;x;y;step_product;w;h;check", places, ","),
    }


def type_package(cabinet_files):
    applies = {"type_code": TYPE, "variant_code": ""}
    stages = [
        ("Mounting panel", "Place the devices on the mounting panel.", ["PANEL"], ""),
        ("Door controls", "Place the controls and indicator on the training door.", ["DOOR"], ""),
        ("Top connector", "Review the shell, insulating insert and contacts.", ["ROOF"], ""),
        ("End A and sleeves", "Select and mark sleeves. Check the first end of each conductor.", [], "End A and sleeves"),
        ("End B and inspection", "Check the second end and record the inspection.", [], "End B and inspection"),
    ]
    route = {"format": "electromontazh-route", "schema": 2, "type": TYPE, "note": DEMO_NOTE, "default_stage": 4,
             "stages": [{"n": n, "title": title, "view": view, "cards": cards, "queue": queue,
                         "norms": [], "warn_unmarked": []} for n, (title, view, cards, queue) in enumerate(stages, 1)]}
    model = {"format": "electromontazh-model", "schema": 1, "applies_to": applies,
             "models": [f"{TYPE}-cabinet-3d-package-v1", f"{TYPE}-udx-3d-package-v1"],
             "tree": {"assembly_until": 3, "unit_marks": {"PANEL": "010", "DOOR": "020", "ROOF": "030"},
                      "groups": [{"group": key, "label": title, "order": n}
                                 for n, (key, title) in enumerate(GROUPS)],
                      "stages": [{"group": group, "stage": stage} for stage, group in [(1, "PANEL"), (2, "DOOR"), (3, "UDX_TOP")]]},
             "zones": [{"key": key, "title": title} for key, title in ZONES.items()],
             "assembly_zones": {title: key for key, title in ZONES.items()},
             "panels": [{"key": key, "title": title, "hint": "Training layout",
                         "mm": [x, 0, width, height]} for (key, title), (x, width, height)
                        in zip(ZONES.items(), [(0, 485, 624), (523, 470, 664), (1030, 195, 96)])],
             "step_places": "model/step_places.csv", "object_nodes": "model/object_nodes.csv"}
    scene = json.loads(cabinet_files["cabinet.scene.json"])
    links = csv_bytes("object;node", [(item["designation"], item["node"]) for item in scene["nodes"] if item["designation"]])
    operations = [{"no": f"{n * 5:03}", "title": title, "kind": "Training operation", "stages": [n], "m": [f"T{n:02}"],
                   "page": "print" if n == 4 else "passport" if n == 5 else "", "note": view}
                  for n, (title, view, _, _) in enumerate(stages, 1)]
    process = {"steps": [{"n": n, "title": title, "operations": [{"id": f"T{n:02}", "name": title,
                           "checkpoints": [{"id": f"C{n}", "name": view}]}]}
                         for n, (title, view, _, _) in enumerate(stages, 1)]}
    files = {**training_tables(), "route.json": json_bytes(route), "model/model.json": json_bytes(model),
             "model/object_nodes.csv": links, "qa/tp.json": json_bytes({"status": "Training", "operations": operations}),
             "qa/route_card.json": json_bytes(process)}
    index = {"format": "electromontazh-cabinet-package", "schema": 1,
             "type": {"code": TYPE, "designation": TYPE, "name": "Training Control Cabinet"},
             "revision": {"code": "r1", "title": "Training revision", "date": "2026-12-14", "note": DEMO_NOTE},
             "synthetic": True, "wires_format": "csv",
             "sources": [{"name": "wires.csv", "sha256": digest(files["wires.csv"]), "bytes": len(files["wires.csv"]),
                          "revision": "r1", "date": "2026-12-14", "note": DEMO_NOTE}],
             "assets": {"model": "model/model.json", "tp": "qa/tp.json", "route_card": "qa/route_card.json"},
             "files": manifest_entries(files, "path")}
    return archive({**files, "type.json": json_bytes(index)})


def outputs():
    cabinet, bundled = cabinet_model()
    return {
        "catalog/catalog.json": json_bytes({"format": "electromontazh-catalog", "types": []}),
        f"types/{TYPE}_r1.cabinet.zip": type_package(cabinet),
        "3d/cabinet/cabinet3d.zip": archive(cabinet),
        "3d/cabinet/bundled.json": bundled,
        **{f"3d/udx/{name}": data for name, data in connector_model().items()},
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="Verify committed assets against the generator")
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[1] / "app/src/main/assets"
    mismatches = []
    for name, data in outputs().items():
        path = root / name
        if args.check:
            if not path.is_file() or path.read_bytes() != data:
                mismatches.append(name)
        else:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(data)
    if mismatches:
        raise SystemExit("Training assets differ: " + ", ".join(mismatches))


if __name__ == "__main__":
    main()
