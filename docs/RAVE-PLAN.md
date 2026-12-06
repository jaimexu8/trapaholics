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
          └─► analyze (librosa)  ──► analysis.json ──► show.yml (agent-authored)
                                                           │
plugin trapaholics-rave: PlaylistClock ─► ShowRunner ─► PacketRenderer (per viewer)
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
| `rave/tracks/<id>/analysis.json` | phase 3: BPM, beats, downbeats, onsets, energy curve, sections |
| `rave/tracks/<id>/show.yml` | phase 2+: the cue timeline the plugin plays |
| `resourcepack/assets/trapaholics/sounds/rave/<id>/` | `full.ogg`, `seg-NNN.ogg` (generated) |
| `resourcepack/assets/minecraft/sounds.json` | Java sound events (generated) |
| `resourcepack-bedrock/sounds/sound_definitions.json` | Bedrock sounds (generated); the pack build copies the Java oggs in |
| `config/minecraft/plugins/trapaholics-rave/tracks.yml` | track list for the plugin (generated) |
| `config/minecraft/plugins/trapaholics-rave/config.yml` | playlist order, gap, exit margin |
| `scripts/rave/` | tool image (Dockerfile), `rave.sh` wrapper, `rave.py`; later `analyze.py`, `compose-show.py` |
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
  - Java entries are `"stream": true` with `attenuation_distance` 64; Bedrock
    entries use category `record` and `max_distance` 64.
  - `tracks.yml` carries the segment length and audio radius, so the plugin
    and the packs can't disagree.

### 2. Analysis and show authoring

- `analyze.py` writes `analysis.json`: tempo, beat and downbeat times, onset
  strength peaks, an RMS energy curve, and section boundaries (intro, build,
  drop, breakdown) from spectral novelty.
- `compose-show.py` turns an analysis into a baseline `show.yml` using simple
  rules (downbeats -> beams, drops -> firework bursts, builds -> rising sweeps).
- An agent then refines `show.yml` from the analysis plus the user's direction
  ("more lasers in the second chorus"). The file is plain YAML so it can also be
  edited by hand and reviewed in git.

Show format (v1):

```yaml
track: example-id
cues:
  - { t: 0.00,  effect: beacon,   fixtures: beacons_all, color: blue }
  - { t: 31.92, effect: laser,    fixtures: stage_lasers, pattern: fan, color: magenta, duration: 7.5 }
  - { t: 62.48, effect: firework, fixtures: stage_left, shape: large_ball, colors: [magenta, white] }
```

Times are seconds from track start. `fixtures` name groups defined in the venue
config, so shows don't depend on where the venue is built.

### 3. Plugin `trapaholics-rave` (`ac.trapaholics.rave`)

Dependencies: Paper API 26.3 (compileOnly), PacketEvents API (compileOnly,
`depend: [packetevents]`, already installed), Floodgate API (to detect Bedrock
players, as the Predator plugin does).

- **PlaylistClock**: current track and start time in epoch ms; position is
  `now - start`. Advances at track end plus the configured gap. Persists to
  `state.yml` so a restart resumes the playlist. No per-tick work when idle.
- **Venue**: set in game with `/rave setvenue` (saved to `venue.yml` in the
  data folder, not templated), in the survival overworld near spawn. The audio
  radius (64) comes from `tracks.yml`; listeners keep hearing until
  `exit-margin` (16) blocks past it. Phase 2 adds fixtures (named groups of
  offsets from the venue with a type: laser head, light bar, beacon, firework
  mortar).
- **ViewerTracker** (every 10 ticks):
  - *viewer*: the venue's anchor chunk has been sent to the player
    (`Player#isChunkSent`). Gets the visual show.
  - *listener*: viewer within the audio radius (leaves at radius plus exit
    margin, which prevents flicker at the edge). Gets audio.
  - No viewers: the show and audio subsystems are idle.
- **AudioDirector**:
  - At track start, every listener gets `rave.<id>.full` from the speaker, one
    continuous sound (category RECORDS, volume = radius / 16).
  - A player who becomes a listener mid-track gets segments from the next 8 s
    boundary until the track ends, then full tracks from the next track on.
    Segments are scheduled by counting server ticks (160 per segment) rather
    than wall-clock time, so seams depend only on tick regularity.
  - Leaving the range sends `stopSound` for that track's sounds.
- **ShowRunner**: loads the current track's cues, finds the first cue at the
  current position by binary search, and fires due cues each tick while there
  are viewers. When a viewer joins mid-cue, long cues (sweeps) are sent in their
  current state.
- **PacketRenderer**: all effects are client-side packets per viewer; nothing
  is spawned in the world.
  - Display entities (block, item and text displays with interpolated
    transforms and full brightness) for lasers, moving heads, light bars and
    panels. Entity ids come from Paper's id allocator to avoid collisions.
  - Fireworks: spawn packet plus explode entity event at the cue time.
  - Beacons: client-side glass color changes, re-sent when the chunk is re-sent
    to the player (Paper chunk-send event).
  - Particles in long-distance mode, lightning effect, titles and action bar
    (titles only for listeners).
  - Level of detail: viewers outside the audio range get beams, lasers,
    fireworks and beacons but no small particles.
  - Bedrock players (Floodgate) don't get display-entity packets.
- **Commands** (`trapaholics.rave.admin`): `/rave status`, `skip`, `pause`,
  `resume`, `goto <track> [seconds]`, `reload`.

### 4. Venue build and server config

- Build the venue with FAWE, DJ NPC with FancyNpcs, decor models in the pack.
- WorldGuard region around it: no PvP, no mob spawning, no building for
  non-staff.
- `docker-compose.yml`: `RESOURCE_PACK_ENFORCE: "TRUE"` at deploy; the Bedrock
  pack is already forced (`force-resource-packs: true` in Geyser).
- `scripts/build-plugins.sh`: build and test `trapaholics-rave` like the other
  plugins. README sections for the venue, adding tracks and admin commands.

## Phases

Each phase ends with something testable in game.

1. **Audio prototype** (implemented, awaiting in-game check): tool image,
   `rave.sh`, pack integration, plugin with clock, playlist, range tracking,
   AudioDirector and commands. No effects. Two tracks (`outside`, `clarity`)
   looping 24/7.
   *Exit*: walking up mid-song works; seams between segments are inaudible or
   acceptable on Java; nothing runs when nobody is near (spark).
   *Decision here*: if seams are clean, consider dropping `full.ogg` and using
   segments for everyone, which halves pack size per track.
2. **Packet renderer and show format**: show parser, ShowRunner, laser,
   firework and beacon effects, viewer range, a hand-written test show.
   *Exit*: show visible and in sync from 150 blocks; Bedrock client connects
   and sees fireworks and beacons.
3. **Analysis and authoring**: `analyze.py`, `compose-show.py`, then an
   agent-authored show for a real track.
4. **Full venue**: venue build, fixtures, full effect vocabulary, decor models,
   WorldGuard region, LOD tuning, spark profile with a full venue of players.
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
