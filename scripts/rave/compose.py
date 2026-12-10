"""Baseline show from a track's analysis: energy picks the motion, sections change colors, the
4 bars before each drop build tension, and drops and downbeats fire fireworks. Meant as a starting point to refine by hand or with an agent.

Fixture groups used (see the plugin's fixtures.yml): lasers, heads, mortars, mortars_left,
mortars_right, stage, beacons.
"""

import json

PALETTE = ["magenta", "cyan", "purple", "lime", "pink", "light_blue", "orange", "blue"]
SHAPES = ["burst", "star", "ball_large", "ball"]
LASER = {
    "low": {"yaw": [-30, 30], "pitch": -60, "beats": 8, "phase": 0.0, "spread": 20},
    "mid": {"yaw": [-45, 45], "pitch": -40, "beats": 4, "phase": 0.125, "spread": 30},
    "high": {"yaw": [-60, 60], "pitch": -30, "beats": 2, "phase": 0.25, "spread": 40},
}
# Moving heads hang over the stage front and wash the crowd (positive pitch points down).
HEADS = {
    "low": {"yaw": [-15, 15], "pitch": 40, "beats": 16, "phase": 0.0, "spread": 50},
    "mid": {"yaw": [-30, 30], "pitch": 32, "beats": 8, "phase": 0.25, "spread": 60},
    "high": {"yaw": [-45, 45], "pitch": 25, "beats": 4, "phase": 0.5, "spread": 70},
}
HEAD_BEAM = {"length": 56, "width": 1.2}


def compose(analysis: dict) -> list[dict]:
    beat = 60.0 / analysis["tempo"]
    downbeats = analysis["downbeats"]
    beats = analysis["beats"]
    cues = []

    sections = analysis["sections"]
    for i, section in enumerate(sections):
        start, end, level = section["start"], section["end"], section["level"]
        color = PALETTE[i % len(PALETTE)]
        accent = PALETTE[(i + 3) % len(PALETTE)]
        style = LASER[level]
        full_build_up = i + 1 < len(sections) and sections[i + 1]["drop"] and start >= round(end - 16 * beat, 3)

        cues.append({"t": start, "effect": "beacon", "fixtures": "beacons", "color": color})
        if not full_build_up:
            cues.append({"t": start, "effect": "laser", "fixtures": "lasers", "color": color, "motion": "sweep",
                         "yaw": style["yaw"], "pitch": style["pitch"],
                         "period": round(max(0.4, style["beats"] * beat), 3),
                         "phase": style["phase"], "spread": style["spread"]})
            heads = HEADS[level]
            cues.append({"t": start, "effect": "laser", "fixtures": "heads", "color": accent, "motion": "sweep",
                         "yaw": heads["yaw"], "pitch": heads["pitch"],
                         "period": round(max(0.4, heads["beats"] * beat), 3),
                         "phase": heads["phase"], "spread": heads["spread"], **HEAD_BEAM})

        if section["drop"]:
            cues.append({"t": start, "effect": "firework", "fixtures": "mortars", "shape": "ball_large",
                         "colors": [color, "white"], "fade": [accent], "height": 26,
                         "trail": True, "flicker": True})

        bars = [d for d in downbeats if start <= d < end and not (section["drop"] and d == start)]
        if level == "high":
            for n, t in enumerate(bars):
                side = "mortars_left" if n % 2 == 0 else "mortars_right"
                cues.append({"t": t, "effect": "firework", "fixtures": side, "shape": SHAPES[n % len(SHAPES)],
                             "colors": [color if n % 2 == 0 else accent], "height": 20 + (n % 3) * 3})
            for t in (b for b in beats if start <= b < end):
                cues.append({"t": t, "effect": "particles", "fixtures": "stage", "type": "end_rod",
                             "count": 12, "spread": 1.5, "speed": 0.08})
        elif level == "mid":
            for n, t in enumerate(bars[::2]):
                side = "mortars_left" if n % 2 == 0 else "mortars_right"
                cues.append({"t": t, "effect": "firework", "fixtures": side, "shape": "ball",
                             "colors": [color], "height": 18})
            for t in bars:
                cues.append({"t": t, "effect": "particles", "fixtures": "stage", "type": "dust",
                             "color": color, "count": 20, "spread": 1.2, "size": 1.5})

    for i, section in enumerate(sections):
        if section["drop"] and i > 0:
            cues.extend(_build_up(analysis, sections[i - 1]["start"], section["start"],
                                  PALETTE[(i - 1) % len(PALETTE)], beat))

    cues.append({"t": analysis["duration"], "effect": "laser", "fixtures": "lasers", "color": "off"})
    cues.append({"t": analysis["duration"], "effect": "laser", "fixtures": "heads", "color": "off"})
    cues.append({"t": analysis["duration"], "effect": "beacon", "fixtures": "beacons", "color": "off"})
    cues.sort(key=lambda c: c["t"])
    return cues


def _build_up(analysis: dict, min_start: float, drop: float, color: str, beat: float) -> list[dict]:
    start = max(min_start, drop - 16 * beat)
    cues = [{"t": round(start, 3), "effect": "laser", "fixtures": "lasers", "color": color, "motion": "sweep",
             "yaw": [-20, 20], "pitch": -75, "period": round(max(0.4, 2 * beat), 3), "phase": 0.5,
             "spread": 10},
            {"t": round(start, 3), "effect": "laser", "fixtures": "heads", "color": "white", "motion": "sweep",
             "yaw": [-10, 10], "pitch": -60, "period": round(max(0.4, 4 * beat), 3), "phase": 0.5,
             "spread": 30, **HEAD_BEAM}]
    for t in (b for b in analysis["beats"] if start <= b < drop):
        cues.append({"t": t, "effect": "particles", "fixtures": "stage", "type": "end_rod",
                     "count": 6, "spread": 0.4, "speed": 0.15})
    return cues


def to_yaml(track_id: str, analysis: dict, cues: list[dict]) -> str:
    lines = [
        f"# Show for {track_id}. Baseline from scripts/rave/rave.sh compose; edit freely.",
        f"# Tempo {analysis['tempo']} BPM. Times are seconds from the start of the track.",
        "cues:",
    ]
    lines += [f"  - {json.dumps(c, ensure_ascii=False)}" for c in cues]
    return "\n".join(lines) + "\n"
