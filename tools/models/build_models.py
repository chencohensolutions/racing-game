"""Builds every 3D model in the game from simple rounded shapes, except the karts: those are in build_karts.py.

Run from the repository root, with Blender's Python package (pip install bpy==5.3.1):

    python tools/models/build_models.py assets/models

Each part of a model is one mesh with one shared material. Colours are stored per vertex,
so a whole part is drawn in a single call. In Blender things face -Y, which becomes +Z in the game.
"""
import math
import os
import random
import sys

import bpy
from mathutils import Matrix, Vector

OUT = sys.argv[1]
HALF = math.pi / 2

# Linear RGB.
RED, WHITE, BLACK = (.85, .03, .03), (.9, .9, .88), (.012, .012, .016)
YELLOW, ORANGE, TYRE = (1, .55, .01), (1, .17, .01), (.022, .022, .03)
TEAL, PINK, PURPLE = (.01, .45, .5), (1, .25, .38), (.27, .06, .62)
GREY, TONGUE, BLUE = (.55, .57, .62), (.9, .12, .18), (.02, .2, .85)
GREEN, LIME, TRUNK = (.05, .42, .12), (.35, .62, .04), (.3, .12, .04)
BUN, FROG, CREAM = (.75, .38, .12), (.16, .6, .05), (1, .8, .55)
HILL = (.28, .66, .08)

parts = []


def reset():
    bpy.ops.wm.read_factory_settings(use_empty=True)
    parts.clear()


def paint(colour):
    """Finishes the newest object: applies its shape, smooths it and colours every corner."""
    obj = bpy.context.object
    bpy.ops.object.transform_apply(location=True, rotation=True, scale=True)
    for modifier in list(obj.modifiers):
        bpy.ops.object.modifier_apply(modifier=modifier.name)
    mesh = obj.data
    for face in mesh.polygons:
        face.use_smooth = True
    for layer in list(mesh.uv_layers):
        mesh.uv_layers.remove(layer)
    colours = mesh.color_attributes.new("Color", "FLOAT_COLOR", "POINT")
    for item in colours.data:
        item.color = (*colour, 1)
    parts.append(obj)
    return obj


def ball(at, size, colour, rot=(0, 0, 0), detail=14):
    bpy.ops.mesh.primitive_uv_sphere_add(segments=detail * 2, ring_count=detail, location=at, rotation=rot)
    bpy.context.object.scale = size if hasattr(size, "__len__") else (size,) * 3
    return paint(colour)


def ring(at, big, small, colour, rot=(0, 0, 0), scale=(1, 1, 1), around=28, across=10):
    bpy.ops.mesh.primitive_torus_add(major_radius=big, minor_radius=small, major_segments=around,
                                     minor_segments=across, location=at, rotation=rot)
    bpy.context.object.scale = scale
    return paint(colour)


def can(at, radius, height, colour, rot=(0, 0, 0), bevel=.05, sides=18):
    bpy.ops.mesh.primitive_cylinder_add(radius=radius, depth=height, vertices=sides, location=at, rotation=rot)
    add_bevel(bevel, 2)
    return paint(colour)


def cone(at, bottom, top, height, colour, sides=20):
    bpy.ops.mesh.primitive_cone_add(radius1=bottom, radius2=top, depth=height, vertices=sides, location=at)
    add_bevel(.06, 2)
    return paint(colour)


def box(at, size, colour, rot=(0, 0, 0), bevel=.15, steps=4):
    bpy.ops.mesh.primitive_cube_add(size=2, location=at, rotation=rot)
    bpy.context.object.scale = size
    bpy.ops.object.transform_apply(location=False, rotation=False, scale=True)
    add_bevel(bevel, steps)
    return paint(colour)


def add_bevel(width, steps):
    modifier = bpy.context.object.modifiers.new("bevel", "BEVEL")
    modifier.width = width
    modifier.segments = steps


def eye(at, radius, look):
    ball(at, radius, WHITE, detail=10)
    look = Vector(look).normalized()
    pupil = Vector(at) + look * radius * .62
    ball(pupil, radius * .52, BLACK, detail=8)
    ball(pupil + look * radius * .38 + Vector((.12, -.05, .26)) * radius, radius * .14, WHITE, detail=4)


def join(name, pivot=(0, 0, 0)):
    """Joins everything made since the last join into one named part that turns around [pivot]."""
    bpy.ops.object.select_all(action="DESELECT")
    for obj in parts:
        obj.select_set(True)
    bpy.context.view_layer.objects.active = parts[0]
    if len(parts) > 1:
        bpy.ops.object.join()
    obj = bpy.context.view_layer.objects.active
    obj.name = obj.data.name = name
    obj.data.transform(Matrix.Translation(-Vector(pivot)))
    obj.location = pivot
    obj.data.materials.clear()
    obj.data.materials.append(toy_material())
    parts.clear()
    return obj


def toy_material():
    material = bpy.data.materials.get("toy")
    if material:
        return material
    material = bpy.data.materials.new("toy")
    material.use_backface_culling = True
    nodes = material.node_tree.nodes
    shader = next(n for n in nodes if n.type == "BSDF_PRINCIPLED")
    shader.inputs["Roughness"].default_value = .38
    colour = nodes.new("ShaderNodeVertexColor")
    colour.layer_name = "Color"
    material.node_tree.links.new(colour.outputs["Color"], shader.inputs["Base Color"])
    return material


def save(name):
    triangles = 0
    for obj in bpy.data.objects:
        obj.data.calc_loop_triangles()
        triangles += len(obj.data.loop_triangles)
    bpy.ops.export_scene.gltf(filepath=os.path.join(OUT, name + ".glb"), export_format="GLB",
                              export_yup=True, export_animations=False, export_texcoords=False,
                              export_vertex_color="ACTIVE", export_all_vertex_colors=False)
    print(f"{name}: {triangles} triangles")


def tree(name, colour):
    reset()
    can((0, 0, .8), .22, 1.7, TRUNK, bevel=.05, sides=10)
    for x, y, z, r in ((0, 0, 2.5, 1.05), (-.65, -.1, 2.0, .72), (.68, -.05, 2.05, .76), (.1, -.3, 3.2, .7)):
        ball((x, y, z), r, colour, detail=8)
    join(name)
    save(name)


def donut_arch():
    reset()
    ring((0, 0, .6), 8.6, 1.25, BUN, rot=(HALF, 0, 0), around=44, across=10)
    ring((0, -.3, .6), 8.6, 1.2, PINK, rot=(HALF, 0, 0), around=44, across=10)
    ring((0, .3, .6), 8.6, 1.2, PINK, rot=(HALF, 0, 0), around=44, across=10)
    rng = random.Random(4)
    for k in range(110):
        angle = rng.uniform(.05, math.pi - .05)
        across = rng.uniform(-.85, .85)
        front = -1 if k % 2 else 1
        depth = front * (.3 + math.sqrt(1.2 ** 2 - across ** 2))
        radius = 8.6 + across
        ball((math.cos(angle) * radius, depth, .6 + math.sin(angle) * radius), (.1, .1, .27),
             rng.choice((YELLOW, WHITE, BLUE, TEAL, RED)), rot=(0, rng.uniform(0, 6), 0), detail=4)
    join("donut_arch")
    save("donut_arch")


def cloud():
    reset()
    for x, z, r in ((0, 0, 1.5), (-1.6, -.35, 1), (1.7, -.3, 1.1), (.7, .6, 1)):
        ball((x, 0, z), r, (1, 1, 1), detail=10)
    join("cloud")
    save("cloud")


def hill():
    reset()
    ball((0, 0, -.25), (1.5, 1.5, .75), HILL, detail=18)
    join("hill")
    save("hill")


def ice_cream():
    reset()
    cone((0, 0, 1.3), .25, 1.05, 2.6, BUN)
    ring((0, 0, 2.6), 1.0, .2, BUN, across=8)
    ball((0, 0, 3.1), 1.15, PINK)
    ball((0, 0, 4.3), .92, CREAM)
    ball((0, 0, 5.3), .28, RED, detail=8)
    join("ice_cream")
    save("ice_cream")


def cupcake():
    reset()
    cone((0, 0, .8), 1.05, 1.45, 1.6, TEAL)
    for z, big, small in ((1.75, 1.05, .5), (2.35, .72, .45), (2.85, .36, .4)):
        ring((0, 0, z), big, small, WHITE, across=10)
    ball((0, 0, 3.4), .32, RED, detail=8)
    rng = random.Random(2)
    for _ in range(26):
        angle = rng.uniform(0, math.tau)
        height = rng.uniform(.1, 1)
        radius = 1.5 - height * .95
        ball((math.cos(angle) * radius, math.sin(angle) * radius, 1.85 + height * 1.1), (.06, .06, .16),
             rng.choice((YELLOW, BLUE, RED, PURPLE)), rot=(rng.uniform(0, 3), rng.uniform(0, 3), 0), detail=4)
    join("cupcake")
    save("cupcake")


def puff():
    reset()
    ball((0, 0, 0), 1, (1, 1, 1), detail=7)
    join("puff")
    save("puff")


def gift_box():
    reset()
    box((0, 0, 0), (.7, .7, .7), PURPLE, bevel=.2)
    box((0, 0, 0), (.73, .2, .73), YELLOW, bevel=.1, steps=3)
    box((0, 0, 0), (.2, .73, .73), YELLOW, bevel=.1, steps=3)
    for side in (-1, 1):
        ring((side * .26, 0, .9), .2, .09, YELLOW, rot=(HALF, side * .5, 0), around=16, across=7)
    ball((0, 0, .78), .15, YELLOW, detail=8)
    join("gift_box")
    save("gift_box")


def plunger():
    """A toilet plunger that flies with its cup first, and one metre of its rope, that the game stretches."""
    reset()
    ring((0, -.06, 0), .4, .1, RED, rot=(HALF, 0, 0), around=24, across=8)
    ball((0, .12, 0), (.47, .3, .47), RED, detail=10)
    ball((0, .36, 0), (.24, .2, .24), RED, detail=8)
    can((0, .95, 0), .085, 1.1, CREAM, rot=(HALF, 0, 0), bevel=.03, sides=12)
    ball((0, 1.5, 0), .13, CREAM, detail=7)
    eye((-.2, .2, .42), .15, (-.1, -1, .5))
    eye((.2, .2, .42), .18, (.1, -1, .5))
    join("plunger")
    save("plunger")
    reset()
    can((0, -.5, 0), .075, 1, CREAM, rot=(HALF, 0, 0), bevel=.01, sides=8)
    join("rope")
    save("rope")


def toilet():
    """A toilet on two feet, and a drop of its water."""
    reset()
    for side in (-1, 1):
        ball((side * .3, -.12, .08), (.24, .36, .13), ORANGE, detail=8)
    can((0, .05, .36), .36, .5, WHITE, bevel=.1)
    ball((0, -.16, .74), (.58, .72, .34), WHITE)
    ring((0, -.18, .98), .44, .1, CREAM, scale=(1, 1.25, 1))
    ball((0, -.18, 1.04), (.4, .5, .07), (.05, .45, .9), detail=10)
    box((0, .62, 1.38), (.62, .24, .48), WHITE, bevel=.12)
    box((0, .62, 1.9), (.68, .29, .08), CREAM, bevel=.06, steps=3)
    ball((.3, .62, 2.02), (.12, .12, .07), YELLOW, detail=7)
    eye((-.24, .36, 1.56), .22, (.15, -1, -.1))
    eye((.24, .36, 1.54), .18, (-.15, -1, -.1))
    join("toilet")
    save("toilet")
    reset()
    ball((0, 0, 0), 1, (.1, .55, 1), detail=7)
    join("drop")
    save("drop")


def glove():
    """A boxing glove that flies to the left, and its folding arm, one metre long, that the game stretches."""
    reset()
    ball((.45, 0, 0), (.62, .55, .55), RED)
    ball((.3, -.42, .2), (.34, .2, .2), RED, rot=(0, 0, .4), detail=9)
    can((-.18, 0, 0), .36, .3, WHITE, rot=(0, HALF, 0), bevel=.08)
    join("glove")
    save("glove")
    reset()
    for k in range(4):
        for tilt in (-1, 1):
            box((.125 + k * .25, 0, 0), (.19, .05, .045), GREY, rot=(0, tilt * .9, 0), bevel=.03, steps=2)
    join("arm")
    save("arm")


os.makedirs(OUT, exist_ok=True)
tree("tree_green", GREEN)
tree("tree_lime", LIME)
donut_arch()
cloud()
hill()
ice_cream()
cupcake()
puff()
gift_box()
plunger()
toilet()
glove()
