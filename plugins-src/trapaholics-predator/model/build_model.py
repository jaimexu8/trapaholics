"""Generates the BetterModel blueprint for The Predator from its skin.

Usage: python3 build_model.py <skin.png> <out.bbmodel>
"""
import base64
import json
import struct
import sys
import uuid
import zlib

SKIN, OUT = sys.argv[1], sys.argv[2]
NS = uuid.UUID("6f0e6b7c-4a8e-4d55-9a57-2f3e2c1d9b10")


def uid(*parts):
    return str(uuid.uuid5(NS, "/".join(parts)))


def side_uv(u, v, w, d, y0, y1):
    top = v + d
    return {
        "north": [u + d, top + y0, u + d + w, top + y1],
        "east": [u, top + y0, u + d, top + y1],
        "south": [u + 2 * d + w, top + y0, u + 2 * d + 2 * w, top + y1],
        "west": [u + d + w, top + y0, u + 2 * d + w, top + y1],
    }


def box_uv(u, v, w, d, h, y0, y1):
    faces = side_uv(u, v, w, d, y0, y1)
    faces["up"] = [u + d + w, v + d, u + d, v]
    faces["down"] = [u + d + 2 * w, v, u + d + w, v + d]
    return faces


elements = []


def cube(bone, name, frm, to, uv, inflate=0.0, texture=0):
    element = {
        "name": name,
        "box_uv": False,
        "render_order": "default",
        "locked": False,
        "allow_mirror_modeling": True,
        "from": frm,
        "to": to,
        "autouv": 0,
        "color": 0,
        "origin": [0, 0, 0],
        "inflate": inflate,
        "faces": {k: {"uv": v, "texture": texture} if v else {"uv": [0, 0, 0, 0], "texture": None}
                  for k, v in uv.items()},
        "type": "cube",
        "uuid": uid(bone, name),
    }
    elements.append(element)
    return element["uuid"]


def limb(bone, base, overlay, x0, x1, z, y_lo, y_hi, rows, w=4, d=4):
    frm, to = [x0, y_lo, -z], [x1, y_hi, z]
    return [
        cube(bone, "skin", frm, to, box_uv(*base, w, d, 12, *rows)),
        cube(bone, "overlay", frm, to, box_uv(*overlay, w, d, 12, *rows), 0.25),
    ]


HIP, NECK, SHOULDER, KNEE, ELBOW = 20, 34, 33, 10, 20
LEG_HALF, ARM_HALF, TORSO_HALF = 1.75, 1.5, 1.75
UPPER, LOWER = (0, 6), (6, 12)

R_ARM, R_SLEEVE = (40, 16), (40, 32)
L_ARM, L_SLEEVE = (32, 48), (48, 48)
R_LEG, R_PANTS = (0, 16), (0, 32)
L_LEG, L_PANTS = (16, 48), (0, 48)

bones = {}


def bone(name, origin, children):
    bones[name] = origin
    return {"name": name, "origin": origin, "uuid": uid(name), "children": children}


HEAD_HALF, HEAD_HEIGHT = 3.5, 9.5
FACE_PX_W, FACE_PX_H = 2 * HEAD_HALF / 8, HEAD_HEIGHT / 8
EYE_ROW, EYE_COLUMNS = 4, ((1, 2), (5, 6))
EYE_DEPTH = 0.05


def eye(name, first, last):
    x_left = HEAD_HALF - first * FACE_PX_W
    x_right = HEAD_HALF - (last + 1) * FACE_PX_W
    y_top = NECK + HEAD_HEIGHT - EYE_ROW * FACE_PX_H
    z = -HEAD_HALF - 0.01
    return cube("glow_eyes", name, [x_right, y_top - FACE_PX_H, z - EYE_DEPTH], [x_left, y_top, z],
                {"north": [0, 0, 4, 4], "east": None, "south": None, "west": None, "up": None, "down": None}, texture=1)


eyes = bone("glow_eyes", [0, NECK, 0], [eye("right", *EYE_COLUMNS[0]), eye("left", *EYE_COLUMNS[1])])
head = bone("hi_head", [0, NECK, 0], [
    cube("hi_head", "skin", [-HEAD_HALF, NECK, -HEAD_HALF], [HEAD_HALF, NECK + HEAD_HEIGHT, HEAD_HALF],
         box_uv(0, 0, 8, 8, 8, 0, 8)),
    cube("hi_head", "overlay", [-HEAD_HALF, NECK, -HEAD_HALF], [HEAD_HALF, NECK + HEAD_HEIGHT, HEAD_HALF],
         box_uv(32, 0, 8, 8, 8, 0, 8), 0.5),
    eyes,
])


def arm(side, sign, base, sleeve):
    x0, x1 = sorted([sign * 3.5, sign * (3.5 + 2 * ARM_HALF)])
    cx = sign * (3.5 + ARM_HALF)
    fore = bone(f"{side}_forearm", [cx, ELBOW, 0],
                limb(f"{side}_forearm", base, sleeve, x0, x1, ARM_HALF, ELBOW - 13, ELBOW, LOWER))
    return bone(f"{side}_arm", [cx, SHOULDER, 0],
                limb(f"{side}_arm", base, sleeve, x0, x1, ARM_HALF, ELBOW, SHOULDER, UPPER) + [fore])


def leg(side, sign, base, pants):
    x0, x1 = sorted([0, sign * 2 * LEG_HALF])
    cx = sign * LEG_HALF
    fore = bone(f"{side}_foreleg", [cx, KNEE, 0],
                limb(f"{side}_foreleg", base, pants, x0, x1, LEG_HALF, 0, KNEE, LOWER))
    return bone(f"{side}_leg", [cx, HIP, 0],
                limb(f"{side}_leg", base, pants, x0, x1, LEG_HALF, KNEE, HIP, UPPER) + [fore])


body = bone("body", [0, HIP, 0], [
    cube("body", "skin", [-3.5, HIP, -TORSO_HALF], [3.5, NECK, TORSO_HALF], box_uv(16, 16, 8, 4, 12, 0, 12)),
    cube("body", "overlay", [-3.5, HIP, -TORSO_HALF], [3.5, NECK, TORSO_HALF], box_uv(16, 32, 8, 4, 12, 0, 12), 0.25),
    head,
    arm("right", 1, R_ARM, R_SLEEVE),
    arm("left", -1, L_ARM, L_SLEEVE),
])
root = bone("root", [0, 0, 0], [body, leg("right", 1, R_LEG, R_PANTS), leg("left", -1, L_LEG, L_PANTS)])


def to_outliner(node):
    return {
        "uuid": node["uuid"],
        "isOpen": True,
        "children": [c if isinstance(c, str) else to_outliner(c) for c in node["children"]],
    }


def to_groups(node, out):
    out.append({
        "uuid": node["uuid"],
        "export": True,
        "locked": False,
        "origin": node["origin"],
        "rotation": [0, 0, 0],
        "color": 0,
        "name": node["name"],
        "children": [],
        "reset": False,
        "shade": True,
        "mirror_uv": False,
        "selected": False,
        "visibility": True,
        "autouv": 0,
        "isOpen": True,
    })
    for c in node["children"]:
        if not isinstance(c, str):
            to_groups(c, out)
    return out


def keys(channel, points, interpolation="catmullrom"):
    return [
        {
            "channel": channel,
            "data_points": [{"x": str(x), "y": str(y), "z": str(z)}],
            "uuid": uid(channel, str(t), str(x), str(y), str(z)),
            "time": t,
            "color": -1,
            "interpolation": interpolation,
        }
        for t, (x, y, z) in points
    ]


def rot(points, interpolation="catmullrom"):
    return keys("rotation", points, interpolation)


def pos(points, interpolation="catmullrom"):
    return keys("position", points, interpolation)


def swing(length, amp, phase=0.0, bias=0.0):
    quarter = length / 4
    values = [bias + amp, bias, bias - amp, bias, bias + amp]
    if phase:
        values = [bias - amp, bias, bias + amp, bias, bias - amp]
    return [(round(i * quarter, 4), (v, 0, 0)) for i, v in enumerate(values)]


ANIMATIONS = {
    "idle": ("loop", 4.0, {
        "body": rot([(0, (-10, 0, 0)), (2, (-13, 0, 0)), (4, (-10, 0, 0))]),
        "hi_head": rot([(0, (10, 0, 0)), (2, (12, 0, 9)), (4, (10, 0, 0))]),
        "right_arm": rot([(0, (-2, 0, 3)), (2, (2, 0, 4)), (4, (-2, 0, 3))]),
        "left_arm": rot([(0, (2, 0, -3)), (2, (-2, 0, -4)), (4, (2, 0, -3))]),
        "right_forearm": rot([(0, (-8, 0, 0)), (4, (-8, 0, 0))]),
        "left_forearm": rot([(0, (-8, 0, 0)), (4, (-8, 0, 0))]),
    }),
    "walk": ("loop", 2.0, {
        "root": pos([(0, (0, 0, 0)), (0.5, (0, -0.8, 0)), (1, (0, 0, 0)), (1.5, (0, -0.8, 0)), (2, (0, 0, 0))]),
        "body": rot([(0, (-12, 0, 0)), (2, (-12, 0, 0))]),
        "hi_head": rot([(0, (12, 0, 6)), (1, (12, 0, -6)), (2, (12, 0, 6))]),
        "right_leg": rot(swing(2.0, 24)),
        "left_leg": rot(swing(2.0, 24, phase=1)),
        "right_foreleg": rot([(0, (0, 0, 0)), (0.5, (22, 0, 0)), (1, (4, 0, 0)), (2, (0, 0, 0))]),
        "left_foreleg": rot([(0, (4, 0, 0)), (1, (0, 0, 0)), (1.5, (22, 0, 0)), (2, (4, 0, 0))]),
        "right_arm": rot(swing(2.0, 12, phase=1)),
        "left_arm": rot(swing(2.0, 12)),
        "right_forearm": rot([(0, (-10, 0, 0)), (2, (-10, 0, 0))]),
        "left_forearm": rot([(0, (-10, 0, 0)), (2, (-10, 0, 0))]),
    }),
    "stare": ("hold", 2.0, {
        "body": rot([(0, (-10, 0, 0)), (2, (-6, 0, 0))]),
        "hi_head": rot([(0, (10, 0, 0)), (1.2, (10, 0, 38)), (1.3, (10, 12, 44)), (1.35, (10, -6, 40)), (2, (8, 0, 46))], "linear"),
        "right_forearm": rot([(0, (-8, 0, 0)), (2, (-28, 0, 0))]),
        "left_forearm": rot([(0, (-8, 0, 0)), (2, (-28, 0, 0))]),
        "right_arm": rot([(0, (0, 0, 3)), (2, (-6, 0, 8))]),
        "left_arm": rot([(0, (0, 0, -3)), (2, (-6, 0, -8))]),
    }),
    "lunge": ("loop", 0.6, {
        "body": rot([(0, (-38, 0, 0)), (0.6, (-38, 0, 0))]),
        "hi_head": rot([(0, (34, 0, 0)), (0.3, (34, 0, 8)), (0.6, (34, 0, 0))]),
        "right_arm": rot([(0, (128, -6, 0)), (0.3, (140, -6, 0)), (0.6, (128, -6, 0))]),
        "left_arm": rot([(0, (140, 6, 0)), (0.3, (128, 6, 0)), (0.6, (140, 6, 0))]),
        "right_forearm": rot([(0, (-12, 0, 0)), (0.3, (-4, 0, 0)), (0.6, (-12, 0, 0))]),
        "left_forearm": rot([(0, (-4, 0, 0)), (0.3, (-12, 0, 0)), (0.6, (-4, 0, 0))]),
        "right_leg": rot(swing(0.6, 42)),
        "left_leg": rot(swing(0.6, 42, phase=1)),
        "right_foreleg": rot([(0, (0, 0, 0)), (0.15, (30, 0, 0)), (0.3, (6, 0, 0)), (0.6, (0, 0, 0))]),
        "left_foreleg": rot([(0, (6, 0, 0)), (0.3, (0, 0, 0)), (0.45, (30, 0, 0)), (0.6, (6, 0, 0))]),
    }),
    "scream": ("hold", 1.4, {
        "body": rot([(0, (-10, 0, 0)), (0.15, (-28, 0, 0)), (1.4, (-24, 0, 0))]),
        "hi_head": rot([(0, (10, 0, 0)), (0.12, (-30, 0, 0)), (0.3, (28, 0, -10)), (0.4, (22, 0, 12)),
                        (0.5, (28, 0, -12)), (0.6, (22, 0, 10)), (0.7, (28, 0, -8)), (1.4, (26, 0, 6))], "linear"),
        "right_arm": rot([(0, (0, 0, 3)), (0.15, (135, -10, 0)), (0.3, (121, -4, 0)), (0.6, (123, -6, 0)),
                          (0.9, (120, -4, 0)), (1.4, (122, -5, 0))]),
        "left_arm": rot([(0, (0, 0, -3)), (0.15, (135, 10, 0)), (0.3, (121, 4, 0)), (0.6, (119, 6, 0)),
                         (0.9, (122, 4, 0)), (1.4, (120, 5, 0))]),
        "right_forearm": rot([(0, (-8, 0, 0)), (0.15, (-20, 0, 0)), (0.3, (-70, 0, 0)), (1.4, (-72, 0, 0))]),
        "left_forearm": rot([(0, (-8, 0, 0)), (0.15, (-20, 0, 0)), (0.3, (-70, 0, 0)), (1.4, (-72, 0, 0))]),
    }),
}


def animation(name, loop, length, animators):
    return {
        "uuid": uid("anim", name),
        "name": name,
        "loop": loop,
        "override": False,
        "length": length,
        "snapping": 24,
        "selected": False,
        "animators": {
            uid(b): {"name": b, "type": "bone", "rotation_global": False, "keyframes": k}
            for b, k in animators.items()
        },
    }


EYE_COLOR = (255, 42, 26, 255)


def solid_png(size, rgba):
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

    row = b"\x00" + bytes(rgba) * size
    header = struct.pack(">IIBBBBB", size, size, 8, 6, 0, 0, 0)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header)
            + chunk(b"IDAT", zlib.compress(row * size)) + chunk(b"IEND", b""))


def texture(name, index, png):
    return {
        "name": name,
        "id": str(index),
        "width": 64,
        "height": 64,
        "uv_width": 64,
        "uv_height": 64,
        "particle": False,
        "render_mode": "default",
        "frame_time": 1,
        "frame_interpolate": False,
        "uuid": uid("texture", name),
        "source": "data:image/png;base64," + base64.b64encode(png).decode(),
    }


with open(SKIN, "rb") as f:
    skin = f.read()

model = {
    "meta": {"format_version": "5.0", "model_format": "free", "box_uv": False},
    "name": "predator",
    "model_identifier": "",
    "visible_box": [1, 3, 0],
    "resolution": {"width": 64, "height": 64},
    "elements": elements,
    "groups": to_groups(root, []),
    "outliner": [to_outliner(root)],
    "textures": [texture("predator.png", 0, skin), texture("eyes.png", 1, solid_png(64, EYE_COLOR))],
    "animations": [animation(n, *a) for n, a in ANIMATIONS.items()],
}

with open(OUT, "w") as f:
    json.dump(model, f, indent=1)
    f.write("\n")
