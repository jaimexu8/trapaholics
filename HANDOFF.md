# Handoff

Development moved from the production server to a MacBook. Development and testing happen on
the Mac; the server only pulls and deploys. This file is the context a new agent needs on
either machine. Read it with README.md (operations), ARCHITECTURE.md (design), DEPLOY.md (first
setup of the host) and docs/RAVE-PLAN.md (the rave venue).

## Machines

| Machine | Role | Notes |
|---|---|---|
| MacBook | Development and testing | Clone of `github.com/jaimexu8/trapaholics`. Throwaway `.env`. Local stack: `scripts/dev/stack.sh`. |
| Production server (hostname `diddy`) | Runs the live server | User `jaime`, repo at `/home/jaime/trapaholics`. DEPLOY.md still says `ssh moth`, user `jt`, `/home/jt/trapaholics`; that is out of date, the ssh alias is whatever the user gives you. |
| GCP relay VM (`35.208.35.157`) | frps; `mc.trapaholics.net` points here | Forwards Java 25565 and Bedrock 19132 to the server over frp with PROXY protocol. Rarely touched (DEPLOY.md step 8). |

## Production at a glance

- One Docker Compose stack (`docker-compose.yml`, every version pinned): `minecraft` (Paper 26.3
  build 258, itzg image), `geyser` (Geyser Standalone + Floodgate for Bedrock), `mariadb`,
  `frpc`. No host ports are published; players come in through the relay.
- Worlds: `survival` (+ nether, end) and `creative` (+ nether, end). Spawn protection is
  WorldGuard. Logins: offline mode with LibreLogin Next.
- What is copied into the server on every `minecraft` start:
  - `config/minecraft/` is synced into `/data`, only for files newer than the server's copy.
  - `config/patches/minecraft/*.json` patches are re-applied.
  - `plugins-built/minecraft/*.jar` (gitignored) are copied into `/data/plugins`. Other
    plugins are downloaded by the container from pinned versions in `docker-compose.yml`.
- Plugin jars are never committed. `scripts/build-plugins.sh` builds them (from
  `plugins-src/` and pinned sources in `scripts/plugins/versions.env`) into `plugins-built/`.
  For deploys the user chose to build on the Mac and `scp` the jars to the server.
- Resource packs:
  - Java: built by `scripts/build-resourcepack.sh` into `.build/Taco Bell.zip`, published as a
    GitHub release (`resourcepack-vN`, asset `taco-bell.zip`). `RESOURCE_PACK` and
    `RESOURCE_PACK_SHA1` in `docker-compose.yml` point at it. `RESOURCE_PACK_ENFORCE: "TRUE"`:
    players must accept it.
  - Bedrock: `.build/taco-bell.mcpack`, copied by hand to `geyser/packs/taco-bell.mcpack` on the
    server (gitignored). Geyser forces it (`force-resource-packs: true`). Bump the version in
    `resourcepack-bedrock/manifest.json` whenever its content changes, or clients keep the old one.
- Live state that is not in git (on the server only): `minecraft/` (worlds and plugin data,
  including `plugins/trapaholics-rave/venue.yml` and `state.yml`), `geyser/`, `mariadb/`, `.env`,
  `plugins-built/`. Backups: `scripts/backup/`, docs/BACKUPS.md.
- Ops rules: leave the anti-lag settings as they are; profile with spark
  (`/spark profiler start --timeout 60`) if something might be heavy.

## Rave venue: where things stand

Branch `feat/rave-venue` (tracks `origin/feat/rave-venue`; not merged; no PR yet). Design and show
format: docs/RAVE-PLAN.md; commands and track workflow: README "Rave Venue".

Earlier work (still the baseline on production unless noted):
- Track tooling and tracks `outside` / `clarity`; 24/7 playlist and jukebox-style audio.
- Resource pack v5 (enforced): rave audio, stage models (trusses, lasers, moving heads, speakers),
  translucent beams, smooth laser transitions.
- Prebuilt stage via `/rave place` (FAWE) + `fixtures.yml` from `scripts/rave/stage.py`.
- Light show: lasers, moving heads, fireworks, beacons, particles (Java display entities).

Since then on `feat/rave-venue`:
- `/rave unsetvenue`: removes everything, restoring the pre-stage terrain from `venue-backup.schem`
  (or clearing a legacy stage footprint), deleting `venue.yml` / `placed-venue.yml`, stopping audio,
  despawning client fixtures/props, and removing the `Miku` FancyNpcs NPC and `rave` WorldGuard
  region.
- Raised stage: plinth at `u=0` (with `3x3` `iron_block` pyramids directly beneath all four `u=1`
  beacons so they light), walkable polished deck at `u=1`, front stairs at `f=1`, DJ riser slab
  behind the booth (`u=2`), and custom `dj_deck` prop on top of the booth counter (`u=3.5`).
- Laser mounts: vertical posts from the deck up to each laser. Emitter body stays level (yaw
  only); aperture and beam pitch so the housing does not swing into the posts.
- Bass-reactive speakers: `analyze` writes a `bass` envelope; `sync` copies
  `config/.../bass/<id>.yml`. Speakers kick forward in world space across all four venue facings
  and tip slightly (no Y-scale), throttled to 10 Hz with a deadband and sent only to near Java
  viewers (within hearing range + exit margin; far viewers hold speakers at rest).
- Automatic WorldGuard `rave` cuboid region (`41x45`, full world height, priority 10: no PvP, no
  mob spawning, no explosions/firework damage/fire spread, no non-staff building; `spawn`
  untouched) and FancyNpcs `rave_dj` NPC named `Miku` (`config/minecraft/plugins/FancyNpcs/skins/miku.png`).
- Tiered display `viewRange` LOD: `5.0` (~320 blocks) for beams, `2.5` (~160 blocks) for trusses
  and speakers, `1.5` (~96 blocks) for fixture housings and `dj_deck`.
- `scripts/build-plugins.sh` uses `--entrypoint ""` so the Maven image works under `--user` on
  Mac, and `scripts/luckperms/setup.sh` falls back to BSD `stat -f %Fm` on macOS. Docker Desktop
  needs about 8 GB RAM for paperweight's first decompile (4 GB OOMs).

Deploy state:
- Production (`diddy`) was restarted once on `3c6e952` (`resourcepack-v5`). It does **not** yet
  have the raised deck/posts/world-space speaker kick, `dj_deck` Java pack model, `Miku` DJ NPC,
  or automatic WorldGuard `rave` region. When deploying to `diddy`, publish `resourcepack-v6`
  (Java pack changed for `dj_deck`; Bedrock `.mcpack` did not change) and re-run `/rave place`.
  Do not deploy to `diddy` until the user asks.
- Local Mac stack (`scripts/dev/stack.sh`) is running with all 25 plugins enabled, updated
  `stage.schem` / `fixtures.yml` / `miku.png` DJ config / Java pack, and `scripts/luckperms/setup.sh`
  applied (`spawn` + `rave` WorldGuard regions active).

Verified: 77 `trapaholics-rave` unit tests (including `stage.schem` beacon `3x3` iron pyramid +
sky-column check, WorldGuard bounds, DJ pose, world-space speaker kick on all four facings, LOD
ranges, bass sampling, venue clear round-trip, and stage alignment), `test-setup-wait.sh`, and
live `setup.sh` + `/rave place` / `/rave unsetvenue` full-stage removal and lit-beacon checks.

Open items before merge to `main`:
- User sign-off on visuals/stage in the Java client and any optional `show.yml` or block tweaks.
- Production deploy (`resourcepack-v6` + jar + re-`/rave place` on `diddy`) and merge to `main`.

## Working on the Mac

One-time setup:
1. Install Docker Desktop (give it at least 6 GB of memory), Homebrew, then
   `brew install bash gh git`. The repo scripts need bash 4+ (Homebrew puts `/opt/homebrew/bin`
   ahead of `/bin` via its standard `~/.zprofile` setup). `zip` and `shasum` ship with macOS.
2. `gh auth login`, then `gh repo clone jaimexu8/trapaholics && cd trapaholics && git switch feat/rave-venue`.
3. Create `.env` in the repo root with throwaway values only (never production secrets). The
   format is `.env.example`; `MANAGEMENT_SERVER_SECRET` must be exactly 40 letters/digits.
   Leave `HOST_UID` and `HOST_GID` unset (or `1000`) on macOS; Docker Desktop handles mount
   permissions and macOS's gid `20` can collide with container groups.
4. Install a Java Edition client matching the server version (26.3).
5. Give Docker Desktop about 8 GB of memory (paperweight decompile OOMs at 4 GB). Stop the
   local stack before a cold rave plugin build if memory is tight.

Everyday loop:
- `scripts/build-plugins.sh`: builds every jar into `plugins-built/` (the rave plugin's first
  build takes about 5 minutes: paperweight sets up Paper's internals). For a rave-only rebuild
  after paperweight is cached, copy `plugins-src/trapaholics-rave` into `.build/src/` and run
  Gradle in the builder image (see recent agent history) or re-run the full script.
- `scripts/dev/stack.sh up`: builds the resource pack, serves it locally, starts mariadb and
  Paper on `localhost:25565`. Connect with the Java client, register with LibreLogin
  (`/register`), then `scripts/dev/stack.sh rcon op <name>`. For the stage: `/rave place`.
- After changing a plugin: rebuild the jar into `plugins-built/minecraft/`, then
  `scripts/dev/stack.sh up` again (recreates Paper).
- `scripts/dev/stack.sh down` keeps the world; `reset` wipes `.dev-data/`.
- Rave tooling: `scripts/rave/rave.sh add|analyze|compose|assets|stage|sync` (runs in Docker).
  After `stage.py` changes: `rave.sh stage`, rebuild the plugin if Java changed, recreate the
  stack, then `/rave place` in game.
- Unit tests run as part of the plugin build (`-Werror`).
- Full stack check (includes Geyser and LuckPerms): `scripts/smoke/run-local.sh`. It only runs
  where there is no production data, which is now the case on the Mac.
- Bedrock cannot be tested in the local stack (Geyser needs the relay setup); check Bedrock on
  production after deploying.
- Mac notes: `build-plugins.sh` / pack / stack have been run successfully here; keep fixing
  Linux-specific assumptions when they show up.

## Deploying to production

The user asks for a deploy, possibly from a branch other than `main`. Confirm with the user
before anything that restarts the server or publishes a release. Prefer local stack testing
first when they say so. Run the build and pack steps on the Mac; the server only pulls,
receives files and restarts. SSH alias is `diddy` (repo `~/trapaholics`). Give a ~30 s
in-game warning before restarting if anyone is online.

1. On the Mac: commit and push the branch. Build what changed:
   - plugins: `scripts/build-plugins.sh` (jars land in `plugins-built/minecraft/`);
   - Java pack (if `resourcepack/` changed): `scripts/build-resourcepack.sh`.
2. If the Java pack changed, publish it and point the server at it:
   ```bash
   cp ".build/Taco Bell.zip" .build/taco-bell.zip
   gh release create resourcepack-vN .build/taco-bell.zip --target <branch> --title "Resource pack vN" --notes "..."
   curl -sSfL -o /tmp/check.zip https://github.com/jaimexu8/trapaholics/releases/download/resourcepack-vN/taco-bell.zip
   shasum -a 1 /tmp/check.zip ".build/Taco Bell.zip"   # must match (or sha1sum on Linux)
   ```
   Update `RESOURCE_PACK` (URL) and `RESOURCE_PACK_SHA1` in `docker-compose.yml`, commit, push.
   The release is public as soon as it is created.
3. On the server:
   ```bash
   ssh <server>
   cd ~/trapaholics
   git status --short                 # must be clean; ask the user about any local edits
   git fetch && git switch <branch> && git pull --ff-only
   docker exec minecraft rcon-cli list    # who is online; tell the user before restarting
   ```
4. Copy the changed jars from the Mac (keep the old one for rollback):
   ```bash
   ssh <server> 'cd ~/trapaholics/plugins-built/minecraft && cp trapaholics-rave-1.0.0.jar /tmp/trapaholics-rave-1.0.0.jar.prev'
   scp plugins-built/minecraft/trapaholics-rave-1.0.0.jar <server>:trapaholics/plugins-built/minecraft/
   ```
   If the Bedrock pack changed (manifest version bumped):
   `scp .build/taco-bell.mcpack <server>:trapaholics/geyser/packs/taco-bell.mcpack`.
5. Restart on the server. `docker compose up -d minecraft` if `docker-compose.yml` changed,
   otherwise `docker compose restart minecraft`; `docker compose restart geyser` if the Bedrock
   pack changed. Then wait for healthy:
   `docker inspect -f '{{.State.Health.Status}}' minecraft`.
6. Verify: `docker logs --since 10m minecraft 2>&1 | grep -E 'WARN|ERROR|Exception|rave'`, and
   for the rave `docker exec minecraft rcon-cli rave status`. Report what you checked.
7. Rollback: put the `.prev` jar back and restart; for a pack, point `RESOURCE_PACK` and
   `RESOURCE_PACK_SHA1` back at the previous release.

Gotchas:
- The rave plugin compiles against Paper internals (paperweight). When Paper is updated, bump
  `paperDevBundle` in `plugins-src/trapaholics-rave/build.gradle.kts` to the same build.
- Templates in `config/minecraft/` only overwrite the server's copy when they are newer.
- If a plugin jar's filename changes (version bump), remove the old jar from
  `minecraft/plugins/` on the server too; syncing `/plugins` does not delete old filenames.
- Never run the smoke test or `scripts/dev/stack.sh` on the server (both refuse).
- `zip` is not installed on the server; build packs on the Mac.

## The user's preferences

- Java first: never reduce Java quality for Bedrock; Bedrock only has to keep working and see
  something.
- Commit, push, publish releases and deploy only when asked. Stage files by name. No AI
  attribution in commits or PRs.
- Plain, direct reports: what you ran, the results, what you could not verify.
