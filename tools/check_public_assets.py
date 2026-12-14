#!/usr/bin/env python3
"""Fail closed on unreviewed demo assets in source, the public APK, or the offline sample.

This checks the distribution's data boundary, not the legitimacy of arbitrary code or user imports.
Review any intentional public fixture change before updating its SHA-256 here.
"""
import argparse
import hashlib
import io
import json
from pathlib import Path
import struct
import zipfile

import build_portable
import build_training_data


ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "app/src/main/assets"
SAMPLE = "examples/pump-panel-rev-a.csv"
FRAME = "3d/cabinet/cabinet3d.zip"
TYPE = "types/TRAIN-D1_r1.cabinet.zip"
# Pin the entire archives, not just the visible nodes. This includes all extra ZIP data,
# copies of the manifest, node names, GLB padding and the synthetic wiring records.
REVIEWED = {
    FRAME: "8abd2ff51e5d7c6efd64c40b9efdfc39aa3692b067ce7f69ba996d05b41e23f3",
    TYPE: "98a5ea8c61be68fc6ace630ffd9744b1f4c32f8d199df0c320570d565c66344a",
    SAMPLE: "8c66e161babe8751a6320df4a318a848f5db9c8f53a4c5e9845211cb8cf74dd2",
    "3d/cabinet/bundled.json": "16ef625f79fc3820fee55cf8a3cee8d96f99252c441f120f43ea592e2cdd8de8",
    "catalog/catalog.json": "bb9d8ee271b1cc4f6832acf391e77196f1dbbd29774d0720e82c0183bdaaaeba",
    "fonts/osifont-lgpl3fe.ttf": "f681b2419818198a8421b9db01602862367dbc3338c0e8e963fda73f545262b8",
    "licenses/GPL-3.0.txt": "3972dc9744f6499f0f9b2dbf76696f2ae7ad8af9b23dde66d6af86c9dfb36986",
    "licenses/LGPL-3.0.txt": "e3a994d82e644b03a792a930f574002658412f62407f5fee083f2555c5f23118",
    "licenses/OSIFont.txt": "58416dbb571e55f159d1ce56b98807d84c966ce5b830d505c36ae4a8ffd6fea1",
    "licenses/IBM-Plex-OFL.txt": "d741e57d5f865e294df801f96b7b5161a88b211df65887e4358d271c9fc5fb4f",
    "licenses/THIRD_PARTY.txt": "ec20055f7f17cdc479664447c60d237ea81f06612bc2b1df0c8b6f3a378172c3",
    "licenses/Tabler-Icons-MIT.txt": "b740a1d46122672da62833e97f7e7c8a13fa85cbc7445b584b297cc00dde93db",
}
RAW = {"res/raw/done.json": "ecbdc8475fa352afb26f727116ca43978098f9e1cf4db8cce2d13e6f26472af9"}
PANELS = ["Back shell", "Left side", "Right side", "Top cap", "Base"]
BOX_SHA = "152dda89ffbc39ef7d849f3d40abc1757c13b67e99fb2fa1c672e0e9824cb15b"


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def exact_names(actual, allowed, label):
    diff = set(actual) ^ set(allowed)
    require(not diff, f"{label}: missing or unexpected entries: {sorted(diff)}")


def check_glb(data):
    magic, version, total, length, kind = struct.unpack_from("<4sIIII", data)
    require((magic, version, total, kind) == (b"glTF", 2, len(data), 0x4E4F534A), "Invalid GLB header")
    gltf = json.loads(data[20:20 + length])
    size, kind = struct.unpack_from("<II", data, 20 + length)
    binary = data[28 + length:]
    require(kind == 0x004E4942 and size == len(binary) == 864 and sha(binary) == BOX_SHA,
            "Only the reviewed unit-box positions and normals may be embedded")
    exact_names(gltf, ("asset", "scene", "scenes", "nodes", "meshes", "materials",
                       "accessors", "bufferViews", "buffers"), "GLB sections")
    require(gltf["buffers"] == [{"byteLength": size}], "External or extra model buffer")
    require(gltf["scene"] == 0 and gltf["scenes"] == [{"nodes": list(range(5))}], "Unexpected scene")
    require(len(gltf["nodes"]) == 5 and all(n["mesh"] == 0 and set(n) == {"name", "mesh", "scale", "translation"}
                                             for n in gltf["nodes"]), "All panels must share one box")
    require(len(gltf["materials"]) == 1 and len(gltf["accessors"]) == len(gltf["bufferViews"]) == 2,
            "Unexpected model resources")
    require(gltf["meshes"] == [{"primitives": [{"attributes": {"POSITION": 0, "NORMAL": 1}, "material": 0}]}],
            "Unexpected or unused geometry")
    return [node["name"] for node in gltf["nodes"]]


def check_frame(data):
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        require(sorted(archive.namelist()) == ["cabinet.glb", "cabinet.scene.json", "cabinet3d.json"],
                "Unexpected file in enclosure archive")
        metadata = json.loads(archive.read("cabinet.scene.json"))
        nodes = metadata["nodes"]
        require([node["name"] for node in nodes] == PANELS, "Unexpected enclosure part")
        require(all(n["inScene"] and n["group"] == "STRUCTURE" and not n["designation"]
                    and n["path"] == "TRAIN-D1/" + n["node"] and n["select"] == n["node"] for n in nodes),
                "Only top-level, independently selectable structure panels are allowed")
        require(check_glb(archive.read("cabinet.glb")) == [n["node"] for n in nodes], "Scene and GLB disagree")


def checked_files(folder):
    files = {}
    require(folder.is_dir() and not folder.is_symlink(), "Invalid source asset folder")
    for path in folder.rglob("*"):
        require(not path.is_symlink(), "Links are not accepted in the public asset tree")
        if path.is_file():
            files[path.relative_to(folder).as_posix()] = path
    return files


def check_sources(folder=ASSETS):
    paths = checked_files(folder)
    exact_names(paths, set(REVIEWED) | {"LICENSE", "NOTICE"}, "Source assets")
    for name, digest in REVIEWED.items():
        require(sha(paths[name].read_bytes()) == digest, f"Unreviewed source asset: {name}")
    for name in ("NOTICE", "LICENSE"):
        require(paths[name].read_bytes() == (ROOT / name).read_bytes(), f"Incorrect {name}")
    for name, data in build_training_data.outputs().items():
        require(name in paths and paths[name].read_bytes() == data, f"Generated asset mismatch: {name}")
    check_frame(paths[FRAME].read_bytes())
    raw = {f"res/raw/{k}": v for k, v in checked_files(ROOT / "app/src/main/res/raw").items()}
    exact_names(raw, RAW, "Raw resources")
    for name, digest in RAW.items():
        require(sha(raw[name].read_bytes()) == digest, f"Unreviewed raw resource: {name}")
    return {**{f"assets/{k}": v.read_bytes() for k, v in paths.items()}, **{k: v.read_bytes() for k, v in raw.items()}}


def check_apk(path, expected):
    blocked = (".glb", ".gltf", ".step", ".stp", ".stl", ".iges", ".igs", ".obj", ".fbx", ".blend", ".dwg",
               ".dxf", ".csv", ".xlsx", ".xls", ".db", ".sqlite", ".sqlite3", ".pdf", ".zip", ".7z",
               ".rar", ".tar", ".gz", ".apk", ".jks", ".keystore", ".p12", ".pem", ".jpg", ".jpeg")
    seen, matched = set(), set()
    with zipfile.ZipFile(path) as apk:
        for entry in apk.infolist():
            name = entry.filename
            folded = name.casefold()
            require(folded not in seen and "\\" not in name and entry.orig_filename == name
                    and not set(name.rstrip("/").split("/")) & {"", ".", ".."}, "Duplicate or unsafe path in APK")
            seen.add(folded)
            if entry.is_dir():
                require(entry.file_size == 0, "Unexpected directory contents")
                continue
            if name in expected:
                data = expected[name]
                require(entry.file_size == len(data) and apk.read(entry) == data, f"Changed APK content: {name}")
                matched.add(name)
            else:
                require(not folded.startswith(("assets/", "res/raw/", "res/raw-")) and not folded.endswith(blocked),
                        f"Unexpected data in APK: {name}")
        exact_names(matched, expected, "APK assets")


def check_html(path):
    # Rebuild from the approved fixture, never from a dataset named in the submitted HTML.
    fixture = ASSETS / SAMPLE
    require(sha(fixture.read_bytes()) == REVIEWED[SAMPLE], "Unexpected browser sample")
    expected = build_portable.build(fixture, "Pump panel, revision A").encode("utf-8")
    require(path.read_bytes() == expected, "Publish only the exact offline sample built from the reviewed CSV")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path)
    parser.add_argument("--html", type=Path)
    args = parser.parse_args()
    try:
        assets = check_sources()
        print("Verified public source assets: one five-panel enclosure and synthetic tables.")
        if args.apk:
            check_apk(args.apk, assets)
            print("Verified APK assets and raw resources.")
        if args.html:
            check_html(args.html)
            print("Verified the exact portable HTML sample.")
    except (OSError, ValueError, KeyError, struct.error, zipfile.BadZipFile) as error:
        parser.error(str(error))


if __name__ == "__main__":
    main()
