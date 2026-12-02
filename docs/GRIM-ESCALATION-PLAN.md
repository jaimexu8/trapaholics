# Plan: Grim kick escalation (2 kicks in 24h → 12h ban) with usher alerts

Status: implemented on branch `feat/grim-escalation` (plan §7 steps 1-6); not deployed. Step 7 (apply live) is pending. Written 2026-12-02. All times are
America/New_York (EST) unless marked UTC. The `minecraft` container and its
logs use UTC (EST = UTC-5).

## 1. Requirements (from the owner)

1. Keep GrimAC kicking cheaters, using the retuned kick thresholds in §4.3.
2. When a player gets their **2nd Grim kick within any 24-hour window**, ban
   them for **12 hours**. The ban is always 12 hours: no escalation and no
   permanent auto-bans. Permanent bans stay manual.
3. Every Grim kick and every ban posts **one message each** to the Discord
   `#admin-log` channel through the **usher** bot. Each message names the
   player, the flags behind it, the kick(s), and the ban if there is one.
4. Only Grim kicks count. Manual `/kick`, keepalive timeouts and Paper's
   "floating too long" kicks do not.

## 2. Current state

- Paper 26.3 (build 258), GrimAC 2.3.74 (from Modrinth via `MODRINTH_PROJECTS`
  in `docker-compose.yml`), EssentialsX 2.22.1-dev, LuckPerms, CoreProtect.
- Grim punishments live in `config/minecraft/plugins/GrimAC/punishments.yml`
  (template). They are synced to `minecraft/plugins/GrimAC/punishments.yml`
  (live) on container start, but only when the template is newer than the live
  file. To apply a change live: `cp` the template over the live file, then
  `docker exec minecraft rcon-cli "grim reload"` (see the file header).
- Today each kick line runs Essentials `kick %player% <reason>`. The player
  sees only the reason text ("Unfair movement advantage", "Unfair combat
  advantage", "Invalid packets", "Suspicious activity"). Staff see
  `Player Console kicked <name> for <reason>.`
- Grim never bans, and nothing installed counts kicks across sessions.
- Grim's own Discord webhook is off (`minecraft/plugins/GrimAC/discord.yml`
  has `enabled: false`), so it won't produce duplicate messages.
- Grim exempts Bedrock (Floodgate) players automatically (ARCHITECTURE.md §5.4).
- Grim's flag history is SQLite at `minecraft/plugins/GrimAC/data/history.v1.db`
  (WAL mode, live). Tables: `grim_violations(player_uuid, session_id,
  check_id, vl, occurred_at ms)`, `grim_checks(check_id, display,
  stable_key)`, `grim_players(uuid, current_name)`, `grim_sessions`. Always
  copy `history.v1.db*` (including `-wal` and `-shm`) somewhere else before
  reading it.

## 3. How Grim 2.3.74 punishments work (verified from bytecode)

Verified with `javap -c` on `ac/grim/grimac/manager/PunishmentManager`,
`PunishGroup` and `ViolationHistory` from
`minecraft/plugins/grimac-bukkit-2.3.74.jar`:

- **Group membership** is a case-insensitive *substring* match on the
  check name (or its alternative name). Entries starting with `!` exclude
  checks. So `"Timer"` matches Timer, TickTimer **and** TimerLimit unless
  `"!TimerLimit"` is also listed. `"Place"` matches RotationPlace,
  PositionPlace and AirLiquidPlace, and `"Aim"` matches AimDuplicateLook and
  AimModulo360. AntiKB reaches the `Knockback` group through its alternative
  name.
- **The count is per group, not per check:** every flag from any check in
  the group within the last `remove-violations-after` seconds (300 here).
  The YAML value is in seconds; the code multiplies it by 1000.
- **State belongs to the player object**, so it resets on reconnect.
- **Command syntax** `threshold:interval`: the command runs when the group
  count reaches `threshold`. With `interval` 0 it runs **once per session**
  (`executeCount`). Otherwise it runs again every `interval` flags.
- **Consequence:** a kick ends the session, so a higher "ban" threshold in
  the same group can never fire. Bans therefore have to be decided across
  sessions, which is this plan.
- **Placeholders** available in commands: `%player%`, `%check_name%`
  (display name, no spaces), `%vl%` (that check's count in the group window),
  `%description%`, `%stable_key%`, `%verbose%`.
- Commands are dispatched as console on the global region scheduler (the main
  thread on Paper).
- **Grim API events** exist in the jar under `ac.grim.grimac.api.event.events`,
  including `FlagEvent` (player, check, verbose) and `CommandExecuteEvent`
  (fired before each punishment command; cancellable).

## 4. Evidence

Data: Grim history from 2026-11-30 20:27 to 2026-12-02 12:06 (about 39 hours):
20,977 flags across 5 players. The current kick thresholds went live on
2026-11-30 at 20:59 (commit `b2022f7`). The owner states BrapChimp and XsisT_
use a cheat client, and a_very_big_noob and beck3k don't. haime is the owner
and has no flags.

### 4.1 Flags per player (whole period)

| Player | Client | Sessions | Main flags (count, highest VL) |
|---|---|---|---|
| BrapChimp | fabric | 58 | Simulation 5370; FastBreak 3132 (VL 2859); RotationPlace 2781; TimerLimit 1685; PositionPlace 1147; AirLiquidPlace 1143; AimDuplicateLook 932; Timer 343; TickTimer 340; PositionBreakB 300; WrongBreak 283; GroundSpoof 261; AimModulo360 208; BadPacketsJ 130; Post 89; MultiActionsC 86; Hitboxes 30; AntiKB 25; Reach 14 |
| XsisT_ | fabric + vanilla | 4 | Simulation 1138 (VL 863); GroundSpoof 214; TickTimer 38; FastBreak 25; AimModulo360 18; TimerLimit 14; Timer 11; NoFall 5; AimDuplicateLook 5; Post 4 |
| a_very_big_noob | vanilla | 5 | Simulation 517; TimerLimit 41; 3 one-offs |
| beck3k | vanilla | 13 | TimerLimit 601; Simulation 22; FastBreak 14; AntiKB 1 |

### 4.2 Real kicks so far (from `minecraft/logs`, converted to EST)

All 9 Grim kicks were BrapChimp: 12-01 10:02:55 and 10:04:44 (combat,
Hitboxes), 12:52:58 and 13:06:22 (movement), 13:30:43 and 17:30:51 (invalid
packets), 20:32:13 (suspicious activity, Misc), and 12-02 11:12:34 and
11:16:50 (movement). The other kicks in the logs came from Paper, not Grim:
BrapChimp "floating too long" and keepalive timeout, beck3k keepalive
timeout.

**Model validation:** replaying the history after 20:59 through the logic in
§3 with the current config predicts 8 of these 9 kicks. The missed one is a
BadPackets kick whose recorded peak equals the threshold of 40 exactly. The
replay is accurate enough to tune with.

### 4.3 Retuned kick thresholds (prerequisite for escalation)

**Why change the groups:** Simulation and TimerLimit fire on lag
(a_very_big_noob reached 247 Simulation flags in 5 minutes, and beck3k
reached 343 TimerLimit). The checks that separate the cheaters were buried
in a high-threshold group or had no kick at all. Peak flags per group in any
5-minute window, whole period, proposed grouping:

| Group | Checks | Kick at | BrapChimp | XsisT_ | a_very_big_noob | beck3k |
|---|---|---|---|---|---|---|
| Simulation | Simulation only | 400 (unchanged) | 401 | 561 | 247 | 16 |
| GroundSpoof (new) | GroundSpoof, NoFall | 20 | 54 | 173 | 1 | 0 |
| Timer (new) | Timer, TickTimer (`!TimerLimit`) | 10 | 253 | 37 | 0 | 0 |
| TimerLimit | TimerLimit | no kick (unchanged) | 239 | 14 | 19 | 343 |
| Knockback | Knockback, Explosion | 30 (unchanged) | 17 | 1 | 0 | 1 |
| Post | Post | 20 (was alert only) | 65 | 2 | 0 | 0 |
| BadPackets | BadPackets, PacketOrder, Crash | 40 (unchanged) | 40 | 0 | 0 | 0 |
| Reach | Reach | 10 (unchanged) | 6 | 0 | 0 | 0 |
| Hitboxes | Hitboxes | 15 (unchanged) | 15 | 0 | 0 | 0 |
| Misc | unchanged list | 40 (was 100) | 6795 | 23 | 1 | 14 |
| Combat | Interact, Aim | 10 (was alert only) | 443 | 22 | 0 | 0 |
| Autoclicker | Autoclicker | no kick (unchanged) | 0 | 0 | 0 | 0 |

First kick per session (a kick ends the session):

| Player | Current config | Proposed config |
|---|---|---|
| BrapChimp | 9 of 49 sessions | 17 of 49, most within the first 3 minutes |
| XsisT_ | 1 of 4 | 2 of 4 (1.3 min into the 11-30 session, 4.7 min into the 12-01 session) |
| a_very_big_noob | 0 of 4 | 0 of 4 |
| beck3k | 0 of 5 | 0 of 5 |

XsisT_'s two sessions that still pass had only 16 and 2 flags.

### 4.4 Escalation replay (proposed thresholds + 2 kicks/24h → 12h ban)

Sessions that would have started during a ban are skipped.

| Player | Kicks | Bans |
|---|---|---|
| BrapChimp | 4 | 3 |
| XsisT_ | 2 | 1 |
| a_very_big_noob | 0 | 0 |
| beck3k | 0 | 0 |

Timeline:

```
BrapChimp
  KICK 2026-11-30 20:27:41 Misc   trigger FastBreak        kicks in 24h: 1
  KICK 2026-11-30 20:38:34 Combat trigger AimDuplicateLook kicks in 24h: 2
  BAN  2026-11-30 20:38:34 until 2026-12-01 08:38:34
  KICK 2026-12-01 09:48:27 Combat trigger AimDuplicateLook kicks in 24h: 3
  BAN  2026-12-01 09:48:27 until 2026-12-01 21:48:27
  (9 sessions skipped: banned)
  KICK 2026-12-02 05:59:29 Timer  trigger Timer            kicks in 24h: 2
  BAN  2026-12-02 05:59:29 until 2026-12-02 17:59:29
  (4 sessions skipped: banned)
XsisT_
  KICK 2026-11-30 20:32:30 Simulation trigger Simulation       kicks in 24h: 1
  KICK 2026-12-01 20:03:10 Combat     trigger AimDuplicateLook kicks in 24h: 2
  BAN  2026-12-01 20:03:10 until 2026-12-02 08:03:10
```

The 24-hour window slides over **all** Grim kicks, including kicks that
already caused a ban (decision D1 in §8). That is why BrapChimp's first kick
after a ban (12-01 09:48) bans again immediately.

### 4.5 Limits of the evidence

- There are only two legitimate players and 39 hours of data. Misc at 40 is
  about 3x beck3k's FastBreak peak of 14. Haste or Efficiency V on a bad
  connection could get closer.
- After 11-30 20:59, real kicks cut sessions short, so peaks after that time
  are lower bounds for the cheaters.
- The replay can't know how a banned player would have behaved later.

## 5. Design

### 5.1 Components

1. **`punishments.yml`**: regroup as in §4.3, and change every kick line to
   call the new plugin instead of Essentials `kick`.
2. **New Paper plugin `GrimEscalation`**: performs the kick, records it,
   applies the 12-hour ban, and posts to usher.
3. **usher**: no changes. It already exposes `POST /alert` (Bearer
   `ALERT_TOKEN`) and posts the `content` string to `#admin-log`
   (`~/usher/src/alert-http.ts`). Limits: body up to 8 KiB, `content`
   non-empty and at most 2000 characters; it returns 204 on success.
   `~/usher` has uncommitted work from someone else, so don't touch it.

### 5.2 Data flow

```
Grim flag ──FlagEvent──► GrimEscalation: per-player 5-minute flag ring (context for messages)
Grim group hits kick threshold
   └─ console: grimescalate kick <player> <group> <check> <reason...>
        ├─ ignore if player offline or already kicked this session
        ├─ append kick to ledger (persisted)
        ├─ post KICK message to usher
        └─ if ≥2 ledger kicks in the last 24h:
               ban 12h (Paper ProfileBanList; disconnects with ban screen)
               post BAN message to usher
           else:
               player.kick(reason)
```

### 5.3 Plugin specification

- **Source:** `plugins-src/grim-escalation/` (new; Gradle, Java 25, Paper API
  for 26.3). Build it in the existing JDK 25 builder image by adding a step
  to `scripts/build-plugins.sh` that outputs
  `plugins-built/minecraft/GrimEscalation-<version>.jar`. The itzg image
  copies `/plugins` into `/data/plugins` on start. Verify the exact Paper API
  coordinates for 26.3 before writing the build file.
- **Grim API dependency (`compileOnly`):** use the version matching 2.3.74.
  The expected location is `https://repo.grim.ac/snapshots`, artifact
  `ac.grim.grimac:GrimAPI`; verify both. In `plugin.yml` set
  `depend: [GrimAC]`. Register the `FlagEvent` handler through
  `GrimAPI`'s event bus (`EventBus.get(FlagEvent.class)` → `onFlag…`), and
  never cancel the event.
- **Command `grimescalate`:** console only (registered via Paper `BasicCommand`,
  hidden from non-console senders in Brigadier, and guarded in code to accept only
  direct console/RCON senders with no entity executor).
  - `grimescalate kick <player> <group> <check> <reason...>`
  - `grimescalate test-alert`: posts a test message to usher, for deploy
    verification.
- **Flag context:** for each online player, keep a deque of
  `(epochMs, checkDisplayName)` from `FlagEvent`, pruned to 5 minutes. Clear
  it on quit. `FlagEvent` can include flags that never reach the punishment
  manager (setback-only), so its counts can run slightly higher than
  `/grim history`. That's acceptable for context, but say it in the message
  label ("flags in last 5 min").
- **Duplicate kicks:** two groups can cross their thresholds in the same
  tick, and Grim would dispatch two kick commands. Track "kicked this
  session" per UUID (cleared on `PlayerJoinEvent`) and ignore a second
  command, or one for an offline player. Without this, one incident would
  count as 2 kicks and ban instantly.
- **Ledger:** `plugins/GrimEscalation/kicks.json` holds, per UUID: last known
  name, a list of `{at, group, check, reason}`, and the last ban
  `{at, until}`. Keep 7 days and prune older entries. Write atomically (temp
  file + rename) off the main thread with a single writer. Load on enable.
  The escalation decision is a pure function
  `shouldBan(kickTimes, now) = count(t ≥ now − 24h) ≥ 2`, including the
  current kick. Put it in its own class with an injected `Clock` for tests.
- **Ban:** `player.ban(reason, Duration.ofHours(12), "GrimEscalation", true)` from
  the Paper API. That writes the vanilla profile ban list (so Essentials
  `/unban` and vanilla `pardon` work) and disconnects the player with the ban
  screen. Ban reason: `Cheating detected (2 anticheat kicks in 24h). Ban
  expires in 12 hours.` On the 2nd kick the player sees the ban screen
  instead of the kick screen, but both the kick and the ban are recorded and
  each gets its own message.
- **Kick:** `player.kick(Component.text(reason))`, using the reason from the
  command, so players see the same text as today.
- **usher client:** `java.net.http.HttpClient`, `POST http://usher:1790/alert`,
  headers `Authorization: Bearer <token>` and
  `Content-Type: application/json`, body `{"content": "..."}`. Use a 5-second
  timeout. Send from **one single-threaded executor** so the KICK message
  always arrives before its BAN message. Never block the main thread. On a
  non-2xx response or an exception, log a warning with the status. Don't
  retry and don't drop the kick or ban. Budget `content` to stay at or under
  2000 characters without blind truncation: shrink the flag list (`+N more`)
  when the other lines fit; if the message exceeds 2000 characters even with
  the flag list reduced to `+N more`, cap oversized reasons, drop the oldest
  kick-history lines behind a `- +N earlier` marker, then (kick message only)
  trim the reason further and, as a last resort, the `Triggered by` line, and
  fit flags into the remaining budget. Never cut the header first line, the
  `Result` line, or the `Undo` line, and never split `<t:...>` tokens or
  surrogate pairs.
- **Config** (`config/minecraft/plugins/GrimEscalation/config.yml`, a tracked
  template):

  ```yaml
  usher-alert-url: http://usher:1790/alert
  usher-alert-token: "${CFG_USHER_ALERT_TOKEN}"
  kicks-before-ban: 2
  kick-window-hours: 24
  ban-hours: 12
  flag-context-seconds: 300
  ```

  In `docker-compose.yml` under `minecraft.environment`, add
  `CFG_USHER_ALERT_TOKEN: ${USHER_ALERT_TOKEN:?set in .env}`. `.env` already
  has `USHER_ALERT_TOKEN` for the backups, with the same value as usher's
  `ALERT_TOKEN`. If the token is empty, log a warning on enable and skip
  posting, but still kick and ban.
- **Network:** already verified on 2026-12-02.
  `docker exec minecraft curl http://usher:1790/health` returns 200. `usher`
  resolves to 172.28.10.3 on `trapaholics_mc`. The host-published
  `127.0.0.1:1790` is for host scripts only and isn't reachable from the
  container.

### 5.4 `punishments.yml` after the change

Keep `[alert]`, `[log]`, `[webhook]` and `[proxy]` as they are; only the
kick commands and the groups change. Reason texts stay the same. New groups
copy the alert, log, webhook and proxy pattern of similar groups.

```yaml
Punishments:
  Simulation:
    remove-violations-after: 300
    checks: ["Simulation"]
    commands:
      - "100:40 [alert]"
      - "1:1 [log]"
      - "100:100 [webhook]"
      - "100:100 [proxy]"
      - "400:0 grimescalate kick %player% Simulation %check_name% Unfair movement advantage"
  GroundSpoof:
    remove-violations-after: 300
    checks: ["GroundSpoof", "NoFall"]
    commands:
      - "5:5 [alert]"
      - "1:1 [log]"
      - "10:10 [webhook]"
      - "10:10 [proxy]"
      - "20:0 grimescalate kick %player% GroundSpoof %check_name% Unfair movement advantage"
  Timer:
    remove-violations-after: 300
    checks: ["Timer", "!TimerLimit"]
    commands:
      - "5:5 [alert]"
      - "1:1 [log]"
      - "5:5 [webhook]"
      - "5:5 [proxy]"
      - "10:0 grimescalate kick %player% Timer %check_name% Unfair movement advantage"
  TimerLimit:            # unchanged, no kick (lag signal)
  Knockback:             # unchanged checks; kick line -> "30:0 grimescalate kick %player% Knockback %check_name% Unfair combat advantage"
  Post:                  # add "20:0 grimescalate kick %player% Post %check_name% Invalid packets"
  BadPackets:            # unchanged checks; kick line -> "40:0 grimescalate kick %player% BadPackets %check_name% Invalid packets"
  Reach:                 # unchanged checks; kick line -> "10:0 grimescalate kick %player% Reach %check_name% Unfair combat advantage"
  Hitboxes:              # unchanged checks; kick line -> "15:0 grimescalate kick %player% Hitboxes %check_name% Unfair combat advantage"
  Misc:                  # unchanged checks; kick line -> "40:0 grimescalate kick %player% Misc %check_name% Suspicious activity"
  Combat:                # add "10:0 grimescalate kick %player% Combat %check_name% Unfair combat advantage"
  Autoclicker:           # unchanged, no kick
```

Update the file's header comment to describe the new behavior. **Deploy
order:** ship the plugin before the new `punishments.yml`. If Grim runs
`grimescalate` while the plugin is missing, the command is unknown and
nobody gets kicked.

## 6. Discord messages

One message per kick and one per ban, as plain `content` with Discord
markdown. Use Discord timestamps `<t:UNIX:f>` / `<t:UNIX:R>` so readers see
their own local time. Order flags by count, descending.

**Kick** (BrapChimp, 2026-11-30 20:38:34, built from the replay data):

```
**Grim kick:** BrapChimp (`<uuid>`)
Reason shown: Unfair combat advantage
Triggered by: Combat group, AimDuplicateLook (10 Combat flags in 5 min, kick threshold 10)
Flags in last 5 min: FastBreak 26, AimDuplicateLook 10, RotationPlace 4, PositionPlace 3, PositionBreakB 2, AirLiquidPlace 2
Grim kicks in last 24h: 2
- <t:1796088461:f> Misc (FastBreak)
- <t:1796089114:f> Combat (AimDuplicateLook)
Result: 2nd kick in 24h, 12h ban applied
```

**Ban** (sent right after the kick above):

```
**Grim ban:** BrapChimp (`<uuid>`) banned for 12 hours, until <t:1796132314:f> (<t:1796132314:R>)
Cause: 2 Grim kicks within 24h
- <t:1796088461:f> Misc (FastBreak): Suspicious activity
- <t:1796089114:f> Combat (AimDuplicateLook): Unfair combat advantage
Flags in last 5 min: FastBreak 26, AimDuplicateLook 10, RotationPlace 4, PositionPlace 3, PositionBreakB 2, AirLiquidPlace 2
Undo: `/unban BrapChimp`
```

**First kick** (XsisT_, 2026-11-30 20:32:30). The result line reads
`Result: kicked (1 of 2 before a 12h ban)`. Flags line:
`Simulation 400, GroundSpoof 7`.

The epoch seconds in the examples are the real replay times from §4.4
(1796088461 = 2026-11-30 20:27:41 EST).

## 7. Implementation steps

1. Create `plugins-src/grim-escalation/` (Gradle wrapper, `plugin.yml` with
   `depend: [GrimAC]`, `api-version` for 26.3).
2. Implement and unit-test (JUnit 5) the escalation core with an injected
   `Clock`:
   - 1 kick → no ban.
   - 2 kicks 23h59m apart → ban; 24h + 1ms apart → no ban.
   - Kick after a ban expires, within 24h of a previous kick → ban (D1).
   - Duplicate kick in the same session → ignored.
   - Ledger round-trip, plus pruning past 7 days.
   - Message builder: matches the §6 examples; output ≤ 2000 characters
     even with 30+ distinct checks, oversized reasons, or long kick
     histories; when the message overflows even with flags reduced to
     `+N more`, caps reasons, drops the oldest kick-history lines behind a
     `- +N earlier` marker, then trims the reason and the trigger line (kick
     message only), and fits flags into the remaining budget, never cutting
     the header first line,
     the `Result` line, or the `Undo` line, and never splitting `<t:...>`
     tokens or surrogate pairs.
   - Replay test: feed the §4.4 kick timestamps; expect exactly those bans
     (BrapChimp 3, XsisT_ 1).
3. Implement the FlagEvent listener, the command, the ban and kick calls, and
   the usher client.
4. Add the config template and the `CFG_USHER_ALERT_TOKEN` environment line
   in compose.
5. Add the build step to `scripts/build-plugins.sh`, and note the plugin in
   `docker-compose.yml`'s plugin comment and in ARCHITECTURE.md (§5.4 plugin
   table, plus the monitoring section that lists usher alerts).
6. Rewrite `config/minecraft/plugins/GrimAC/punishments.yml` per §5.4.
7. Verify (§9), then apply live: rebuild the plugins, restart `minecraft` (or
   copy the jar and restart), copy `punishments.yml`, then `grim reload`.

## 8. Decisions made (change only with the owner)

- **D1:** the 24h window counts all Grim kicks, including ones that caused an
  earlier ban. A player kicked once right after a ban expires is banned
  again if their previous kick was under 24h ago. This is the literal reading
  of "2 kicks within 24 hours".
- **D2:** the ban is always 12 hours. No escalation, no automatic permanent
  bans.
- **D3:** only kicks issued through `grimescalate` count.
- **D4:** the ban uses the vanilla/Paper profile ban list, not an IP ban.
- **D5:** if usher is unreachable, the kick and ban still happen and the
  failure is logged. Messages are not queued for later.

## 9. Verification checklist

- `scripts/build-plugins.sh` builds the jar, and the unit tests pass.
- On the smoke stack (`scripts/smoke/run-local.sh`) or live with an
  owner-approved test account:
  - `grimescalate test-alert` from console appears in `#admin-log`.
  - `grimescalate kick <test> Combat AimDuplicateLook Unfair combat advantage`:
    the player is kicked with that text, and one kick message is posted.
  - Run it again after the player rejoins: the player sees the ban screen,
    exactly 2 messages are posted (kick, then ban), and `banlist players`
    shows the ban with an expiry about 12h out. `/unban <test>` clears it.
  - Restart the server between the two kicks: the ledger survives and the
    second kick still bans.
  - Two kick commands in the same tick (two groups) count as one kick.
  - A non-console sender (a player, even an op) can't run `grimescalate`.
- `grim reload` loads the new `punishments.yml` without errors in the log.
- Watch `#admin-log` and the server log for the first day. Re-run the replay
  (Appendix A) on new data to confirm a_very_big_noob, beck3k and other
  legitimate players stay at 0 kicks.

## Appendix A: replay script (reproduces every number in §4)

Copy the database first:
`cp minecraft/plugins/GrimAC/data/history.v1.db* <dir>/`. Then run:

- `python3 -I replay.py <dir>/history.v1.db current --since 1796090340000`
  for the validation in §4.2 (8 predicted kicks).
- `python3 -I replay.py <dir>/history.v1.db proposed` for §4.3 and §4.4.

`1796090340000` is 2026-11-30 20:59 EST in epoch ms. Session counts differ
slightly by `--since` because older sessions are dropped.

```python
"""Replay Grim flag history through Grim 2.3.74 punishment logic.

Usage: python3 -I replay.py <copy-of-history.v1.db> current|proposed [--since EPOCH_MS]
"""
import argparse, collections, datetime as dt, sqlite3
from zoneinfo import ZoneInfo

# group: (include substrings, exclude substrings, kick threshold or None)
CURRENT = {
    'Simulation': (['simulation', 'groundspoof', 'timer', 'nofall'], ['timerlimit'], 400),
    'TimerLimit': (['timerlimit'], [], None),
    'Knockback': (['knockback', 'explosion', 'antikb'], [], 30),
    'Post': (['post'], [], None),
    'BadPackets': (['badpackets', 'packetorder', 'crash'], [], 40),
    'Reach': (['reach'], [], 10),
    'Hitboxes': (['hitboxes'], [], 15),
    'Misc': (['vehicle', 'noslow', 'sprint', 'multiactions', 'place', 'baritone', 'break',
              'transactionorder', 'elytra', 'chat', 'exploit'], [], 100),
    'Combat': (['interact', 'aim'], [], None),
    'Autoclicker': (['autoclicker'], [], None),
}
PROPOSED = {
    'Simulation': (['simulation'], [], 400),
    'GroundSpoof': (['groundspoof', 'nofall'], [], 20),
    'Timer': (['timer'], ['timerlimit'], 10),
    'TimerLimit': (['timerlimit'], [], None),
    'Knockback': (['knockback', 'explosion', 'antikb'], [], 30),
    'Post': (['post'], [], 20),
    'BadPackets': (['badpackets', 'packetorder', 'crash'], [], 40),
    'Reach': (['reach'], [], 10),
    'Hitboxes': (['hitboxes'], [], 15),
    'Misc': CURRENT['Misc'][:2] + (40,),
    'Combat': (['interact', 'aim'], [], 10),
    'Autoclicker': (['autoclicker'], [], None),
}
WINDOW_MS = 300_000
DAY_MS = 86_400_000
BAN_MS = 12 * 3_600_000
TZ = ZoneInfo('America/New_York')

ap = argparse.ArgumentParser()
ap.add_argument('db'); ap.add_argument('config', choices=['current', 'proposed'])
ap.add_argument('--since', type=int, default=0)
a = ap.parse_args()
groups = CURRENT if a.config == 'current' else PROPOSED
fmt = lambda ms: dt.datetime.fromtimestamp(ms / 1000, TZ).strftime('%Y-%m-%d %H:%M:%S')

def groups_for(check):
    n = check.lower()
    return [g for g, (inc, exc, _) in groups.items()
            if any(i in n for i in inc) and not any(e in n for e in exc)]

c = sqlite3.connect(a.db)
starts = {bytes(s): t for s, t in c.execute('select session_id, started_at from grim_sessions')}
sessions = collections.defaultdict(list)
for name, sid, check, t in c.execute(
        '''select p.current_name, v.session_id, k.display, v.occurred_at
           from grim_violations v join grim_players p on p.uuid = v.player_uuid
           join grim_checks k on k.check_id = v.check_id
           where v.occurred_at >= ? order by v.occurred_at''', (a.since,)):
    sessions[(name, bytes(sid))].append((t, check))
players = sorted({n for n, _ in sessions})

peaks = collections.defaultdict(int)
first_kicks = collections.defaultdict(list)
for (name, sid), evs in sessions.items():
    windows = collections.defaultdict(collections.deque)
    kicked = False
    for t, check in evs:
        for g in groups_for(check):
            q = windows[g]
            while q and t - q[0] > WINDOW_MS:
                q.popleft()
            q.append(t)
            peaks[(name, g)] = max(peaks[(name, g)], len(q))
            thr = groups[g][2]
            if not kicked and thr is not None and len(q) >= thr:
                kicked = True
                recent = collections.Counter(ck for tt, ck in evs if t - WINDOW_MS <= tt <= t)
                first_kicks[name].append((t, g, check, len(q), t - starts[sid], recent))

print(f'config={a.config}  peak flags per group in any 5-minute window')
print('group'.ljust(12), *[p[:15].rjust(16) for p in players])
for g in groups:
    row = [peaks[(p, g)] for p in players]
    if any(row):
        print(g.ljust(12), *[str(v).rjust(16) for v in row])

print('\nfirst kick per session (a real kick ends the session)')
for p in players:
    n = len({s for (nn, s) in sessions if nn == p})
    ks = first_kicks.get(p, [])
    print(f'  {p}: {len(ks)} of {n} sessions kicked', sorted((round(k[4] / 60000, 1), k[1]) for k in ks))

print('\nescalation: 2 Grim kicks within 24h -> 12h ban; sessions that start during a ban are skipped')
for p in players:
    hist, banned_until, lines = [], 0, []
    for t, g, check, n, _, recent in sorted(first_kicks.get(p, [])):
        if t < banned_until:
            lines.append(f'    skip {fmt(t)} {g} (banned)')
            continue
        hist.append(t)
        n24 = sum(1 for h in hist if t - h <= DAY_MS)
        lines.append(f'    KICK {fmt(t)} group={g} trigger={check} count={n} kicks24h={n24} '
                     f'flags5m={dict(recent.most_common())}')
        if n24 >= 2:
            banned_until = t + BAN_MS
            lines.append(f'    BAN  {fmt(t)} until {fmt(banned_until)}')
    kicks = sum('KICK' in l for l in lines); bans = sum('BAN ' in l for l in lines)
    print(f'  {p}: {kicks} kicks, {bans} bans')
    print('\n'.join(lines)) if lines else None
```
