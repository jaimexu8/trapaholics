# Rave venue: implementation plan

A venue on the server that plays a playlist 24/7 with music and a light show
synced to it. Players walk up at any time: they see the show from as far as
their client renders the venue and hear the music inside an audio range, like a
jukebox. Java Edition gets the full experience; Bedrock gets a reduced show and
must never break the server or the client.

## Goals and priorities

1. Java quality first. No Java compromise for Bedrock's sake.
2. Always on: the playlist runs on a clock whether or not anyone is there.
3. Zero cost when nobody can see the venue.
4. Bedrock floor: the server keeps working, Bedrock players hear the music and
   see fireworks, beacon beams and supported particles. Display-entity effects
   are Java only.

## Architecture

```
track.mp3 ──► rave.sh add (ffmpeg) ──► full.ogg + 8 s segments ──► Java + Bedrock packs
          └─► rave.sh analyze (librosa) ──► analysis.json ──► rave.sh compose ──► show.yml (refined by agent)
                                                           │
plugin trapaholics-rave: PlaylistClock ─► ShowRunner ─► ShowDirector (packets per viewer)
                                       └► AudioDirector ─► playSound per listener
```

Analysis and show authoring happen once per track, offline. The plugin only
plays back: it never decodes or analyzes audio.

## Repository layout

Everything is tracked in git, audio included (the owner has permission to
redistribute the tracks).

| Path | Contents |
|---|---|
| `rave/tracks/<id>/source.mp3` | the track as provided |
| `rave/tracks/<id>/track.json` | title, artist, duration, segment length and count (written by `rave.sh add`) |
| `rave/tracks/<id>/analysis.json` | tempo, beats, downbeats, onsets, energy curve, sections (`rave.sh analyze`) |
| `rave/tracks/<id>/show.yml` | the cue timeline the plugin plays (`rave.sh compose`, then refined) |
| `resourcepack/assets/trapaholics/sounds/rave/<id>/` | `full.ogg`, `seg-NNN.ogg` (generated) |
| `resourcepack/assets/minecraft/sounds.json` | Java sound events (generated) |
| `resourcepack-bedrock/sounds/sound_definitions.json` | Bedrock sounds (generated); the pack build copies the Java oggs in |
| `config/minecraft/plugins/trapaholics-rave/tracks.yml` | track list for the plugin (generated) |
| `config/minecraft/plugins/trapaholics-rave/config.yml` | playlist order, gap, exit margin |
| `config/minecraft/plugins/trapaholics-rave/shows/<id>.yml` | copy of each `show.yml` for the plugin (generated) |
| `scripts/rave/` | tool image (Dockerfile), `rave.sh` wrapper, `rave.py`, `analyze.py`, `compose.py`, `requirements.txt` |
| `plugins-src/trapaholics-rave/` | the Paper plugin (Gradle, Java 25, JUnit) |

## Components

### 1. Audio tooling (`scripts/rave/`)

- Runs in a pinned Docker image (Python, ffmpeg; librosa added in phase 3),
  like the plugin builder, so nothing is installed on the host.
- `scripts/rave/rave.sh add <id> <file> [--title T] [--artist A]`:
  - normalizes loudness (two-pass EBU R128 to -14 LUFS, linear) so tracks
    play at the same level.
  - converts to mono Ogg Vorbis at `-q:a 5`. Mono is required for distance
    attenuation on Java.
  - writes `full.ogg` and sample-exact 8 s segments `seg-000.ogg ...`.
  - writes `track.json` with the exact duration.
- Then (also `rave.sh sync`) regenerates the sound registrations and
  `tracks.yml`:
  - Sound events are `minecraft:rave.<id>.full` and `minecraft:rave.<id>.seg.NNN`.
    The `minecraft:` namespace is deliberate: Geyser forwards unmapped sound
    names to Bedrock with only that prefix stripped, so Bedrock sees the plain
    `rave.<id>.*` names defined in `sound_definitions.json`.
  - Java entries are `"stream": true` with `attenuation_distance` 104; Bedrock
    entries use category `record` and `max_distance` 104.
  - `tracks.yml` carries the segment length and audio radius, so the plugin
    and the packs can't disagree.

### 2. Analysis and show authoring

- `rave.sh analyze <id>` (`scripts/rave/analyze.py`, librosa) writes
  `analysis.json`: tempo, beats, downbeats, onset peaks, an energy curve (10 Hz,
  0 to 1) and sections with an energy level (low, mid, high) and a `drop` flag
  (a high section after a lower one).
  - Beats are a fitted constant-tempo grid (tempo to 0.01 BPM plus phase,
    maximizing onset strength on the grid). librosa's own tempo is quantized to
    its frame grid (both test tracks came out at 129.2 instead of 128), which
    drifts about half a second per minute. Measured on both tracks: onsets sit
    10 to 20 ms from the grid in every quarter of the track, with no drift.
  - Downbeats: the beat phase (of 4) with the strongest bass onsets.
  - Sections: agglomerative segmentation of beat-synced chroma and MFCC,
    snapped to downbeats.
- `rave.sh compose <id>` (`scripts/rave/compose.py`) writes a baseline
  `show.yml`: per section a color, laser sweep speed and width by energy, beacon
  color; drops get a big double burst; high sections fire alternating
  left/right fireworks every bar and particles every beat; mid sections every
  2 bars; the 4 bars before each drop narrow and speed up the lasers with rising
  particles. It refuses to overwrite a show unless `--force`, since shows are
  meant to be refined by hand or by an agent ("more lasers in the second
  chorus"). The file is plain YAML, reviewed in git.

Show format (one cue per line, times in seconds from track start; colors are
the 16 dye names, fireworks and dust also take `#rrggbb`):

```yaml
cues:
  - {"t": 0.0, "effect": "laser", "fixtures": "lasers", "color": "magenta", "motion": "sweep",
     "yaw": [-45, 45], "pitch": -40, "period": 1.875, "phase": 0.125, "spread": 30, "duration": 30}
  - {"t": 3.0, "effect": "laser", "fixtures": "lasers", "color": "cyan", "yaw": 10, "pitch": -60, "spread": 40}
  - {"t": 47.469, "effect": "firework", "fixtures": "mortars", "shape": "ball_large",
     "colors": ["magenta", "white"], "fade": ["lime"], "height": 26, "trail": true, "flicker": true}
  - {"t": 47.469, "effect": "beacon", "fixtures": "beacons", "color": "purple"}
  - {"t": 48.0, "effect": "particles", "fixtures": "stage", "type": "end_rod", "count": 12, "spread": 1.5, "speed": 0.08}
```

- `laser`: `motion` `aim` (default; `yaw` a number) or `sweep` (`yaw` [from,
  to], under 180 degrees apart, `period` seconds for a full back-and-forth,
  `phase` offset per fixture as a fraction of the period for chases). `spread`
  fans the group's fixtures across that many degrees. Yaw is relative to the
  venue's facing; pitch -90 is straight up. Optional `duration` (default until
  replaced or the track ends), `length` (40), `width` (0.15), `glow` (outline
  through walls, default off). `color: off` turns the group off.
- `firework`: `shape` (`ball`, `ball_large`, `star`, `burst`, `creeper`),
  `colors`, optional `fade`, `height` above the fixture (20), `trail`, `flicker`.
  The burst happens exactly at `t` (no rising rocket).
- `beacon`: `color` or `off` (blocks the beam).
- `particles`: `type` (any Bukkit particle that takes no data, or `dust` with
  `color` and `size`), `count`, `spread`, `speed`. Only players within hearing
  range get them.

`fixtures` name groups in the plugin's `fixtures.yml`, so shows don't depend on
where the venue is built.

### 3. Plugin `trapaholics-rave` (`ac.trapaholics.rave`)

Dependencies: the Paper 26.3 dev bundle through paperweight-userdev (Paper API
plus Minecraft internals, pinned to the server's build 258), Floodgate API (to
detect Bedrock players, as the Predator plugin does). PacketEvents was the first
idea, but it has no helpers for display entities, so every metadata index would
have been hardcoded and could silently break on a Minecraft update. Building the
packets from Minecraft's own entity classes makes such a change a compile error
instead (26.x had already moved the entity type constants to `EntityTypes`).
All internals use is in one class, `ClientEntities`.

- **PlaylistClock**: current track and start time in epoch ms; position is
  `now - start`. Advances at track end plus the configured gap. Persists to
  `state.yml` so a restart resumes the playlist. No per-tick work when idle.
- **Venue**: set in game with `/rave setvenue` (saved to `venue.yml` in the
  data folder, not templated), in the survival overworld near spawn. The audio
  radius (76) comes from `tracks.yml`; listeners keep hearing until
  `exit-margin` (4) blocks past it (80-block cutoff). The stage faces the way
  the admin looked when running `/rave place` or `/rave setvenue`, snapped to a
  quarter turn.
- **Stage** (`scripts/rave/stage.py`): one layout generates both
  `stage.schem` (blocks, stored facing south, pasted by `/rave place` through
  FAWE and rotated to the venue's facing) and `fixtures.yml`: effect groups
  (`laser` and `moving_head` groups get modelled rigs), the beacons built into
  the stage, and the truss and speaker props. All positions are relative to the
  venue (x right, y up, z forward).
- **Models** (`scripts/rave/assets.py` into `resourcepack/assets/rave/`):
  beacon-style beams (an opaque core inside a translucent glow, with a
  scrolling texture), laser projectors, moving heads (yoke, head and lens),
  speakers and truss. Tinted parts take their color from `custom_model_data`.
- **Viewers and listeners** (Paper's chunk-send events, plus a check every 10
  ticks to catch anything missed):
  - *viewer*: the venue's anchor chunk has been sent to the player
    (`Player#isChunkSent`). Gets the visual show. When the chunk is re-sent the
    viewer's lasers and beacon colors are sent again.
  - *listener*: viewer within the audio radius (leaves at radius plus exit
    margin, which prevents flicker at the edge). Gets audio.
  - No viewers: the show and audio subsystems are idle.
- **AudioDirector**:
  - At track start, every listener gets `rave.<id>.full` played directionally
    from the two speaker stacks (`[-11.5, 4, -2]` and `[11.5, 4, -2]`) and the DJ
    stand (`[0, 3.5, -5.5]`, category RECORDS, volume 0.55 per emitter,
    attenuation distance 104).
  - A player who becomes a listener mid-track gets segments from the next 8 s
    boundary until the track ends, then full tracks from the next track on.
    Segments are scheduled by counting server ticks (160 per segment) rather
    than wall-clock time, so seams depend only on tick regularity.
  - Leaving the range sends `stopSound` for that track's sounds.
- **ShowRunner** (pure): fires the current track's cues as their time comes.
  On a new track, a jump, a pause, or the first viewer arriving, it resets and
  replays the state cues already in effect (lasers, beacons) so a viewer who
  arrives mid-track sees the right state; one-off cues (fireworks, particles)
  that were missed are skipped.
- **ShowDirector** and **ClientEntities**: every effect is packets per viewer;
  nothing is spawned or placed in the world.
  - Rigs: item displays (view range 5, so about 320 blocks). A laser is a
    projector, its aperture and a beam; a moving head is a yoke that turns with
    the yaw, a head and lens that turn with yaw and pitch, and a wide beam.
    A sweep is a triangle wave, so the plugin sends only the turning points and
    lets the client's transform interpolation move everything between them;
    `LaserMotion` computes the turning points.
  - Transitions: a new cue glides from the current aim over 400 ms and
    crossfades the color over 300 ms; beams grow out of the lens when they
    switch on and shrink back in when they switch off.
  - Props: item displays sent to each Java viewer (`truss`, `speaker`, `dj_deck`). Speakers bounce and tip forward in world space on the track's 10 Hz bass envelope for near viewers (within hearing range + exit margin); far viewers hold speakers at rest. Display `viewRange` is tiered by role (`5.0` beams, `2.5` trusses/speakers, `1.5` fixture housings and `dj_deck`).
  - Fireworks: a rocket spawned at the burst point, exploded at once (entity
    event 17) and removed, so the burst lands exactly on the cue.
  - Beacons: client-side block changes above each beacon (stained glass, or
    black concrete for off), restored to the real block on reset.
  - Particles: long-distance mode, only for players within hearing range.
  - Bedrock players (Floodgate) don't get the display-entity packets;
    fireworks, beacons and particles go to everyone.
- **Commands** (`trapaholics.rave.admin`): `/rave status`, `skip`, `pause`,
  `resume`, `goto <track> [seconds]`, `place`, `setvenue`, `unsetvenue`, `reload`.

### 4. Venue build and server config

- Build the venue with FAWE (`/rave place`, with `venue-backup.schem` restored by `/rave unsetvenue`), DJ NPC (`rave_dj` named `Miku` via FancyNpcs with `miku.png` skin on the stage riser behind the `dj_deck` prop), decor models in the pack.
- WorldGuard cuboid region `rave` maintained automatically around the stage and dancefloor (`41x45`, full world height, priority 10): no PvP, no mob spawning, no explosions/fire spread, no building for non-staff (`spawn` region untouched).
- `docker-compose.yml`: `RESOURCE_PACK_ENFORCE: "TRUE"` at deploy; the Bedrock
  pack is already forced (`force-resource-packs: true` in Geyser).
- `scripts/build-plugins.sh`: build and test `trapaholics-rave` like the other
  plugins. README sections for the venue, adding tracks and admin commands.

## Phases

Each phase ends with something testable in game.

1. **Audio prototype** (done, checked in game): tool image,
   `rave.sh`, pack integration, plugin with clock, playlist, range tracking,
   AudioDirector and commands. No effects. Two tracks (`outside`, `clarity`)
   looping 24/7.
   *Exit*: walking up mid-song works; seams between segments are inaudible or
   acceptable on Java; nothing runs when nobody is near (spark).
   *Decision here*: if seams are clean, consider dropping `full.ogg` and using
   segments for everyone, which halves pack size per track.
2. **Packet renderer and show format** (implemented, awaiting in-game check):
   show parser, ShowRunner, laser, firework, beacon and particle effects,
   viewer range. Done together with phase 3 so the test show is on the beat.
   *Exit*: show visible and in sync from 150 blocks; Bedrock client connects
   and sees fireworks and beacons.
3. **Analysis and authoring** (implemented, awaiting in-game check):
   `analyze.py`, `compose.py`, and composed shows for both tracks with a
   build-up before each drop. Next: refine them from in-game feedback.
4. **Full venue** (implemented): raised venue stage with DJ riser and `dj_deck`, fixtures, bass-reactive speakers, `rave_dj` FancyNpcs NPC, automatic WorldGuard `rave` region, tiered LOD, and spark verification.
5. **Deploy**: pack release with the tracks, enforce the Java pack, plugin in
   production, README.

## Verification

- Unit tests (JUnit, run in the builder like the other plugins): clock math and
  persistence, playlist advance, segment selection for late listeners,
  hysteresis, show parsing and cue lookup.
- In-game checks need a real Java client and a Bedrock client; these are done by
  the user, with exact steps per phase.
- `scripts/smoke/run-local.sh` refuses to run on this host while production is
  running here, so stack-level testing needs another machine or a maintenance
  window.
- spark profiles: idle venue (should be no measurable cost) and full venue.

## Risks

- **Segment seams**: client scheduling may leave small gaps. Mitigation: tune
  segment length; only late arrivals hear segments until the next track.
- **Pack size**: roughly 1 MB per minute per copy (full plus segments, mono
  q4); about 10 MB per 5-minute track. Every pack change is a full re-download.
- **Licensing**: the Java pack is a public GitHub release and the audio is in
  git, so every new track must be one the owner may redistribute.
- **PacketEvents version**: shared with LibreLogin Next; pin and test together.
- **Bedrock sound names**: confirm the name Geyser sends for a custom
  namespace matches `sound_definitions.json`.

## Decisions

- Venue: survival overworld, near spawn; exact spot set in game with
  `/rave setvenue`.
- Tracks: provided by the owner, who has permission to redistribute them, so
  audio is tracked in git and shipped in the public pack.
- Both resource packs become mandatory.
