"""Rave track tooling. Runs inside the image built from scripts/rave/Dockerfile.

  rave.py add <id> <source> [--title T] [--artist A]
      Copy the source into rave/tracks/<id>/, normalize loudness, encode the
      full track and fixed-length segments as mono Ogg Vorbis into the Java
      pack, write rave/tracks/<id>/track.json, then sync.
  rave.py analyze <id>
      Write rave/tracks/<id>/analysis.json: tempo, beats, downbeats, energy, bass, sections.
  rave.py compose <id> [--force]
      Write a baseline rave/tracks/<id>/show.yml from the analysis, then sync.
      Refuses to overwrite an existing show unless --force.
  rave.py assets
      Write the stage's custom models and textures into the Java pack (assets/rave/).
  rave.py stage
      Write the stage schematic and fixtures.yml into the plugin's config.
  rave.py sync
      Regenerate the Java sounds.json, the Bedrock sound_definitions.json and
      the plugin's tracks.yml from every rave/tracks/*/track.json, and copy
      every rave/tracks/*/show.yml to the plugin's shows/, and every analysis bass
      envelope to the plugin's bass/.
"""

import argparse
import json
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path("/repo")
TRACKS = ROOT / "rave" / "tracks"
JAVA_AUDIO = ROOT / "resourcepack" / "assets" / "trapaholics" / "sounds" / "rave"
JAVA_SOUNDS_JSON = ROOT / "resourcepack" / "assets" / "minecraft" / "sounds.json"
BEDROCK_SOUND_DEFINITIONS = ROOT / "resourcepack-bedrock" / "sounds" / "sound_definitions.json"
PLUGIN_DIR = ROOT / "config" / "minecraft" / "plugins" / "trapaholics-rave"
PLUGIN_TRACKS = PLUGIN_DIR / "tracks.yml"
PLUGIN_SHOWS = PLUGIN_DIR / "shows"
PLUGIN_BASS = PLUGIN_DIR / "bass"

SAMPLE_RATE = 44100
SEGMENT_MS = 8000
SEGMENT_SAMPLES = SAMPLE_RATE * SEGMENT_MS // 1000
AUDIO_RADIUS = 76
ATTENUATION_DISTANCE = 104
VORBIS_QUALITY = "5"
LOUDNESS = {"I": -14.0, "TP": -1.5, "LRA": 11.0}
TRACK_ID = re.compile(r"[a-z0-9_]+")


def run(*args: str) -> str:
    return subprocess.run(args, check=True, capture_output=True, text=True).stdout


def probe_tags(source: Path) -> dict[str, str]:
    out = json.loads(run("ffprobe", "-v", "error", "-show_entries", "format_tags=title,artist",
                         "-of", "json", str(source)))
    tags = out.get("format", {}).get("tags", {})
    return {k.lower(): v for k, v in tags.items()}


def measure_loudness(source: Path) -> dict[str, str]:
    target = f"I={LOUDNESS['I']}:TP={LOUDNESS['TP']}:LRA={LOUDNESS['LRA']}"
    proc = subprocess.run(
        ["ffmpeg", "-hide_banner", "-nostats", "-i", str(source), "-ac", "1",
         "-af", f"loudnorm={target}:print_format=json", "-f", "null", "-"],
        check=True, capture_output=True, text=True)
    report = proc.stderr[proc.stderr.rindex("{"):proc.stderr.rindex("}") + 1]
    return json.loads(report)


def normalize_to_wav(source: Path, wav: Path) -> None:
    m = measure_loudness(source)
    loudnorm = (f"loudnorm=I={LOUDNESS['I']}:TP={LOUDNESS['TP']}:LRA={LOUDNESS['LRA']}"
                f":measured_I={m['input_i']}:measured_TP={m['input_tp']}"
                f":measured_LRA={m['input_lra']}:measured_thresh={m['input_thresh']}"
                f":offset={m['target_offset']}:linear=true")
    run("ffmpeg", "-hide_banner", "-loglevel", "error", "-y", "-i", str(source),
        "-ac", "1", "-af", f"{loudnorm},aresample={SAMPLE_RATE}", "-ar", str(SAMPLE_RATE),
        "-c:a", "pcm_s16le", str(wav))


def wav_samples(wav: Path) -> int:
    out = json.loads(run("ffprobe", "-v", "error", "-select_streams", "a:0", "-count_packets",
                         "-show_entries", "stream=duration_ts", "-of", "json", str(wav)))
    return int(out["streams"][0]["duration_ts"])


def encode(wav: Path, out: Path, start: int | None = None, end: int | None = None) -> None:
    trim = [] if start is None else ["-af", f"atrim=start_sample={start}:end_sample={end}"]
    run("ffmpeg", "-hide_banner", "-loglevel", "error", "-y", "-i", str(wav), *trim,
        "-c:a", "libvorbis", "-q:a", VORBIS_QUALITY, "-map_metadata", "-1", str(out))


def add(track_id: str, source: Path, title: str | None, artist: str | None) -> None:
    if not TRACK_ID.fullmatch(track_id):
        sys.exit(f"track id must match {TRACK_ID.pattern}: {track_id!r}")
    if not source.is_file():
        sys.exit(f"source not found: {source}")

    track_dir = TRACKS / track_id
    track_dir.mkdir(parents=True, exist_ok=True)
    stored = track_dir / f"source{source.suffix.lower()}"
    if source.resolve() != stored.resolve():
        with tempfile.NamedTemporaryFile(dir=track_dir, delete=False) as tmp_src:
            tmp_path = Path(tmp_src.name)
        shutil.copyfile(source, tmp_path)
        for old in track_dir.glob("source.*"):
            old.unlink()
        tmp_path.replace(stored)

    tags = probe_tags(stored)
    audio_dir = JAVA_AUDIO / track_id
    shutil.rmtree(audio_dir, ignore_errors=True)
    audio_dir.mkdir(parents=True)

    with tempfile.TemporaryDirectory() as tmp:
        wav = Path(tmp) / "track.wav"
        normalize_to_wav(stored, wav)
        samples = wav_samples(wav)
        encode(wav, audio_dir / "full.ogg")
        segments = -(-samples // SEGMENT_SAMPLES)
        for i in range(segments):
            start = i * SEGMENT_SAMPLES
            encode(wav, audio_dir / f"seg-{i:03d}.ogg", start, min(start + SEGMENT_SAMPLES, samples))

    meta = {
        "id": track_id,
        "title": title or tags.get("title") or track_id,
        "artist": artist or tags.get("artist") or "",
        "duration_ms": samples * 1000 // SAMPLE_RATE,
        "segment_ms": SEGMENT_MS,
        "segments": segments,
    }
    (track_dir / "track.json").write_text(json.dumps(meta, indent=2, ensure_ascii=False) + "\n")
    print(f"{track_id}: {meta['artist']} - {meta['title']}, {meta['duration_ms'] / 1000:.1f}s, {segments} segments")
    sync()


def load_tracks() -> list[dict]:
    tracks = [json.loads(p.read_text()) for p in sorted(TRACKS.glob("*/track.json"))]
    for t in tracks:
        if t["segment_ms"] != SEGMENT_MS:
            sys.exit(f"{t['id']}: encoded with segment_ms {t['segment_ms']}, expected {SEGMENT_MS}; re-run add")
    return tracks


def sound_names(track: dict) -> list[tuple[str, str]]:
    names = [("full", "full")]
    names += [(f"seg.{i:03d}", f"seg-{i:03d}") for i in range(track["segments"])]
    return [(f"rave.{track['id']}.{event}", f"rave/{track['id']}/{file}") for event, file in names]


def write_json(path: Path, data: dict) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n")


def sync() -> None:
    tracks = load_tracks()

    java = {}
    bedrock = {}
    for track in tracks:
        for event, file in sound_names(track):
            java[event] = {"sounds": [{"name": f"trapaholics:{file}", "stream": True,
                                       "attenuation_distance": ATTENUATION_DISTANCE}]}
            bedrock[event] = {"category": "record", "max_distance": float(ATTENUATION_DISTANCE),
                              "sounds": [{"name": f"sounds/{file}", "stream": True}]}
    write_json(JAVA_SOUNDS_JSON, java)
    write_json(BEDROCK_SOUND_DEFINITIONS, {"format_version": "1.14.0", "sound_definitions": bedrock})

    lines = [
        "# Generated by scripts/rave/rave.py from rave/tracks/*/track.json. Do not edit.",
        f"segment-ms: {SEGMENT_MS}",
        f"audio-radius: {AUDIO_RADIUS}",
        "tracks:" if tracks else "tracks: {}",
    ]
    for t in tracks:
        lines += [
            f"  {t['id']}:",
            f"    title: {json.dumps(t['title'], ensure_ascii=False)}",
            f"    artist: {json.dumps(t['artist'], ensure_ascii=False)}",
            f"    duration-ms: {t['duration_ms']}",
        ]
    PLUGIN_TRACKS.parent.mkdir(parents=True, exist_ok=True)
    PLUGIN_TRACKS.write_text("\n".join(lines) + "\n")

    PLUGIN_SHOWS.mkdir(parents=True, exist_ok=True)
    for stale in PLUGIN_SHOWS.glob("*.yml"):
        stale.unlink()
    shows = 0
    for t in tracks:
        show = TRACKS / t["id"] / "show.yml"
        if show.is_file():
            shutil.copyfile(show, PLUGIN_SHOWS / f"{t['id']}.yml")
            shows += 1

    PLUGIN_BASS.mkdir(parents=True, exist_ok=True)
    for stale in PLUGIN_BASS.glob("*.yml"):
        stale.unlink()
    bass_count = 0
    for t in tracks:
        analysis_file = TRACKS / t["id"] / "analysis.json"
        if not analysis_file.is_file():
            continue
        bass = json.loads(analysis_file.read_text()).get("bass")
        if not isinstance(bass, dict) or not bass.get("values"):
            continue
        rate = int(bass.get("rate", 0))
        values = ", ".join(str(v) for v in bass["values"])
        (PLUGIN_BASS / f"{t['id']}.yml").write_text(
            f"# Generated by scripts/rave/rave.py from rave/tracks/{t['id']}/analysis.json.\n"
            f"rate: {rate}\n"
            f"values: [{values}]\n"
        )
        bass_count += 1
    print(f"synced {len(tracks)} track(s), {shows} show(s), {bass_count} bass curve(s)")


def track_dir(track_id: str) -> Path:
    path = TRACKS / track_id
    if not (path / "track.json").is_file():
        sys.exit(f"unknown track {track_id!r}: add it first")
    return path


def analyze_track(track_id: str) -> None:
    from analyze import analyze

    path = track_dir(track_id)
    source = next(path.glob("source.*"))
    result = analyze(source)
    write_json(path / "analysis.json", result)
    levels = ", ".join(f"{s['start']:.0f}s {s['level']}{' DROP' if s['drop'] else ''}" for s in result["sections"])
    print(f"{track_id}: {result['tempo']} BPM, {len(result['beats'])} beats, sections: {levels}")


def compose_track(track_id: str, force: bool) -> None:
    from compose import compose, to_yaml

    path = track_dir(track_id)
    show = path / "show.yml"
    if show.exists() and not force:
        sys.exit(f"{show.relative_to(ROOT)} exists; pass --force to replace it")
    analysis_file = path / "analysis.json"
    if not analysis_file.is_file():
        sys.exit(f"no analysis for {track_id}: run analyze first")
    analysis = json.loads(analysis_file.read_text())
    cues = compose(analysis)
    show.write_text(to_yaml(track_id, analysis, cues))
    print(f"{track_id}: wrote {len(cues)} cues")
    sync()


def main() -> None:
    parser = argparse.ArgumentParser()
    sub = parser.add_subparsers(dest="command", required=True)
    p_add = sub.add_parser("add")
    p_add.add_argument("id")
    p_add.add_argument("source", type=Path)
    p_add.add_argument("--title")
    p_add.add_argument("--artist")
    sub.add_parser("analyze").add_argument("id")
    p_compose = sub.add_parser("compose")
    p_compose.add_argument("id")
    p_compose.add_argument("--force", action="store_true")
    sub.add_parser("assets")
    sub.add_parser("stage")
    sub.add_parser("sync")
    args = parser.parse_args()
    if args.command == "add":
        add(args.id, args.source, args.title, args.artist)
    elif args.command == "analyze":
        analyze_track(args.id)
    elif args.command == "compose":
        compose_track(args.id, args.force)
    elif args.command == "assets":
        import assets
        assets.build()
    elif args.command == "stage":
        import stage
        stage.build()
    else:
        sync()


if __name__ == "__main__":
    main()
