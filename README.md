# trapaholics

Docker configuration, plugin builds, permissions, relay setup, and automated backups for the **mc.trapaholics.net** Minecraft 26.3 server (Java and Bedrock).

## Useful Docker Commands

Run compose commands from the repository root (`~/trapaholics`). Container-name commands (`docker logs`, `docker exec`) work from any directory.

```bash
# Status and resource usage
docker compose ps
docker stats --no-stream

# Start, apply changes, restart, or stop
docker compose config -q                  # validate docker-compose.yml and .env
docker compose up -d                      # start or recreate changed services
docker compose up -d minecraft            # recreate minecraft only (e.g. after plugin/env change)
docker compose restart minecraft          # restart Paper in place
docker compose down                       # stop and remove containers (keeps data dirs)

# Follow live logs (Ctrl-c exits safely)
docker logs -f --tail 100 minecraft
docker logs -f --tail 100 geyser
docker logs -f --tail 100 frpc
docker logs -f --tail 100 mariadb

# Filter Minecraft logs
docker logs -f --tail 100 minecraft | grep --line-buffered 'Grim »'     # GrimAC alerts only
docker logs -f --tail 100 minecraft | grep --line-buffered -v 'Grim »'  # hide GrimAC alerts

# RCON console and one-off commands
docker exec -it minecraft rcon-cli
docker exec minecraft rcon-cli list
docker exec minecraft rcon-cli plugins
docker exec minecraft rcon-cli "grim reload"
docker exec minecraft rcon-cli "say Server restarting in 15 seconds."

# MariaDB check / re-apply DB users and grants
docker exec mariadb /docker-entrypoint-initdb.d/01-databases.sh
docker exec mariadb sh -c 'mariadb -uroot -p"$MARIADB_ROOT_PASSWORD" -e "SHOW DATABASES;"'
```

Prefer `docker logs -f` and `rcon-cli` over `docker attach minecraft`: pressing `Ctrl-c` inside `docker attach` sends `SIGINT` and stops the server (if attached, detach with `Ctrl-p` then `Ctrl-q`).

## Ops Constraints (do not “helpfully” change these)

- **Keep vanilla farm behavior.** Do not lower `max-entity-collisions`, add `entity-per-chunk-save-limit`, shorten arrow/projectile despawn, enable `optimize-explosions`, `ignore-occluding-blocks`, `prevent-moving-into-unloaded-chunks`, or other Paper/Spigot “anti-lag” knobs that change entity, hopper, explosion, or redstone behavior unless explicitly asked. Prefer investigating with spark / `/paper entity list` / `/stoplag` and removing the lag source.
- **The WorldGuard spawn region is named `spawn` in both `survival` and `creative`.** Do not rename it or add a second spawn region per world; `setup.sh` seeds and verifies that name.
- **Backups always need local free space** for one new archive (≈ last archive size + 1 GiB margin). Google Drive offload only uploads **existing local** archives to free that space; it does not write the new backup straight to Drive. If `/home` is full and nothing local remains to offload, `backup.sh` aborts. See [docs/BACKUPS.md](docs/BACKUPS.md).

## Anti-Lag and Lag Investigation

Paper bundles `spark` with a continuous background profiler already running, alongside `/paper entity list`, WorldGuard (`/stoplag`), and CoreProtect. Run these commands in-game as an admin (when run over `rcon-cli`, `spark` posts its output asynchronously in `docker logs minecraft` 1–2 seconds later). Investigate and remove the lag source; do not retune Paper collision/entity/hopper defaults unless asked.

```text
# Live health and profiling (spark)
/spark tps                                  # TPS, MSPT (>50ms = lagging), CPU
/spark health                               # generates a full health report URL
/spark profiler open                        # opens a report from the background profiler immediately
/spark profiler start --timeout 30          # 30-second targeted CPU profile
/spark profiler start --only-ticks-over 50  # capture only lagging ticks

# Pinpoint entity-heavy chunks
/paper entity list * minecraft:overworld    # lists counts + chunk coords (clickable in-game)
/paper entity list * minecraft:the_nether
/paper entity list * minecraft:creative

# Find who built a redstone/hopper lag machine and remove it (CoreProtect)
/co lookup t:1h b:redstone_wire,observer,piston,sticky_piston,hopper
/co lookup r:30 t:24h b:redstone_wire,observer,piston,sticky_piston,hopper
/co rollback u:<player> r:30 t:24h

# Emergency brake if TPS crashes (WorldGuard)
/stoplag                                    # halts redstone, pistons, TNT, fluids, fire, mob spawning
/stoplag -c                                 # resume normal physics
```

- **Reading a spark report:** Open the **World** tab to see loaded regions/chunks with `(chunkX, chunkZ)`, block coordinates, and exact entity counts per type. For pure redstone/piston lag machines (not entities), check **Call Tree / Sources** for redstone/piston tick time, then check online players in spectator mode or run `/co lookup`.
- **Locating a chunk `(chunkX, chunkZ)`:** Multiply by `16` (add `8` for chunk center): `blockX = chunkX * 16 + 8`, `blockZ = chunkZ * 16 + 8` (e.g. chunk `(12, -5)` → `200, 100, -72`). Switch to spectator (`/gmsp`) before teleporting (`/tp <name> <x> <y> <z>`). In-game, `F3` shows current chunk coordinates and `F3 + G` toggles chunk borders.

## Anticheat (GrimAC + GrimEscalation)

GrimAC detects cheats and kicks; it never bans. Our own Paper plugin **GrimEscalation** (`plugins-src/grim-escalation/`) turns repeat kicks into a ban:

- Every Grim kick line in `config/minecraft/plugins/GrimAC/punishments.yml` runs `grimescalate kick <player> <group> <check> <reason>` from the console. The plugin kicks the player with that reason text and records the kick in `minecraft/plugins/GrimEscalation/kicks.json` (kept 7 days).
- The **3rd Grim kick within any 24 hours** bans the player for **12 hours** (vanilla profile ban, not IP). The ban is always 12 hours: no escalation and no automatic permanent bans. The window counts every Grim kick, including ones that caused an earlier ban, so a player kicked again right after a ban expires is banned again if their two previous kicks were under 24 hours ago.
- Only Grim kicks count. Manual `/kick`, keepalive timeouts and Paper's "floating too long" kicks don't.
- Two Grim groups crossing their thresholds in the same tick count as one kick.
- Each kick and each ban posts one message to the Discord admin-log channel through usher (`POST http://usher:1790/alert`). If usher is unreachable or the token is empty, the kick or ban still happens and a warning is logged; messages are not queued.
- `config/patches/minecraft/grimac.json` raises Grim's `TimerA.drift` from `120` ms to `250` ms on start so minor client frame hitches on 26.3 don't accumulate `Timer` flags.

### Kick thresholds

Counts are per group (any check in the group) over the last 300 seconds and reset when the player reconnects.

| Group | Checks | Kick at | Reason shown |
|---|---|---|---|
| Simulation | Simulation | 400 | Unfair movement advantage |
| GroundSpoof | GroundSpoof, NoFall | 20 | Unfair movement advantage |
| TickTimer | TickTimer | 10 | Unfair movement advantage |
| Timer | Timer (not TimerLimit or TickTimer) | 25 | Unfair movement advantage |
| Knockback | Knockback (incl. AntiKB), Explosion | 30 | Unfair combat advantage |
| Reach | Reach | 15 | Unfair combat advantage |
| Hitboxes | Hitboxes | 25 | Unfair combat advantage |
| Combat | Interact, Aim | 10 | Unfair combat advantage |
| Post | Post | 20 | Invalid packets |
| BadPackets | BadPackets (not BadPacketsN), PacketOrder, Crash | 40 | Invalid packets |
| Misc | Vehicle, Sprint, MultiActions, Place, Baritone, Break, TransactionOrder, Elytra, Chat, Exploit (not NoSlow) | 40 | Suspicious activity |
| TimerLimit, NoSlow, TeleportDesync (BadPacketsN), Autoclicker | | no kick | |

Grim matches group checks by case-insensitive substring of the check name or its alternative name; a leading `!` excludes. `punishments.yml` is the source of truth for the exact lists.

### Marked players

Known cheaters can be marked so GrimEscalation kicks them at much lower flag counts than the group thresholds above. Unmarked players are never affected.

```bash
docker exec minecraft rcon-cli "grimmark add <player>"     # player must be online or have joined before
docker exec minecraft rcon-cli "grimmark remove <player>"
docker exec minecraft rcon-cli "grimmark list"
```

- `grimmark` is console-only (server console and RCON), like `grimescalate`. Marks are stored by UUID in `minecraft/plugins/GrimEscalation/marks.json`.
- For a marked player the plugin counts flags per check over the last 300 seconds (the same window as above). When any check listed under `marked-limits` in `config.yml` reaches its limit, the player is kicked with the reason "Unfair advantage" and group `Marked`. The kick uses the same ledger, 3-kicks-in-24h ban rule and Discord messages as any other Grim kick.
- Checks not listed under `marked-limits` keep Grim's normal behavior. Every limit sits above observed legitimate lag peaks while staying below the unmarked group threshold.

| Check | Marked limit | Normal kick |
|---|---|---|
| TickTimer | 5 | 10 (TickTimer group) |
| AimDuplicateLook, AimModulo360 | 5 | 10 (Combat group) |
| GroundSpoof | 10 | 20 (GroundSpoof group) |
| PositionBreakB, WrongBreak, PositionPlace | 10 | 40 (Misc group) |
| RotationPlace | 12 | 40 (Misc group) |
| AirLiquidPlace | 15 | 40 (Misc group) |
| Timer | 18 | 25 (Timer group) |
| FastBreak | 20 | 40 (Misc group) |
| Simulation | 300 | 400 (Simulation group) |

### Discord messages

```text
**Grim kick:** BrapChimp (`<uuid>`)
Reason shown: Unfair combat advantage
Triggered by: Combat group, AimDuplicateLook (10 Combat flags in 5 min, kick threshold 10)
Flags in last 5 min: FastBreak 26, AimDuplicateLook 10, RotationPlace 4
Grim kicks in last 24h: 3
- <t:1796088461:f> Misc (FastBreak)
- <t:1796088800:f> TickTimer (TickTimer)
- <t:1796089114:f> Combat (AimDuplicateLook)
Result: 3rd kick in 24h, 12h ban applied

**Grim ban:** BrapChimp (`<uuid>`) banned for 12 hours, until <t:1796132314:f> (<t:1796132314:R>)
Cause: 3 Grim kicks within 24h
- <t:1796088461:f> Misc (FastBreak): Suspicious activity
- <t:1796088800:f> TickTimer (TickTimer): Unfair movement advantage
- <t:1796089114:f> Combat (AimDuplicateLook): Unfair combat advantage
Flags in last 5 min: FastBreak 26, AimDuplicateLook 10, RotationPlace 4
Undo: `/unban BrapChimp`
```

A first kick ends with `Result: kicked (1 of 3 before a 12h ban)`. "Flags in last 5 min" comes from Grim's flag events, so it can run slightly higher than `/grim history`. Messages stay within Discord's 2000-character limit by shortening the flag list first, then older kick lines; the first line, `Result` and `Undo` are never cut.

### Configuration and operations

- **Config:** `config/minecraft/plugins/GrimEscalation/config.yml` (synced into `/data` on start). The usher token comes from `CFG_USHER_ALERT_TOKEN`, which `docker-compose.yml` sets from `USHER_ALERT_TOKEN` in `.env` (the same token the backups use).

  ```yaml
  usher-alert-url: http://usher:1790/alert
  usher-alert-token: "${CFG_USHER_ALERT_TOKEN}"
  kicks-before-ban: 3
  kick-window-hours: 24
  ban-hours: 12
  flag-context-seconds: 300
  marked-limits:          # check name: flags in flag-context-seconds that kick a marked player
    TickTimer: 5
    FastBreak: 20
    Simulation: 300
    # ...see config.yml for the full list
  ```

- **`grimescalate` is console-only** (server console and RCON). Players, including ops, can't see or run it, and neither can `execute as <entity>`.
- **Unban:** `/unban <name>` (Essentials) or `pardon <name>`. Unbanning doesn't clear the kick history; to forgive kicks, stop the server and remove the player's entries from `kicks.json`.
- **Corrupt ledger:** an unreadable `kicks.json` is moved aside as `kicks.json.corrupt-<epochMs>` and the plugin starts empty; individually malformed entries are skipped.

### Deploying changes

The plugin must be loaded before the new `punishments.yml`: if Grim runs `grimescalate` while the plugin is missing, the command is unknown and nobody is kicked.

```bash
scripts/build-plugins.sh                                  # builds GrimEscalation-<version>.jar (runs its tests)
docker compose up -d minecraft                            # recreate so the jar and CFG_USHER_ALERT_TOKEN are picked up
docker exec minecraft rcon-cli plugins                    # GrimEscalation must be listed
docker exec minecraft rcon-cli "grimescalate test-alert"  # test message should appear in admin-log
cp config/minecraft/plugins/GrimAC/punishments.yml minecraft/plugins/GrimAC/punishments.yml
docker exec minecraft rcon-cli "grim reload"
```

## Overview

A single Paper 26.3 server hosts both Survival and Creative worlds so chat, tab list, and `/tpa` are shared natively. No host ports are published; all player traffic enters through a self-hosted `frp` relay on a GCP VM (`mc.trapaholics.net`).

| Service | Image / Version | Purpose |
|---|---|---|
| `minecraft` | `itzg/minecraft-server:2026.11.0-java25` (Paper 26.3 b258) | Single Paper server hosting all worlds (10 GB heap) |
| `geyser` | `eclipse-temurin:21.0.9_10-jre-alpine` (Geyser Standalone 2.12.1-b1307) | Bedrock NetherNet translation to Paper via Floodgate |
| `mariadb` | `mariadb:12.3.3` | Internal-only database for LuckPerms, CoreProtect and LibreLogin |
| `frpc` | `fatedier/frpc:v0.72.0` | Tunnel client to `frps` on the GCP relay (`relay/`) |

### Worlds and Permissions

- **Survival** (`survival`, `survival_nether`, `survival_the_end`): hard difficulty, GriefPrevention claims (wilderness allows creeper damage and fire spread), WorldGuard spawn protection, per-group home/bed respawn (`trapaholics-spawn`), Paper anti-xray (`engine-mode: 3` in overworld and nether), and GrimAC anticheat (Bedrock players automatically exempt via Floodgate) with GrimEscalation auto-bans (see [Anticheat](#anticheat-grimac--grimescalation)).
- **Creative** (`creative`, `creative_nether`, `creative_the_end`): forced creative mode, easy difficulty, linked nether/end portals isolated from survival, shared creative inventory group, per-group home/bed respawn (`trapaholics-spawn`), stricter per-world Paper/Spigot limits, CoreProtect logging.
- **Switching worlds:** `/survival` and `/creative` return players to their last location in that world group while Multiverse-Inventories swaps inventories, ender chests, XP, health, hunger, and potion effects. Players can also `/mv tp` to `survival`, `creative`, `creative_nether`, and `creative_the_end`, but not straight into `survival_nether` or `survival_the_end` (use portals).
- **Nether and End spawns:** `scripts/luckperms/setup.sh` moves each nether's Multiverse spawn off the bedrock roof onto safe ground near 0,0 and each End spawn off the exit portal onto the obsidian arrival platform at 100,49,0, only when the current spawn is unsafe.
- **Spawn, homes, and respawn (`trapaholics-spawn`):** `/spawn` goes to the current world group's overworld spawn (never nether/end, never across groups). Players have one home per world group (`survival` and `creative` independent), set via `/sethome` or right-clicking a bed in an overworld (existing beds are adopted automatically); dying in any dimension of a group respawns at that group's home (or its overworld spawn if none is set or the home became unsafe; `/sethome` refuses unsafe spots, creative homes may be mid-air), respawn anchors are overridden, and `/home` with no home falls back to the group's overworld spawn. Group spawns are set with `/mv setspawn` (EssentialsX `/setspawn` is disabled).
- **LuckPerms groups** (`scripts/luckperms/groups.lp`):
  - `default` — `/register`, `/login`, `/changepassword`, `/premium`, `/2fa`, chat, `/tpa`, `/home`, `/sethome`, `/delhome`, `/spawn`, `/survival`, `/creative`, `/mv tp` to every world except `survival_nether` / `survival_the_end`, `/frameify create`, GriefPrevention claims in survival, hand-building in creative worlds.
  - `builder` — inherits `default`; adds FastAsyncWorldEdit and FastAsyncVoxelSniper in creative worlds (`creative`, `creative_nether`, `creative_the_end`) only.
  - `admin` — `*` everywhere (except `essentials.vanish.pickup` and `grim.verbose.enable-on-join`), keeps gamemode across world switches while still swapping inventories.

## Offline Accounts (LibreLogin Next)

Players without a Mojang account can join (`online-mode=false`, details in ARCHITECTURE.md §5.9):

- **Mojang account names** log in through Mojang as before and keep their UUID and data. Offline launchers can't use those names.
- **Other names** register once with `/register <password> <password>`, then `/login <password>` (remembered for 12 hours per IP). `/skin <name>` sets a skin (SkinsRestorer).
- **Bedrock** players are logged in automatically.

```bash
# Account lookup and staff fixes
docker exec minecraft rcon-cli "librelogin user info <name>"
docker exec minecraft rcon-cli "librelogin user setpassword <name> <newPassword>"
docker exec minecraft rcon-cli "librelogin user unregister <name>"
# Offline players can return under a new name after a ban; ban the IP instead
docker exec minecraft rcon-cli "ban-ip <name>"
```

## NPCs (FancyNpcs)

FancyNpcs places packet-based NPCs (no real entities, no ticking). Only admins can use `/npc` (through `*`). NPCs are saved in `minecraft/plugins/FancyNpcs/npcs.yml`, which is covered by backups.

```text
/npc create <id>                         # spawns where you stand; the id can't be renamed
/npc displayname <id> <text>             # name shown above the head; @none hides it
/npc skin <id> <file>.png                # fixed skin from config/minecraft/plugins/FancyNpcs/skins/
/npc turn_to_player <id> true            # face players within 5 blocks
/npc turn_to_player_distance <id> <n>    # per-NPC range
```

Skins:

- **Use a file or a texture URL, not a player name.** `/npc skin <id> <player>` follows that player's skin changes (the cache refreshes every 7 days). A `http://textures.minecraft.net/texture/<hash>` URL never changes.
- **Adding a skin file:** put the 64x64 PNG in `config/minecraft/plugins/FancyNpcs/skins/` (synced into the server on start) and copy it into `minecraft/plugins/FancyNpcs/skins/` to use it without a restart. Set its unused top-left pixel (0,0) opaque first. Otherwise MineSkin may match the image to an old upload whose Mojang texture was deleted, and the NPC renders as Steve even though the log says `Updated skin`.
- **Skins take 10-20 seconds the first time** (MineSkin has no API key here). The timeout is raised to 20 s by `config/patches/minecraft/fancynpcs.json`. Generated skins are cached in `minecraft/plugins/FancyNpcs/.data/skins/`.
- **Getting a player's current texture URL:**

```bash
name=PlayerName; id=$(curl -s https://api.mojang.com/users/profiles/minecraft/$name | python3 -c 'import sys,json;print(json.load(sys.stdin)["id"])'); curl -s https://sessionserver.mojang.com/session/minecraft/profile/$id | python3 -c 'import sys,json,base64;s=json.loads(base64.b64decode(json.load(sys.stdin)["properties"][0]["value"]))["textures"]["SKIN"];print(s["url"], s.get("metadata",{}).get("model","classic"))'
```

Change only `PlayerName`. A `slim` result means adding `--slim` to `/npc skin`.

## The Predator (stalker mob)

Our plugin `trapaholics-predator` (`plugins-src/trapaholics-predator/`) adds The Predator, a tall, long-limbed figure that stalks lone survival players. Its model is rendered by BetterModel (Modrinth) and only the targeted player can see or hear it.

- **When:** checked every 30 s for players in survival in `survival`, at night or underground in the dark, with no other player within 64 blocks and at least 160 blocks from spawn. 10% chance per check, at most one encounter per 3 minutes per player. These are set in `config/minecraft/plugins/trapaholics-predator/config.yml` (the plugin's built-in defaults are 5% and 6 minutes).
- **Escalation:** each player has a dread value (0-100, stored on the player). It always appears where you have a clear line of sight to it, has glowing red eyes and a faint silhouette in the dark, and once you've noticed it, it stays while you look and vanishes when you look away (or after a few seconds of staring). Glimpse (18-26 blocks away at the edge of your screen) -> watch (12-18 blocks behind you, stares and tilts its head) -> stalk (follows to about 5 blocks behind with footsteps and breaks nearby torches and lanterns, but freezes whenever you look at it) -> hunt (at 80+ dread and only in the dark: appears in front of you with a roar and heartbeat, stares for 2 seconds, charges a little faster than a sprint, then a jumpscare: it appears right in front of you lit up and screaming, your view snaps to its face, and after about a second it hits for about 5 hearts on hard and you black out. Dread then drops to 40).
- **Bedrock:** players see a mannequin with the same skin, but only once `skin.value` and `skin.signature` (MineSkin, Mojang-signed) are set in `minecraft/plugins/trapaholics-predator/config.yml`. Until then Bedrock players are never targeted.
- **Admin:** `/predator summon <player> [glimpse|watch|stalk|hunt]`, `/predator dismiss <player>`, `/predator dread <player> [value]`, `/predator history <player> [count]` (op only; works for offline players).
- **History:** every encounter (auto or summoned) is recorded in `minecraft/plugins/trapaholics-predator/encounters.db` (SQLite, snapshotted by backups): player, trigger, phase, start and end time, spot and distance, outcome, whether the player noticed it, and dread before and after. `/predator history` shows the newest 10 (up to 50) in `history-time-zone`.
- **Discord report:** every 6 hours (`report.interval-hours`), if any encounter ended since the last report, the plugin posts a summary to the admin-log channel through usher (`report.usher-alert-token` is `CFG_USHER_ALERT_TOKEN`). With no encounters it stays silent. If usher is unreachable, the next check (every 10 minutes) retries with the same window.

Model and skin:

- `plugins-src/trapaholics-predator/model/predator-skin.png` is the skin baked into the model. `build_model.py` turns it into `config/minecraft/plugins/BetterModel/models/predator.bbmodel` (geometry, glowing eyes on a `glow_` bone, and animations `idle`, `walk`, `stare`, `lunge`, `scream`). The `.bbmodel` also opens in Blockbench.
- `config/minecraft/plugins/BetterModel/config.yml` turns off obfuscation (stable asset names), `follow-mob-invisibility` (the model rides an invisible zombie) and the unused player-animation and armor modules.
- BetterModel writes the model's assets to `minecraft/plugins/BetterModel/build.zip` on start. They are vendored into the Taco Bell pack, so after changing the model:

```bash
python3 plugins-src/trapaholics-predator/model/build_model.py \
  plugins-src/trapaholics-predator/model/predator-skin.png config/minecraft/plugins/BetterModel/models/predator.bbmodel
docker compose up -d minecraft                          # syncs the model; BetterModel rebuilds build.zip
rm -rf resourcepack/assets/bettermodel
unzip -o minecraft/plugins/BetterModel/build.zip 'assets/bettermodel/*' -d resourcepack/
# then publish a new resource pack release (below)
```

## Rave Venue (trapaholics-rave)

Our own Paper plugin (`plugins-src/trapaholics-rave/`) plays a playlist and a synced light show 24/7 at a venue in `survival` near spawn. The plan and its phases are in [docs/RAVE-PLAN.md](docs/RAVE-PLAN.md).

- **Always on:** the playlist position is worked out from the wall clock and saved in `minecraft/plugins/trapaholics-rave/state.yml`, so it keeps running with nobody nearby and resumes in place after a restart. Nothing is sent while nobody can see or hear the venue.
- **Hearing it:** players within `audio-radius` (76 blocks, from `tracks.yml`) of the venue hear directional music from the two speaker stacks and the DJ stand, with gentler distance decay (`attenuation_distance` 104) until they are `exit-margin` (4) blocks past that (80-block cutoff).
- **Walking up mid-song:** a sound can only start from its beginning, so a player who arrives mid-track hears the rest of it as 8-second segments from the next boundary (a few seconds of silence first), then every following track in one piece.
- **Seeing it:** every player whose client has the venue's chunk (out to the view distance, 160 blocks) sees the show: the stage props, lasers and moving heads (item display entities with the pack's `rave:` models, Java only), firework bursts and beacon colors (Java and Bedrock), and particles plus bass-reactive speaker bounce (only within hearing range). Beams render out to ~320 blocks, trusses and speaker stacks out to ~160 blocks, and small fixture housings plus the `dj_deck` prop out to ~96 blocks. Every effect is sent as packets to each viewer; nothing is spawned or placed in the world, so there is nothing to save, tick or clean up.
- **Protection and DJ:** setting or placing a venue automatically maintains a WorldGuard cuboid region named `rave` around the stage and dancefloor (no PvP, no mob spawning, no explosions or fire spread, and no non-staff building; `spawn` is untouched) and spawns/updates a packet-based FancyNpcs `rave_dj` NPC named `Miku` (`config/minecraft/plugins/FancyNpcs/skins/miku.png`) on the riser behind the DJ booth.
- **Admin** (op only):
  - `/rave place`: snapshots the target area into `venue-backup.schem`, builds the stage with you standing at its front center facing the crowd, and makes that the venue. From the console: `/rave place <world> <x> <y> <z> <facing yaw>`.
  - `/rave setvenue`: moves the venue to where you stand without building anything. Both snap to the block grid and the nearest quarter turn (saved to `venue.yml`).
  - `/rave unsetvenue`: removes everything: restores the original terrain over the stage from `venue-backup.schem` (or clears the stage footprint), deletes `venue.yml`, stops audio, despawns client-side props and fixtures, and removes the `Miku` DJ NPC and `rave` WorldGuard region.
  - `/rave status`, `/rave skip`, `/rave pause`, `/rave resume`, `/rave goto <track> [seconds]`, `/rave reload`.
- **Playlist order, gap, and DJ config:** `config/minecraft/plugins/trapaholics-rave/config.yml`.
- **Stage:** `scripts/rave/rave.sh stage` generates `stage.schem` (the blocks, including `3x3` `iron_block` bases under all four beacons) and `fixtures.yml` (effect positions, the beacons built into the stage, and the truss, speaker, and `dj_deck` props) into `config/minecraft/plugins/trapaholics-rave/` from one layout in `scripts/rave/stage.py`, so they always line up. Positions are relative to the venue: x to the right, y up, z forward. The show recolors beacon beams by changing the block above each beacon for viewers only. Speaker props bounce on the track's bass envelope (`bass/<id>.yml`, synced from `analysis.json`) for near Java viewers. `scripts/rave/rave.sh assets` generates the stage's models and textures into `resourcepack/assets/rave/`.
- **Shows:** `rave/tracks/<id>/show.yml`, a list of timed cues (`laser`, `firework`, `beacon`, `particles`); the format is in docs/RAVE-PLAN.md. Problems are logged on start and on `/rave reload`, and bad cues are skipped.

To add a track (any format ffmpeg reads):

```bash
scripts/rave/rave.sh add <id> path/to/song.mp3 --title "Title" --artist "Artist"
scripts/rave/rave.sh analyze <id>     # tempo, beats, downbeats, energy, sections -> analysis.json
scripts/rave/rave.sh compose <id>     # baseline show.yml from the analysis (--force to replace)
# add <id> to `playlist` in config/minecraft/plugins/trapaholics-rave/config.yml,
# then publish a new resource pack release (below) and `/rave reload`
```

`rave.sh` runs in a pinned Docker image (ffmpeg, librosa; `scripts/rave/requirements.txt`). `add` stores the source in `rave/tracks/<id>/`, normalizes loudness, encodes the full track and its segments as mono Ogg into `resourcepack/assets/trapaholics/sounds/rave/<id>/`, and regenerates the Java `sounds.json`, the Bedrock `sound_definitions.json` and the plugin's `tracks.yml`. Sounds are named `minecraft:rave.<id>.*` because Geyser forwards custom sound names to Bedrock with only the `minecraft:` prefix removed. `analyze` fits a constant-tempo beat grid (right for most dance music). `compose` writes a starting show to edit by hand or with an agent. `scripts/rave/rave.sh sync` regenerates the generated files and copies every `show.yml` to the plugin's `shows/` without re-encoding.

The plugin compiles against Paper's internals with paperweight-userdev (for the client-side entities), pinned to the server's Paper build. When Paper is updated, bump `paperDevBundle` in `plugins-src/trapaholics-rave/build.gradle.kts` to the same build and rebuild.

## Resource Pack (Taco Bell)

The pack replaces seventeen vanilla food textures and names: apple -> Nacho Fries, golden apple -> Crunchwrap Supreme (enchanted golden apple -> Enchanted Crunchwrap Supreme), golden carrot -> Cheesy Gordita Crunch, bread -> Baja Blast, cooked chicken -> Chicken Quesadilla, cooked salmon -> Soft Taco, cooked cod -> Crunchy Taco, cooked mutton -> Doritos Locos Taco, cooked porkchop -> Grilled Cheese Burrito, steak -> Beefy 5-Layer Burrito, cooked rabbit -> Chalupa Supreme, chorus fruit -> Steakhouse Burrito, baked potato -> Cheesy Fiesta Potatoes, pumpkin pie -> Mexican Pizza, cookie -> Cinnabon Delights, mushroom stew -> Nachos BellGrande, rotten flesh -> Fire Sauce. Only textures and names change; item stats are vanilla.

- **Java:** `resourcepack/`. Players must accept it to join (`RESOURCE_PACK_ENFORCE: "TRUE"`).
- **Bedrock:** `resourcepack-bedrock/` holds the manifest, names and rave sound definitions; the build copies the Java textures in under their Bedrock file names and the rave audio into `sounds/rave/`. Geyser sends every pack in `geyser/packs/`, and `force-resource-packs: true` means Bedrock players must accept it to join.

To publish a change:

```bash
scripts/build-resourcepack.sh                         # builds both packs and prints their SHA-1s
cp ".build/Taco Bell.zip" .build/taco-bell.zip
gh release create resourcepack-vN .build/taco-bell.zip --title "Taco Bell resource pack vN" --notes "..."
# set RESOURCE_PACK (new tag) and RESOURCE_PACK_SHA1 in docker-compose.yml, then:
docker compose up -d minecraft
# Bedrock: bump "version" (header and module) in resourcepack-bedrock/manifest.json, rebuild, then:
cp .build/taco-bell.mcpack geyser/packs/ && docker compose restart geyser
```

The current release is `resourcepack-v7`. Use a new tag for every later change: replacing the asset on the live tag makes the download stop matching `RESOURCE_PACK_SHA1` until the server is recreated, and Java players joining in between fail the hash check. Bedrock clients cache packs by manifest UUID and version, so bump the version for every change.

## Repository Layout

```text
.
├── docker-compose.yml       # Production stack (minecraft, geyser, mariadb, frpc)
├── .env.example             # Required environment variables and secrets template
├── frpc.toml                # frp client tunnel config (Java + Bedrock NetherNet)
├── relay/                   # frps compose and config deployed to the GCP relay VM
├── resourcepack/            # Taco Bell resource pack, Java (zip with scripts/build-resourcepack.sh)
├── resourcepack-bedrock/    # Bedrock manifest and names; textures come from resourcepack/
├── plugins-src/
│   ├── grim-escalation/     # Our GrimEscalation Paper plugin (Gradle, JUnit tests)
│   ├── trapaholics-spawn/   # Our per-world-group spawn/home/respawn plugin (Gradle, JUnit tests)
│   ├── trapaholics-predator/ # The Predator stalker mob plugin, skin and model generator (Gradle, JUnit tests)
│   └── trapaholics-rave/    # 24/7 rave venue playlist, light show, WorldGuard region, and DJ NPC (Gradle, JUnit tests)
├── rave/                    # Rave source tracks, beat analyses, and composed show timelines
├── config/
│   ├── geyser/              # Geyser Standalone config template (seeded once)
│   ├── mariadb/init/        # Idempotent DB and user init script (luckperms, coreprotect, librelogin)
│   ├── minecraft/           # Config templates synced into /data on start (incl. FancyNpcs skins)
│   ├── patches/minecraft/   # JSON patches re-applied on every start (Paper, Spigot, FAWE, Essentials, Multiverse, FancyNpcs, GrimAC)
│   ├── paper/               # Per-world Paper limits for creative
│   └── worldguard/          # WorldGuard spawn region template
├── scripts/
│   ├── build-plugins.sh     # Builds CoreProtect, mcMMO, GrimEscalation, trapaholics-spawn, trapaholics-predator, trapaholics-rave; fetches verified jars
│   ├── build-resourcepack.sh # Builds the Java zip and Bedrock .mcpack
│   ├── dev/                 # Local development stack (stack.sh + compose override)
│   ├── plugins/             # Builder Dockerfile and pinned versions/hashes (versions.env)
│   ├── rave/                # Dockerized audio normalization, beat analysis, show composer, and stage/model generator
│   ├── luckperms/           # Group definitions (groups.lp), setup.sh, and offline tests
│   ├── backup/              # Backup, encrypted Google Drive offload, Drive prune, and test suite
│   └── smoke/               # Isolated local smoke-test stack and runner
├── systemd/                 # Systemd service and timer units for backups
├── ARCHITECTURE.md          # Full system design, topology, plugin list, and security notes
├── DEPLOY.md                # Step-by-step deployment and operations runbook
└── docs/BACKUPS.md          # Backup schedule, rclone crypt setup, and restore procedure
```

## Quick Start and Common Operations

Full first-time setup (secrets, Floodgate key copy, GCP relay, Chunky pregen, and systemd timers) is in [DEPLOY.md](DEPLOY.md).

```bash
# Build/download non-Modrinth plugin jars (CoreProtect, GrimEscalation, trapaholics-spawn, trapaholics-predator, EssentialsX, Floodgate, Geyser)
scripts/build-plugins.sh

# Validate and start or update the stack
docker compose config -q
docker compose up -d

# Apply LuckPerms groups, creative world settings, and WorldGuard spawn regions
scripts/luckperms/setup.sh
scripts/luckperms/setup.sh --no-world   # LuckPerms groups only

# RCON console and role management
docker exec -i minecraft rcon-cli
docker exec minecraft rcon-cli "lp user <name> parent add builder"
```

Every image, Paper build, Modrinth plugin, and source/CI plugin is pinned in `docker-compose.yml` and `scripts/plugins/versions.env`. Back up before bumping versions; Minecraft world upgrades are one-way.

## Backups

Systemd timers run every 4 hours (`backup.sh`), offload archives older than 24 hours to encrypted Google Drive via `rclone crypt` (`offload.sh`), and prune Drive archives after 30 days (`prune-drive.sh`). Alerts are posted by the **usher** Discord bot (`USHER_ALERT_URL` / `USHER_ALERT_TOKEN` → usher `POST /alert` → admin-log channel). Do not use a Discord webhook for backup alerts.

Low disk does **not** mean “create this backup on Drive instead.” `backup.sh` still builds a local `.tar.zst` first. When free space is short it offloads the **oldest local** archive to Drive (ignoring the 24 h age rule) to make room; if that still cannot free enough space (or nothing local is left), the run fails and Discord alerts. See [docs/BACKUPS.md](docs/BACKUPS.md).

## Testing

```bash
# Backup script unit/integration harness (stubbed docker/rclone/df)
bash scripts/backup/test/run-tests.sh

# LuckPerms setup script offline tests (requires sqlite3)
bash scripts/luckperms/test/test-setup-wait.sh

# GrimEscalation unit tests (JDK 25 Gradle image; build-plugins.sh also runs them)
(cd plugins-src/grim-escalation && docker run --rm -u "$(id -u):$(id -g)" -e GRADLE_USER_HOME=/tmp/gradle \
  -v "$PWD":/w -w /w gradle:9.2-jdk25 ./gradlew --no-daemon test)

# trapaholics-spawn unit tests (same image; build-plugins.sh also runs them)
(cd plugins-src/trapaholics-spawn && docker run --rm -u "$(id -u):$(id -g)" -e GRADLE_USER_HOME=/tmp/gradle \
  -v "$PWD":/w -w /w gradle:9.2-jdk25 ./gradlew --no-daemon test)

# trapaholics-predator unit tests (same image; build-plugins.sh also runs them)
(cd plugins-src/trapaholics-predator && docker run --rm -u "$(id -u):$(id -g)" -e GRADLE_USER_HOME=/tmp/gradle \
  -v "$PWD":/w -w /w gradle:9.2-jdk25 ./gradlew --no-daemon test)

# Full local smoke test (refuses to run beside live ./minecraft, ./geyser, ./mariadb)
scripts/smoke/run-local.sh
```

## Documentation

- [ARCHITECTURE.md](ARCHITECTURE.md) — topology, plugin versions, world rules, resource plan, and security notes
- [DEPLOY.md](DEPLOY.md) — deployment steps, relay setup, pre-launch checks, and operations cheat sheet
- [docs/BACKUPS.md](docs/BACKUPS.md) — backup configuration, rclone crypt setup, and restore runbook
