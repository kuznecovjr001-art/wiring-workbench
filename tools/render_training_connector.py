"""Render the training connector from its bundled GLB in Blender 4.5 or later.

blender --background --factory-startup --python tools/render_training_connector.py
"""
from hashlib import sha256
import json
from pathlib import Path

import bpy
from mathutils import Vector


ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "app/src/main/assets/3d/udx"
CONNECTOR = "UD.X071"
MODEL = ASSETS / f"{CONNECTOR}.glb"
SIZE = 900


def aim(obj, point):
    obj.rotation_euler = (Vector(point) - obj.location).to_track_quat("-Z", "Y").to_euler()


def softbox(name, location, energy, size):
    light = bpy.data.lights.new(name, "AREA")
    light.energy, light.shape, light.size = energy, "DISK", size
    obj = bpy.data.objects.new(name, light)
    bpy.context.collection.objects.link(obj)
    obj.location = location
    aim(obj, (0, 0, 0))


def main():
    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.ops.import_scene.gltf(filepath=str(MODEL))
    scene = bpy.context.scene
    scene.render.engine = "CYCLES"
    scene.cycles.samples = 32
    scene.cycles.use_denoising = True
    scene.render.resolution_x = SIZE
    scene.render.resolution_y = SIZE
    scene.render.image_settings.file_format = "JPEG"
    scene.render.image_settings.quality = 92
    scene.world = bpy.data.worlds.new("Soft studio")
    scene.world.use_nodes = True
    scene.world.node_tree.nodes["Background"].inputs[0].default_value = (.78, .83, .91, 1)
    scene.world.node_tree.nodes["Background"].inputs[1].default_value = .64
    softbox("Key", (.16, -.24, .20), 8, .18)
    softbox("Fill", (-.19, -.19, .13), 4, .16)
    softbox("Rim", (.11, .13, .17), 7, .14)
    camera = bpy.data.objects.new("Camera", bpy.data.cameras.new("Orthographic"))
    bpy.context.collection.objects.link(camera)
    camera.data.type = "ORTHO"
    camera.data.ortho_scale = .164
    scene.camera = camera
    result = {"connector": CONNECTOR, "glbSha256": sha256(MODEL.read_bytes()).hexdigest(),
              "renderer": f"Blender {bpy.app.version_string}", "views": {}}
    for view, position in [("front", (0, -.5, 0)), ("iso", (.30, -.46, .23))]:
        camera.location = position
        aim(camera, (0, -.007, 0))
        file = ASSETS / f"{CONNECTOR}_print_{view}.jpg"
        scene.render.filepath = str(file)
        bpy.ops.render.render(write_still=True)
        result["views"][view] = {"file": file.name, "width": SIZE, "height": SIZE,
                                "sha256": sha256(file.read_bytes()).hexdigest()}
    (ASSETS / f"{CONNECTOR}.renders.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
