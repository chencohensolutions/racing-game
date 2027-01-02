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
    if width <= 0:
        return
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


# Gifts. Each fits in a ball of 0.85 around its middle, because it is shown inside a gift bubble.
STEEL, DARK, BRASS = (.32, .34, .4), (.06, .06, .08), (1, .5, .04)
SKY, STORM, FUR = (.35, .7, 1), (.2, .22, .3), (.8, .5, .2)
EAR, HEART = (.3, .13, .04), (1, .05, .2)


def heart_shape(at, size, colour):
    x, y, z = at
    for side in (-1, 1):
        ball((x + side * .2 * size, y, z + .08 * size), (.3 * size, .24 * size, .46 * size), colour, rot=(0, side * .62, 0), detail=10)


def gift(name, build, icons):
    reset()
    build()
    join(name)
    save(name)
    if icons:
        render_icon(name, icons)


def pogo():
    for k in range(6):
        ring((0, 0, -.42 + k * .17), .3, .06, STEEL, rot=(.18, 0, k * 1.1), around=20, across=6)
    can((0, 0, -.62), .4, .12, RED, bevel=.04)
    can((0, 0, .62), .4, .12, RED, bevel=.04)
    ball((0, 0, .74), (.2, .2, .1), YELLOW, detail=8)


def umbrella():
    cone((0, 0, .35), .85, .06, .5, RED, sides=16)
    for k in range(8):
        angle = k * math.tau / 8
        ball((math.cos(angle) * .8, math.sin(angle) * .8, .1), .11, WHITE, detail=6)
    ball((0, 0, .64), .09, YELLOW, detail=6)
    can((0, 0, -.2), .045, 1.1, CREAM, bevel=.02, sides=10)
    ring((.12, 0, -.75), .12, .045, CREAM, rot=(HALF, 0, 0), around=14, across=6)


def rocket():
    can((0, 0, 0), .24, .8, RED, rot=(HALF, 0, 0), bevel=.06)
    for y in (-.18, .18):
        can((0, y, 0), .25, .1, WHITE, rot=(HALF, 0, 0), bevel=.02)
    ball((0, -.45, 0), (.24, .38, .24), YELLOW, detail=10)
    for k in range(3):
        angle = k * math.tau / 3 + HALF
        box((math.cos(angle) * .3, .33, math.sin(angle) * .3), (.05, .16, .14), BLUE, rot=(0, -angle + HALF, 0), bevel=.03, steps=2)
    can((0, .62, -.2), .03, .7, CREAM, rot=(HALF, 0, 0), bevel=.01, sides=8)
    ball((0, .45, 0), (.14, .1, .14), ORANGE, detail=7)


def anvil():
    box((0, 0, -.42), (.5, .32, .13), DARK, bevel=.06)
    box((0, 0, -.12), (.26, .2, .24), DARK, bevel=.08)
    box((.02, 0, .24), (.56, .32, .17), STEEL, bevel=.07)
    ball((-.66, 0, .27), (.34, .2, .13), STEEL, detail=9)
    box((.5, 0, .2), (.16, .3, .12), STEEL, bevel=.05)


def rain_cloud():
    for x, z, r in ((0, .15, .5), (-.5, .02, .36), (.5, .05, .38), (.18, .38, .36)):
        ball((x, 0, z), (r, r * .8, r), STORM, detail=10)
    eye((-.2, -.36, .2), .13, (.1, -1, -.3))
    eye((.2, -.36, .2), .13, (-.1, -1, -.3))
    for side in (-1, 1):
        box((side * .2, -.42, .37), (.13, .04, .035), DARK, rot=(0, side * .45, 0), bevel=.02, steps=2)
    for x, z in ((-.4, -.5), (0, -.62), (.4, -.48), (-.2, -.78), (.22, -.82)):
        ball((x, 0, z), (.06, .06, .11), SKY, detail=6)


def trampoline():
    ring((0, 0, 0), .72, .1, BLUE, around=28, across=8)
    ball((0, 0, 0), (.66, .66, .03), DARK, detail=10)
    for k in range(8):
        angle = k * math.tau / 8
        ball((math.cos(angle) * .72, math.sin(angle) * .72, .02), (.13, .13, .1), YELLOW, rot=(0, 0, angle), detail=6)
    for k in range(4):
        angle = k * math.tau / 4 + .78
        can((math.cos(angle) * .66, math.sin(angle) * .66, -.16), .05, .32, GREY, bevel=.02, sides=8)


def soap():
    ring((0, 0, .25), .3, .05, PINK, rot=(HALF, 0, 0), around=20, across=6)
    can((0, 0, -.38), .045, .68, PINK, bevel=.02, sides=10)
    for x, z, r in ((.45, .5, .2), (-.42, .62, .13), (.5, 0, .1), (-.55, .2, .16)):
        ball((x, 0, z), r, (.75, .92, 1), detail=8)


def tuba():
    cone((0, 0, .52), .14, .62, .55, BRASS, sides=20)
    ring((0, 0, .78), .6, .05, BRASS, around=24, across=6)
    can((0, 0, .1), .13, .5, BRASS, bevel=.04, sides=12)
    ring((0, 0, -.3), .36, .12, BRASS, rot=(HALF, 0, 0), around=22, across=8)
    for x in (-.12, 0, .12):
        can((x, -.16, -.3), .045, .22, GREY, bevel=.02, sides=8)
        ball((x, -.16, -.17), .06, WHITE, detail=5)
    can((.36, 0, .2), .05, .5, BRASS, bevel=.02, sides=8)
    ball((.36, 0, .47), (.08, .08, .05), GREY, detail=6)


def glasses():
    for side in (-1, 1):
        x = side * .42
        can((x, 0, 0), .36, .06, WHITE, rot=(HALF, 0, 0), bevel=.02, sides=24)
        ring((x, 0, 0), .37, .06, PURPLE, rot=(HALF, 0, 0), around=24, across=6)
        for radius in (.27, .15):
            ring((x, -.04, 0), radius, .03, DARK, rot=(HALF, 0, 0), around=20, across=5)
        ball((x, -.04, 0), .06, DARK, detail=6)
        box((side * .86, .22, 0), (.04, .24, .04), PURPLE, bevel=.02, steps=2)
    can((0, 0, .05), .04, .18, PURPLE, rot=(0, HALF, 0), bevel=.01, sides=8)


def remote():
    box((0, 0, -.2), (.3, .13, .42), DARK, bevel=.09)
    can((.16, 0, .45), .025, .55, GREY, bevel=.01, sides=8)
    ball((.16, 0, .74), .08, RED, detail=7)
    ball((-.08, -.13, -.05), (.13, .06, .13), RED, detail=8)
    for x, z in ((-.14, -.38), (.12, -.38), (.12, -.14)):
        ball((x, -.13, z), (.06, .04, .06), YELLOW, detail=6)
    for k in range(3):
        ring((.16, 0, .74), .16 + k * .1, .018, WHITE, rot=(HALF, 0, 0), around=20, across=4)


def rod():
    can((-.1, 0, 0), .04, 1.5, BUN, rot=(0, .7, 0), bevel=.015, sides=8)
    can((-.5, 0, -.48), .065, .34, DARK, rot=(0, .7, 0), bevel=.02, sides=10)
    can((-.36, -.09, -.22), .13, .08, GREY, rot=(HALF, 0, 0), bevel=.02, sides=14)
    can((.4, 0, .17), .012, .84, WHITE, bevel=.002, sides=5)
    ball((.4, 0, -.18), .09, RED, detail=7)
    ring((.4, 0, -.36), .08, .025, GREY, rot=(HALF, 0, 0), around=12, across=5)


def potion():
    heart_shape((0, 0, -.12), 1.35, PINK)
    can((0, 0, .52), .12, .24, WHITE, bevel=.03, sides=12)
    can((0, 0, .7), .14, .14, BUN, bevel=.04, sides=12)
    heart_shape((.1, -.3, -.02), .38, HEART)


def jack():
    box((0, 0, -.32), (.42, .42, .36), TEAL, bevel=.1)
    box((0, 0, -.32), (.44, .12, .38), YELLOW, bevel=.05, steps=3)
    box((0, .4, .2), (.42, .05, .36), TEAL, rot=(-.5, 0, 0), bevel=.04, steps=2)
    for k in range(3):
        ring((0, 0, .12 + k * .13), .16, .04, STEEL, rot=(.2, 0, k), around=14, across=5)
    ball((0, -.02, .62), .22, RED, detail=10)
    ball((0, -.2, .6), (.12, .08, .1), RED, detail=7)
    can((.5, 0, -.3), .03, .2, GREY, rot=(0, HALF, 0), bevel=.01, sides=8)
    ball((.62, 0, -.22), .07, YELLOW, detail=6)


def tornado():
    rng = random.Random(3)
    for k in range(7):
        t = k / 6
        radius = .12 + t * .55
        ring((math.sin(k * 1.3) * .07 * k / 3, math.cos(k * 1.3) * .07 * k / 3, -.72 + t * 1.36), radius, .09 + t * .05,
             (.5 + t * .2, .56 + t * .2, .68 + t * .2), around=22, across=7)
    for _ in range(7):
        angle = rng.uniform(0, math.tau)
        height = rng.uniform(-.4, .6)
        radius = .3 + (height + .72) / 1.36 * .55
        box((math.cos(angle) * radius, math.sin(angle) * radius, height), (.07, .05, .03), rng.choice((BUN, GREEN, RED)),
            rot=(rng.uniform(0, 3), rng.uniform(0, 3), 0), bevel=.02, steps=2)


def dog():
    """A stray puppy that sits up with its arms wide open, ready to hug somebody."""
    ball((0, .08, -.3), (.34, .36, .42), FUR)
    ball((0, -.1, -.26), (.22, .2, .3), CREAM, detail=10)
    ball((0, -.06, .3), .36, FUR)
    ball((0, -.36, .2), (.2, .2, .16), CREAM, detail=10)
    ball((0, -.55, .27), (.08, .06, .06), DARK, detail=7)
    ball((0, -.47, .08), (.08, .14, .03), TONGUE, rot=(.5, 0, 0), detail=7)
    for side in (-1, 1):
        eye((side * .15, -.32, .42), .09, (side * .1, -1, .15))
        ball((side * .36, 0, .3), (.1, .17, .3), EAR, rot=(0, side * .35, 0), detail=9)
        # Arms out to the sides and forwards, and hind paws on the ground.
        ball((side * .42, -.22, -.12), (.26, .11, .11), FUR, rot=(0, side * -.35, side * .5), detail=8)
        ball((side * .6, -.36, -.02), .1, CREAM, detail=7)
        ball((side * .24, -.22, -.68), (.13, .2, .09), CREAM, detail=8)
    ball((0, .42, -.36), (.07, .07, .24), FUR, rot=(-.7, 0, 0), detail=7)
    ball((.12, -.1, .56), (.16, .14, .1), EAR, detail=7)


def heart():
    heart_shape((0, 0, 0), 1, HEART)


def bubble():
    ball((0, 0, 0), 1, (1, 1, 1), detail=12)


def sign(left):
    # A board on two posts, as a fence around the outside of a turn. Three arrows on its front (-Y) show the way.
    # A town has up to 160 of them, so it is made of few triangles.
    way = -1 if left else 1
    for x in (-1.1, 1.1):
        can((x, .03, .6), .07, 1.2, WHITE, bevel=0, sides=6)
    box((0, 0, 1.62), (1.5, .05, .48), YELLOW, bevel=.04, steps=1)
    for middle in (-.85, 0, .85):
        for up in (-1, 1):
            box((middle + way * .04, -.06, 1.62 + up * .18), (.3, .025, .075), TYRE, rot=(0, way * up * math.pi / 4, 0), bevel=0, steps=1)


def line():
    can((0, -.5, 0), .02, 1, WHITE, rot=(HALF, 0, 0), bevel=.002, sides=5)


def render_icon(name, folder):
    """A small picture of the newest model for the buttons, on nothing."""
    scene = bpy.context.scene
    scene.render.engine = "CYCLES"
    scene.cycles.samples = 24
    scene.cycles.use_denoising = False
    scene.render.film_transparent = True
    scene.render.resolution_x = scene.render.resolution_y = 128
    scene.render.image_settings.file_format = "PNG"
    scene.render.image_settings.color_mode = "RGBA"
    scene.view_settings.view_transform = "Standard"
    world = bpy.data.worlds.new("sky")
    world.use_nodes = True
    world.node_tree.nodes["Background"].inputs["Color"].default_value = (1, 1, 1, 1)
    world.node_tree.nodes["Background"].inputs["Strength"].default_value = .9
    scene.world = world
    sun = bpy.data.objects.new("sun", bpy.data.lights.new("sun", "SUN"))
    sun.data.energy = 3
    sun.rotation_euler = (.7, .2, .5)
    scene.collection.objects.link(sun)
    camera = bpy.data.objects.new("camera", bpy.data.cameras.new("camera"))
    camera.data.type = "ORTHO"
    camera.data.ortho_scale = 1.95
    camera.location = (2.2, -4, 1.6)
    camera.rotation_euler = (Vector((0, 0, 0)) - camera.location).to_track_quat("-Z", "Y").to_euler()
    scene.collection.objects.link(camera)
    scene.camera = camera
    scene.render.filepath = os.path.join(folder, name + ".png")
    bpy.ops.render.render(write_still=True)


def old_gift(name, icons):
    """A picture for the button of a model that exists already."""
    if not icons:
        return
    reset()
    bpy.ops.import_scene.gltf(filepath=os.path.join(OUT, name + ".glb"))
    for obj in bpy.data.objects:
        if obj.type == "MESH":
            obj.data.materials.clear()
            obj.data.materials.append(toy_material())
            # Centred and shrunk to the size of the other gifts.
            obj.scale = (.85, .85, .85) if name == "plunger" else (.62, .62, .62)
            obj.location = (0, -.55, 0) if name == "plunger" else (0, 0, -.62)
    render_icon("gift_" + name, icons)


def gifts(icons):
    if icons:
        os.makedirs(icons, exist_ok=True)
    for name, build in (("pogo", pogo), ("umbrella", umbrella), ("rocket", rocket), ("anvil", anvil), ("cloud", rain_cloud),
                        ("trampoline", trampoline), ("bubble", soap), ("tuba", tuba), ("glasses", glasses), ("remote", remote),
                        ("rod", rod), ("potion", potion), ("jack", jack), ("tornado", tornado), ("dog", dog)):
        gift("gift_" + name, build, icons)
    for name, build in (("heart", heart), ("bubble", bubble), ("line", line), ("sign_left", lambda: sign(True)), ("sign_right", lambda: sign(False))):
        gift(name, build, None)
    old_gift("plunger", icons)
    old_gift("toilet", icons)




os.makedirs(OUT, exist_ok=True)
# With a second folder, pictures of the gifts for the buttons are made too. With "gifts" as the third word, only the gifts.
ICONS = sys.argv[2] if len(sys.argv) > 2 else None
if "gifts" in sys.argv[3:]:
    gifts(ICONS)
    sys.exit()
tree("tree_green", GREEN)
tree("tree_lime", LIME)
donut_arch()
cloud()
hill()
ice_cream()
cupcake()
puff()
plunger()
toilet()
glove()
gifts(ICONS)
