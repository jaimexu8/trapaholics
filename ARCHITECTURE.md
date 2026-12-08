# trapaholics.net - Minecraft Server Architecture

> Owner: jaimexu. Repo: `~/trapaholics` on the Debian home server (`/home/jt/trapaholics`),
> remote `https://github.com/jaimexu8/trapaholics.git`.
> Players connect at **`mc.trapaholics.net`** (Java and Bedrock) through a
> self-hosted frp relay on a GCP VM. Deploy steps: [DEPLOY.md](DEPLOY.md).
> Backups: [docs/BACKUPS.md](docs/BACKUPS.md).

---

## 1. Goals & Non-Goals

### Goals
- Public Java Edition server, **open to anyone** (no whitelist), at
  `mc.trapaholics.net` with no port number needed.
- Two game modes:
  - **Survival** - mostly vanilla on **hard** difficulty, with quality-of-life
    plugins: TPA, homes, spawn, player land claims (GriefPrevention), and
    WorldGuard protecting spawn.
  - **Creative** - **creative worlds** (`creative`, `creative_nether`,
    `creative_the_end`). Everyone builds by hand; **builders** get
    **FastAsyncWorldEdit (FAWE)** and terrain tools.
- **One server:** survival and creative are separate **worlds on a single Paper
  server**, so chat, the tab list and `/tpa` are shared natively (§3.2).
- **Java and Bedrock, vanilla clients only.** Bedrock players join through Geyser
  + Floodgate (§5.7). Java players without a Mojang account (offline/"cracked"
  launchers) join with a password through LibreLogin Next (§5.9).
- **Everything on Minecraft 26.3** (§4).
- **LuckPerms** is the single source of truth for roles and permissions (§6).
- Everything runs in Docker on the home server, reproducible from this repo.
- **Automatic full backups every 4 hours**, encrypted and moved to Google Drive
  after 24 hours, deleted from Drive after 30 days (§10).

### Custom plugins
- The owner can write small Paper plugins when no maintained plugin supports the
  target version or the feature is simple. Prefer maintained plugins for anything
  complex or security-critical (permissions, region protection, world editing).

### Non-Goals (for now)
- **Plots** (PlotSquared) until it supports 26.3, and only if the owner wants them.
- Modded gameplay, minigames, economy, ranks-for-purchase.

---

## 2. Constraints

| Constraint | Consequence |
|---|---|
| Home network **cannot port-forward** (CGNAT / no router access) | All inbound traffic arrives through an outbound tunnel from the home server to a public relay (§5.1). |
| Single physical host: **16 GB RAM, Intel Xeon E3-1220** (4 cores / 4 threads, 3.1 GHz, 2011) | Everything shares this. Single-core speed is modest, so the main server thread is the bottleneck (§7). |
| `/home` is a 3.5 TB disk shared with other data and is nearly full | Backups leave the server for Google Drive after 24 hours, or sooner when space is short (§10). |

---

## 3. High-Level Topology

### 3.1 Topology

```
            Java players                          Bedrock players
   mc.trapaholics.net:25565/tcp       mc.trapaholics.net:19132/tcp + 19133/udp
                  │                                     │
                  ▼                                     ▼
        ┌──────────────────────────────────────────────────────────┐
        │  GCP e2-small relay (35.208.35.157), frps                 │
        │  :7000 control · :25565/tcp · :19132/tcp · :19133/udp     │
        └────────────────────────────┬─────────────────────────────┘
                                     │ outbound tunnel (initiated from home)
                                     ▼
 ┌──────────────────── Debian home server (Docker) ───────────────────────┐
 │                                                                         │
 │  frpc ──► minecraft:25565 (PROXY v2)                                    │
 │       └─► geyser:19132/tcp signaling (PROXY v2) + 19133/udp media       │
 │           geyser ──► minecraft:25565 (PROXY)                            │
 │                                                                         │
 │  minecraft = ONE Paper 26.3 server                                      │
 │    worlds: survival (+ nether/end), creative (+ nether/end)             │
 │      │                                                                  │
 │      ▼                                                                  │
 │  mariadb:3306 (LuckPerms, CoreProtect, LibreLogin; internal only)       │
 └─────────────────────────────────────────────────────────────────────────┘
```

**Key idea:** one Paper server holds every world, so chat, the tab list, `/tpa`
and every plugin are shared natively. No proxy and no network plugins.

### 3.2 Why one server

Chosen over separate survival and creative servers behind Velocity: shared chat,
tab and `/tpa` with no extra plugins, one set of configs, less RAM than three JVMs.

Accepted trade-offs and how they're handled:
- **Shared main thread.** Heavy creative activity can lag survival on this CPU.
  FastAsyncWorldEdit spreads edits across ticks and off the main thread; per-rank
  FAWE limits and tighter creative per-world limits cap the rest (§5.6).
- **Inventory separation.** Creative items must never reach survival:
  Multiverse-Inventories groups (§5.5).
- **WorldEdit isolation.** FAWE is server-wide, so its use is restricted with
  LuckPerms `world=creative` / `creative_nether` / `creative_the_end` contexts (§6).
- **One restart or crash affects everyone, and every world runs one version.**

> If creative lag ever hurts survival badly, the fallback is splitting creative
> into its own Paper server behind Velocity.

---

## 4. Version Target

- **Minecraft 26.3**, Paper build 258, via `itzg/minecraft-server` (Java 25).
  Every version is pinned in `docker-compose.yml` and
  `scripts/plugins/versions.env`; never use `latest`.
- **EssentialsX 2.22.1-dev** (CI build): the 2.22.0 release only supports up to
  26.1.2. Swap to the 2.22.1 release when it ships.
- **CoreProtect 25.0** is built from source (the public release stops at 26.2).
- **Geyser runs as a standalone container**, because the Geyser Paper plugin
  lagged behind on version support.

> Minecraft world upgrades are one-way. Back up before bumping `VERSION`.

---

## 5. Components

### 5.1 Cloud relay (GCP)
- GCP e2-small VM `instance-20261129-183318` (project `server-516218`, zone
  `us-central1-a`), external IP `35.208.35.157`. It also runs an unrelated Caddy
  on 80/443.
- Runs **frps 0.72.0** in Docker with host networking, from `relay/`
  (`~/trapaholics-relay` on the VM). Setup: DEPLOY.md step 8.
- GCP firewall rule `trapaholics-minecraft` (target tag `minecraft`) opens
  `25565/tcp`, `19132/tcp`, `19133/udp` and `7000/tcp` (frp control; token auth,
  TLS forced).

### 5.2 Tunnel
- **frpc** (`frpc` container, fixed IP `172.28.10.11` on the `mc` network,
  config `frpc.toml`) dials frps and exposes:
  - `25565/tcp` → `minecraft:25565`, PROXY v2;
  - `19132/tcp` → Geyser signaling `172.28.10.10:19132`, PROXY v2;
  - `19133/udp` → Geyser NetherNet media `172.28.10.10:19133`.
- **Real player IPs:** Paper has `proxies.proxy-protocol: true` and rejects any
  connection without a PROXY header, including direct LAN joins.
- No game port is published on the host.

### 5.3 DNS
- `mc.trapaholics.net` **A** → `35.208.35.157`. Geyser and frpc resolve the name
  at start, so restart both if the IP changes. The VM's IP is ephemeral unless
  reserved as static in GCP.

### 5.4 Minecraft server (one Paper 26.3 server)
- Container **`minecraft`**, `TYPE=PAPER`, data in `./minecraft`, `MEMORY=10G`,
  Aikar flags.
- **`online-mode=false`**: LibreLogin Next does authentication instead (§5.9).
  `white-list=false` set explicitly (26.3 defaults it to true).
- RCON enabled, password from `.env`, never tunnelled.
- **Management server** (vanilla JSON-RPC over WebSocket, port 25585, TLS off,
  `MANAGEMENT_SERVER_SECRET` in `.env`), reachable only on the Docker networks.
  The **usher** Discord bot (separate repo, `~/usher`) joins the
  `trapaholics_mc` network and uses it for the live player list, start/stop
  events and admin kick/ban.
- Plugins:

| Purpose | Plugin | Notes |
|---|---|---|
| Permissions | **LuckPerms** (MariaDB storage) | Per-world rules with `world=` contexts (§6) |
| Worlds | **Multiverse-Core 5.8.2** (+ Multiverse-NetherPortals 5.1.0) | Manages `creative`, `creative_nether`, and `creative_the_end`, per-world gamemode, and linked creative portals |
| Inventory separation | **Multiverse-Inventories 5.3.6** | Separate survival (`survival` + nether/end) and creative (`creative` + nether/end) inventories, ender chests, XP, health/hunger and effects (§5.5) |
| Teleports & utilities | **EssentialsX 2.22.1-dev** (+ EssentialsXSpawn) | `/tpa`, `/msg`, `/list` work across worlds (`home`/`sethome`/`delhome`/`renamehome`/`spawn` disabled in favor of `trapaholics-spawn`; respawn handler `none`) |
| Spawn, homes & respawn | **trapaholics-spawn 1.0.0** (ours, `plugins-src/trapaholics-spawn`) | Per-world-group `/spawn`, `/home`, `/sethome`, `/delhome`, bed home/respawn sync, and respawn logging (§5.5) |
| World editing | **FastAsyncWorldEdit 2.16.3** | **Not** regular WorldEdit; limited by world context (§6) |
| Terrain tools | **FastAsyncVoxelSniper 3.2.5** | Goes through FAWE |
| Protection | **WorldGuard 7.0.21** | Spawn regions in survival and creative |
| Player claims | **GriefPrevention 16.18.8** | **Survival worlds only** (creeper terrain damage and fire spread allowed outside claims). `Claims.Mode`: `Survival` for the three survival worlds, `Disabled` for the three creative worlds, so anyone builds freely in creative; `setup.sh` enforces this on the live config (DEPLOY.md step 7) |
| Block logging / rollback | **CoreProtect 25.0** (source build, MariaDB) | Any world |
| Bedrock | **Floodgate** | Paired with the Geyser container (§5.7) |
| Login for offline accounts | **LibreLogin Next 0.26.5** (+ PacketEvents 2.14.0) | Mojang auth for premium names, password for the rest (§5.9). MariaDB storage |
| Skins for offline accounts | **SkinsRestorer 15.12.6** | `/skin <name>` |
| Pre-generation | Chunky | Admin only |
| Map art | **Frameify 1.0.0** | `/frameify create <name> <url> <w> <h>` bakes an image into vanilla maps. Players have `frameify.create` only; max 4x4, no animation, auto-place off (`config/minecraft/plugins/frameify/config.toml`) |
| NPCs | **FancyNpcs 2.12.1+383** | Packet-based NPCs (`/npc create <name>`). Admin only (via admin `*`; no player nodes granted). Fixed skins live in `config/minecraft/plugins/FancyNpcs/skins/` (`/npc skin <npc> <file>.png`) or use a `textures.minecraft.net` URL; a player name follows that player's skin changes. MineSkin timeout raised to 20s (`config/patches/minecraft/fancynpcs.json`) |
| Custom mob models | **BetterModel 3.8.0** | Renders Blockbench models with item displays. Only used for The Predator; config in `config/minecraft/plugins/BetterModel/` (obfuscation and player-animation/armor modules off, `follow-mob-invisibility: false`). Its generated assets are vendored into the Taco Bell pack |
| Stalker mob | **trapaholics-predator 1.0.0** (ours, `plugins-src/trapaholics-predator`) | The Predator: appears only to lone survival players at night or in the dark, visible only to its target, escalating per-player dread from glimpses to a rare attack. Bedrock players get a mannequin fallback once a MineSkin texture is configured. `/predator` is op only |
| Rave venue | **trapaholics-rave 1.0.0** (ours, `plugins-src/trapaholics-rave`) | 24/7 synced playlist and packet-based light show (`rave:` item display models on Java, fireworks/beacons/particles on Java and Bedrock), WorldGuard `rave` cuboid protection, and FancyNpcs `rave_dj` on stage. `/rave` is op only; details in [docs/RAVE-PLAN.md](docs/RAVE-PLAN.md) and README.md |
| Anticheat | **GrimAC 2.3.74** | Async simulation anticheat (bundles PacketEvents 2.0); automatically exempts Bedrock players via Floodgate. `TimerA.drift` raised to 250 ms via `config/patches/minecraft/grimac.json` |
| Anticheat escalation | **GrimEscalation 1.0.0** (ours, `plugins-src/grim-escalation`) | Grim kick lines run `grimescalate kick ...` from the console. Every kick is recorded in `plugins/GrimEscalation/kicks.json` (7 days); the 3rd Grim kick within 24h becomes a 12h profile ban. Only Grim kicks count. Players marked with the console-only `grimmark` command (`plugins/GrimEscalation/marks.json`) are also kicked early when a check reaches its `marked-limits` value. Each kick and ban posts one message to the usher admin-log channel (`config/minecraft/plugins/GrimEscalation/config.yml`, token `CFG_USHER_ALERT_TOKEN` from `USHER_ALERT_TOKEN`). Details: README.md (Anticheat) |
| Performance | spark (built into Paper) | |

### 5.5 Worlds

| World | Gamemode | Difficulty | Who builds | FAWE / VoxelSniper | Claims |
|---|---|---|---|---|---|
| **`survival`** (default/spawn world) + `survival_nether` + `survival_the_end` | survival | **hard** | everyone | admins only | GriefPrevention |
| **`creative`** + `creative_nether` + `creative_the_end` | creative (forced) | easy | everyone, by hand | **builders + admins** | none (CoreProtect for rollback) |

- `level-name=survival`, so the vanilla nether and end are `survival_nether` and
  `survival_the_end`. Creative has its own linked `creative_nether` and
  `creative_the_end` (Multiverse-Core + Multiverse-NetherPortals); portals never
  cross between creative and survival. An end portal built in a nether, or a
  nether portal built in an end, has no Multiverse-NetherPortals link: it
  reports "This portal has no destination" and the player stays put.
- **Moving between worlds:** `/survival` and `/creative` alias
  `mv tp ll:survival` / `mv tp ll:creative`, Multiverse-Inventories'
  last-location destination: players return to where they last were in that
  group, or to its spawn if nothing is saved.
- **Direct teleports:** everyone has `multiverse.access.<world>` for all six
  worlds (portals, and `/survival` returning to a saved nether/end spot, need
  it) and plain `/mv tp` into `survival`, `creative`, `creative_nether` and
  `creative_the_end`. `/mv tp survival_nether` and `/mv tp survival_the_end`
  are refused for `default` and `builder` ("You do not have permission to
  teleport yourself!"); those dimensions are reached through portals. `/spawn`
  is trapaholics-spawn's own teleport and needs only `trapaholics.spawn`.
- **Nether and End spawns:** Multiverse's default nether spawn is 0,128,0, on
  the bedrock roof; the default End spawn is on the main island at 0,0, where
  the exit portal's bedrock pillar is generated on first entry.
  `scripts/luckperms/setup.sh` keeps a spawn that is already safe (passable
  feet and head, any solid non-harmful floor so admin-built hubs survive, no
  lava/fire within one block, under the nether roof, off the End exit portal)
  and otherwise sets a new one with `/mv setspawn`, read back from `worlds.yml`:
  - Nether (`survival_nether`, `creative_nether`): vanilla `spreadplayers` puts
    a marker on ground under y=118 within 16, then 32, 64, 128 blocks of 0,0
    (a random spot within that radius). The spot is used only if feet and head
    are air, the floor is netherrack, basalt, blackstone, nylium, soul sand or
    soul soil, and there is no lava or fire within one block.
  - End (`survival_the_end`, `creative_the_end`): 100.5,49,0.5, on the 5x5
    obsidian platform vanilla rebuilds there for every portal arrival
    (`setup.sh` places the same platform first).
  These spawns are only used by `/mv tp` and `/mv spawn`; portals, `/spawn`,
  `/home` and respawn never send players there.
- **Inventory groups (Multiverse-Inventories):** `survival` = `survival`,
  `survival_nether`, `survival_the_end`; `creative` = `creative`,
  `creative_nether`, `creative_the_end`. Both groups use `shares: [all]` and
  `sharables.validate-bed-anchor-respawn-location: false` (excluding
  `-bed_spawn` made Multiverse-Inventories separate `bed_spawn` per world and
  call `setBedSpawnLocation(world.getSpawnLocation(), true)` on every nether/end
  entry). Forced plugin-initiated respawn writes still happen on world changes
  (seen on survival/creative switches and on nether/end entry, pointing at the
  destination world's spawn); `trapaholics-spawn` cancels every forced
  plugin-initiated `PlayerSetSpawnEvent` and logs it
  (`Cancelled forced plugin respawn write ...`), so player NBT respawn points
  are never corrupted. As a result the vanilla respawn point is one value per
  player rather than one per group; respawn does not depend on it because
  homes are stored per group.
- **Gamemode** is forced per world for everyone except admins, who keep their
  current gamemode (admin `*` includes `mv.bypass.gamemode.*`).
- **Spawn, homes, beds, and respawn (`trapaholics-spawn`):**
  - World groups are resolved by Multiverse naming (`%overworld%_nether` and
    `%overworld%_the_end` map to `%overworld%`), keeping survival and creative
    strictly isolated.
  - `/spawn` teleports to the current world group's **overworld** spawn (read
    via Multiverse-Core API), never to a nether/end spawn and never across
    groups. Admins set it with `/mv setspawn`.
  - **One home per world group** (`plugins/trapaholics-spawn/homes/<uuid>.yml`):
    survival and creative homes are independent. Running `/sethome`,
    `/sethome <name>`, or right-clicking a bed in an overworld sets or replaces
    that group's single home and respawn point (multiple homes are disallowed;
    beds still explode in nether/end as in vanilla). A bed click sends one
    message (the plugin replaces the vanilla "Respawn point set" notification).
    `/sethome` in a group overworld also sets the vanilla respawn point there,
    unless that point is currently a bed in the other group.
  - **Where a bed home stands:** on the floor beside either half of the bed
    (cardinal or diagonal, standing on carpet or slabs), nearest to the player;
    on top of the bed only if nothing beside it is safe. If no spot is safe the
    click is refused, the player is told, and the vanilla respawn point is not
    changed.
  - **Existing beds:** a player with no home in a group whose vanilla respawn
    point is a bed in that group's overworld has the bed adopted as home on join
    or on respawn (logged as `Adopted bed home`).
  - `/home` teleports to the current group's home, or falls back to that
    group's overworld spawn when no home is set. `/delhome` removes the current
    group's home and clears the vanilla respawn point if it is in that group.
  - **Respawn:** dying (or exiting the End) in any dimension of a group respawns
    the player at that group's home, or at that group's overworld spawn if no
    home is set. Respawn anchors are overridden the same way (they never set a
    home). Stale non-overworld respawn points in player NBT are cleared.
  - **Unsafe homes:** one check decides both `/sethome` and `/home`/respawn, so
    a home that is accepted is never rejected later unless the world changes.
    It only catches clear danger: a suffocating block in the player's feet or
    head cell, lava/fire/magma/campfire/cactus/powder snow at or under the feet,
    the void, or (outside creative/spectator worlds) no floor within 3 blocks
    under the player's footprint. Chests, fences, doors, stairs and slabs are
    fine; creative homes may be in mid-air. `/sethome` refuses an unsafe spot
    with the reason. A home that later becomes unsafe, or whose bed was broken,
    sends `/home` and respawn to the group's overworld spawn with the reason.
  - **Logging:** deaths log `Respawn ... reason=DEATH deathWorld=...`; End exits
    log `EndExit ... from=...`; both include group, source (`home`,
    `group-spawn`, or `group-spawn(<reason>)`), and final coordinates.
  - Home files are written atomically. A failed write leaves the previous home
    in effect and tells the player; an unreadable or malformed file (non-section
    `homes`, missing or non-numeric coordinates) is logged and never
    overwritten.
  - EssentialsX's `home`, `sethome`, `delhome`, `renamehome`, `setspawn`, and
    `spawn` commands are disabled and `respawn-listener-priority` is `none` in
    `config/patches/minecraft/essentials-spawn.json` so two systems never fight.
- Pre-generate survival with Chunky (DEPLOY.md step 9).

### 5.6 FAWE limits and lag control
- FAWE limits per rank in `config/patches/minecraft/fawe-limits.json`: max blocks
  changed, radius, history and concurrent operations.
- Creative per-world limits (`creative`, `creative_nether`, `creative_the_end`):
  Paper settings in `config/paper/creative-paper-world.yml` (spawn caps,
  Alternate Current redstone, tick rates) and Spigot hopper/spawner settings in
  `config/patches/minecraft/spigot-creative.json`.
- Watch with spark. If creative still hurts survival, see the fallback in §3.2.

### 5.7 Bedrock support (Geyser + Floodgate)
- **Geyser Standalone** container (`geyser`, fixed IP `172.28.10.10`).
- Bedrock uses **NetherNet** only (Bedrock 26.60+ dropped RakNet). Geyser runs
  **built-in signaling** on TCP 19132 and advertises `mc.trapaholics.net:19133`
  for the NetherNet media. Players add `mc.trapaholics.net`, port 19132; signaling
  is plain HTTP, so they see a one-time "trust on first use" prompt.
- Geyser trusts PROXY headers only from frpc (`172.28.10.11`) and takes Bedrock
  players' real IPs from signaling (`prefer-signaling-proxy-address: true`).
- Geyser connects to `minecraft:25565` with PROXY protocol (`use-haproxy-protocol`).
- **Floodgate** lets Bedrock players join without a Java account. Its `key.pem` is
  shared between Geyser and Floodgate, is a secret, and must never be committed.
  Bedrock names get Floodgate's `.` prefix (pinned by
  `config/patches/minecraft/floodgate.json`) and the same LuckPerms groups.
- Map art reaches Bedrock through Geyser, which struggles with many or animated
  maps; Frameify is capped accordingly (§5.4).

### 5.8 Database (MariaDB)
- One MariaDB container (`mariadb`) on an internal network for **LuckPerms**,
  **CoreProtect** and **LibreLogin**. Not exposed to the host or internet;
  credentials in `.env`.

### 5.9 Offline accounts (LibreLogin Next)
- Paper runs with `online-mode=false`, and **LibreLogin Next** decides how each
  Java login is checked (`config/minecraft/plugins/LibreLogin/config.conf`):
  - **A name that belongs to a Mojang account** must pass Mojang authentication
    (`auto-register = true`). It keeps its Mojang UUID (`new-uuid-creator =
    MOJANG`), so existing players keep their data, permissions, claims and bans.
    A cracked client can't use that name. If the Mojang lookup fails, the login
    is refused.
  - **Any other name** is an offline account with the offline UUID. The player
    runs `/register <password> <password>` once and `/login <password>` after
    that. A login is remembered for 12 hours from the same IP.
  - **Bedrock players** (Floodgate) are logged in automatically.
- Until they log in, players wait frozen in LibreLogin's void world `limbo` and
  can only run the login commands. After login they return to where they were.
- `limbo` **must be in the survival group** of Multiverse-Inventories
  (`groups.yml`). Otherwise the trip through limbo on a password login
  overwrites the player's survival inventory. `scripts/luckperms/setup.sh`
  fails if it is missing.
- Accounts live in the MariaDB database `librelogin` (in the backups). Staff
  commands: `/librelogin user info|setpassword|unregister|premium|cracked <name>`
  (admin only).
- A player who later buys a Mojang account for the same name can run `/premium`
  to switch to Mojang login.

---

## 6. Permissions Model (LuckPerms)

Groups are defined in `scripts/luckperms/groups.lp` and applied with
`scripts/luckperms/setup.sh`. Rules are scoped per world with LuckPerms `world=`
contexts.

| Group | Inherits | Survival worlds | Creative worlds | Everywhere |
|---|---|---|---|---|
| `default` | - | GriefPrevention claims; `/mv tp survival` only (no direct `/mv tp` into `survival_nether` / `survival_the_end`) | Build by hand. **No FAWE or VoxelSniper**; `/mv tp` to all three | Chat, `/tpa`, `/tpahere`, `/tpaccept`, `/home`, `/sethome`, `/delhome`, `/spawn`, `/survival`, `/creative`, `/frameify create` |
| `builder` | default | same as default (**no FAWE**) | **FAWE + FastAsyncVoxelSniper**, with builder limits | |
| `admin` | - | `*` | `*` | `*` |

- **FAWE and VoxelSniper nodes for `builder` are granted only with
  `world=creative`, `world=creative_nether`, and `world=creative_the_end`.**
  Survival players, builders included, never have them.
- No explicit `false` nodes (an exact `false` beats admin's `*`), except two
  deliberate admin opt-outs: `essentials.vanish.pickup` (vanished admins don't
  pick up items) and `grim.verbose.enable-on-join` (no raw GrimAC verbose spam
  on join; real alerts stay on). `setup.sh` fails on any other `false` node.
- Avoid OPs; `ops.json` only for the owner as a break-glass fallback.
- Promotion is manual: `/lp user <name> parent add builder`.

---

## 7. Resource Plan

| Container | Java heap (`MEMORY`) | Real usage (approx.) | Notes |
|---|---|---|---|
| minecraft | 10G | ~12 GB | All worlds on one server |
| geyser | 512M | ~0.7 GB | Bedrock translation |
| mariadb | - | ~0.4 GB | `innodb-buffer-pool-size=192M` |
| frpc | - | negligible | |
| **Total** | | **~13 GB** | Leaves ~3 GB for Debian, Docker and disk cache |

- JVM memory use runs ~15-25% above the heap setting; don't let the host swap.
- **CPU is the tighter limit** (one main thread for all worlds):
  `view-distance=10`, `simulation-distance=8`, survival pre-generated with
  Chunky, FAWE and creative limits (§5.6).

---

## 8. Directory Layout (`~/trapaholics`)

```
trapaholics/
├── README.md                ← overview and quick reference
├── ARCHITECTURE.md          ← this file
├── DEPLOY.md                ← deploy steps and operations
├── docker-compose.yml       ← minecraft, geyser, mariadb, frpc
├── frpc.toml                ← frp client config
├── relay/                   ← frps config deployed to the GCP VM
├── .env                     ← secrets (gitignored)
├── config/                  ← tracked config templates and patches
├── plugins-src/             ← our own plugins (grim-escalation, trapaholics-spawn, trapaholics-predator, trapaholics-rave), built by scripts/build-plugins.sh
├── scripts/                 ← plugin builds, LuckPerms setup, backup/, smoke test
├── systemd/                 ← backup services and timers
├── docs/BACKUPS.md
├── minecraft/               ← Paper data: all worlds + plugins (gitignored)
├── geyser/                  ← Geyser data incl. Floodgate key (gitignored)
├── mariadb/                 ← MariaDB datadir (gitignored; backed up via dump)
└── backups/                 ← local backup archives (≤ ~24 h old, gitignored)
```

---

## 9. Operations

- **Restarts:** `restart: unless-stopped`; `docker compose restart minecraft`.
- **Updates:** pin versions, back up, then bump.
- **Console:** `docker exec -i minecraft rcon-cli`.
- **Monitoring:** spark for lag; usher posts start/stop to Discord; backup
  failures and Grim kicks/bans (GrimEscalation) alert the admin Discord
  channel (§10).

---

## 10. Backups

Every backup is a full snapshot (worlds, plugins and their data, Geyser data
including the Floodgate key, a `mariadb-dump` of the three databases, configs,
`.env`), so one archive can rebuild the server. Implementation, install and
restore steps: [docs/BACKUPS.md](docs/BACKUPS.md).

| # | Requirement |
|---|---|
| B1 | A **full backup** is created **every 4 hours** and stored locally on the server. |
| B2 | A backup **older than 24 hours** is uploaded automatically to the owner's **Google Drive**, into **`mc-backups`**. |
| B3 | Once a backup has been **verified in Google Drive**, it is deleted from the local server. |
| B4 | If there **isn't enough disk space** for a new backup, the **oldest local backups are moved to Google Drive** (upload, verify, delete) one at a time until there is room. |
| B5 | A local backup is **never deleted unless it has been uploaded and verified** first. |
| B6 | Every backup is **encrypted before it leaves the server** (rclone crypt). |
| B7 | A backup is **permanently deleted from Google Drive 30 days after it was uploaded**. |

- Alerts (failed backup, failed upload, skipped backup, failed prune) are posted
  by the usher Discord bot to the admin-log channel via `USHER_ALERT_URL` /
  `USHER_ALERT_TOKEN` in `.env` (usher `ALERT_TOKEN` + localhost `POST /alert`).
- GrimEscalation posts every Grim kick and every 12h anticheat ban to the same
  channel through `http://usher:1790/alert` (same token, passed to the plugin as
  `CFG_USHER_ALERT_TOKEN`). If usher is unreachable the kick or ban still
  happens and a warning is logged.
- The rclone crypt password and salt must be stored off the server (password
  manager). Without them every Drive backup is unrecoverable.
- The owner's Drive has 5 TB, so Drive capacity isn't a concern.

---

## 11. Security Notes

- No game port is published on the host; only frpc reaches `minecraft:25565`
  and Geyser. MariaDB is on an internal network. RCON and the
  management server are never tunnelled.
- frp: token auth on both sides and TLS forced on the control connection.
- `online-mode=false` with LibreLogin Next (§5.9): names that belong to a Mojang
  account are still verified by Mojang; other Java names are protected only by
  their password. Bedrock players are verified through Geyser (Xbox Live) and
  Floodgate.
- Bans by player (GrimEscalation, `/ban`) don't stop an offline player from
  coming back under a new name. Use `/ban-ip` for those.
- The Floodgate `key.pem` lets whoever holds it log in as any Bedrock player. It
  lives in the gitignored `./geyser` and `./minecraft/plugins/floodgate` and is in
  the backups.
- The server is **open to anyone**, so protection comes from GriefPrevention
  claims in survival, WorldGuard at both spawns, CoreProtect rollback,
  Multiverse-Inventories keeping creative items out of survival, FAWE limited to
  builders in `creative`, minimal `default` permissions, **GrimAC 2.3.74**
  (Bedrock players exempt via Floodgate), and **Paper anti-xray** (`engine-mode:
  3` in `survival` and `survival_nether`, disabled in `survival_the_end` and
  creative worlds).
- Backups contain secrets (`.env`, the Floodgate key) and player data. Local
  archives aren't encrypted, so `backups/` is owner-only; Drive copies are always
  encrypted.
