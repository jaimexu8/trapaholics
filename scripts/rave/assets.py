"""Custom models and textures for the rave stage, written into the Java resource pack under
assets/rave/. Models are item models shown by the plugin on item display entities.

Every model is built around the entity origin at (8, 8, 8) and faces +z (forward). Faces with
tintindex 0 take their color from the item's custom_model_data colors (the plugin sets them).
"""

import json
import math
import random
import struct
import zlib
from pathlib import Path

ASSETS = Path("/repo/resourcepack/assets/rave")
SKINS = Path("/repo/config/minecraft/plugins/FancyNpcs/skins")
FULL_UV = [0, 0, 16, 16]
FACES = ("north", "south", "east", "west", "up", "down")


# ---- textures ---------------------------------------------------------------------------

def png(width: int, height: int, pixels: list[tuple[int, int, int, int]]) -> bytes:
    raw = b"".join(b"\x00" + b"".join(struct.pack("BBBB", *pixels[y * width + x]) for x in range(width))
                   for y in range(height))

    def chunk(kind: bytes, data: bytes) -> bytes:
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)

    header = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b"")


def clamp(v: float) -> int:
    return max(0, min(255, int(round(v))))


def texture(name: str, draw, size: int = 16, frames: int = 1, frametime: int = 2) -> None:
    rng = random.Random(name)
    pixels = []
    for f in range(frames):
        for y in range(size):
            for x in range(size):
                pixels.append(tuple(clamp(c) for c in draw(x, y, f, rng)))
    path = ASSETS / "textures" / "item" / f"{name}.png"
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(png(size, size * frames, pixels))
    meta = path.with_suffix(".png.mcmeta")
    if frames > 1:
        meta.write_text(json.dumps({"animation": {"frametime": frametime, "interpolate": True}}) + "\n")
    elif meta.exists():
        meta.unlink()


def streak(x: int, y: int, f: int, frames: int, seed: int) -> float:
    # A bright band pattern that scrolls along the beam, like the beacon beam texture.
    phase = (y + f * 16 / frames) / 16 * 2 * math.pi
    return 0.5 + 0.25 * math.sin(phase * 2 + seed) + 0.25 * math.sin(phase * 3 + x * 0.7 + seed)


def textures() -> None:
    texture("beam_core", lambda x, y, f, r: (255, 255, 255, 215 + 40 * streak(x, y, f, 8, 1)), frames=8)
    texture("beam_glow", lambda x, y, f, r: (255, 255, 255, 40 + 45 * streak(x, y, f, 8, 2)), frames=8)
    texture("spot_glow", lambda x, y, f, r: (255, 255, 255, 22 + 22 * streak(x, y, f, 8, 3)), frames=8, frametime=3)

    def metal(base):
        def draw(x, y, f, r):
            edge = x in (0, 15) or y in (0, 15)
            v = base + r.uniform(-6, 6) + (18 if edge else 0)
            return (v, v, v + 4, 255)
        return draw

    texture("metal_dark", metal(38))
    texture("metal_mid", metal(70))

    def aluminium(x, y, f, r):
        v = 196 + r.uniform(-8, 8) - (30 if x in (0, 15) else 0) + (25 if x in (5, 6) else 0)
        return (v, v + 2, v + 6, 255)

    texture("truss", aluminium)

    def lens(x, y, f, r):
        d = math.hypot(x - 7.5, y - 7.5) / 7.5
        v = 255 - 90 * d ** 2
        ring = 40 if 0.82 < d < 0.98 else 0
        return (v - ring, v - ring, v - ring, 255)

    texture("lens", lens)
    texture("aperture", lambda x, y, f, r: (255, 255, 255, 255))

    def speaker_front(x, y, f, r):
        v = 14 + r.uniform(-3, 3)
        for cy in (3.9, 11.6):
            d = math.hypot(x - 7.5, y - cy)
            if d < 1.2:
                v = 150
            elif d < 3.2:
                v = 40 + 22 * (d - 1.2)
            elif d < 3.9:
                v = 125
        return (v, v, v, 255)

    texture("speaker_front", speaker_front)

    def speaker_side(x, y, f, r):
        v = 26 + r.uniform(-4, 4) + (10 if (x + y) % 4 == 0 else 0)
        return (v, v, v, 255)

    texture("speaker_side", speaker_side)

    def vents(x, y, f, r):
        v = 34 + r.uniform(-4, 4) - (14 if y % 3 == 0 and 2 < x < 13 else 0)
        return (v, v, v + 3, 255)

    texture("vents", vents)

    def platter(x, y, f, r):
        d = math.hypot(x - 7.5, y - 7.5)
        if d < 1.6:
            return (220, 60, 200, 255)
        if d < 5.6:
            groove = 8 * math.sin(d * 3.5)
            return (24 + groove, 24 + groove, 30 + groove, 255)
        if d < 6.5:
            return (40, 220, 245, 255)
        v = 30 + r.uniform(-3, 3)
        return (v, v, v + 4, 255)

    texture("dj_platter", platter)

    def mixer(x, y, f, r):
        if x in (3, 6, 9, 12) and 4 <= y <= 13:
            return (210, 215, 225, 255) if y == (6 + (x % 5)) else (16, 16, 20, 255)
        if 1 <= y <= 2 and 2 <= x <= 13:
            return (50, 235, 190, 255) if x % 2 == 0 else (235, 65, 210, 255)
        v = 32 + r.uniform(-3, 3)
        return (v, v, v + 4, 255)

    texture("dj_mixer", mixer)


# ---- models -----------------------------------------------------------------------------

def box(frm, to, tex, tint=False, rotation=None, faces=FACES, face_textures=None):
    element = {"from": list(frm), "to": list(to), "shade": False, "faces": {}}
    for face in faces:
        spec = {"uv": FULL_UV, "texture": "#" + (face_textures or {}).get(face, tex)}
        if tint:
            spec["tintindex"] = 0
        element["faces"][face] = spec
    if rotation:
        element["rotation"] = rotation
    return element


def model(name: str, textures_used: dict, elements: list, tinted: bool = False) -> None:
    textures_map = {key: f"rave:item/{value}" for key, value in textures_used.items()}
    textures_map["particle"] = next(iter(textures_map.values()))
    path = ASSETS / "models" / "item" / f"{name}.json"
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps({"textures": textures_map, "elements": elements}, indent=1) + "\n")

    definition = {"type": "minecraft:model", "model": f"rave:item/{name}"}
    if tinted:
        definition["tints"] = [{"type": "minecraft:custom_model_data", "index": 0, "default": 0xFFFFFF}]
    item = ASSETS / "items" / f"{name}.json"
    item.parent.mkdir(parents=True, exist_ok=True)
    item.write_text(json.dumps({"model": definition}, indent=1) + "\n")


def models() -> None:
    # Beams start at the origin and run one block along +z; the plugin scales z to the length
    # and x/y so the 2 px core is as wide as the cue's width.
    model("laser_beam", {"core": "beam_core", "glow": "beam_glow"}, [
        box((7, 7, 8), (9, 9, 24), "core", tint=True, faces=("north", "east", "west", "up", "down")),
        box((5, 5, 8), (11, 11, 24), "glow", tint=True, faces=("east", "west", "up", "down")),
    ], tinted=True)
    model("spot_beam", {"glow": "spot_glow"}, [
        box((7, 7, 8), (9, 9, 24), "glow", tint=True, faces=("east", "west", "up", "down")),
        box((6.5, 6.5, 8), (9.5, 9.5, 24), "glow", tint=True, faces=("east", "west", "up", "down")),
        box((6, 6, 8), (10, 10, 24), "glow", tint=True, faces=("east", "west", "up", "down")),
    ], tinted=True)

    # Laser projector: the aperture is at the origin, the body sits behind it.
    model("laser_emitter", {"body": "metal_dark", "vents": "vents"}, [
        box((3, 4.5, -5), (13, 11, 7.5), "body", face_textures={"up": "vents", "east": "vents", "west": "vents"}),
        box((2.5, 4, 7.5), (13.5, 11.5, 8), "body"),
    ])
    model("laser_aperture", {"aperture": "aperture"}, [
        box((6.5, 7, 8), (9.5, 9, 8.2), "aperture", tint=True),
    ], tinted=True)

    # Moving head, hung under a truss: the yoke turns with yaw only, the head with yaw and pitch.
    # Both pivot on the origin, the center of the head.
    model("moving_head_base", {"body": "metal_dark", "mid": "metal_mid"}, [
        box((3, 15, 3), (13, 17, 13), "mid"),
        box((7, 13, 7), (9, 15, 9), "body"),
        box((2, 12, 6.5), (14, 13, 9.5), "body"),
        box((2, 3, 6.5), (3.2, 12, 9.5), "body"),
        box((12.8, 3, 6.5), (14, 12, 9.5), "body"),
    ])
    model("moving_head", {"body": "metal_dark", "vents": "vents"}, [
        box((4, 4, 2), (12, 12, 12), "body", face_textures={"up": "vents", "down": "vents", "north": "vents"}),
        box((3.5, 3.5, 12), (12.5, 12.5, 13), "body"),
    ])
    model("moving_head_lens", {"lens": "lens"}, [
        box((4.5, 4.5, 13), (11.5, 11.5, 13.3), "lens", tint=True, faces=("south",)),
    ], tinted=True)

    model("speaker", {"front": "speaker_front", "side": "speaker_side"}, [
        box((1, 0, 2), (15, 16, 14), "side", face_textures={"south": "front"}),
    ])

    # Box truss segment along y, one block tall: four chords, a rung frame at each end and a
    # zigzag brace on every side.
    lo, hi, t = 3.0, 13.0, 1.5
    truss = [box((x, 0, z), (x + t, 16, z + t), "metal") for x in (lo, hi - t) for z in (lo, hi - t)]
    for y in (0, 16 - t):
        truss += [box((lo, y, z), (hi, y + t, z + t), "metal") for z in (lo, hi - t)]
        truss += [box((x, y, lo + t), (x + t, y + t, hi - t), "metal") for x in (lo, hi - t)]
    half = (hi - lo - 2 * t) * math.sqrt(2) / 2
    for i, cy in enumerate((4.0, 12.0)):
        angle = 45 if i == 0 else -45
        for z in (lo, hi - t):
            truss.append(box((7.4, cy - half, z + 0.2), (8.6, cy + half, z + t - 0.2), "metal",
                             rotation={"origin": [8, cy, z + t / 2], "axis": "z", "angle": angle}))
        for x in (lo, hi - t):
            truss.append(box((x + 0.2, cy - half, 7.4), (x + t - 0.2, cy + half, 8.6), "metal",
                             rotation={"origin": [x + t / 2, cy, 8], "axis": "x", "angle": angle}))
    model("truss", {"metal": "truss"}, truss)

    # Dual-platter DJ controller + 4-channel mixer + crowd-facing LED bar on the booth counter.
    model("dj_deck", {"body": "metal_dark", "mid": "metal_mid", "platter": "dj_platter",
                      "mixer": "dj_mixer", "led": "aperture"}, [
        box((-6, 8, 2), (22, 9.6, 14), "body"),
        box((-5, 9.6, 3), (3, 10.1, 11), "mid", face_textures={"up": "platter"}),
        box((4, 9.6, 3), (12, 10.1, 13), "mid", face_textures={"up": "mixer"}),
        box((13, 9.6, 3), (21, 10.1, 11), "mid", face_textures={"up": "platter"}),
        box((-5.5, 8.4, 14), (21.5, 9.2, 14.3), "led", faces=("south",)),
    ])


def dj_skin() -> None:
    pixels = [(0, 0, 0, 0)] * (64 * 64)

    def fill(x0: int, y0: int, w: int, h: int, rgba: tuple[int, int, int, int]) -> None:
        for yy in range(y0, y0 + h):
            for xx in range(x0, x0 + w):
                pixels[yy * 64 + xx] = rgba

    def cuboid(u: int, v: int, w: int, h: int, d: int, color: tuple[int, int, int, int]) -> None:
        fill(u + d, v, w, d, color)
        fill(u + d + w, v, w, d, color)
        fill(u, v + d, d, h, color)
        fill(u + d, v + d, w, h, color)
        fill(u + d + w, v + d, d, h, color)
        fill(u + 2 * d + w, v + d, w, h, color)

    skin_tone = (214, 166, 132, 255)
    hair = (22, 20, 30, 255)
    jacket = (24, 24, 34, 255)
    jacket_hi = (38, 38, 54, 255)
    pants = (20, 22, 30, 255)
    cyan = (40, 225, 245, 255)
    magenta = (232, 56, 205, 255)
    sole = (235, 240, 248, 255)

    # Opaque unused top-left pixels prevent MineSkin hash collisions with stale uploads.
    pixels[0] = (19, 7, 42, 255)
    pixels[1] = (42, 19, 77, 255)

    # Head + face + visor + 3D headphones on hat layer.
    cuboid(0, 0, 8, 8, 8, hair)
    fill(8, 9, 8, 7, skin_tone)
    fill(8, 10, 8, 2, (16, 16, 24, 255))
    fill(9, 11, 3, 1, cyan)
    fill(12, 11, 3, 1, magenta)
    fill(10, 14, 4, 1, (176, 128, 102, 255))
    fill(40, 2, 8, 3, jacket_hi)
    fill(33, 10, 5, 5, jacket_hi)
    fill(34, 11, 3, 3, magenta)
    fill(50, 10, 5, 5, jacket_hi)
    fill(51, 11, 3, 3, cyan)

    # Torso + neon equalizer graphic + jacket trim overlay.
    cuboid(16, 16, 8, 12, 4, jacket)
    for idx, bar_h in enumerate((3, 6, 4, 5)):
        col = cyan if idx % 2 == 0 else magenta
        fill(20 + idx * 2, 28 - bar_h, 2, bar_h, col)
    fill(20, 36, 2, 12, jacket_hi)
    fill(26, 36, 2, 12, jacket_hi)

    # Arms + neon cuffs + hands.
    for u, v in ((40, 16), (32, 48)):
        cuboid(u, v, 4, 12, 4, jacket)
        fill(u, v + 12, 16, 1, cyan if u == 40 else magenta)
        fill(u, v + 13, 16, 3, skin_tone)
        fill(u + 8, v, 4, 4, skin_tone)

    # Legs + sneakers.
    for u, v in ((0, 16), (16, 48)):
        cuboid(u, v, 4, 12, 4, pants)
        fill(u, v + 14, 16, 1, magenta if u == 0 else cyan)
        fill(u, v + 15, 16, 1, sole)
        fill(u + 8, v, 4, 4, sole)

    SKINS.mkdir(parents=True, exist_ok=True)
    (SKINS / "rave_dj.png").write_bytes(png(64, 64, pixels))


def build() -> None:
    textures()
    models()
    dj_skin()
    names = sorted(p.stem for p in (ASSETS / "items").glob("*.json"))
    print(f"wrote {len(names)} models ({', '.join(names)}) and rave_dj.png")
