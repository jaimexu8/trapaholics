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
- **Do not create or suggest a WorldGuard `spawn` region in `creative`.** Survival spawn protection is intentional; creative spawn region is not requested.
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

## Overview

A single Paper 26.3 server hosts both Survival and Creative worlds so chat, tab list, and `/tpa` are shared natively. No host ports are published; all player traffic enters through a self-hosted `frp` relay on a GCP VM (`mc.trapaholics.net`).

| Service | Image / Version | Purpose |
|---|---|---|
| `minecraft` | `itzg/minecraft-server:2026.11.0-java25` (Paper 26.3 b258) | Single Paper server hosting all worlds (10 GB heap) |
| `geyser` | `eclipse-temurin:21.0.9_10-jre-alpine` (Geyser Standalone 2.12.1-b1307) | Bedrock NetherNet translation to Paper via Floodgate |
| `mariadb` | `mariadb:12.3.3` | Internal-only database for LuckPerms and CoreProtect |
| `frpc` | `fatedier/frpc:v0.72.0` | Tunnel client to `frps` on the GCP relay (`relay/`) |

### Worlds and Permissions

- **Survival** (`survival`, `survival_nether`, `survival_the_end`): hard difficulty, GriefPrevention claims (wilderness allows creeper damage and fire spread), WorldGuard spawn protection, vanilla bed/anchor respawn, Paper anti-xray (`engine-mode: 3` in overworld and nether), and GrimAC anticheat (Bedrock players automatically exempt via Floodgate; auto-kick thresholds in `config/minecraft/plugins/GrimAC/punishments.yml`, no auto-bans).
- **Creative** (`creative`): forced creative mode, easy difficulty, portals disabled, stricter per-world Paper/Spigot limits, CoreProtect logging.
- **Switching worlds:** `/survival` and `/creative` return players to their last location in that world group while Multiverse-Inventories swaps inventories, ender chests, XP, health, hunger, and potion effects.
- **LuckPerms groups** (`scripts/luckperms/groups.lp`):
  - `default` — chat, `/tpa`, `/home`, `/spawn`, `/survival`, `/creative`, `/frameify create`, GriefPrevention claims in survival, hand-building in creative.
  - `builder` — inherits `default`; adds FastAsyncWorldEdit and FastAsyncVoxelSniper in `world=creative` only.
  - `admin` — `*` everywhere (except `essentials.vanish.pickup` and `grim.verbose.enable-on-join`), keeps gamemode across world switches while still swapping inventories.

## Repository Layout

```text
.
├── docker-compose.yml       # Production stack (minecraft, geyser, mariadb, frpc)
├── .env.example             # Required environment variables and secrets template
├── frpc.toml                # frp client tunnel config (Java + Bedrock NetherNet)
├── relay/                   # frps compose and config deployed to the GCP relay VM
├── config/
│   ├── geyser/              # Geyser Standalone config template (seeded once)
│   ├── mariadb/init/        # Idempotent DB and user init script (luckperms, coreprotect)
│   ├── minecraft/           # Config templates synced into /data on start
│   ├── patches/minecraft/   # JSON patches re-applied on every start (Paper, Spigot, FAWE, Essentials)
│   ├── paper/               # Per-world Paper limits for creative
│   └── worldguard/          # WorldGuard spawn region template
├── scripts/
│   ├── build-plugins.sh     # Builds CoreProtect CE 25.0 and fetches verified CI/Geyser jars
│   ├── plugins/             # Builder Dockerfile and pinned versions/hashes (versions.env)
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
# Build/download non-Modrinth plugin jars (CoreProtect, EssentialsX, Floodgate, Geyser)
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

# Full local smoke test (refuses to run beside live ./minecraft, ./geyser, ./mariadb)
scripts/smoke/run-local.sh
```

## Documentation

- [ARCHITECTURE.md](ARCHITECTURE.md) — topology, plugin versions, world rules, resource plan, and security notes
- [DEPLOY.md](DEPLOY.md) — deployment steps, relay setup, pre-launch checks, and operations cheat sheet
- [docs/BACKUPS.md](docs/BACKUPS.md) — backup configuration, rclone crypt setup, and restore runbook
