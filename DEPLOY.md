# Deploying the trapaholics server

Step-by-step setup on the Debian host (`ssh moth`, user `jt`, repo at
`/home/jt/trapaholics`). Design background: [ARCHITECTURE.md](ARCHITECTURE.md).
Backups: scripts in `scripts/backup/`, systemd units in `systemd/`, full guide in
[docs/BACKUPS.md](docs/BACKUPS.md). Step 11 below sets them up.

What runs (all from `docker-compose.yml`, every version pinned):

| Container | What | Data dir |
|---|---|---|
| `minecraft` | Paper 26.3 build 258, 10 GB heap, all worlds | `./minecraft` |
| `geyser` | Geyser Standalone 2.12.1-b1307 on the `mc` network (fixed IP `172.28.10.10`) | `./geyser` |
| `mariadb` | MariaDB 12.3.3 (LTS), databases `luckperms` + `coreprotect` + `librelogin` | `./mariadb` |
| `frpc` | frp client 0.72.0 on the `mc` network (fixed IP `172.28.10.11`), tunnels to frps on the GCP relay | - |

No host ports are published. Players connect at **`mc.trapaholics.net`**
(Java `25565`, Bedrock `19132`), which points at the GCP relay VM
(`35.208.35.157`) running frps from `relay/` (step 8).

Worlds on the single Paper server: `survival` (+ `survival_nether`,
`survival_the_end`) and `creative` (+ `creative_nether`, `creative_the_end`).
Chat, tab list and `/tpa` are shared natively. There is no Velocity.

**Networking (important):**

- `geyser` is on the normal Compose `mc` network with the fixed IP
  `172.28.10.10` and connects to Paper at `minecraft:25565` (with PROXY). A
  `minecraft` restart does **not** affect Geyser's networking.
- `frpc` is on the `mc` network with the fixed IP `172.28.10.11`. It forwards
  relay `25565/tcp` → `minecraft:25565` and `19132/tcp` → geyser
  `172.28.10.10:19132` (both with PROXY v2), and `19133/udp` → geyser
  `172.28.10.10:19133` (NetherNet media). Geyser trusts PROXY headers on its
  signaling port only from `172.28.10.11`. frpc reconnects on its own when
  `minecraft` or `geyser` restart.

---

## 0. Prerequisites

- Docker Engine + the Compose plugin (`docker compose version`), and `jt` in the
  `docker` group.
- ~3 GB free for images, the plugin build cache (`.build/`) and fresh worlds.
- Internet access from the host (Paper, plugins and Maven dependencies are
  downloaded on first start/build).

## 1. Get the repo

```bash
git clone https://github.com/jaimexu8/trapaholics.git ~/trapaholics
cd ~/trapaholics
```

## 2. Secrets (`.env`)

Start from `.env.example`, fill in `USHER_ALERT_URL` / `USHER_ALERT_TOKEN`
(same token as usher `ALERT_TOKEN`), and generate the rest
as random hex values:

```bash
cd ~/trapaholics
[ -e .env ] || cp .env.example .env
chmod 600 .env
fill() { grep -q "^$1=." .env || sed -i "s|^$1=\$|$1=$2|" .env; }
for v in MARIADB_ROOT_PASSWORD LUCKPERMS_DB_PASSWORD COREPROTECT_DB_PASSWORD LIBRELOGIN_DB_PASSWORD \
         RCON_PASSWORD FRP_AUTH_TOKEN; do
  fill "$v" "$(openssl rand -hex 24)"
done
# The management server secret must be exactly 40 characters:
fill MANAGEMENT_SERVER_SECRET "$(openssl rand -hex 20)"
# Containers run as you (jt), so data dirs stay owned by you:
fill HOST_UID "$(id -u)"
fill HOST_GID "$(id -g)"
grep -E '^[A-Z_]+=$' .env   # anything listed here is still empty
```

Keep hex (or other `[A-Za-z0-9]`) values. Store a copy of `.env` in your password
manager.

> If you change `LUCKPERMS_DB_PASSWORD`, `COREPROTECT_DB_PASSWORD`, `LIBRELOGIN_DB_PASSWORD` or
> `MARIADB_ROOT_PASSWORD` **after** `./mariadb` was initialised, MariaDB keeps
> the old ones: change them in SQL too (`ALTER USER`), or re-run
> `01-databases.sh` (step 6).

## 3. Create the data dirs (owned by you)

If Docker creates missing bind-mount dirs itself, they end up owned by root.
Create them yourself first. `minecraft` and `geyser` run as `HOST_UID:HOST_GID`
from `.env` (your `id -u`/`id -g`, set in step 2; jt is 1002 on the Debian host),
so `./minecraft` and `./geyser` must be owned by you:

```bash
cd ~/trapaholics
mkdir -p minecraft geyser mariadb
sudo chown -R "$(id -u):$(id -g)" geyser minecraft
chmod -R u+rwX geyser minecraft
```

## 4. Build the source-built / CI plugins

```bash
cd ~/trapaholics
scripts/build-plugins.sh
```

This builds a small builder image (Maven + JDK 25), then:

- builds **trapaholics-spawn** (`plugins-src/trapaholics-spawn`, Gradle + unit tests) → `plugins-built/minecraft/`
- builds **CoreProtect CE 25.0** (commit `a561c56`, targets 26.3) with
  `-Dproject.branch=development` (required for master CE builds) → `plugins-built/minecraft/`
- downloads **EssentialsX + EssentialsXSpawn 2.22.1-dev+28-f8724e2** (CI #1833) with sha256
- downloads **Floodgate Spigot 2.2.5-b141** with sha256 → `plugins-built/minecraft/`
- downloads **Geyser Standalone 2.12.1-b1307** with sha256 → `plugins-built/geyser/`

Pins are in `scripts/plugins/versions.env`. Re-run after changing a pin.
`--clean` wipes checkouts and caches.

All other plugins are downloaded by the `minecraft` container from Modrinth,
pinned by version ID in `docker-compose.yml`.

## 5. Seed the Geyser config (before first start)

```bash
cd ~/trapaholics
cp -n config/geyser/config.yml geyser/config.yml
```

The template uses Geyser's built-in signaling (`bedrock.signaling.mode:
builtin`) on TCP 19132 and advertises the relay, `mc.trapaholics.net:19133`,
for the NetherNet media. Nothing in it is secret.

Do **not** start `frpc` yet. The Floodgate key does not exist until Paper has
started once (next steps).

## 6. Start everything except the tunnel

```bash
cd ~/trapaholics
docker compose config -q && echo compose OK
docker compose up -d mariadb
docker compose ps mariadb          # repeat until (healthy)
```

### MariaDB databases (required when `./mariadb` already existed)

MariaDB runs `/docker-entrypoint-initdb.d` **only** on an empty datadir. If
`./mariadb` already held data before this deploy (a reused volume, or a restore),
the `luckperms` / `coreprotect` / `librelogin` databases and users were never created. Run the
idempotent init script by hand. It's safe to run on a fresh datadir too, and it
also re-applies the passwords from `.env`:

```bash
docker exec mariadb /docker-entrypoint-initdb.d/01-databases.sh
docker exec mariadb sh -c 'mariadb -uroot -p"$MARIADB_ROOT_PASSWORD" -N -e "SHOW DATABASES;"' \
  | grep -xE 'luckperms|coreprotect|librelogin'
# Expect all three names. Re-run any time after rotating a DB password in .env.
```

Then start Paper:

```bash
docker compose up -d minecraft
docker compose logs -f minecraft        # until "Done (…)! For help, type "help""
docker compose ps minecraft             # (healthy)
```

Start `geyser` after the Floodgate key is in place (below).

### Floodgate key (share with Geyser, never commit)

Floodgate on Paper generates `minecraft/plugins/floodgate/key.pem` on first
start. Geyser Standalone needs the **same** file next to its config:

```bash
# After minecraft has created the key:
cp minecraft/plugins/floodgate/key.pem geyser/key.pem
chmod 600 minecraft/plugins/floodgate/key.pem geyser/key.pem
# Geyser runs as you (HOST_UID:HOST_GID), so you must own both files:
sudo chown "$(id -u):$(id -g)" geyser/key.pem geyser/config.yml
docker compose up -d geyser
docker compose logs geyser | grep -iE 'Done|error|exception'
```

Geyser should log `Advertised address mc.trapaholics.net resolves to …`,
`Built-in signaling started on http://0.0.0.0:19132, with NetherNet on UDP port
19133` and `Done`.

### CoreProtect → MySQL (required check)

```bash
docker exec mariadb sh -c 'mariadb -uroot -p"$MARIADB_ROOT_PASSWORD" -N coreprotect -e "SHOW TABLES;"' | head
# Expect co_block, co_user, … . An empty result means CoreProtect fell back to SQLite.
ls minecraft/plugins/CoreProtect/database.db 2>/dev/null && echo "WARNING: SQLite file present"
```

If the tables are missing, re-run `01-databases.sh` (above). It re-applies the
`coreprotect` password from `.env`, which `CFG_COREPROTECT_DB_PASSWORD` also
feeds into CoreProtect's config. Then run `docker compose restart minecraft`
and check again.

### LibreLogin → MySQL (required check)

```bash
docker exec mariadb sh -c 'mariadb -uroot -p"$MARIADB_ROOT_PASSWORD" -N librelogin -e "SHOW TABLES;"'
# Expect LibreLogin's tables. An empty result means it could not reach MariaDB.
docker logs minecraft 2>&1 | grep -E '\[LibreLogin\] (Successfully connected|Disabling)'
```

LibreLogin refuses every login while its database is unreachable. Fix it the
same way as CoreProtect: re-run `01-databases.sh`, then restart minecraft.

### Plugins

```bash
docker logs minecraft 2>&1 | grep -E 'ERROR|Error occurred|Could not load'
docker exec minecraft rcon-cli plugins
```

Expected (names may vary slightly): CoreProtect, Essentials, EssentialsSpawn,
FastAsyncVoxelSniper, FastAsyncWorldEdit, Floodgate, GriefPrevention, GrimAC,
GrimEscalation, LuckPerms, Multiverse-Core, Multiverse-Inventories,
Multiverse-NetherPortals, WorldGuard, Chunky, frameify, FancyNpcs, trapaholics-spawn. **No** ViaVersion, PlotSquared, regular WorldEdit,
or Velocity plugins.

Harmless log lines you may see:

- Essentials' "LuckPerms without Vault".
- An `Unable to write eula` line on the very first start of a fresh data dir.

## 7. LuckPerms + creative world + WorldGuard spawns

```bash
cd ~/trapaholics
scripts/luckperms/setup.sh
# Restart once: FAWE writes config.yml, then the limits patch applies, and the
# creative paper-world.yml + spigot.yml hopper settings load.
docker compose restart minecraft
# After restart, wait for RCON, then re-apply groups if you like:
scripts/luckperms/setup.sh --no-world
```

`setup.sh` does:

- Applies `scripts/luckperms/groups.lp` (`default`, `builder`, `admin`) over RCON
  **without clearing** the groups: every node is set in place, then only nodes the
  groups have in MariaDB but `groups.lp` doesn't list are unset. Players keep their
  permissions throughout, so it is safe to re-run on a live server. It then polls
  MariaDB (LuckPerms writes asynchronously) until every `groups.lp` node is present
  and stable over 3 reads, failing after ~120 s with the missing nodes listed.
  Offline test of that logic: `scripts/luckperms/test/test-setup-wait.sh`.
- Creates Multiverse worlds `creative` (normal), `creative_nether` (nether), and
  `creative_the_end` (end), forces creative + easy, enables and links creative
  nether/end portals via Multiverse-NetherPortals, and **reads back** gamemode /
  difficulty / portal-form from Multiverse's `worlds.yml`.
- Moves unsafe nether and End spawns (ARCHITECTURE.md §5.5). An existing spawn
  is kept if feet and head are passable, the floor is any solid non-harmful
  block (an admin hub on nether bricks, stone bricks or obsidian is kept), there
  is no lava/fire within one block, it is under the nether roof (feet y <= 126)
  and, in the End, not within 4 blocks of the 0,0 exit portal. Otherwise a
  nether spawn is replaced by natural ground found with `spreadplayers` near
  0,0 and an End spawn by 100.5,49,0.5 on the obsidian arrival platform. Each
  new spawn is read back from `worlds.yml`, so re-runs don't move it. Works on a
  live server (no restart); the log shows `<world> spawn ... is safe; unchanged`
  or `<world> spawn set to x,y,z`. Chunks it force-loads for the checks are
  released afterwards, also when the script fails or is interrupted (Ctrl-C),
  and the temporary marker entity it uses for the search is always killed.
- Appends the creative Paper per-world limits (`config/paper/creative-paper-world.yml`)
  to the `paper-world.yml` Paper wrote for each creative dimension
  (`minecraft/survival/dimensions/minecraft/{creative,creative_nether,creative_the_end}/paper-world.yml`).
  Paper's own `_version` line is kept. Creative hopper rate/amount and spawner
  nerfing are Spigot settings, applied by the itzg patch
  `config/patches/minecraft/spigot-creative.json` on every start.
- Makes the live GriefPrevention `Claims.Mode`
  (`minecraft/plugins/GriefPreventionData/config.yml`) match the repo for all six
  worlds (`survival*`: `Survival`, `creative*`: `Disabled`). GriefPrevention
  writes its own mode (`Creative`, which requires a claim to build) for a world
  created after it loaded, and the itzg `/config` sync then skips the file because
  the live copy is newer. On a mismatch `setup.sh` rewrites only those entries,
  checks the rewritten file before moving it into place, runs `gpreload` (it
  replies only in the server log, so `setup.sh` checks that GriefPrevention
  re-saved the file) and re-reads it, failing if the modes still differ. The log shows `GriefPrevention Claims.Mode
  corrected and reloaded` when it had to fix something.
- Seeds the WorldGuard **spawn** region for both `survival` and `creative` from
  `config/worldguard/spawn-regions.yml`, runs `wg reload`, then has WorldGuard
  re-save the regions and checks that the spawn region and its flags came back.
- Verifies: the only LuckPerms `false` nodes are admin's `essentials.vanish.pickup` and `grim.verbose.enable-on-join`; builder FAWE/VoxelSniper only in
  creative worlds (`creative`, `creative_nether`, `creative_the_end`); default has no FAWE/WorldEdit/VoxelSniper nodes; default has
  `multiverse.teleport.self.ll.survival` / `.creative` and `trapaholics.{spawn,home,sethome,delhome}`; default has
  `multiverse.access.<world>` for all six worlds and `multiverse.teleport.self.w.<world>` for `survival`, `creative`,
  `creative_nether`, `creative_the_end`; for default and builder (any world/server context) the only
  `multiverse.teleport*` nodes are `multiverse.teleport.self.w.{survival,creative,creative_nether,creative_the_end}`
  and `multiverse.teleport.self.ll.{survival,creative}`, there is no `*`, `multiverse.*`, regex (`r=`) node or
  other node ending in `*` that matches a `w.`/`ll.` teleport node for `survival_nether`/`survival_the_end`, and
  the only parent group is builder's `default` (so no `group.admin`); the live
  Multiverse-Inventories config has the `last_location` share active.

Check:

```bash
docker exec minecraft rcon-cli "lp listgroups"
docker exec minecraft rcon-cli "lp group builder permission info"
grep -A3 '^  builder:' minecraft/plugins/FastAsyncWorldEdit/config.yml
docker exec minecraft rcon-cli "mvinv list"
grep -A3 'spawn:' minecraft/plugins/WorldGuard/worlds/{survival,creative}/regions.yml
```

(WorldGuard's `rg` commands reply asynchronously, so `rg info` over RCON prints
nothing. Use them in-game, or read `regions.yml`.)

### What the groups can do

| Group | Survival worlds | Creative world | Everywhere |
|---|---|---|---|
| `default` | GriefPrevention claims; no FAWE; `/mv tp survival` but not into `survival_nether` / `survival_the_end` | Build by hand only; no FAWE / VoxelSniper; `/mv tp` to all three creative worlds | Chat, `/tpa` `/tpahere` `/tpaccept`, `/home` `/sethome` `/delhome` (one home per world group via `trapaholics-spawn`), `/spawn`, `/survival`, `/creative`, `/frameify create` |
| `builder` (inherits default) | same as default (**no FAWE**) | `fawe.limit.builder` + `fawe.permpack.basic` + `fawe.bypass.regions` + FastAsyncVoxelSniper (`voxelsniper.%`); `/speed` | |
| `admin` | `*` | `*` | `*` (minus `essentials.vanish.pickup` and `grim.verbose.enable-on-join`; keeps their gamemode across worlds, see below) |

Multiverse 5 nodes for world switch (finer teleport on by default):
`multiverse.access.<world>` (all six worlds: portals and `/survival` returning
to a saved nether/end spot need it), `multiverse.teleport.self.ll.<world>` (what
`/survival` / `/creative` use) and `multiverse.teleport.self.w.<world>` (plain
`/mv tp <world>`: `survival`, `creative`, `creative_nether`, `creative_the_end`
only, so `/mv tp survival_nether` / `survival_the_end` are refused). `/spawn`
only needs `trapaholics.spawn`.

### `/survival` and `/creative` return you to where you were

`config/minecraft/commands.yml` aliases `/survival` → `mv tp ll:survival` and
`/creative` → `mv tp ll:creative`. `ll:` is Multiverse-Inventories' **last
location** destination (no extra plugin):

- When a player teleports from one world to another, Multiverse-Inventories saves
  the spot they left in that world's group profile (share `last_location`,
  switched on by `share-handling.active-optional-shares: [last_location]` in
  `config/minecraft/plugins/Multiverse-Inventories/config.yml`). It also saves on
  quit and on server shutdown. Profiles live in
  `minecraft/plugins/Multiverse-Inventories/groups/<group>/`, so this **survives
  restarts**. Java and Bedrock (Floodgate UUID) players are handled the same.
- `/survival` from creative goes back to the last spot **anywhere in the survival
  group**: if you left from the nether, you return to the nether spot.
  `/creative` from survival goes back to your last creative spot.
- No saved spot (first visit) → that world's **spawn**.
- Running `/survival` while already in a survival world (or `/creative` in
  creative) does not cross groups: you go to the world spawn (from the nether /
  end: to the spot where you last left the overworld, else its spawn).
- It is a normal cross-world teleport, so the inventory swap still happens.
  `sharables.apply-last-location-for-all-teleports: false` keeps it to these two
  commands: `/spawn`, `/home`, `/tpa`, portals still go where they point.
- The location is used exactly as saved (no safety check), like a `/back`.

**Spawns, homes and beds (`trapaholics-spawn`):**

- Group spawns are Multiverse-Core world spawns. Set them with `/mv setspawn`
  while standing in `survival` or `creative`. EssentialsX `/setspawn` is
  disabled (`config/patches/minecraft/essentials-spawn.json`); its spawn is not
  used.
- Homes are stored in `minecraft/plugins/trapaholics-spawn/homes/<uuid>.yml`,
  one per world group. Legacy EssentialsX homes
  (`minecraft/plugins/Essentials/userdata/<uuid>.yml`) are **not** imported.
- Existing beds carry over: if a player has no home in a group and their vanilla
  respawn point is a bed in that group's overworld, the bed becomes their home on
  their next join or first death (log line `Adopted bed home ... trigger=join` or
  `trigger=respawn`).
- Respawn anchors are overridden: dying in the nether respawns at the group's
  home (or overworld spawn) even with a charged anchor, and anchors never set a
  home.
- `/sethome` refuses a spot inside a block, over lava/fire/the void, or (in
  survival) with no floor within 3 blocks, and says why. Creative homes may be
  in mid-air. A bed click picks a safe spot beside the bed, or refuses with a
  message if there is none.
- If a home later becomes obstructed or unsafe, or its bed was broken, `/home`
  and respawn use the group's overworld spawn and tell the player why.
- End portals in a nether and nether portals in an end have no destination
  (Multiverse-NetherPortals says so and the player stays put), so they never
  cross groups.
- **a_very_big_noob** (issue #12) has three legacy EssentialsX homes and a forced
  nether respawn point (`0, 128, 0`), so nothing is adopted for him. Ask him to
  right-click his bed or run `/sethome` where he wants his survival home. To set
  it for him: read the `homes:` section of his
  `minecraft/plugins/Essentials/userdata/<uuid>.yml`, pick one, and while he is
  **offline** (the plugin caches homes for online players) write
  `minecraft/plugins/trapaholics-spawn/homes/<uuid>.yml`:

  ```yaml
  homes:
    survival:
      world: survival
      x: <x>      # copy x/y/z/yaw/pitch from the Essentials home
      y: <y>
      z: <z>
      yaw: <yaw>
      pitch: <pitch>
  ```

  If the chosen home is next to his bed, you can instead point his respawn at
  the bed block while he is online and let the plugin adopt it at his next death
  or join:
  `docker exec minecraft rcon-cli "execute in minecraft:overworld run minecraft:spawnpoint a_very_big_noob <bedX> <bedY> <bedZ>"`
  (`minecraft:overworld` is the `survival` dimension).

**Admin gamemode vs inventories:** Multiverse-Core `enforce-gamemode` forces
players into each world's gamemode unless they have `mv.bypass.gamemode.<world>`
(the node name in Multiverse-Core 5.8.2). Admin `*` includes it, so admins keep
whatever gamemode they were in when they switch worlds; everyone else is forced.
Multiverse-Inventories
`share-handling.enable-bypass-permissions` is **false**, so admin `*` does
**not** skip the survival ↔ creative inventory swap (that setting also gates
`mvinv.bypass.gamemode.*`).

FAWE limits (tune in `config/patches/minecraft/fawe-limits.json`, then restart
`minecraft`):

| | `default` (unused for FAWE) | `builder` |
|---|---|---|
| max-changes | 50 000 | 2 000 000 |
| max-radius / brush | 16 / 8 | 128 / 32 |
| history | 16 MB | 256 MB |
| concurrent actions | 1 | 2 |

### Staff

Join once (so LuckPerms knows your UUID), then:

```bash
docker exec minecraft rcon-cli "lp user <name> parent add admin"
docker exec minecraft rcon-cli "lp user <name> parent add builder"
```

Avoid OPs. Keep `ops.json` for the owner only, as a break-glass fallback.

> **Don't give one user both `admin` and `builder`**, and never add explicit
> `false` nodes to `default` or `builder`. In LuckPerms an exact `false` beats
> admin's `*`. The only `false` nodes in `groups.lp` are admin's
> `essentials.vanish.pickup` and `grim.verbose.enable-on-join` (checked by
> `setup.sh`).

> **Note:** `essentials.tp` is intentionally **not** granted to `builder`. That
> node allows `/tp` to any player without asking. Use `/tpa` / `/tpahere`.

## 8. Tunnel: frp relay (Java + Bedrock)

Paper has `proxies.proxy-protocol: true`. From now on it **rejects every
connection that doesn't start with a PROXY header**, so set the tunnel up
**before** starting it. frpc sends PROXY v2.

**Never** tunnel RCON (`25575`). RCON stays internal
(`docker exec minecraft rcon-cli` only).

### Pre-flight: Paper must already require PROXY (required)

The itzg patch in `config/patches/minecraft/paper-global.json` only applies once
Paper has written `config/paper-global.yml`, so after the first boot. Do **not**
start frpc until this prints `true`:

```bash
awk '/^proxies:/{p=1} p&&/proxy-protocol:/{print $2; exit}' minecraft/config/paper-global.yml
```

If it prints `false` or nothing, restart `minecraft` once and check again.
Otherwise, if a tunnel sends PROXY headers into a Paper that doesn't expect them,
every join fails.

### frp relay on GCP (required: Java and Bedrock at mc.trapaholics.net)

The relay is the GCP e2-small VM `instance-20261129-183318` (project
`server-516218`, zone `us-central1-a`, external IP `35.208.35.157`, ssh
`jaime@35.208.35.157`). DNS: `mc.trapaholics.net` **A** → `35.208.35.157`.
The VM also runs an unrelated Caddy on 80/443; frps uses none of those ports.

1. **GCP firewall** (Cloud Shell, as the project owner; the VM's own service
   account cannot change firewall rules):

   ```bash
   gcloud compute firewall-rules create trapaholics-minecraft --project=server-516218 \
     --network=default --direction=INGRESS --action=ALLOW \
     --rules=tcp:25565,tcp:19132,udp:19133,tcp:7000 \
     --source-ranges=0.0.0.0/0 --target-tags=minecraft
   gcloud compute instances add-tags instance-20261129-183318 --project=server-516218 \
     --zone=us-central1-a --tags=minecraft
   ```

   `7000/tcp` is the frp control port (token auth, TLS forced).

2. **Token.** `FRP_AUTH_TOKEN` in `.env` (generated in step 2). The relay needs
   the same value.

3. **frps on the VM** (Docker, host networking, from `relay/`):

   ```bash
   ssh jaime@35.208.35.157 mkdir -p trapaholics-relay
   scp relay/compose.yml relay/frps.toml relay/.env.example jaime@35.208.35.157:trapaholics-relay/
   grep '^FRP_AUTH_TOKEN=' .env | ssh jaime@35.208.35.157 'umask 077; cat > trapaholics-relay/.env'
   ssh jaime@35.208.35.157 'cd trapaholics-relay && sudo docker compose up -d && sudo docker compose logs frps'
   # → frps tcp listen on 0.0.0.0:7000 / frps started successfully
   ```

4. **frpc at home:**

   ```bash
   docker compose up -d frpc
   docker compose logs frpc
   # → login to server success, then start proxy success for java,
   #   bedrock-signaling and bedrock-media
   ```

Bedrock uses NetherNet only (Bedrock 26.60+ no longer connects over RakNet).
Players add a server **`mc.trapaholics.net`**, port **`19132`**: the client
talks to Geyser's built-in signaling over TCP 19132, and Geyser's answer tells
it to send the WebRTC media to `mc.trapaholics.net:19133` (UDP), which frp
carries to Geyser. Signaling is plain HTTP, so a Bedrock player sees a
one-time "trust on first use" prompt on their first join.

Real IPs: frpc sends PROXY v2 to Paper (Java) and to Geyser's signaling port.
The media arrives from frpc's address, so Geyser takes the player's IP from
signaling (`prefer-signaling-proxy-address: true`, with
`haproxy-protocol-whitelisted-ips: [172.28.10.11]`).

If the VM's external IP changes (an ephemeral IP changes on stop/start; reserve
it as static to avoid this), update the `mc.trapaholics.net` A record and
`docker compose restart geyser frpc`: both resolve the name at start.

### Healthcheck with PROXY

Compose sets `USES_PROXY_PROTOCOL=true` on `minecraft` so the itzg healthcheck
sends a PROXY header (`mc-health --use-proxy`). Without that, Paper rejects the
probe and the container stays unhealthy once `proxies.proxy-protocol` is on.

## 9. Survival spawn, WorldGuard, Chunky pregen

`setup.sh` (step 7) creates and verifies a **spawn** region (±48 blocks around
0,0, no PvP/explosions/fire/mob spawning) in both `survival` and `creative`.
It's a **required** step: if `setup.sh` failed or was run with `--no-world`,
don't open the server until both `regions.yml` files contain `spawn:`. Once
you've built a real hub, adjust the region in-game with `/rg redefine spawn`.

Pre-generate survival before opening (Chunky; this CPU hates live generation):

```bash
docker exec minecraft rcon-cli "chunky world survival"
docker exec minecraft rcon-cli "chunky center 0 0"
docker exec minecraft rcon-cli "chunky radius 3000"
docker exec minecraft rcon-cli "chunky start"
docker exec minecraft rcon-cli "chunky progress"
# optional:
docker exec minecraft rcon-cli "chunky world survival_nether" && \
docker exec minecraft rcon-cli "chunky radius 1000" && docker exec minecraft rcon-cli "chunky start"
```

Watch disk space (`df -h /home`). Chunky pauses on shutdown and resumes with
`chunky continue`.

## 10. Pre-launch checks (inventory + Bedrock + real IP)

### Inventory separation

Do this with two accounts or by switching worlds carefully:

1. Join as a normal player. Take a unique item in **creative** (e.g. rename a
   diamond with an anvil).
2. Run `/survival`. Confirm the item is **gone** from inventory, armour, and
   ender chest. XP / effects should reset to the survival group's state.
3. Run `/creative` again — the creative item returns, and you are back where
   you stood in creative (not at spawn). Walk somewhere in survival, `/creative`,
   `/survival`: you return to that survival spot. Restart and repeat: still
   remembered.
4. From creative, `/tpa` a friend in survival and accept — inventories must still
   not leak (Multiverse-Inventories swaps on world change).
5. Die in creative and respawn — still no leak into survival.
6. Relog in each world — inventories stay separated.
7. As `builder`: `//set stone` works in **creative**, is refused in **survival**.
8. As `default`: `//set` refused in both worlds.
9. Chat and tab list show players in both worlds; `/tpa` works across worlds.

### Bedrock join (current client) + real IP — required

10. **Bedrock, current client.** On a phone or console with the newest Bedrock
    release (26.60 or later), from **outside** your home network (mobile data),
    add a server `mc.trapaholics.net`, port `19132`, and join (accept the
    one-time trust prompt). Check:
    - Geyser logs the player: `docker compose logs geyser | tail -20`
      (a `... has connected to the Java server` line).
    - The player appears in `docker exec minecraft rcon-cli list` with
      Floodgate's `.` prefix and lands in `survival`.
    - Walk, place a block, chat, `/creative`, `/survival`.
    If the client hangs on "Locating server", check that frpc is logged in
    (`docker compose logs frpc`), that the geyser log shows `Built-in
    signaling started`, and that
    `curl http://mc.trapaholics.net:19132/v1/join` returns the server's JSON.
11. **Real-IP check.** Join over Java from outside your network and look up your
    public IP (e.g. `curl -s https://ifconfig.me` on that device). Then run
    `grep 'logged in with entity id' minecraft/logs/latest.log | tail -3`. The
    line must show **your public IP**, not `127.0.0.1` or `172.28.10.x`. If it
    shows a local address, PROXY v2 is off on the tunnel you joined through.
    Bedrock players should show their public IP in the geyser log too.

## 11. Backups

The backup system is `scripts/backup/` (`backup.sh`, `offload.sh`,
`prune-drive.sh`, `backup.conf`), `systemd/` (three `.service` + `.timer` pairs)
and **[docs/BACKUPS.md](docs/BACKUPS.md)**. It expects containers `minecraft`,
`geyser`, `mariadb` and dumps databases **`luckperms`**, **`coreprotect`** and **`librelogin`**.

1. Install tools: `sudo apt-get install -y rclone zstd curl`.
2. Create rclone remotes `gdrive` and `gdrive-crypt` as in docs/BACKUPS.md §2.
   Store the crypt password and salt in your password manager.
3. `.env` must contain `USHER_ALERT_URL`, `USHER_ALERT_TOKEN`, and `MARIADB_ROOT_PASSWORD`.
4. Enable the three timers:

   ```bash
   cd ~/trapaholics
   sudo cp systemd/trapaholics-*.service systemd/trapaholics-*.timer /etc/systemd/system/
   sudo systemctl daemon-reload
   sudo systemctl enable --now trapaholics-backup.timer
   sudo systemctl enable --now trapaholics-offload.timer
   sudo systemctl enable --now trapaholics-prune-drive.timer
   systemctl list-timers 'trapaholics-*'
   ```

5. Run one backup by hand:
   `sudo systemctl start trapaholics-backup.service && journalctl -u trapaholics-backup -n 50`.

---

## Operations cheat sheet

```bash
docker compose ps
docker compose logs -f <service>
docker exec minecraft rcon-cli <command>
docker compose restart minecraft
docker compose up -d                        # apply compose/template changes
```

- **Config templates:** files under `config/minecraft/` are copied into the data
  dir on start when newer than the live file; `${CFG_*}` placeholders are filled.
  `config/patches/minecraft/` is re-applied on **every** start.
- **Geyser config** is not managed by itzg — edit `geyser/config.yml` (seeded once
  from `config/geyser/config.yml` with `cp -n`) and `docker compose restart geyser`.
  Geyser (and Paper)
  run as `HOST_UID:HOST_GID` from `.env`; keep `./geyser` and `./minecraft` owned
  by that user.
- **Never tunnel RCON (25575).** It stays inside Docker (`docker exec minecraft rcon-cli`).
- **Smoke test** (on a dev machine, never next to live data):
  `scripts/smoke/run-local.sh`. It refuses to run if `./minecraft`, `./geyser`,
  `./mariadb` or the real stack exist.
- **Bumping versions:** change the pin (image tag, `PAPER_BUILD`, Modrinth version
  ID, or `scripts/plugins/versions.env`), back up, run `scripts/build-plugins.sh`
  if needed, then `docker compose up -d`. World upgrades are one-way.
