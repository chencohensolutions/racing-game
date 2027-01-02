"""Shapes with bones, for build_karts.py.

A kart is one mesh that bends. Every corner of it follows up to four bones, and the game moves the bones
(shared/src/commonMain/kotlin/racing/puppet). So a whole kart, with its driver, springs and eyelids, is drawn in one call.

Everything here is in Blender's directions: karts face -Y and Z is up. [write_glb] and [write_rig] turn that into the
game's directions: x to the left, y up, z ahead.
"""
import json
import math
import struct

import bpy
import numpy as np

HALF = math.pi / 2


class Shape:
    """Corners, their directions, triangles, and for every corner a colour, a finish and its bones."""

    def __init__(self, points, normals, triangles):
        self.p = np.asarray(points, np.float64).reshape(-1, 3)
        self.n = np.asarray(normals, np.float64).reshape(-1, 3)
        self.t = np.asarray(triangles, np.int64).reshape(-1, 3)
        count = len(self.p)
        self.colour = np.zeros((count, 3))
        self.rough = np.full(count, .4)
        self.metal = np.zeros(count)
        self.bones = {}

    def move(self, matrix):
        """Turns and moves the shape with a 4x4 matrix without scale."""
        matrix = np.asarray(matrix, np.float64)
        self.p = self.p @ matrix[:3, :3].T + matrix[:3, 3]
        self.n = self.n @ matrix[:3, :3].T
        return self

    def at(self, place):
        self.p = self.p + np.asarray(place, np.float64)
        return self

    def aim(self, start, end, along=2):
        """Puts the shape's own axis [along] (z by default) on the line from [start] to [end], its origin in the middle."""
        start, end = np.asarray(start, float), np.asarray(end, float)
        return self.move(frame((start + end) / 2, end - start, along))

    def paint(self, colour, finish, to):
        self.colour[:] = colour
        self.rough[:] = finish[0]
        self.metal[:] = finish[1]
        self.hang(to)
        return self

    def hang(self, to):
        """[to] is the name of a bone, or a function that gives a share of each bone for every corner."""
        self.bones = {to: np.ones(len(self.p))} if isinstance(to, str) else {k: np.asarray(v, float) for k, v in to(self.p).items()}
        return self


def frame(origin, direction, along=2):
    """A matrix that moves to [origin] and turns the axis [along] towards [direction]."""
    d = np.asarray(direction, float)
    d = d / np.linalg.norm(d)
    helper = np.array([1., 0, 0]) if abs(d[0]) < .9 else np.array([0., 1, 0])
    a = np.cross(helper, d)
    a /= np.linalg.norm(a)
    b = np.cross(d, a)
    m = np.eye(4)
    axes = {2: (a, b, d), 0: (d, a, b), 1: (b, d, a)}[along]
    for k in range(3):
        m[:3, k] = axes[k]
    m[:3, 3] = origin
    return m


def turn(axis, angle):
    """A matrix that turns around one of the axes x, y, z (0, 1, 2)."""
    c, s = math.cos(angle), math.sin(angle)
    m = np.eye(4)
    i, j = (axis + 1) % 3, (axis + 2) % 3
    m[i, i], m[i, j], m[j, i], m[j, j] = c, -s, s, c
    return m


def smooth(t):
    t = np.clip(t, 0, 1)
    return t * t * (3 - 2 * t)


# ---------------------------------------------------------------- shapes made by Blender, soft and rounded

def _grab():
    """Takes the newest Blender object as a shape and removes it from Blender."""
    obj = bpy.context.object
    bpy.ops.object.transform_apply(location=True, rotation=True, scale=True)
    for modifier in list(obj.modifiers):
        bpy.ops.object.modifier_apply(modifier=modifier.name)
    mesh = obj.data
    mesh.calc_loop_triangles()
    count = len(mesh.vertices)
    points = np.empty(count * 3, np.float32)
    mesh.vertices.foreach_get("co", points)
    normals = np.empty(count * 3, np.float32)
    mesh.vertex_normals.foreach_get("vector", normals)
    triangles = np.empty(len(mesh.loop_triangles) * 3, np.int32)
    mesh.loop_triangles.foreach_get("vertices", triangles)
    bpy.data.objects.remove(obj)
    bpy.data.meshes.remove(mesh)
    return Shape(points, normals, triangles)


def _bevel(width, steps):
    modifier = bpy.context.object.modifiers.new("bevel", "BEVEL")
    modifier.width = width
    modifier.segments = steps


def ball(size, detail=12):
    """A ball around the origin. [size] is one radius, or three."""
    bpy.ops.mesh.primitive_uv_sphere_add(segments=detail * 2, ring_count=detail)
    bpy.context.object.scale = size if hasattr(size, "__len__") else (size,) * 3
    return _grab()


def ring(big, small, around=28, across=10, scale=(1, 1, 1)):
    """A ring that lies flat around the z axis."""
    bpy.ops.mesh.primitive_torus_add(major_radius=big, minor_radius=small, major_segments=around, minor_segments=across)
    bpy.context.object.scale = scale
    return _grab()


def can(radius, height, bevel=.04, sides=16):
    """A cylinder along z with soft edges."""
    bpy.ops.mesh.primitive_cylinder_add(radius=radius, depth=height, vertices=sides)
    _bevel(min(bevel, radius * .9, height * .45), 2)
    return _grab()


def cone(bottom, top, height, sides=16, bevel=.04):
    bpy.ops.mesh.primitive_cone_add(radius1=bottom, radius2=top, depth=height, vertices=sides)
    _bevel(bevel, 2)
    return _grab()


def box(size, bevel=.15, steps=4):
    bpy.ops.mesh.primitive_cube_add(size=2)
    bpy.context.object.scale = size
    bpy.ops.object.transform_apply(location=False, rotation=False, scale=True)
    _bevel(bevel, steps)
    return _grab()


# ---------------------------------------------------------------- shapes worked out here

def tube(path, radius, sides=8, flat=1., up=(0, 0, 1)):
    """
    A hose along [path]. [radius] is one number or one for each point; 0 closes an end to a tip.
    [flat] below 1 makes a ribbon: that much of the radius is left across [up].
    """
    path = np.asarray(path, float)
    count = len(path)
    radius = np.full(count, radius, float) if np.isscalar(radius) else np.asarray(radius, float)
    tangent = np.gradient(path, axis=0)
    tangent /= np.linalg.norm(tangent, axis=1)[:, None]
    # Carry the side direction along the hose, so it never twists.
    side = np.cross(tangent[0], up)
    if np.linalg.norm(side) < 1e-6:
        side = np.cross(tangent[0], (1, 0, 0))
    sides_a, sides_b = [], []
    for k in range(count):
        side = side - tangent[k] * np.dot(side, tangent[k])
        side /= np.linalg.norm(side)
        sides_a.append(side)
        sides_b.append(np.cross(tangent[k], side))
    a, b = np.array(sides_a), np.array(sides_b)
    length = np.concatenate([[0], np.cumsum(np.linalg.norm(np.diff(path, axis=0), axis=1))])
    slope = np.gradient(radius, length)
    angle = np.arange(sides) * math.tau / sides
    cos, sin = np.cos(angle), np.sin(angle) * flat
    points = path[:, None, :] + radius[:, None, None] * (cos[None, :, None] * a[:, None, :] + sin[None, :, None] * b[:, None, :])
    out = cos[None, :, None] * a[:, None, :] * flat + np.sin(angle)[None, :, None] * b[:, None, :]
    out /= np.linalg.norm(out, axis=2)[:, :, None]
    normals = out - np.clip(slope, -8, 8)[:, None, None] * tangent[:, None, :]
    normals /= np.linalg.norm(normals, axis=2)[:, :, None]
    triangles = []
    for k in range(count - 1):
        for s in range(sides):
            p, q = k * sides + s, k * sides + (s + 1) % sides
            triangles += [(p, q, q + sides), (p, q + sides, p + sides)]
    shape = Shape(points.reshape(-1, 3), normals.reshape(-1, 3), triangles)
    # Flat ends, where the hose does not close to a tip.
    for k, way in ((0, -1), (count - 1, 1)):
        if radius[k] < 1e-6:
            continue
        first = k * sides
        middle = len(shape.p)
        shape.p = np.vstack([shape.p, path[k]])
        shape.n = np.vstack([shape.n, tangent[k] * way])
        for s in range(sides):
            p, q = first + s, first + (s + 1) % sides
            shape.t = np.vstack([shape.t, (middle, q, p) if way > 0 else (middle, p, q)])
        extra = len(shape.p) - len(shape.colour)
        shape.colour = np.vstack([shape.colour, np.zeros((extra, 3))])
        shape.rough = np.concatenate([shape.rough, np.full(extra, .4)])
        shape.metal = np.concatenate([shape.metal, np.zeros(extra)])
    return shape


def sausage(start, end, radius, sides=8, rounds=3):
    """A straight hose with round ends."""
    start, end = np.asarray(start, float), np.asarray(end, float)
    length = np.linalg.norm(end - start)
    way = (end - start) / length
    path, radii = [], []
    for k in range(rounds + 1):
        a = HALF * k / rounds
        path.append(start + way * radius * (1 - math.cos(a)))
        radii.append(radius * math.sin(a))
    for k in range(rounds, -1, -1):
        a = HALF * k / rounds
        path.append(end - way * radius * (1 - math.cos(a)))
        radii.append(radius * math.sin(a))
    return tube(path, radii, sides)


def bend(points, steps=6):
    """A soft line through [points], for [tube]."""
    points = np.asarray(points, float)
    if len(points) < 3:
        return points
    out = []
    padded = np.vstack([2 * points[0] - points[1], points, 2 * points[-1] - points[-2]])
    for k in range(1, len(padded) - 2):
        a, b, c, d = padded[k - 1], padded[k], padded[k + 1], padded[k + 2]
        for s in range(steps):
            t = s / steps
            out.append(.5 * ((2 * b) + (-a + c) * t + (2 * a - 5 * b + 4 * c - d) * t * t + (-a + 3 * b - 3 * c + d) * t ** 3))
    out.append(points[-1])
    return np.array(out)


def coil(start, end, radius, wire, turns, sides=5, steps=11):
    """A coil spring from [start] to [end], with a flat turn at each end."""
    start, end = np.asarray(start, float), np.asarray(end, float)
    m = frame(start, end - start)
    length = np.linalg.norm(end - start)
    count = int(turns * steps) + 1
    path = []
    for k in range(count):
        t = k / (count - 1)
        angle = t * turns * math.tau
        # The first and last half turn lie flat, as on a real spring.
        flat = .5 / turns
        rise = smooth((t - flat * .5) / (1 - flat)) if turns > 1 else t
        path.append(m[:3, 3] + m[:3, 0] * math.cos(angle) * radius + m[:3, 1] * math.sin(angle) * radius + m[:3, 2] * rise * length)
    return tube(path, wire, sides, up=m[:3, 2])


def lid(radius, reach, thick, rings=5, around=14):
    """
    An eyelid: a piece of a ball's skin around +z, down to the angle [reach] from the top. It has an inside too,
    because it is seen from below when it is open.
    """
    points, normals, triangles = [], [], []
    for layer, (r, way) in enumerate(((radius + thick, 1), (radius, -1))):
        base = len(points)
        for i in range(rings + 1):
            a = max(reach * i / rings, 1e-3)
            for j in range(around):
                b = math.tau * j / around
                n = np.array([math.sin(a) * math.cos(b), math.sin(a) * math.sin(b), math.cos(a)])
                points.append(n * r)
                normals.append(n * way)
        for i in range(rings):
            for j in range(around):
                p, q = base + i * around + j, base + i * around + (j + 1) % around
                quad = [(p, p + around, q + around), (p, q + around, q)]
                triangles += quad if way > 0 else [(c, b, a) for a, b, c in quad]
    # The edge between outside and inside.
    outer, inner = rings * around, (rings + 1) * around + rings * around
    for j in range(around):
        p, q = outer + j, outer + (j + 1) % around
        r, s = inner + j, inner + (j + 1) % around
        triangles += [(p, r, s), (p, s, q)]
    return Shape(points, normals, triangles)


# ---------------------------------------------------------------- shares of bones

def between(first, second, start, end, ease=False):
    """Follows [first] at [start], [second] at [end], and both in between. Either may be a bone or a function like this one."""
    start, end = np.asarray(start, float), np.asarray(end, float)
    way = end - start
    way = way / np.dot(way, way)

    def shares(points):
        t = np.clip((points - start) @ way, 0, 1)
        if ease:
            t = smooth(t)
        out = {}
        for part, share in ((first, 1 - t), (second, t)):
            inner = {part: np.ones(len(points))} if isinstance(part, str) else part(points)
            for bone, w in inner.items():
                out[bone] = out.get(bone, 0) + w * share
        return out
    return shares


def chain(bones, joints, overlap=.5):
    """
    For something long and bendy, such as a scarf: [joints] are the places where the bones turn, the first bone
    at the first joint. Each corner follows the bone of its own piece, and near a joint also the next one.
    """
    joints = np.asarray(joints, float)

    def shares(points):
        out = {bone: np.zeros(len(points)) for bone in bones}
        # How far along the chain each corner is, counted in bones.
        along = np.zeros(len(points))
        for k in range(len(bones)):
            a = joints[k]
            b = joints[k + 1] if k + 1 < len(joints) else 2 * joints[k] - joints[k - 1]
            way = b - a
            t = (points - a) @ way / np.dot(way, way)
            inside = (t >= 0) if k == len(bones) - 1 else (t >= 0) & (t < 1)
            along = np.where(inside, k + np.clip(t, 0, 1), along)
        for k, bone in enumerate(bones):
            # Fully its own in the middle of the piece, shared over [overlap] of a piece around each joint.
            lower = smooth((along - (k - overlap / 2)) / overlap) if k > 0 else np.ones(len(points))
            upper = 1 - smooth((along - (k + 1 - overlap / 2)) / overlap) if k < len(bones) - 1 else np.ones(len(points))
            out[bone] = np.clip(np.minimum(lower, upper), 0, 1)
        total = sum(out.values())
        return {bone: w / np.maximum(total, 1e-9) for bone, w in out.items()}
    return shares


# ---------------------------------------------------------------- files

def _game(points):
    """From Blender's directions to the game's: x stays, z is up and becomes y, and ahead (-y) becomes z."""
    points = np.asarray(points, float)
    return np.stack([points[..., 0], points[..., 2], -points[..., 1]], -1)


def join(shapes):
    offset = 0
    triangles = []
    for shape in shapes:
        triangles.append(shape.t + offset)
        offset += len(shape.p)
    whole = Shape(np.vstack([s.p for s in shapes]), np.vstack([s.n for s in shapes]), np.vstack(triangles))
    whole.colour = np.vstack([s.colour for s in shapes])
    whole.rough = np.concatenate([s.rough for s in shapes])
    whole.metal = np.concatenate([s.metal for s in shapes])
    names = sorted({name for s in shapes for name in s.bones})
    whole.bones = {name: np.concatenate([s.bones.get(name, np.zeros(len(s.p))) for s in shapes]) for name in names}
    return whole


def write_glb(path, shape, bone_names):
    """One mesh with a skin. The bones all rest at the origin, so the game gives each one a full matrix of its own."""
    count = len(shape.p)
    shares = np.zeros((count, len(bone_names)))
    for name, w in shape.bones.items():
        shares[:, bone_names.index(name)] = w
    assert (shares.sum(1) > .99).all(), "A corner without a bone"
    best = np.argsort(-shares, axis=1)[:, :4]
    weights = np.take_along_axis(shares, best, 1)
    weights /= weights.sum(1)[:, None]
    best = np.where(weights > 0, best, 0)

    # Shares as whole 255ths that add up to exactly 255.
    bytes_ = np.round(weights * 255).astype(np.int64)
    bytes_[:, 0] += 255 - bytes_.sum(1)
    normals = shape.n / np.maximum(np.linalg.norm(shape.n, axis=1), 1e-9)[:, None]
    colour = np.concatenate([np.clip(shape.colour, 0, 1), np.clip(shape.rough, 0, 1)[:, None]], 1)
    points = _game(shape.p).astype(np.float32)
    parts = [
        ("POSITION", points, 5126, "VEC3", False),
        ("NORMAL", _game(normals).astype(np.float32), 5126, "VEC3", False),
        # Red, green and blue, and how rough the surface is.
        ("COLOR_0", np.round(colour * 255).astype(np.uint8), 5121, "VEC4", True),
        # How much of a metal it is. The second number is free.
        ("TEXCOORD_0", np.round(np.stack([np.clip(shape.metal, 0, 1), np.zeros(count)], 1) * 65535).astype(np.uint16), 5123, "VEC2", True),
        ("JOINTS_0", best.astype(np.uint8), 5121, "VEC4", False),
        ("WEIGHTS_0", bytes_.astype(np.uint8), 5121, "VEC4", True),
    ]
    blob = bytearray()
    views, accessors, attributes = [], [], {}
    for name, data, kind, shape_name, normalized in parts:
        while len(blob) % 4:
            blob.append(0)
        views.append({"buffer": 0, "byteOffset": len(blob), "byteLength": data.nbytes, "target": 34962})
        accessor = {"bufferView": len(views) - 1, "componentType": kind, "count": count, "type": shape_name}
        if normalized:
            accessor["normalized"] = True
        if name == "POSITION":
            accessor["min"] = points.min(0).tolist()
            accessor["max"] = points.max(0).tolist()
        attributes[name] = len(accessors)
        accessors.append(accessor)
        blob += data.tobytes()
    while len(blob) % 4:
        blob.append(0)
    index = shape.t.astype(np.uint16 if count < 65536 else np.uint32)
    views.append({"buffer": 0, "byteOffset": len(blob), "byteLength": index.nbytes, "target": 34963})
    accessors.append({"bufferView": len(views) - 1, "componentType": 5123 if count < 65536 else 5125, "count": index.size, "type": "SCALAR"})
    blob += index.tobytes()
    while len(blob) % 4:
        blob.append(0)

    bones = list(range(2, 2 + len(bone_names)))
    document = {
        "asset": {"version": "2.0", "generator": "racing-game tools/models/build_karts.py"},
        "scene": 0,
        "scenes": [{"nodes": [0, 1]}],
        "nodes": [{"name": "kart", "mesh": 0, "skin": 0}, {"name": "bones", "children": bones}] + [{"name": name} for name in bone_names],
        "meshes": [{"name": "kart", "primitives": [{"attributes": attributes, "indices": len(accessors) - 1, "material": 0}]}],
        "materials": [{"name": "kart", "pbrMetallicRoughness": {"metallicFactor": 0, "roughnessFactor": .4}}],
        "skins": [{"joints": bones, "skeleton": 1}],
        "accessors": accessors,
        "bufferViews": views,
        "buffers": [{"byteLength": len(blob)}],
    }
    text = json.dumps(document, separators=(",", ":")).encode()
    text += b" " * (-len(text) % 4)
    with open(path, "wb") as file:
        file.write(struct.pack("<III", 0x46546C67, 2, 12 + 8 + len(text) + 8 + len(blob)))
        file.write(struct.pack("<II", len(text), 0x4E4F534A) + text)
        file.write(struct.pack("<II", len(blob), 0x004E4942) + bytes(blob))
    return count, len(shape.t)


def write_rig(path, kind, bones, pivots, points, numbers):
    """What the game needs to know to move the bones: where each one turns, and a few other places and sizes."""
    lines = [
        "# The bones of a kart, in the order of the model file. Made by tools/models/build_karts.py.",
        "# bone: name, the bone it sits on, and the place it turns around: to the left, up and ahead of the kart's origin.",
        f"kind {kind}",
    ]
    for name, parent in bones:
        x, y, z = _game(pivots[name])
        lines.append(f"bone {name} {parent or '-'} {x:.4f} {y:.4f} {z:.4f}")
    for name, place in points.items():
        x, y, z = _game(place)
        lines.append(f"point {name} {x:.4f} {y:.4f} {z:.4f}")
    for name, value in numbers.items():
        lines.append(f"number {name} {value:.4f}")
    with open(path, "w") as file:
        file.write("\n".join(lines) + "\n")
