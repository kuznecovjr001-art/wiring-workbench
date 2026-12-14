"""Regression tests for the public packaging boundary. Run with python3 tools/test_public_assets.py."""
import io
import json
from pathlib import Path
import shutil
import struct
import tempfile
import unittest
import zipfile

import build_portable
import check_public_assets as guard


class PublicAssetsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.assets = guard.check_sources()

    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.folder = Path(temp.name)

    def fake_apk(self, files):
        stream = io.BytesIO()
        with zipfile.ZipFile(stream, "w") as archive:
            for name, data in files.items():
                archive.writestr(name, data)
        stream.seek(0)
        return stream

    def test_refuses_stale_connector_even_if_the_generator_no_longer_writes_it(self):
        source = self.folder / "assets"
        shutil.copytree(guard.ASSETS, source)
        stale = source / "3d/udx/spare.glb"
        stale.parent.mkdir(parents=True, exist_ok=True)
        stale.write_bytes(b"not for release")
        with self.assertRaisesRegex(ValueError, "Source assets"):
            guard.check_sources(source)

    def test_rejects_an_unused_mesh_with_all_five_visible_panels_unchanged(self):
        with zipfile.ZipFile(io.BytesIO(self.assets["assets/" + guard.FRAME])) as package:
            data = package.read("cabinet.glb")
        guard.check_glb(data)
        length = struct.unpack_from("<I", data, 12)[0]
        scene = json.loads(data[20:20 + length])
        scene["meshes"].append(scene["meshes"][0])
        modified = json.dumps(scene).encode()
        modified += b" " * (-len(modified) % 4)
        rest = data[20 + length:]
        head = struct.pack("<4sIIII", b"glTF", 2, 20 + len(modified) + len(rest), len(modified), 0x4E4F534A)
        with self.assertRaisesRegex(ValueError, "unused geometry"):
            guard.check_glb(head + modified + rest)

    def test_rejects_unknown_raw_assets_archives_and_path_aliases(self):
        guard.check_apk(self.fake_apk(self.assets), self.assets)
        for name in ("assets/notes.txt", "assets/3d/udx/unused.glb", "res/raw/other.dat",
                     "res/raw-en/other.dat", "spare.zip", "../spare", "ASSETS/LICENSE"):
            with self.subTest(name=name), self.assertRaises(ValueError):
                guard.check_apk(self.fake_apk({**self.assets, name: b"extra"}), self.assets)

    def test_rejects_missing_or_changed_apk_entries(self):
        files = self.assets.copy()
        del files["assets/" + guard.TYPE]
        with self.assertRaisesRegex(ValueError, "missing or unexpected"):
            guard.check_apk(self.fake_apk(files), self.assets)
        files["assets/" + guard.TYPE] = self.assets["assets/" + guard.TYPE] + b"hidden"
        with self.assertRaisesRegex(ValueError, "Changed APK content"):
            guard.check_apk(self.fake_apk(files), self.assets)

    def test_html_must_be_the_exact_public_fixture(self):
        html = self.folder / "sample.html"
        html.write_bytes(build_portable.build(guard.ASSETS / guard.SAMPLE, "Pump panel, revision A").encode())
        guard.check_html(html)
        html.write_bytes(html.read_bytes() + b"<!--extra data-->")
        with self.assertRaisesRegex(ValueError, "exact offline sample"):
            guard.check_html(html)


if __name__ == "__main__":
    unittest.main()
