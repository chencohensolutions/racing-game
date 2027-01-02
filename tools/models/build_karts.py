"""Builds the eight karts with their drivers.

Run from the repository root, with Blender's Python package (pip install bpy==5.3.1 numpy):

    python tools/models/build_karts.py assets/models

Each kart becomes kart_N.glb, one mesh with a skin, and kart_N.rig, the list of its bones for the game. The game moves
the bones: the springs, the wishbones, the tyres, the faces, the scarf. See kartmesh.py for how a shape gets its bones,
and shared/src/commonMain/kotlin/racing/puppet for the movement.

In here karts face -Y and Z is up, as in build_models.py. The wheels stand where Chassis.kt has them.
"""
import math
import os
import sys

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from kartmesh import (HALF, ball, bend, between, box, can, chain, coil, cone, join, lid, ring, sausage,  # noqa: E402
                      smooth, tube, turn, write_glb, write_rig)

OUT = sys.argv[1]

# Linear RGB, the same as in build_models.py.
RED, WHITE, BLACK = (.85, .03, .03), (.9, .9, .88), (.012, .012, .016)
YELLOW, ORANGE, TYRE = (1, .55, .01), (1, .17, .01), (.022, .022, .03)
TEAL, PINK, PURPLE = (.01, .45, .5), (1, .25, .38), (.27, .06, .62)
GREY, TONGUE, BLUE = (.55, .57, .62), (.9, .12, .18), (.02, .2, .85)
GREEN, LIME, TRUNK = (.05, .42, .12), (.35, .62, .04), (.3, .12, .04)
FROG, CREAM = (.16, .6, .05), (1, .8, .55)
TREAD, SHINE, IRON, INSIDE = (.075, .075, .085), (.8, .82, .85), (.32, .33, .37), (.1, .01, .02)
FRAME = (.05, .05, .065)

# Finishes: how rough, and how much of a metal.
PAINT, PLASTIC, RUBBER, CHROME, STEEL = (.2, 0), (.38, 0), (.85, 0), (.16, 1), (.4, 1)
SKIN, CLOTH, GLASS = (.46, 0), (.8, 0), (.1, 0)

# Every kart has the same bones. A driver without a tail simply leaves its tail bones empty.
BONES = [
    ("chassis", None), ("nose", "chassis"), ("tail", "chassis"),
    ("eye_l", "nose"), ("eye_r", "nose"), ("lid_l", "nose"), ("lid_r", "nose"), ("under_l", "nose"), ("under_r", "nose"),
    ("mouth", "nose"), ("teeth", "nose"), ("tongue_a", "mouth"), ("tongue_b", "tongue_a"),
    ("exhaust_l", "tail"), ("exhaust_r", "tail"), ("key", "tail"), ("steering", "chassis"),
    ("aerial_a", "chassis"), ("aerial_b", "aerial_a"), ("aerial_c", "aerial_b"),
]
WHEELS = (("fl", 1, -.85, .40), ("fr", -1, -.85, .40), ("bl", 1, .88, .50), ("br", -1, .88, .50))
for _w, _, _, _ in WHEELS:
    BONES += [(f"susp_{_w}", None), (f"shock_top_{_w}", "chassis"), (f"shock_bot_{_w}", f"susp_{_w}"),
              (f"hub_{_w}", f"susp_{_w}"), (f"rim_{_w}", f"hub_{_w}"), (f"tyre_{_w}", f"hub_{_w}")]
BONES += [
    ("d_body", "chassis"), ("d_head", "d_body"),
    ("d_eye_l", "d_head"), ("d_eye_r", "d_head"), ("d_lid_l", "d_head"), ("d_lid_r", "d_head"),
    ("d_jaw", "d_head"), ("d_ear_l", "d_head"), ("d_ear_r", "d_head"), ("d_top_a", "d_head"), ("d_top_b", "d_top_a"),
    ("d_throat", "d_head"), ("d_tail_a", "d_body"), ("d_tail_b", "d_tail_a"),
    ("d_arm_l", "d_body"), ("d_fore_l", "d_arm_l"), ("d_arm_r", "d_body"), ("d_fore_r", "d_arm_r"),
    ("d_foot_l", "d_body"), ("d_foot_r", "d_body"),
    ("d_scarf_a", "d_body"), ("d_scarf_b", "d_scarf_a"), ("d_scarf_c", "d_scarf_b"),
]
TRACK = 1.02


def V(*numbers):
    return np.array(numbers, float)


class Maker:
    def __init__(self):
        self.shapes = []
        self.pivots = {}
        self.points = {}
        self.numbers = {}

    def add(self, shape, colour, finish, to):
        self.shapes.append(shape.paint(colour, finish, to))
        return shape

    def eye(self, bone, lid_bone, centre, radius, lid_colour, under=None):
        """A ball that can look around, and a thick lid that closes over it from above. [under] closes from below."""
        centre = V(*centre)
        ahead = V(0, -1, 0)
        self.add(ball(radius, 10).at(centre), WHITE, GLASS, bone)
        pupil = centre + ahead * radius * .62
        self.add(ball(radius * .52, 8).at(pupil), BLACK, GLASS, bone)
        self.add(ball(radius * .15, 4).at(pupil + ahead * radius * .38 + V(.12, -.05, .26) * radius), WHITE, GLASS, bone)
        self.pivots[bone] = centre
        # Open, the lid lies on the top and the back of the eye. Its front edge is just above the pupil.
        self.add(lid(radius * 1.2, math.radians(80), radius * .1).move(turn(0, math.radians(-50))).at(centre), lid_colour, PAINT, lid_bone)
        self.pivots[lid_bone] = centre
        if under:
            self.add(lid(radius * 1.2, math.radians(80), radius * .1).move(turn(0, math.radians(215))).at(centre), lid_colour, PAINT, under)
            self.pivots[under] = centre


def body_bones(points):
    """The middle of the body is stiff. The tip of the nose, with the face, and the tip of the tail can bend."""
    y = points[:, 1]
    nose = smooth((-.95 - y) / .45)
    tail = smooth((y - 1.15) / .35)
    return {"chassis": 1 - nose - tail, "nose": nose, "tail": tail}


def build_body(k, body, trim):
    k.add(box((.62, .95, .32), bevel=.3, steps=4).at((0, 0, .60)), body, PAINT, body_bones)
    k.add(ball((.56, .62, .38), 14).at((0, -1.12, .64)), body, PAINT, body_bones)
    k.add(ball((.44, .62, .34), 12).at((0, 1.0, .66)), body, PAINT, body_bones)
    k.add(ring(.55, .14, scale=(1, 1.25, 1)).at((0, .15, .95)), trim, PAINT, "chassis")
    # The frame under the body, where the wishbones hang.
    k.add(box((.44, 1.3, .08), bevel=.07, steps=2).at((0, .02, .30)), FRAME, STEEL, "chassis")
    k.add(box((.40, .3, .07), bevel=.06, steps=2).at((0, -.85, .26)), FRAME, STEEL, "chassis")
    k.add(box((.38, .3, .08), bevel=.06, steps=2).at((0, .88, .30)), FRAME, STEEL, "chassis")
    # A hoop behind the driver holds the tops of the back springs.
    hoop = bend([(-.42, 1.04, .72), (-.40, 1.04, .98), (-.26, 1.04, 1.17), (0, 1.04, 1.22), (.26, 1.04, 1.17), (.40, 1.04, .98), (.42, 1.04, .72)], 5)
    k.add(tube(hoop, .055, 7), SHINE, CHROME, "chassis")
    # Arms that hold the tops of the springs out beside the body, where everybody can see them work.
    for side in (1, -1):
        k.add(sausage((side * .36, 1.04, 1.0), (side * .58, 1.04, 1.07), .05, sides=6, rounds=2), SHINE, CHROME, "chassis")
        k.add(sausage((side * .34, -.85, .84), (side * .58, -.85, 1.0), .05, sides=6, rounds=2), SHINE, CHROME, "chassis")
    # A bumper around the tail.
    bumper = bend([(-.5, 1.22, .50), (-.36, 1.56, .50), (0, 1.69, .50), (.36, 1.56, .50), (.5, 1.22, .50)], 5)
    k.add(tube(bumper, .05, 6), SHINE, CHROME, body_bones)
    k.pivots.update(chassis=V(0, 0, .62), nose=V(0, -1.0, .62), tail=V(0, 1.2, .64))

    # Two tailpipes with trumpets come out under the bumper. Up on the tail they looked like a second pair of eyes.
    for side, letter in ((1, "l"), (-1, "r")):
        base, neck, tip = V(side * .2, 1.2, .36), V(side * .3, 1.6, .36), V(side * .35, 1.86, .39)
        k.add(sausage(base, neck, .05, sides=8, rounds=2), SHINE, CHROME, f"exhaust_{letter}")
        k.add(cone(.05, .105, np.linalg.norm(tip - neck), sides=12, bevel=.012).aim(neck, tip), SHINE, CHROME, f"exhaust_{letter}")
        k.add(ball((.085, .085, .02), 5).aim(tip - (tip - neck) * .06, tip - (tip - neck) * .02), BLACK, RUBBER, f"exhaust_{letter}")
        k.pivots[f"exhaust_{letter}"] = base
        k.points[f"exhaust_{letter}"] = tip

    # A wind-up key in the tail, as on a tin toy. It turns with the engine.
    foot, axis = V(0, 1.45, .88), V(0, .5, .866)
    end = foot + axis * .3
    flat = np.cross(axis, V(1, 0, 0))
    k.add(ball(.075, 6).at(foot), SHINE, CHROME, "tail")
    k.add(sausage(foot - axis * .05, end, .032, sides=6, rounds=1), SHINE, CHROME, "key")
    for side in (1, -1):
        wing = end + axis * .1 + V(side * .125, 0, 0)
        k.add(ring(.105, .034, around=14, across=6).aim(wing - flat * .01, wing + flat * .01), SHINE, CHROME, "key")
    k.pivots["key"] = foot
    k.points["key_axis"] = axis

    # Steering wheel: it faces the driver's chest, on a column into the dashboard.
    centre, face = V(0, -.45, 1.30), V(0, .75, .66) / np.linalg.norm(V(0, .75, .66))
    k.add(ring(.24, .05, around=18, across=6).aim(centre - face * .01, centre + face * .01), BLACK, RUBBER, "steering")
    for spoke in range(3):
        a = math.tau * spoke / 3 + HALF
        rim = centre + V(math.cos(a), 0, 0) * .24 + np.cross(face, V(1, 0, 0)) * math.sin(a) * .24
        k.add(sausage(centre, rim, .03, sides=5, rounds=1), IRON, STEEL, "steering")
    k.add(ball(.07, 6).at(centre), trim, PAINT, "steering")
    k.add(sausage(centre, centre - face * .5, .045, sides=6, rounds=1), IRON, STEEL, "chassis")
    k.pivots["steering"] = centre
    k.points["steering_axis"] = face
    for side, letter in ((1, "l"), (-1, "r")):
        k.points[f"grip_{letter}"] = centre + V(side * .24, 0, 0)

    # A whippy aerial with a ball on top.
    foot, top = V(.4, 1.3, .84), V(.4, 1.36, 1.86)
    joints = [foot + (top - foot) * t for t in (0, 1 / 3, 2 / 3, 1)]
    aerial = chain(["aerial_a", "aerial_b", "aerial_c"], joints, overlap=.9)
    k.add(coil(foot - V(0, 0, .04), foot + (top - foot) * .12, .04, .014, 4, sides=4, steps=8), SHINE, CHROME, "aerial_a")
    k.add(tube([foot + (top - foot) * t for t in np.linspace(0, 1, 10)], .02, 5), IRON, STEEL, aerial)
    k.add(ball(.085, 7).at(top), trim, PAINT, "aerial_c")
    for name, joint in zip(("aerial_a", "aerial_b", "aerial_c"), joints):
        k.pivots[name] = joint
    k.points["aerial_top"] = top


def build_face(k, body):
    k.eye("eye_r", "lid_r", (-.31, -1.27, 1.06), .27, body, "under_r")
    k.eye("eye_l", "lid_l", (.31, -1.27, 1.08), .31, body, "under_l")
    # The mouth is a dark hollow that the game stretches into a grin or an O.
    middle = V(0, -1.60, .52)
    k.add(ball((.34, .14, .13), 10).at(middle), INSIDE, GLASS, "mouth")
    k.pivots["mouth"] = middle
    # Five teeth in a row that follows the round nose, so clenched teeth read as teeth and not as a plank.
    for tooth in range(-2, 3):
        k.add(box((.044, .04, .05), bevel=.022, steps=2).at((tooth * .097, -1.718 + .011 * tooth * tooth, .60)), WHITE, GLASS, "teeth")
    k.pivots["teeth"] = V(0, -1.70, .64)
    # A tongue that hangs out at one corner and flaps.
    joints = [V(.1, -1.66, .49), V(.11, -1.79, .43), V(.12, -1.82, .27)]
    path = bend([joints[0] + V(0, .08, .02), joints[0], joints[1], V(.115, -1.82, .35), joints[2]], 4)
    radius = np.interp(np.linspace(0, 1, len(path)), [0, .3, .85, 1], [.07, .1, .1, 0])
    k.add(tube(path, radius, 8, flat=.32, up=(1, 0, 0)), TONGUE, GLASS, chain(["tongue_a", "tongue_b"], joints, overlap=.8))
    k.pivots.update(tongue_a=joints[0], tongue_b=joints[1])


def build_wheel(k, name, side, y, r, trim, spring):
    front = y < 0
    centre = V(side * TRACK, y, r)
    susp, hub, rim, tyre = f"susp_{name}", f"hub_{name}", f"rim_{name}", f"tyre_{name}"
    to_x = turn(1, HALF)

    # Tyre, with lighter blocks in its tread so that turning shows.
    shape = ring(r * .66, r * .36, around=40, across=12)
    away = np.hypot(shape.p[:, 0], shape.p[:, 1])
    block = np.floor(np.arctan2(shape.p[:, 1], shape.p[:, 0]) / math.tau * 16 + 64.25) % 2
    shape.move(to_x).at(centre).paint(TYRE, RUBBER, tyre)
    shape.colour[(away > r * .66 + r * .36 * .6) & (block > 0)] = TREAD
    k.shapes.append(shape)
    k.add(ring(r * .7, .02, around=24, across=5).move(to_x).at(centre + V(side * r * .355, 0, 0)), WHITE, RUBBER, tyre)

    k.add(can(r * .5, .30, bevel=.04, sides=18).move(to_x).at(centre), trim, PAINT, rim)
    face = centre + V(side * .15, 0, 0)
    for spoke in range(5):
        a = math.tau * spoke / 5
        k.add(ball((.03, r * .105, r * .105), 4).at(face + V(0, math.cos(a), math.sin(a)) * r * .31), BLACK, RUBBER, rim)
    k.add(ball((.07, r * .17, r * .17), 6).at(face), SHINE, CHROME, rim)
    k.add(can(r * .4, .04, bevel=.015, sides=14).move(to_x).at(centre - V(side * .17, 0, 0)), IRON, STEEL, rim)

    # The upright that carries the wheel, between the two joints.
    if front:
        top, low = V(side * .84, -.95, .57), V(side * .84, -.85, .22)
        link_in, top_in = V(side * .42, -1.09, .62), V(side * .58, -.85, 1.0)
        low_in = (V(side * .38, -.60, .26), V(side * .38, -1.08, .26))
        shock_low = V(side * .72, -.85, .27)
    else:
        top, low = V(side * .82, .76, .74), V(side * .82, .88, .28)
        link_in, top_in = V(side * .40, .68, .72), V(side * .58, 1.04, 1.07)
        low_in = (V(side * .36, .64, .30), V(side * .36, 1.12, .30))
        shock_low = V(side * .71, 1.04, .32)
    k.add(sausage(top, low, .055, sides=6), IRON, STEEL, hub)
    k.add(sausage(V(side * .84, y, r), V(side * .95, y, r), .06, sides=6), IRON, STEEL, hub)

    # A lower wishbone, an upper link and the joints at their ends. They reach from the body to the wheel.
    def arm(start, end, radius):
        k.add(sausage(start, end, radius, sides=6, rounds=2), GREY, STEEL, between("chassis", susp, start, end))
        k.add(ball(radius * 1.55, 5).at(start), SHINE, CHROME, "chassis")
    for start in low_in:
        arm(start, low, .04)
    arm(link_in, top, .032)
    for joint in (top, low):
        k.add(ball(.06, 5).at(joint), SHINE, CHROME, susp)
    if front:
        # The rod that turns the wheel.
        start, end = V(side * .30, -.66, .42), V(side * .86, -.665, .40)
        k.add(sausage(start, end, .024, sides=5, rounds=1), GREY, STEEL, between("chassis", hub, start, end))
        k.add(ball(.045, 4).at(end), SHINE, CHROME, hub)
    else:
        # The shaft that drives it, with rubber boots.
        start, end = V(side * .26, y, .50), V(side * .84, y, r)
        shaft = between("chassis", susp, start, end)
        k.add(sausage(start, end, .038, sides=6, rounds=1), IRON, STEEL, shaft)
        for t in (.12, .86):
            k.add(ball((.085, .075, .075), 6).at(start + (end - start) * t), BLACK, RUBBER, shaft)

    # Spring and damper, from the lower wishbone up to the body.
    top_bone, low_bone = f"shock_top_{name}", f"shock_bot_{name}"
    axis = shock_low - top_in

    def along(t):
        return top_in + axis * t
    k.add(ball(.075, 6).at(top_in), SHINE, CHROME, top_bone)
    k.add(can(.058, np.linalg.norm(axis) * .5, bevel=.02, sides=10).aim(along(.06), along(.56)), SHINE, CHROME, top_bone)
    k.add(can(.13, .03, bevel=.01, sides=12).aim(along(.13), along(.16)), IRON, STEEL, top_bone)
    k.add(can(.03, np.linalg.norm(axis) * .58, bevel=.01, sides=6).aim(along(.38), along(.96)), SHINE, CHROME, low_bone)
    k.add(can(.13, .03, bevel=.01, sides=12).aim(along(.875), along(.905)), IRON, STEEL, low_bone)
    k.add(ball(.065, 6).at(shock_low), SHINE, CHROME, low_bone)
    k.add(coil(along(.16), along(.875), .1, .034, 5.5), spring, PAINT, between(top_bone, low_bone, along(.18), along(.86)))
    # The foot of the spring stands on the wishbone: so much of the wheel's travel reaches it.
    leg = min(low_in, key=lambda start: np.linalg.norm(np.cross(low - start, shock_low - start)) / np.linalg.norm(low - start))
    k.numbers[f"shock_share_{name}"] = float(np.clip((shock_low - leg) @ (low - leg) / ((low - leg) @ (low - leg)), 0, 1))

    k.pivots.update({susp: centre, rim: centre, tyre: centre, top_bone: top_in, low_bone: shock_low})
    # A front wheel turns around the line through its two joints.
    k.pivots[hub] = V(side * .86, y, r) if front else centre
    k.points[f"wheel_{name}"] = centre


def build_driver_parts(k, trim, skin, feet=ORANGE):
    """What every driver has: arms on the steering wheel, feet for getting out, and a scarf."""
    for side, letter in ((1, "l"), (-1, "r")):
        shoulder, elbow, hand = V(side * .46, 0, 1.50), V(side * .56, -.27, 1.25), k.points[f"grip_{letter}"] + V(0, .02, .03)
        arm, fore = f"d_arm_{letter}", f"d_fore_{letter}"
        k.add(ball(.14, 7).at(shoulder), skin, SKIN, arm)
        k.add(tube(bend([shoulder, elbow, hand], 5), .115, 8), skin, SKIN, chain([arm, fore], [shoulder, elbow, hand], overlap=.55))
        k.add(ball(.15, 8).at(hand), skin, SKIN, fore)
        k.pivots.update({arm: shoulder, fore: elbow})
        k.points[f"hand_{letter}"] = hand
        foot = V(side * .25, .02, .73)
        k.add(ball((.2, .34, .11), 8).at(foot), feet, SKIN, f"d_foot_{letter}")
        k.pivots[f"d_foot_{letter}"] = foot
    # The scarf flies behind the neck. It is built flying, and the game lets it hang when the kart stands still.
    k.add(ring(.38, .085, around=20, across=7, scale=(1, 1, 1.25)).move(turn(0, -.2)).at((0, .13, 1.68)), trim, CLOTH, "d_body")
    knot = V(0, .52, 1.72)
    k.add(ball((.11, .09, .1), 6).at(knot), trim, CLOTH, "d_body")
    joints = [knot + V(0, .04 + .3 * n, 0) for n in range(4)]
    tails = chain(["d_scarf_a", "d_scarf_b", "d_scarf_c"], joints, overlap=.9)
    for x, length, rise in ((.045, 1., .0), (-.05, .78, -.05)):
        path = [knot + V(x * (1 + 2 * t), .04 + .9 * length * t, rise * t) for t in np.linspace(0, 1, 13)]
        wide = np.interp(np.linspace(0, 1, 13), [0, .15, .9, 1], [.05, .1, .13, .11])
        k.add(tube(path, wide, 6, flat=.22), trim, CLOTH, tails)
    for name, joint in zip(("d_scarf_a", "d_scarf_b", "d_scarf_c"), joints):
        k.pivots[name] = joint
    k.pivots.update(d_body=V(0, .2, .95), d_head=V(0, .14, 1.66))


def by_height(points):
    """Spots and warts: on the head above the neck, on the body below."""
    head = (points[:, 2] > 1.74).astype(float)
    return {"d_head": np.full(len(points), head.mean().round()), "d_body": np.full(len(points), 1 - head.mean().round())}


def duck(k, trim):
    k.add(ball((.56, .62, .5), 14).at((0, .2, 1.28)), YELLOW, SKIN, "d_body")
    k.add(ball(.52, 14).at((0, .08, 2.0)), YELLOW, SKIN, "d_head")
    k.add(ball((.34, .3, .1), 8).at((0, -.46, 1.86)), ORANGE, SKIN, "d_head")
    k.add(ball((.25, .2, .05), 6).at((0, -.35, 1.80)), INSIDE, GLASS, "d_head")
    k.add(ball((.27, .22, .07), 8).at((0, -.40, 1.74)), ORANGE, SKIN, "d_jaw")
    k.pivots["d_jaw"] = V(0, -.2, 1.79)
    k.eye("d_eye_r", "d_lid_r", (-.2, -.34, 2.2), .17, YELLOW)
    k.eye("d_eye_l", "d_lid_l", (.22, -.33, 2.24), .21, YELLOW)
    # A helmet with a wobbly ball on a wire.
    k.add(ball((.47, .47, .3), 10).at((0, .16, 2.3)), RED, PAINT, "d_head")
    k.add(ring(.46, .065, around=24, across=7).at((0, .13, 2.3)), WHITE, PAINT, "d_head")
    joints = [V(0, .16, 2.56), V(0, .16, 2.73), V(0, .16, 2.9)]
    k.add(tube(np.linspace(joints[0], joints[2], 7), .025, 5), GREY, STEEL, chain(["d_top_a", "d_top_b"], joints, overlap=.9))
    k.add(ball(.11, 7).at(joints[2]), YELLOW, PAINT, "d_top_b")
    k.pivots.update(d_top_a=joints[0], d_top_b=joints[1])
    # Tail feathers.
    joints = [V(0, .70, 1.30), V(0, .90, 1.44), V(0, 1.02, 1.66)]
    path = bend(joints, 5)
    k.add(tube(path, np.interp(np.linspace(0, 1, len(path)), [0, .4, 1], [.2, .16, 0]), 8, flat=.6), YELLOW, SKIN,
          chain(["d_tail_a", "d_tail_b"], joints, overlap=.8))
    k.pivots.update(d_tail_a=joints[0], d_tail_b=joints[1])
    build_driver_parts(k, trim, YELLOW)


def pig(k, trim):
    k.add(ball((.6, .6, .52), 14).at((0, .2, 1.3)), PINK, SKIN, "d_body")
    k.add(ball((.58, .52, .52), 14).at((0, .05, 2.0)), PINK, SKIN, "d_head")
    k.add(can(.23, .2, bevel=.07).move(turn(0, HALF)).at((0, -.5, 1.92)), PINK, SKIN, "d_head")
    for side, letter in ((1, "l"), (-1, "r")):
        k.add(ball((.04, .03, .065), 5).at((side * .085, -.61, 1.93)), TONGUE, SKIN, "d_head")
        # Big soft ears that flap.
        root = V(side * .36, .05, 2.34)
        k.add(ball((.2, .08, .3), 8).move(turn(1, side * .45)).move(turn(0, .2)).at(root + V(side * .1, 0, .2)), PINK, SKIN, f"d_ear_{letter}")
        k.pivots[f"d_ear_{letter}"] = root
    k.add(ball((.2, .13, .05), 6).at((0, -.38, 1.70)), INSIDE, GLASS, "d_head")
    k.add(ball((.25, .2, .09), 8).at((0, -.36, 1.65)), PINK, SKIN, "d_jaw")
    k.pivots["d_jaw"] = V(0, -.14, 1.72)
    k.eye("d_eye_r", "d_lid_r", (-.24, -.4, 2.2), .19, PINK)
    k.eye("d_eye_l", "d_lid_l", (.24, -.4, 2.2), .16, PINK)
    # A curly tail on a spring, because karts are mostly seen from behind.
    start = V(0, .76, 1.34)
    path = [start + V(.1 * math.sin(a), .035 * a + .02, .1 - .1 * math.cos(a)) for a in np.linspace(0, 2.6 * math.tau, 40)]
    radius = np.interp(np.linspace(0, 1, 40), [0, .85, 1], [.045, .04, 0])
    joints = [start, start + V(0, .3, .1), start + V(0, .62, .1)]
    k.add(tube(path, radius, 6, up=(0, 1, 0)), TONGUE, SKIN, chain(["d_tail_a", "d_tail_b"], joints, overlap=.9))
    k.pivots.update(d_tail_a=joints[0], d_tail_b=joints[1])
    build_driver_parts(k, trim, PINK, feet=TONGUE)


def frog(k, trim):
    k.add(ball((.62, .6, .5), 14).at((0, .2, 1.28)), FROG, SKIN, "d_body")
    k.add(ball((.66, .54, .44), 14).at((0, .05, 1.94)), FROG, SKIN, "d_head")
    k.add(ball((.5, .32, .06), 8).at((0, -.24, 1.85)), INSIDE, GLASS, "d_head")
    k.add(ball((.52, .38, .2), 10).at((0, -.16, 1.74)), LIME, SKIN, "d_jaw")
    k.pivots["d_jaw"] = V(0, .2, 1.84)
    for side in (-1, 1):
        k.add(ball(.26, 10).at((side * .32, -.02, 2.34)), FROG, SKIN, "d_head")
    k.eye("d_eye_r", "d_lid_r", (-.32, -.14, 2.4), .2, FROG)
    k.eye("d_eye_l", "d_lid_l", (.32, -.14, 2.42), .23, FROG)
    # A throat that it blows up like a balloon.
    throat = V(0, -.2, 1.55)
    k.add(ball((.3, .26, .2), 9).at(throat), CREAM, SKIN, "d_throat")
    k.pivots["d_throat"] = throat + V(0, .12, .06)
    for x, y, z in ((-.2, .72, 1.5), (.25, .7, 1.3), (.1, .55, 2.12), (-.3, .48, 2.02)):
        k.add(ball(.09, 5).at((x, y, z)), GREEN, SKIN, by_height)
    build_driver_parts(k, trim, FROG, feet=LIME)


def cow(k, trim):
    k.add(ball((.6, .62, .54), 14).at((0, .2, 1.3)), WHITE, SKIN, "d_body")
    k.add(ball((.5, .5, .54), 14).at((0, .06, 2.02)), WHITE, SKIN, "d_head")
    k.add(ball((.38, .28, .2), 10).at((0, -.36, 1.88)), PINK, SKIN, "d_head")
    k.add(ball((.26, .18, .05), 6).at((0, -.36, 1.76)), INSIDE, GLASS, "d_head")
    k.add(ball((.3, .22, .1), 8).at((0, -.34, 1.71)), PINK, SKIN, "d_jaw")
    k.pivots["d_jaw"] = V(0, -.1, 1.78)
    for side, letter in ((1, "l"), (-1, "r")):
        k.add(ball((.05, .03, .06), 5).at((side * .14, -.61, 1.92)), TONGUE, SKIN, "d_head")
        root = V(side * .44, .08, 2.2)
        k.add(ball((.26, .08, .14), 8).move(turn(1, side * .3)).at(root + V(side * .2, 0, -.03)), WHITE, SKIN, f"d_ear_{letter}")
        k.pivots[f"d_ear_{letter}"] = root
        k.add(cone(.1, .03, .28, sides=10).at((side * .28, .08, 2.6)), CREAM, PAINT, "d_head")
    k.eye("d_eye_r", "d_lid_r", (-.2, -.36, 2.24), .2, WHITE)
    k.eye("d_eye_l", "d_lid_l", (.2, -.36, 2.22), .17, WHITE)
    for x, y, z, r in ((.3, .62, 1.5, .24), (-.3, .6, 1.2, .2), (.2, .42, 2.2, .2), (-.28, .3, 2.3, .17)):
        k.add(ball((r, r * .8, r), 7).at((x, y, z)), BLACK, SKIN, by_height)
    # A bell under the chin, and a tail with a tuft.
    bell = V(0, -.34, 1.5)
    k.add(cone(.13, .06, .16, sides=10, bevel=.03).at(bell), YELLOW, CHROME, "d_throat")
    k.add(ball(.045, 4).at(bell - V(0, 0, .1)), IRON, STEEL, "d_throat")
    k.pivots["d_throat"] = bell + V(0, .04, .12)
    joints = [V(0, .78, 1.3), V(0, 1.06, 1.5), V(0, 1.3, 1.38)]
    path = bend(joints, 5)
    k.add(tube(path, .04, 6), WHITE, SKIN, chain(["d_tail_a", "d_tail_b"], joints, overlap=.9))
    k.add(ball((.09, .13, .09), 6).at(joints[2]), BLACK, SKIN, "d_tail_b")
    k.pivots.update(d_tail_a=joints[0], d_tail_b=joints[1])
    build_driver_parts(k, trim, WHITE, feet=BLACK)


def kart(number, body, trim, spring, driver):
    k = Maker()
    build_body(k, body, trim)
    build_face(k, body)
    for name, side, y, r in WHEELS:
        build_wheel(k, name, side, y, r, trim, spring)
    driver(k, trim)
    k.numbers.update(front_radius=.40, back_radius=.50)
    # A bone that nothing set turns around the place of the bone it sits on.
    for name, parent in BONES:
        if name not in k.pivots:
            k.pivots[name] = k.pivots.get(parent, V(0, 0, 0))
    whole = join(k.shapes)
    names = [name for name, _ in BONES]
    corners, triangles = write_glb(os.path.join(OUT, f"kart_{number}.glb"), whole, names)
    write_rig(os.path.join(OUT, f"kart_{number}.rig"), driver.__name__, BONES, k.pivots, k.points, k.numbers)
    print(f"kart_{number}: {triangles} triangles, {corners} corners, {len(names)} bones")


os.makedirs(OUT, exist_ok=True)
for _number, (_body, _trim, _spring, _driver) in enumerate((
        (RED, WHITE, YELLOW, duck), (TEAL, YELLOW, ORANGE, pig), (PURPLE, LIME, YELLOW, frog), (YELLOW, RED, BLUE, cow),
        (BLUE, ORANGE, YELLOW, duck), (ORANGE, WHITE, TEAL, pig), (PINK, TEAL, YELLOW, frog), (GREEN, PINK, ORANGE, cow))):
    if len(sys.argv) > 2 and str(_number) not in sys.argv[2:]:
        continue
    kart(_number, _body, _trim, _spring, _driver)
