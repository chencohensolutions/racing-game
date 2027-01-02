"""Draws pictures of the karts with Blender, to check a model or a movement without a phone.

    python tools/models/preview_karts.py assets/models out.png [--karts 0 1] [--view back|front|side|chase] [--frames frames.bin --out-dir dir]

Without --frames the karts stand still, next to each other. With it, each frame of the file moves the bones: see
PuppetPreview in the shared tests, which writes such a file from a real race.
"""
import argparse
import json
import math
import os
import struct
import sys

import bpy
import numpy as np
from mathutils import Matrix, Vector

parser = argparse.ArgumentParser()
parser.add_argument("models")
parser.add_argument("out")
parser.add_argument("--karts", nargs="*", type=int, default=[0])
parser.add_argument("--view", default="back")
parser.add_argument("--frames")
parser.add_argument("--every", type=int, default=1)
parser.add_argument("--first", type=int, default=0)
parser.add_argument("--last", type=int, default=10 ** 9)
parser.add_argument("--width", type=int, default=960)
parser.add_argument("--samples", type=int, default=24)
parser.add_argument("--zoom", type=float, default=1.)
args = parser.parse_args(sys.argv[1:])

SIZES = {5120: 1, 5121: 1, 5122: 2, 5123: 2, 5125: 4, 5126: 4}
KINDS = {5121: np.uint8, 5123: np.uint16, 5125: np.uint32, 5126: np.float32}
WIDTHS = {"SCALAR": 1, "VEC2": 2, "VEC3": 3, "VEC4": 4}


def read_glb(path):
    data = open(path, "rb").read()
    length = struct.unpack_from("<I", data, 12)[0]
    document = json.loads(data[20:20 + length])
    blob = data[20 + length + 8:]

    def accessor(i):
        a = document["accessors"][i]
        view = document["bufferViews"][a["bufferView"]]
        width = WIDTHS[a["type"]]
        out = np.frombuffer(blob, KINDS[a["componentType"]], a["count"] * width, view.get("byteOffset", 0)).reshape(-1, width)
        return out.astype(np.float64) / np.iinfo(out.dtype).max if a.get("normalized") else out
    primitive = document["meshes"][0]["primitives"][0]
    parts = {name: accessor(i) for name, i in primitive["attributes"].items()}
    parts["index"] = accessor(primitive["indices"]).reshape(-1, 3)
    return parts


def to_blender(points):
    """From the game's directions back to Blender's."""
    return np.stack([points[:, 0], -points[:, 2], points[:, 1]], 1)


def material():
    m = bpy.data.materials.new("kart")
    m.use_nodes = True
    nodes, links = m.node_tree.nodes, m.node_tree.links
    shader = next(n for n in nodes if n.type == "BSDF_PRINCIPLED")
    for name, socket in (("Color", "Base Color"), ("rough", "Roughness"), ("metal", "Metallic")):
        node = nodes.new("ShaderNodeAttribute")
        node.attribute_name = name
        links.new(node.outputs["Color" if name == "Color" else "Fac"], shader.inputs[socket])
    return m


def flat(colour, rough=.8):
    m = bpy.data.materials.new("flat")
    m.use_nodes = True
    shader = next(n for n in m.node_tree.nodes if n.type == "BSDF_PRINCIPLED")
    shader.inputs["Base Color"].default_value = (*colour, 1)
    shader.inputs["Roughness"].default_value = rough
    return m


class Kart:
    def __init__(self, path, look):
        self.parts = read_glb(path)
        count = len(self.parts["POSITION"])
        mesh = bpy.data.meshes.new("kart")
        mesh.from_pydata(to_blender(self.parts["POSITION"]).tolist(), [], self.parts["index"].tolist())
        for polygon in mesh.polygons:
            polygon.use_smooth = True
        colour = mesh.color_attributes.new("Color", "FLOAT_COLOR", "POINT")
        rgba = np.concatenate([self.parts["COLOR_0"][:, :3], np.ones((count, 1))], 1)
        colour.data.foreach_set("color", rgba.ravel())
        for name, values in (("rough", self.parts["COLOR_0"][:, 3]), ("metal", self.parts["TEXCOORD_0"][:, 0])):
            mesh.attributes.new(name, "FLOAT", "POINT").data.foreach_set("value", np.asarray(values, np.float32))
        mesh.materials.append(look)
        self.mesh = mesh
        self.object = bpy.data.objects.new("kart", mesh)
        bpy.context.scene.collection.objects.link(self.object)
        self.rest = np.concatenate([self.parts["POSITION"], np.ones((count, 1))], 1)

    def pose(self, root, bones):
        """[root] and [bones] are 4x4 matrices in the game's directions, stored column by column as the game does."""
        bones = bones.reshape(-1, 4, 4).transpose(0, 2, 1)
        root = root.reshape(4, 4).T
        joints, weights = self.parts["JOINTS_0"].astype(int), self.parts["WEIGHTS_0"]
        moved = np.zeros((len(self.rest), 4))
        for k in range(4):
            moved += weights[:, k, None] * np.einsum("nij,nj->ni", bones[joints[:, k]], self.rest)
        moved = moved @ root.T
        self.mesh.vertices.foreach_set("co", to_blender(moved[:, :3]).astype(np.float32).ravel())
        self.mesh.update()


bpy.ops.wm.read_factory_settings(use_empty=True)
scene = bpy.context.scene
look = material()
karts = [Kart(f"{args.models}/kart_{n}.glb", look) for n in args.karts]

road_file = f"{args.frames}.road" if args.frames else ""
road_middle = None
if road_file and os.path.exists(road_file):
    # The real road of the race: four points across for every sample, grass - road - road - grass.
    raw = np.fromfile(road_file, np.float32)
    rows = int(raw[0])
    points = to_blender(raw[1:].reshape(rows * 4, 3))
    road_middle = (points[1::4] + points[2::4]) / 2
    for first, colour in ((0, (.13, .42, .1)), (1, (.16, .15, .22)), (2, (.13, .42, .1))):
        faces = [(r * 4 + first, r * 4 + first + 1, ((r + 1) % rows) * 4 + first + 1, ((r + 1) % rows) * 4 + first) for r in range(rows)]
        mesh = bpy.data.meshes.new("road")
        mesh.from_pydata([tuple(p) for p in points], [], faces)
        ground = bpy.data.objects.new("road", mesh)
        ground.data.materials.append(flat(colour))
        scene.collection.objects.link(ground)
else:
    bpy.ops.mesh.primitive_plane_add(size=400)
    bpy.context.object.data.materials.append(flat((.16, .15, .22)))
world = bpy.data.worlds.new("sky")
world.use_nodes = True
background = next(n for n in world.node_tree.nodes if n.type == "BACKGROUND")
background.inputs[0].default_value = (.35, .6, 1, 1)
background.inputs[1].default_value = 1.0
scene.world = world
sun = bpy.data.objects.new("sun", bpy.data.lights.new("sun", "SUN"))
sun.data.energy = 3.4
sun.data.angle = .08
sun.rotation_euler = (.8, -.35, .5)
scene.collection.objects.link(sun)
camera = bpy.data.objects.new("camera", bpy.data.cameras.new("camera"))
scene.collection.objects.link(camera)
scene.camera = camera
scene.render.engine = "CYCLES"
scene.cycles.samples = args.samples
scene.cycles.use_denoising = True
scene.cycles.max_bounces = 3
scene.view_settings.view_transform = "Standard"
scene.render.resolution_x = args.width
scene.render.resolution_y = args.width * 9 // 16

# Where the camera stands, seen from a kart that faces -Y, and the point it looks at.
VIEWS = {
    "back": ((2.6, 5.2, 3.0), (0, 0, .8)),
    "front": ((-2.6, -5.0, 2.2), (0, 0, .9)),
    "side": ((6.0, .3, 1.3), (0, 0, .8)),
    "chase": ((0, 10.5, 5.2), (0, -5, 1.3)),
    "low": ((2.2, 3.6, .7), (0, .4, .6)),
    "face": ((-1.2, -4.2, 1.5), (0, -.6, 1.1)),
    "top": ((.01, .6, 8.5), (0, 0, .5)),
}


def look_from(eye, target, middle=(0, 0, 0), yaw=0.):
    c, s = math.cos(yaw), math.sin(yaw)

    def turned(v):
        return Vector((middle[0] + c * v[0] - s * v[1], middle[1] + s * v[0] + c * v[1], middle[2] + v[2]))
    eye = turned((eye[0] / args.zoom, eye[1] / args.zoom, eye[2] / args.zoom + (1 - 1 / args.zoom) * target[2]))
    camera.location = eye
    camera.rotation_euler = (turned(target) - eye).to_track_quat("-Z", "Y").to_euler()


def render(path):
    scene.render.filepath = path
    bpy.ops.render.render(write_still=True)


def road_under(place):
    """Height of the road below a kart, so that the camera stays down when the kart jumps."""
    if road_middle is None:
        return 0.
    near = np.argmin(((road_middle - place) ** 2).sum(1))
    return float(road_middle[near, 2])


if not args.frames:
    for n, kart in enumerate(karts):
        kart.object.location = ((n - (len(karts) - 1) / 2) * 3.2, 0, 0)
    eye, target = VIEWS[args.view]
    spread = 1 + .45 * (len(karts) - 1)
    look_from((eye[0] * spread, eye[1] * spread, eye[2] * (1 + .2 * (len(karts) - 1))), target)
    render(args.out)
else:
    # The file: a count of karts, a count of bones, then for each frame and each kart a root matrix and all bones.
    raw = np.fromfile(args.frames, np.float32)
    kart_count, bone_count = int(raw[0]), int(raw[1])
    frames = raw[2:].reshape(-1, kart_count, bone_count + 1, 16)
    eye, target = VIEWS[args.view]
    # The camera hangs on the first kart like a chase camera: it turns and climbs with it, a little late, also in a loop.
    turn = None
    for f in range(args.first, min(len(frames), args.last)):
        root = frames[f, 0, 0].reshape(4, 4).T
        left, up, ahead = (Vector(to_blender(root[None, :3, k])[0]) for k in range(3))
        now = Matrix((left, -ahead, up)).transposed().to_quaternion()
        turn = now if turn is None else turn.slerp(now, .12)
        if (f - args.first) % args.every:
            continue
        for n, kart in enumerate(karts):
            kart.pose(frames[f, n, 0], frames[f, n, 1:])
        middle = Vector(to_blender(root[None, :3, 3])[0])
        at = Vector((eye[0] / args.zoom, eye[1] / args.zoom, eye[2] / args.zoom + (1 - 1 / args.zoom) * target[2]))
        camera.location = middle + turn @ at
        # Keep the sky above, as the kart's own up is.
        look = (turn @ (Vector(target) - at)).normalized()
        side = look.cross(turn @ Vector((0, 0, 1))).normalized()
        camera.rotation_euler = Matrix((side, side.cross(look), -look)).transposed().to_euler()
        render(f"{args.out}/{f:04d}.png")
