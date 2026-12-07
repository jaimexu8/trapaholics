#!/usr/bin/env bash
# Re-runnable permission + creative-world bootstrap for trapaholics.
#
#   1. Applies scripts/luckperms/groups.lp (LuckPerms groups default/builder/admin)
#      through the minecraft console over RCON.
#   2. Creates the Multiverse `creative`, `creative_nether`, and `creative_the_end`
#      worlds (forced creative, easy, linked nether/end portals) if missing; copies
#      Paper per-world limits; installs WorldGuard spawn regions for survival + creative;
#      moves unsafe nether spawns (default 0,128,0 is the bedrock roof) and End spawns
#      (0,0 is the exit portal) to safe spots.
#   3. Ensures Multiverse-Inventories groups are loaded; makes the live GriefPrevention
#      Claims.Mode match the repo for all six worlds (rewrite + gpreload on drift);
#      prints LuckPerms result.
#
# Usage (from the repo root, stack running):
#   scripts/luckperms/setup.sh            # everything
#   scripts/luckperms/setup.sh --no-world # only LuckPerms groups
#
# Safe to run again at any time: every node in groups.lp is (re)set in place, then
# only nodes that are in MariaDB but NOT in groups.lp are unset (no `clear`, so a
# live server never sees empty groups). Player memberships are untouched; world
# steps are idempotent.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
GROUPS_FILE="$HERE/groups.lp"
MC_CONTAINER="${MC_CONTAINER:-minecraft}"
DB_CONTAINER="${DB_CONTAINER:-mariadb}"
# Host path of the minecraft /data bind mount (smoke test overrides it).
MC_DATA_DIR="${MC_DATA_DIR:-$ROOT/minecraft}"
# Waiting for LuckPerms' async MariaDB writes (tests shorten these).
LP_WAIT_TIMEOUT="${LP_WAIT_TIMEOUT:-120}"
LP_POLL_INTERVAL="${LP_POLL_INTERVAL:-2}"
LP_STABLE_READS="${LP_STABLE_READS:-3}"
DO_WORLD=1
[[ "${1:-}" == "--no-world" ]] && DO_WORLD=0

log() { printf '\n==> %s\n' "$*"; }
die() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }

# rcon <container> <command...>  (whole command as ONE argument)
rcon() {
  local c="$1"; shift
  docker exec "$c" rcon-cli "$*" | sed 's/\x1b\[[0-9;]*m//g'
}

# rcon that must succeed (no silent failure). Multiverse prints errors to chat;
# treat empty/error-looking replies as failure when verifying.
rcon_ok() {
  local c="$1"; shift
  local out
  out="$(rcon "$c" "$@")" || die "rcon failed: $*"
  printf '%s\n' "$out"
  if printf '%s' "$out" | grep -qiE 'unknown|error|failed|invalid|does not exist|not found'; then
    die "command looked failed: $* → $out"
  fi
}

wait_ready() {
  local c="$1"
  for _ in $(seq 1 90); do
    if docker exec "$c" rcon-cli list >/dev/null 2>&1; then return 0; fi
    sleep 5
  done
  die "$c did not answer RCON within ~7.5 minutes (is it running? docker compose ps)"
}

# Writes the spawn region from config/worldguard/spawn-regions.yml into a world's
# WorldGuard regions.yml (only if that world has no `spawn` region yet). The
# caller then runs `wg reload` and verifies the region round-trips (see below).
install_wg_spawn() {
  local world="$1"
  local wg_dir="$MC_DATA_DIR/plugins/WorldGuard/worlds/$world"
  local regions="$wg_dir/regions.yml"
  local template="$ROOT/config/worldguard/spawn-regions.yml"
  local unit

  [[ -f "$template" ]] || die "missing $template"
  mkdir -p "$wg_dir"
  if [[ -f "$regions" ]] && grep -qE '^ +spawn:' "$regions"; then
    echo "WorldGuard spawn region already present in $world"
    return 0
  fi
  # No file, or a file with no regions (`regions: {}` / bare `regions:`): use the
  # template as-is. Otherwise append the template's spawn block under regions:,
  # re-indented to the file's indent unit (WorldGuard itself writes 4 spaces).
  if [[ ! -f "$regions" ]] || ! grep -qE '^ +[^ #]' "$regions"; then
    cp "$template" "$regions"
  else
    grep -qE '^regions:[[:space:]]*$' "$regions" \
      || die "unexpected layout in $regions; add the spawn region by hand (DEPLOY.md step 9)"
    unit="$(grep -m1 -oE '^ +' "$regions")"
    sed -n '/^  spawn:/,$p' "$template" | awk -v u="$unit" '{
      match($0, /^ */); n = RLENGTH / 2; pre = ""
      for (i = 0; i < n; i++) pre = pre u
      print pre substr($0, RLENGTH + 1) }' >>"$regions"
  fi
  echo "Wrote WorldGuard spawn region for $world -> $regions"
}

# gp_claims_modes <config.yml>: prints "<world> <mode>" for each entry under
# GriefPrevention.Claims.Mode.
gp_claims_modes() {
  awk '/^[^ #]/ { top = $1; claims = mode = 0; next }
       /^  [^ #]/ { claims = (top == "GriefPrevention:" && $1 == "Claims:"); mode = 0; next }
       /^    [^ #]/ { mode = (claims && $1 == "Mode:"); next }
       mode && /^      [^ #]/ { k = $1; sub(/:$/, "", k); v = $2; gsub(/["\047]/, "", v); print k, v }' "$1"
}

# gp_set_claims_modes <config.yml> <world>=<mode>...: prints the file with those
# GriefPrevention.Claims.Mode entries set (missing ones appended to the block).
gp_set_claims_modes() {
  local file="$1"
  shift
  awk -v want="$*" '
    BEGIN { n = split(want, a, " "); for (i = 1; i <= n; i++) { split(a[i], kv, "="); W[kv[1]] = kv[2] } }
    function flush() { if (mode && !done) { for (k in W) if (!(k in seen)) print "      " k ": " W[k]; done = 1 } }
    /^[^ #]/ { flush(); top = $1; claims = mode = 0; print; next }
    /^  [^ #]/ { flush(); claims = (top == "GriefPrevention:" && $1 == "Claims:"); mode = 0; print; next }
    /^    [^ #]/ { flush(); mode = (claims && $1 == "Mode:"); print; next }
    mode && /^      [^ #]/ { k = $1; sub(/:$/, "", k); if (k in W) { print "      " k ": " W[k]; seen[k] = 1; next } }
    { print }
    END { flush() }' "$file"
}

# gp_modes_drift <"world mode" lines> <world>=<mode>...: prints each world whose
# mode is not the wanted one.
gp_modes_drift() {
  local have="$1" kv
  shift
  for kv in "$@"; do
    grep -qxF "${kv%%=*} ${kv#*=}" <<<"$have" || echo "${kv%%=*}"
  done
}

# rcon_batch <container>: runs one command per stdin line in a single rcon-cli
# session and prints one reply line per command (stdin mode prefixes each "> ";
# the final bare prompt is dropped, empty replies are kept).
rcon_batch() {
  docker exec -i "$1" rcon-cli | sed 's/\x1b\[[0-9;]*m//g' | awk '
    { line[NR] = $0 }
    END {
      n = NR
      if (n && line[n] ~ /^> ?$/) n--
      for (i = 1; i <= n; i++) if (line[i] ~ /^> /) print substr(line[i], 3); else if (line[i] == ">") print ""
    }'
}

# rcon_lines <n> <command>...: runs the commands as one batch into REPLIES and dies
# unless exactly n replies came back.
rcon_lines() {
  local want="$1" out
  shift
  out="$(printf '%s\n' "$@" | rcon_batch "$MC_CONTAINER")" || die "rcon batch failed: $1 ..."
  REPLIES=()
  [[ -z "$out" ]] || mapfile -t REPLIES <<<"$out"
  (( ${#REPLIES[@]} == want )) || die "expected $want rcon replies, got ${#REPLIES[@]}: ${REPLIES[*]}"
}

# mv_world_spawn <world>: prints "<dimension> <x> <y> <z>" of the world's spawn in
# Multiverse-Core's worlds.yml. Entries are keyed by dimension id; the vanilla
# nether is `minecraft:the_nether` with `legacy-world-name: survival_nether`.
# Fails unless exactly one entry matches and it has x, y and z.
mv_world_spawn() {
  awk -v w="$1" '
    function flush() {
      if (k != "" && (k == w || k == "minecraft:" w || l == w)) { n++; if (x == "" || y == "" || z == "") bad = 1; else print k, x, y, z }
    }
    /^[^ #]/ { flush(); k = $1; sub(/:$/, "", k); l = x = y = z = ""; s = 0; next }
    /^  [^ #]/ { s = ($1 == "spawn-location:"); next }
    s && /^    [^ #]/ && $1 == "x:" { x = $2 }
    s && /^    [^ #]/ && $1 == "y:" { y = $2 }
    s && /^    [^ #]/ && $1 == "z:" { z = $2 }
    /^    [^ #]/ && $1 == "legacy-world-name:" { l = $2 }
    END { flush(); exit (n != 1 || bad) }' "$MC_DATA_DIR/plugins/Multiverse-Core/worlds.yml"
}

floor_int() { awk -v v="$1" 'BEGIN { f = int(v); if (f > v) f--; print f }'; }
file_mtime() { stat -c %.9Y "$1" 2>/dev/null || stat -f %Fm "$1"; }

# Every chunk this script force-loaded, as "<dim> <x> <z>" (block coordinates).
# Released by chunk_release, and by the EXIT/INT/TERM trap if the script stops early.
FORCED_CHUNKS=()
SPAWN_PROBE_TAG=trapaholics_spawn_probe
PROBE_DIMS=()

# chunk_forced <dim> <x> <z>: records a force-load this script added.
chunk_forced() { FORCED_CHUNKS+=("$1 $2 $3"); }

# chunk_load <dim> <x> <z>: force-loads every chunk within 2 blocks of x,z that is not
# force-loaded yet (recorded in FORCED_CHUNKS) and waits until blocks there can be
# read. Returns 1, after releasing what it added, if they don't load within 60s.
chunk_load() {
  local dim="$1" x="$2" z="$3" c cx cz ok mark=${#FORCED_CHUNKS[@]}
  local -a corners=("$((x - 2)) $((z - 2))" "$((x + 2)) $((z - 2))" "$((x - 2)) $((z + 2))" "$((x + 2)) $((z + 2))")
  for c in "${corners[@]}"; do
    read -r cx cz <<<"$c"
    if rcon "$MC_CONTAINER" "execute in $dim run minecraft:forceload query $cx $cz" | grep -q 'is not marked'; then
      chunk_forced "$dim" "$cx" "$cz"
      rcon "$MC_CONTAINER" "execute in $dim run minecraft:forceload add $cx $cz" >/dev/null
    fi
  done
  for _ in $(seq 1 60); do
    ok=1
    for c in "${corners[@]}"; do
      read -r cx cz <<<"$c"
      rcon "$MC_CONTAINER" "execute in $dim if block $cx 0 $cz minecraft:air" | grep -qE '^Test (passed|failed)' || ok=0
    done
    (( ok )) && return 0
    sleep 1
  done
  chunk_release "$mark"
  echo "chunks around $x,$z in $dim did not load within 60s" >&2
  return 1
}

# chunk_release <mark>: removes the force-loads recorded since FORCED_CHUNKS had
# <mark> entries (0 = all). Never dies (it also runs from the exit trap).
chunk_release() {
  local i dim x z
  for (( i = ${#FORCED_CHUNKS[@]} - 1; i >= $1; i-- )); do
    read -r dim x z <<<"${FORCED_CHUNKS[i]}"
    rcon "$MC_CONTAINER" "execute in $dim run minecraft:forceload remove $x $z" >/dev/null \
      || printf 'WARNING: could not remove force-load %s %s,%s\n' "$dim" "$x" "$z" >&2
    unset 'FORCED_CHUNKS[i]'
  done
  FORCED_CHUNKS=("${FORCED_CHUNKS[@]}")
}

# Exit trap: kill any spawn probe marker, then drop every force-load we added.
spawn_cleanup() {
  local rc=$? out
  if (( ${#PROBE_DIMS[@]} )); then
    out="$(rcon "$MC_CONTAINER" "minecraft:kill @e[type=minecraft:marker,tag=$SPAWN_PROBE_TAG]" 2>&1)" || true
    [[ "$out" == Killed* || "$out" == "No entity was found" ]] \
      || printf 'WARNING: probe marker cleanup replied: %s\n' "$out" >&2
  fi
  (( ${#FORCED_CHUNKS[@]} == 0 )) || chunk_release 0
  exit "$rc"
}

NETHER_MIN_FEET_Y=1        # floor y-1 >= 0
NETHER_NEW_MAX_FEET_Y=117  # new spots: well under the bedrock roof (123-127)
NETHER_KEEP_MAX_FEET_Y=126 # existing spawns: anything under the roof surface (128)
END_MIN_FEET_Y=1
END_MAX_FEET_Y=253         # checks reach y+2; build height ends at 255
NETHER_SPAWN_FLOORS=('#minecraft:base_stone_nether' '#minecraft:nylium' '#minecraft:soul_fire_base_blocks')
END_SPAWN_FLOORS=(minecraft:obsidian minecraft:end_stone)
# Blocks a player can stand inside (feet/head of an existing spawn), and floors
# that hurt. Used only to judge an existing spawn, so admin-built hubs survive.
PASSABLE_BLOCKS=('#minecraft:air' '#minecraft:replaceable' '#minecraft:wool_carpets' '#minecraft:all_signs'
  '#minecraft:banners' '#minecraft:buttons' '#minecraft:pressure_plates' '#minecraft:rails'
  minecraft:torch minecraft:wall_torch minecraft:soul_torch minecraft:soul_wall_torch
  minecraft:redstone_torch minecraft:redstone_wall_torch minecraft:lever minecraft:ladder
  minecraft:redstone_wire minecraft:tripwire)
HARMFUL_FLOORS=(minecraft:magma_block '#minecraft:campfires' minecraft:cactus minecraft:powder_snow
  minecraft:pointed_dripstone minecraft:sweet_berry_bush)

# any_passed <offset> <count>: is any of the caller's replies[offset..offset+count)
# "Test passed"?
any_passed() {
  local j
  for (( j = $1; j < $1 + $2; j++ )); do [[ "${replies[j]}" == "Test passed" ]] && return 0; done
  return 1
}

# spot_safe <keep|new> <dim> <x> <y> <z> <min_feet_y> <max_feet_y> [floor...]: is
# block x,y,z a safe place to stand? Always: min_feet_y <= y <= max_feet_y and no
# lava or fire in the 3x3 columns from the floor to one block above the head.
#   keep: feet and head passable (PASSABLE_BLOCKS), any non-passable floor that is
#         not in HARMFUL_FLOORS (an existing spawn, e.g. an admin hub).
#   new:  feet and head air, floor one of the given blocks (choosing a new spot).
# Prints the reason and returns 1 when unsafe; returns 2 if the replies are
# unusable. The chunks must be loaded (chunk_load).
spot_safe() {
  local mode="$1" dim="$2" x="$3" y="$4" z="$5" lo="$6" hi="$7" f dx dy dz i n out
  shift 7
  local -a cmds=() replies=() feet=() head=() floor=() harm=() hazard=()
  (( y >= lo && y <= hi )) || { echo "feet y=$y is outside $lo..$hi"; return 1; }
  if [[ "$mode" == keep ]]; then
    for f in "${PASSABLE_BLOCKS[@]}"; do
      feet+=("$(printf 'execute in %s if block %d %d %d %s' "$dim" "$x" "$y" "$z" "$f")")
      head+=("$(printf 'execute in %s if block %d %d %d %s' "$dim" "$x" "$((y + 1))" "$z" "$f")")
      floor+=("$(printf 'execute in %s if block %d %d %d %s' "$dim" "$x" "$((y - 1))" "$z" "$f")")
    done
    for f in "${HARMFUL_FLOORS[@]}"; do
      harm+=("$(printf 'execute in %s if block %d %d %d %s' "$dim" "$x" "$((y - 1))" "$z" "$f")")
    done
  else
    feet=("$(printf 'execute in %s if block %d %d %d #minecraft:air' "$dim" "$x" "$y" "$z")")
    head=("$(printf 'execute in %s if block %d %d %d #minecraft:air' "$dim" "$x" "$((y + 1))" "$z")")
    for f in "$@"; do
      floor+=("$(printf 'execute in %s if block %d %d %d %s' "$dim" "$x" "$((y - 1))" "$z" "$f")")
    done
  fi
  for dy in -1 0 1 2; do for dx in -1 0 1; do for dz in -1 0 1; do
    for f in minecraft:lava '#minecraft:fire'; do
      hazard+=("$(printf 'execute in %s if block %d %d %d %s' "$dim" "$((x + dx))" "$((y + dy))" "$((z + dz))" "$f")")
    done
  done; done; done
  cmds=("${feet[@]}" "${head[@]}" "${floor[@]}" "${harm[@]}" "${hazard[@]}")
  out="$(printf '%s\n' "${cmds[@]}" | rcon_batch "$MC_CONTAINER")" \
    || { echo "rcon batch failed checking $dim $x,$y,$z" >&2; return 2; }
  [[ -z "$out" ]] || mapfile -t replies <<<"$out"
  if (( ${#replies[@]} != ${#cmds[@]} )); then
    echo "checking $dim $x,$y,$z: expected ${#cmds[@]} replies, got ${#replies[@]}: ${replies[*]}" >&2
    return 2
  fi
  for f in "${replies[@]}"; do
    [[ "$f" =~ ^Test\ (passed|failed)$ ]] || { echo "checking $dim $x,$y,$z: unexpected reply: $f" >&2; return 2; }
  done
  i=0
  n=${#feet[@]}; any_passed "$i" "$n" || { echo "feet block at y=$y is not passable"; return 1; }; i=$((i + n))
  n=${#head[@]}; any_passed "$i" "$n" || { echo "head block at y=$((y + 1)) is not passable"; return 1; }; i=$((i + n))
  n=${#floor[@]}
  if [[ "$mode" == keep ]]; then
    ! any_passed "$i" "$n" || { echo "nothing solid to stand on at y=$((y - 1))"; return 1; }
  else
    any_passed "$i" "$n" || { echo "floor at y=$((y - 1)) is not one of: $*"; return 1; }
  fi
  i=$((i + n))
  n=${#harm[@]}; ! any_passed "$i" "$n" || { echo "harmful floor at y=$((y - 1))"; return 1; }; i=$((i + n))
  n=${#hazard[@]}; ! any_passed "$i" "$n" || { echo "lava or fire next to the spot"; return 1; }
  return 0
}

# check_spot <spot_safe args>: spot_safe in this shell, reason in SPOT_WHY; dies if
# the spot could not be checked.
check_spot() {
  local rc=0
  SPOT_WHY="$(spot_safe "$@")" || rc=$?
  (( rc != 2 )) || die "could not check $2 $3,$4,$5 (see above)"
  return "$rc"
}

# set_mv_spawn <world> <x> <y> <z>: `mv setspawn` at the centre of block x,y,z, then
# reads it back from worlds.yml.
set_mv_spawn() {
  local world="$1" pos out spawn dim sx sy sz
  pos="$(awk -v a="$2" -v b="$3" -v c="$4" 'BEGIN { printf "%.1f,%d,%.1f", a + 0.5, b, c + 0.5 }')"
  out="$(rcon "$MC_CONTAINER" "mv setspawn $world:$pos")"
  grep -q 'Successfully set spawn' <<<"$out" || die "mv setspawn $world:$pos failed: $out"
  spawn="$(mv_world_spawn "$world")" || die "no spawn-location for $world in worlds.yml after mv setspawn"
  read -r dim sx sy sz <<<"$spawn"
  [[ "$(awk -v a="$sx" -v b="$sy" -v c="$sz" 'BEGIN { printf "%.1f,%d,%.1f", a, b, c }')" == "$pos" ]] \
    || die "$world spawn in worlds.yml is $sx, $sy, $sz after mv setspawn $pos"
  echo "$world spawn set to $pos (read back from worlds.yml)"
}

# current_spawn_safe <world> <min_feet_y> <max_feet_y>: sets SPAWN_DIM/SPAWN_X/Y/Z
# from worlds.yml and checks the spot in keep mode (reason in SPOT_WHY when unsafe).
current_spawn_safe() {
  local world="$1" spawn sx sy sz rc=0 mark=${#FORCED_CHUNKS[@]}
  spawn="$(mv_world_spawn "$world")" || die "no single complete spawn-location for $world in Multiverse-Core worlds.yml"
  read -r SPAWN_DIM sx sy sz <<<"$spawn"
  SPAWN_X="$(floor_int "$sx")"; SPAWN_Y="$(floor_int "$sy")"; SPAWN_Z="$(floor_int "$sz")"
  chunk_load "$SPAWN_DIM" "$SPAWN_X" "$SPAWN_Z" || die "cannot load $world spawn chunks"
  check_spot keep "$SPAWN_DIM" "$SPAWN_X" "$SPAWN_Y" "$SPAWN_Z" "$2" "$3" || rc=1
  chunk_release "$mark"
  return "$rc"
}

# probe_kill <dim> <x> <z>: kills the probe marker, loading its chunk if needed;
# dies if it cannot be killed (a marker must never be left behind).
probe_kill() {
  local mark=${#FORCED_CHUNKS[@]}
  rcon_lines 1 "minecraft:kill @e[type=minecraft:marker,tag=$SPAWN_PROBE_TAG]"
  [[ "${REPLIES[0]}" == Killed* || "${REPLIES[0]}" == "No entity was found" ]] && return 0
  chunk_load "$1" "$2" "$3" || die "cannot load the probe marker's chunk at $2,$3 in $1"
  rcon_lines 1 "minecraft:kill @e[type=minecraft:marker,tag=$SPAWN_PROBE_TAG]"
  chunk_release "$mark"
  [[ "${REPLIES[0]}" == Killed* ]] || die "could not kill the spawn probe marker at $2,$3 in $1: ${REPLIES[0]}"
}

# ensure_nether_spawn <world>: keeps the world's Multiverse spawn if it is safe
# (keep mode: admin-built floors are fine); otherwise (e.g. the default 0,128,0 on
# the bedrock roof) has vanilla spreadplayers place a marker on ground under y=118
# within 16, 32, 64, then 128 blocks of 0,0, checks that spot in new mode (air,
# natural nether floor) and sets it. A re-run finds it safe and keeps it.
ensure_nether_spawn() {
  local world="$1" dim x y z radius attempt found="" mark0 mark m
  local sel="@e[type=minecraft:marker,tag=$SPAWN_PROBE_TAG,limit=1]"
  local -a xyz
  if current_spawn_safe "$world" "$NETHER_MIN_FEET_Y" "$NETHER_KEEP_MAX_FEET_Y"; then
    echo "$world spawn $SPAWN_X,$SPAWN_Y,$SPAWN_Z is safe; unchanged"
    return 0
  fi
  dim="$SPAWN_DIM"
  echo "$world spawn $SPAWN_X,$SPAWN_Y,$SPAWN_Z is unsafe ($SPOT_WHY); searching near 0,0"
  mark0=${#FORCED_CHUNKS[@]}
  chunk_load "$dim" 0 0 || die "cannot load chunks at 0,0 in $dim"
  PROBE_DIMS+=("$dim")
  probe_kill "$dim" 0 0
  for radius in 16 32 64 128; do
    for attempt in 1 2 3; do
      # summon, spread, force-load the marker's chunk, read its position, kill it
      rcon_lines 5 \
        "execute in $dim run minecraft:summon minecraft:marker 0.5 64 0.5 {Tags:[\"$SPAWN_PROBE_TAG\"]}" \
        "execute in $dim run minecraft:spreadplayers 0 0 0 $radius under $((NETHER_NEW_MAX_FEET_Y + 1)) false $sel" \
        "execute in $dim at $sel run minecraft:forceload add ~ ~" \
        "minecraft:data get entity $sel Pos" \
        "minecraft:kill @e[type=minecraft:marker,tag=$SPAWN_PROBE_TAG]"
      if [[ "${REPLIES[2]}" =~ ^Marked\ chunk\ \[(-?[0-9]+),\ (-?[0-9]+)\] ]]; then
        chunk_forced "$dim" "$((BASH_REMATCH[1] * 16))" "$((BASH_REMATCH[2] * 16))"
      fi
      [[ "${REPLIES[0]}" == Summoned* ]] || die "summoning the spawn probe in $dim failed: ${REPLIES[0]}"
      mapfile -t xyz < <(grep -oE -- '-?[0-9]+(\.[0-9]+)?d' <<<"${REPLIES[3]}" | tr -d d)
      (( ${#xyz[@]} == 3 )) || { probe_kill "$dim" 0 0; die "could not read the probe position in $dim: ${REPLIES[3]}"; }
      x="$(floor_int "${xyz[0]}")"; y="$(floor_int "${xyz[1]}")"; z="$(floor_int "${xyz[2]}")"
      [[ "${REPLIES[4]}" == Killed* ]] || probe_kill "$dim" "$x" "$z"
      if [[ "${REPLIES[1]}" == "Could not spread"* ]]; then
        echo "  radius $radius: ${REPLIES[1]}"
        continue 2
      fi
      [[ "${REPLIES[1]}" == Spread* ]] || die "spreadplayers in $dim failed: ${REPLIES[1]}"
      mark=${#FORCED_CHUNKS[@]}
      chunk_load "$dim" "$x" "$z" || die "cannot load chunks at $x,$z in $dim"
      check_spot new "$dim" "$x" "$y" "$z" "$NETHER_MIN_FEET_Y" "$NETHER_NEW_MAX_FEET_Y" "${NETHER_SPAWN_FLOORS[@]}" && found=1
      chunk_release "$mark"
      [[ -n "$found" ]] && break 2
      echo "  radius $radius try $attempt: $x,$y,$z rejected ($SPOT_WHY)"
    done
  done
  chunk_release "$mark0"
  for m in "${!PROBE_DIMS[@]}"; do [[ "${PROBE_DIMS[m]}" == "$dim" ]] && unset 'PROBE_DIMS[m]'; done
  PROBE_DIMS=("${PROBE_DIMS[@]}")
  [[ -n "$found" ]] || die "no safe spawn found in $world within 128 blocks of 0,0; set one with /mv setspawn"
  set_mv_spawn "$world" "$x" "$y" "$z"
}

# ensure_end_spawn <world>: the default End spawn sits on the main island at 0,0,
# where the exit portal's bedrock pillar is generated on first entry. Unless the
# spawn is already safe (keep mode) and away from that podium, set it to 100,49,0
# on the obsidian platform vanilla builds there for every portal arrival (the same
# 5x5 floor at y=48 with 3 blocks of air above is placed here first).
ensure_end_spawn() {
  local world="$1" dim mark
  if current_spawn_safe "$world" "$END_MIN_FEET_Y" "$END_MAX_FEET_Y"; then
    if (( SPAWN_X < -4 || SPAWN_X > 4 || SPAWN_Z < -4 || SPAWN_Z > 4 )); then
      echo "$world spawn $SPAWN_X,$SPAWN_Y,$SPAWN_Z is safe; unchanged"
      return 0
    fi
    SPOT_WHY="on the exit portal podium at 0,0"
  fi
  dim="$SPAWN_DIM"
  echo "$world spawn $SPAWN_X,$SPAWN_Y,$SPAWN_Z is unsafe ($SPOT_WHY); using the obsidian platform at 100,49,0"
  mark=${#FORCED_CHUNKS[@]}
  chunk_load "$dim" 100 0 || die "cannot load chunks at 100,0 in $dim"
  rcon_ok "$MC_CONTAINER" "execute in $dim run minecraft:fill 98 48 -2 102 48 2 minecraft:obsidian" >/dev/null
  rcon_ok "$MC_CONTAINER" "execute in $dim run minecraft:fill 98 49 -2 102 51 2 minecraft:air" >/dev/null
  check_spot new "$dim" 100 49 0 "$END_MIN_FEET_Y" "$END_MAX_FEET_Y" "${END_SPAWN_FLOORS[@]}" \
    || die "$world obsidian platform at 100,48,0 is not safe after placing it: $SPOT_WHY"
  chunk_release "$mark"
  set_mv_spawn "$world" 100 49 0
}

# The ONLY explicit false nodes allowed (admin, global context). Everything else
# must be granted positively (false nodes beat `*`).
ALLOWED_FALSE_NODES=(
  essentials.vanish.pickup
  grim.verbose.enable-on-join
)

# Reads false nodes as TSV `group<TAB>permission<TAB>server<TAB>world` on stdin.
# Fails on any node that is not an allowed admin node in the global context, and
# if an allowed admin node is missing.
check_false_nodes() {
  local group perm server world p ok bad=0 seen=" "
  while IFS=$'\t' read -r group perm server world; do
    [[ -n "$group" ]] || continue
    ok=0
    if [[ "$group" == admin && "$server" == global && "$world" == global ]]; then
      for p in "${ALLOWED_FALSE_NODES[@]}"; do
        [[ "$perm" == "$p" ]] && ok=1
      done
    fi
    if (( ok )); then
      seen+="$perm "
    else
      printf 'unexpected false node: group=%s permission=%s server=%s world=%s\n' \
        "$group" "$perm" "$server" "$world" >&2
      bad=1
    fi
  done
  for p in "${ALLOWED_FALSE_NODES[@]}"; do
    [[ "$seen" == *" $p "* ]] || { printf 'missing admin false node: %s\n' "$p" >&2; bad=1; }
  done
  (( bad == 0 )) || die "explicit false nodes are wrong (only the admin nodes in ALLOWED_FALSE_NODES allowed)"
  echo "false nodes: only the allowed admin nodes (${#ALLOWED_FALSE_NODES[@]} nodes)"
}

# db <mariadb flags...>  — runs the SQL on stdin against the luckperms database.
db() {
  # shellcheck disable=SC2016  # password comes from the container env
  docker exec -i "$DB_CONTAINER" sh -c 'mariadb -uroot -p"$MARIADB_ROOT_PASSWORD" "$@" luckperms' sh "$@"
}

# Expected group nodes from groups.lp as TSV `group<TAB>node<TAB>value<TAB>server<TAB>world`
# (value 1/0, LuckPerms' storage form). setweight / setdisplayname / parent add are
# nodes too (weight.N, displayname.X, group.P). Fails on anything it can't model.
expected_nodes() {
  awk '
    function bad(why) { printf "groups.lp:%d: %s: %s\n", NR, why, $0 > "/dev/stderr"; err = 1 }
    /^[[:space:]]*(#|$)/ || $1 != "lp" || $2 != "group" { next }
    $4 == "setweight"      { print $3 "\tweight." $5 "\t1\tglobal\tglobal"; next }
    $4 == "setdisplayname" { if (NF != 5) bad("display name with spaces unsupported")
                             print $3 "\tdisplayname." $5 "\t1\tglobal\tglobal"; next }
    $4 == "parent" && $5 == "add" && NF == 6 { print $3 "\tgroup." $6 "\t1\tglobal\tglobal"; next }
    $4 == "permission" && $5 == "set" {
      v = 1; i = 7
      if ($7 == "true") i = 8
      else if ($7 == "false") { v = 0; i = 8 }
      s = "global"; w = "global"
      for (; i <= NF; i++) {
        if ($i ~ /^world=/) w = substr($i, 7)
        else if ($i ~ /^server=/) s = substr($i, 8)
        else bad("unsupported context " $i)
      }
      print $3 "\t" $6 "\t" v "\t" s "\t" w; next
    }
    { bad("unsupported command (setup.sh diffs nodes instead of clearing)") }
    END { exit err }
  ' "$GROUPS_FILE" | sort -u
}

# Current nodes of the groups named in groups.lp, same TSV form, sorted.
current_nodes() {
  local in
  in="$(cut -f1 <<<"$EXPECTED" | sort -u | sed "s/.*/'&'/" | paste -sd, -)"
  db -N -B <<SQL | sort -u
SELECT name, permission, value, server, world FROM luckperms_group_permissions
 WHERE name IN ($in);
SQL
}

# missing_nodes <current>  — expected lines absent from current (value must match).
missing_nodes() { comm -23 <(printf '%s\n' "$EXPECTED") <(printf '%s\n' "$1"); }

# stale_nodes <current>  — current nodes whose group+node+server+world is not in
# groups.lp at all (a value mismatch shows up as missing instead).
stale_nodes() {
  awk -F'\t' 'NR == FNR { want[$1 FS $2 FS $4 FS $5] = 1; next }
              $1 != "" && !(($1 FS $2 FS $4 FS $5) in want)' \
    <(printf '%s\n' "$EXPECTED") <(printf '%s\n' "$1")
}

# wait_lp_settled <require_no_stale 0|1>
# LuckPerms writes to MariaDB asynchronously after the RCON commands return. Poll
# until every groups.lp node is present (and, if asked, no stale node is left)
# and the node set is unchanged across LP_STABLE_READS reads.
wait_lp_settled() {
  local strict="$1" cur sum last="" stable=0 missing stale elapsed=0
  while :; do
    cur="$(current_nodes)" || die "could not read LuckPerms nodes from $DB_CONTAINER"
    missing="$(missing_nodes "$cur")"
    stale=""
    (( strict )) && stale="$(stale_nodes "$cur")"
    sum="$(cksum <<<"$cur")"
    if [[ -z "$missing" && -z "$stale" ]]; then
      if [[ "$sum" == "$last" ]]; then stable=$((stable + 1)); else stable=1; fi
      if (( stable >= LP_STABLE_READS )); then
        echo "LuckPerms settled: $(grep -c . <<<"$cur") group nodes, all of groups.lp present"
        return 0
      fi
    else
      stable=0
      printf '  waiting (%ss): %d missing, %d stale\n' "$elapsed" \
        "$(grep -c . <<<"$missing")" "$(grep -c . <<<"$stale")"
    fi
    last="$sum"
    if (( elapsed >= LP_WAIT_TIMEOUT )); then
      [[ -z "$missing" ]] || printf 'missing node (group node value server world): %s\n' $'\n'"$missing" >&2
      [[ -z "$stale" ]] || printf 'stale node still present: %s\n' $'\n'"$stale" >&2
      die "LuckPerms did not settle in MariaDB within ${LP_WAIT_TIMEOUT}s"
    fi
    sleep "$LP_POLL_INTERVAL"
    elapsed=$((elapsed + LP_POLL_INTERVAL))
  done
}

trap spawn_cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

[[ -f "$GROUPS_FILE" ]] || die "missing $GROUPS_FILE"
EXPECTED="$(expected_nodes)" || die "cannot model $GROUPS_FILE (see above)"
[[ -n "$EXPECTED" ]] || die "no group nodes in $GROUPS_FILE"

log "Waiting for $MC_CONTAINER RCON"
wait_ready "$MC_CONTAINER"

log "Applying $(grep -cvE '^\s*(#|$)' "$GROUPS_FILE") LuckPerms commands via $MC_CONTAINER"
grep -vE '^\s*(#|$)' "$GROUPS_FILE" | docker exec -i "$MC_CONTAINER" rcon-cli >/dev/null

log "Waiting for LuckPerms to write every groups.lp node to MariaDB"
wait_lp_settled 0
stale="$(stale_nodes "$(current_nodes)")"
if [[ -n "$stale" ]]; then
  log "Unsetting $(grep -c . <<<"$stale") node(s) not in groups.lp"
  while IFS=$'\t' read -r g node _ server world; do
    ctx=""
    [[ "$server" == global ]] || ctx+=" server=$server"
    [[ "$world" == global ]] || ctx+=" world=$world"
    printf 'lp group %s permission unset %s%s\n' "$g" "$node" "$ctx"
  done <<<"$stale" | tee /dev/stderr | docker exec -i "$MC_CONTAINER" rcon-cli >/dev/null
  rcon "$MC_CONTAINER" lp sync >/dev/null
  wait_lp_settled 1
else
  echo "No stale nodes"
fi

if (( DO_WORLD )); then
  ensure_creative_world() {
    local world="$1" env="$2"
    if rcon "$MC_CONTAINER" mv list | grep -qiE "(^|[^[:alnum:]_-])${world}([^[:alnum:]_-]|$)"; then
      echo "World '$world' already exists"
    else
      log "Creating Multiverse world '$world' ($env; takes a while)"
      rcon_ok "$MC_CONTAINER" mv create "$world" "$env" --seed 4354585255707245098
    fi
  }

  ensure_creative_world creative normal
  ensure_creative_world creative_nether nether
  ensure_creative_world creative_the_end the_end

  log "Configuring creative worlds (gamemode creative, easy, linked nether/end portals)"
  # Multiverse-Core 5: mv modify [world] set <property> <value>
  for w in creative creative_nether creative_the_end; do
    rcon_ok "$MC_CONTAINER" mv modify "$w" set gamemode creative
    rcon_ok "$MC_CONTAINER" mv modify "$w" set difficulty easy
    rcon_ok "$MC_CONTAINER" mv modify "$w" set pvp false
    rcon_ok "$MC_CONTAINER" mv modify "$w" set allow-flight true
    rcon_ok "$MC_CONTAINER" mv modify "$w" set hunger false
    rcon_ok "$MC_CONTAINER" mv modify "$w" set portal-form all
  done
  rcon_ok "$MC_CONTAINER" mv modify creative_nether set respawn-world creative
  rcon_ok "$MC_CONTAINER" mv modify creative_the_end set respawn-world creative

  # Read back from Multiverse-Core's worlds.yml (`mv info` output is paginated).
  mv_worlds="$MC_DATA_DIR/plugins/Multiverse-Core/worlds.yml"
  [[ -f "$mv_worlds" ]] || die "missing $mv_worlds"
  for w in creative creative_nether creative_the_end; do
    w_cfg="$(awk -v w="$w" '/^[^ #]/{p=($0 ~ "^(minecraft:)?" w ":")} p' "$mv_worlds")"
    for kv in 'gamemode: creative' 'difficulty: easy' 'portal-form: all'; do
      grep -qE "^  ${kv}\$" <<<"$w_cfg" \
        || die "$w world: expected '${kv}' in $mv_worlds after mv modify"
    done
    echo "$w read back: gamemode creative, difficulty easy, portal-form all"
  done

  # Multiverse-NetherPortals: explicitly link creative <-> creative_nether and
  # creative <-> creative_the_end so creative portals never cross into survival.
  rcon_ok "$MC_CONTAINER" mvnp link nether creative creative_nether
  rcon_ok "$MC_CONTAINER" mvnp link nether creative_nether creative
  rcon_ok "$MC_CONTAINER" mvnp link end creative creative_the_end
  rcon_ok "$MC_CONTAINER" mvnp link end creative_the_end creative

  log "Safe nether and End spawns (nether: below the bedrock roof; End: off the exit portal)"
  ensure_nether_spawn survival_nether
  ensure_nether_spawn creative_nether
  ensure_end_spawn survival_the_end
  ensure_end_spawn creative_the_end

  # Paper per-world limits for creative dimensions (ARCHITECTURE §5.6). Paper 26.3
  # keeps every dimension under the level folder (LEVEL=survival in compose). Keep
  # the header + `_version` Paper wrote, then append our overrides (idempotent).
  # Takes effect on the next minecraft restart (DEPLOY.md step 7).
  paper_src="$ROOT/config/paper/creative-paper-world.yml"
  [[ -f "$paper_src" ]] || die "missing $paper_src"
  for w in creative creative_nether creative_the_end; do
    paper_dst="$MC_DATA_DIR/survival/dimensions/minecraft/$w/paper-world.yml"
    [[ -f "$paper_dst" ]] || die "missing $paper_dst (Paper writes it when the world loads)"
    grep -qE '^_version: [0-9]+$' "$paper_dst" || die "no _version line in $paper_dst"
    { sed -n '1,/^_version:/p' "$paper_dst"; grep -vE '^[[:space:]]*#' "$paper_src"; } >"$paper_dst.new"
    mv "$paper_dst.new" "$paper_dst"
    echo "Wrote $paper_dst"
  done

  # Multiverse-Inventories: groups.yml is seeded via /config sync with shares: [all].
  # Reload so a live server picks up template changes; fail if mvinv is missing.
  mvinv_out="$(rcon "$MC_CONTAINER" mvinv reload)"
  printf '%s\n' "$mvinv_out"
  ! printf '%s' "$mvinv_out" | grep -qiE 'unknown command|plugin.*not' \
    || die "Multiverse-Inventories mvinv unavailable"
  # /survival + /creative use `mv tp ll:<world>`: the optional share last_location
  # must be active in the live config (synced from config/minecraft/plugins/).
  mvinv_cfg="$MC_DATA_DIR/plugins/Multiverse-Inventories/config.yml"
  awk '/^[^ #]/{p=($0 ~ /^share-handling:/)} p' "$mvinv_cfg" \
    | grep -qE '^ +- +last_location$' \
    || die "last_location is not in share-handling.active-optional-shares of $mvinv_cfg"
  echo "Multiverse-Inventories: last_location share active (/survival, /creative)"
  # trapaholics-spawn relies on one bed_spawn per inventory group and on
  # Multiverse-Inventories not rewriting respawn points (ARCHITECTURE.md §5.5).
  mvinv_groups="$MC_DATA_DIR/plugins/Multiverse-Inventories/groups.yml"
  creative_worlds="$(awk '/^  [^ #]/{p=($0 ~ /^  creative:/)} p' "$mvinv_groups")"
  for w in creative_nether creative_the_end; do
    grep -qE "^ +- +${w}\$" <<<"$creative_worlds" \
      || die "$w is not in the creative group of $mvinv_groups"
  done
  survival_worlds="$(awk '/^  [^ #]/{p=($0 ~ /^  survival:/)} p' "$mvinv_groups")"
  grep -qE '^ +- +limbo$' <<<"$survival_worlds" \
    || die "limbo (LibreLogin) is not in the survival group of $mvinv_groups"
  ! grep -qE '^ +- +-bed_spawn' "$mvinv_groups" \
    || die "$mvinv_groups excludes bed_spawn; keep shares: [all]"
  grep -qE '^ +validate-bed-anchor-respawn-location: +false$' "$mvinv_cfg" \
    || die "validate-bed-anchor-respawn-location is not false in $mvinv_cfg"
  echo "Multiverse-Inventories: creative group has its nether/end, limbo in survival, bed_spawn shared, respawn validation off"

  # GriefPrevention writes its own Claims.Mode (Creative for creative worlds) for a
  # world created after it loaded, and itzg's /config sync then skips the file
  # because the live copy is newer. Put the repo's modes back, gpreload, re-read.
  gp_repo="$ROOT/config/minecraft/plugins/GriefPreventionData/config.yml"
  gp_live="$MC_DATA_DIR/plugins/GriefPreventionData/config.yml"
  [[ -f "$gp_live" ]] || die "missing $gp_live (is GriefPrevention installed?)"
  gp_want=()
  for w in survival survival_nether survival_the_end creative creative_nether creative_the_end; do
    m="$(gp_claims_modes "$gp_repo" | awk -v w="$w" '$1 == w { print $2 }')"
    [[ -n "$m" ]] || die "$gp_repo has no GriefPrevention.Claims.Mode for $w"
    gp_want+=("$w=$m")
  done
  gp_live_modes="$(gp_claims_modes "$gp_live")"
  [[ -n "$gp_live_modes" ]] || die "no GriefPrevention.Claims.Mode block in $gp_live"
  mapfile -t gp_drift < <(gp_modes_drift "$gp_live_modes" "${gp_want[@]}")
  if (( ${#gp_drift[@]} )); then
    echo "GriefPrevention Claims.Mode differs from the repo for: ${gp_drift[*]} (live: $(paste -sd, - <<<"$gp_live_modes"))"
    gp_set_claims_modes "$gp_live" "${gp_want[@]}" >"$gp_live.new"
    [[ -s "$gp_live.new" ]] || die "rewriting $gp_live produced an empty file"
    mapfile -t gp_drift < <(gp_modes_drift "$(gp_claims_modes "$gp_live.new")" "${gp_want[@]}")
    (( ${#gp_drift[@]} == 0 )) || die "rewritten $gp_live.new still differs for: ${gp_drift[*]}"
    mv "$gp_live.new" "$gp_live"
    gp_mtime="$(file_mtime "$gp_live")"
    # gpreload answers only in the server log; it re-saves config.yml when it loads it.
    rcon_ok "$MC_CONTAINER" gpreload >/dev/null
    [[ "$(file_mtime "$gp_live")" != "$gp_mtime" ]] \
      || die "gpreload did not reload GriefPrevention ($gp_live was not re-saved)"
    mapfile -t gp_drift < <(gp_modes_drift "$(gp_claims_modes "$gp_live")" "${gp_want[@]}")
    (( ${#gp_drift[@]} == 0 )) || die "GriefPrevention Claims.Mode still differs after gpreload for: ${gp_drift[*]}"
    echo "GriefPrevention Claims.Mode corrected and reloaded (gpreload)"
  fi
  echo "GriefPrevention Claims.Mode matches the repo: ${gp_want[*]}"
  live_commands="$MC_DATA_DIR/commands.yml"
  ! awk '/^[^ #]/{p=($0 ~ /^aliases:/)} p' "$live_commands" | grep -qE '^ +spawn:' \
    || die "$live_commands still aliases /spawn; trapaholics-spawn must own it"
  echo "commands.yml: no /spawn alias"

  log "WorldGuard spawn regions (survival + creative)"
  install_wg_spawn survival
  install_wg_spawn creative
  # `wg reload` reloads config + region data. WorldGuard's `rg` commands reply
  # asynchronously (nothing comes back over RCON), so verify by round-trip:
  # `rg save` rewrites regions.yml from memory (dropping our template comments);
  # the spawn region with its flags must survive that.
  wg_out="$(rcon "$MC_CONTAINER" wg reload)"
  printf '%s\n' "$wg_out"
  grep -qi 'reloaded' <<<"$wg_out" || die "wg reload failed: $wg_out"
  for w in survival creative; do
    rcon "$MC_CONTAINER" rg save -w "$w" >/dev/null
  done
  sleep 5
  for w in survival creative; do
    f="$MC_DATA_DIR/plugins/WorldGuard/worlds/$w/regions.yml"
    if grep -q 'Template for WorldGuard' "$f" || ! grep -qE '^ +spawn:' "$f" \
       || ! grep -q 'pvp: deny' "$f"; then
      die "WorldGuard did not load the spawn region for $w (see $f)"
    fi
    echo "WorldGuard spawn region loaded in $w"
  done
fi

log "LuckPerms groups in MariaDB"
db -t <<'SQL'
SELECT g.name AS `group`, COUNT(p.id) AS nodes
  FROM luckperms_groups g LEFT JOIN luckperms_group_permissions p ON p.name = g.name
 GROUP BY g.name ORDER BY g.name;
SELECT name AS `group`, permission, value, server, world
  FROM luckperms_group_permissions
 WHERE permission LIKE 'group.%' OR permission LIKE 'weight.%' OR permission = '*'
    OR permission LIKE 'fawe.%' OR permission LIKE 'voxelsniper.%'
    OR permission LIKE 'worldedit.%'
 ORDER BY name, permission, world;
SQL

log "Verifying: only the allowed false nodes; builder FAWE/Voxel only in creative worlds; default has no edit tools"
# Re-confirm everything is still present right before the checks (world steps
# above can take minutes; this is quick when nothing changed).
wait_lp_settled 1
false_nodes="$(db -N -B <<'SQL'
SELECT name, permission, server, world FROM luckperms_group_permissions
 WHERE value = 0 ORDER BY name, permission;
SQL
)"
check_false_nodes <<<"$false_nodes"

bad_fawe="$(db -N -B <<'SQL'
SELECT COUNT(*) FROM luckperms_group_permissions
 WHERE name = 'builder' AND permission LIKE 'fawe.%'
   AND world NOT IN ('creative', 'creative_nether', 'creative_the_end');
SQL
)"
[[ "$bad_fawe" == "0" ]] || die "builder has $bad_fawe FAWE nodes outside creative worlds"

bad_voxel="$(db -N -B <<'SQL'
SELECT COUNT(*) FROM luckperms_group_permissions
 WHERE name = 'builder' AND permission LIKE 'voxelsniper.%'
   AND world NOT IN ('creative', 'creative_nether', 'creative_the_end');
SQL
)"
[[ "$bad_voxel" == "0" ]] || die "builder has $bad_voxel voxelsniper nodes outside creative worlds"

default_edit="$(db -N -B <<'SQL'
SELECT COUNT(*) FROM luckperms_group_permissions
 WHERE name = 'default' AND (
   permission LIKE 'fawe.%' OR permission LIKE 'worldedit.%'
   OR permission LIKE 'voxelsniper.%');
SQL
)"
[[ "$default_edit" == "0" ]] || die "default has $default_edit FAWE/WorldEdit/VoxelSniper nodes (must be zero)"

builder_voxel_pct="$(db -N -B <<'SQL'
SELECT COUNT(*) FROM luckperms_group_permissions
 WHERE name = 'builder' AND permission = 'voxelsniper.%'
   AND world IN ('creative', 'creative_nether', 'creative_the_end');
SQL
)"
[[ "$builder_voxel_pct" == "3" ]] || die "builder missing voxelsniper.% in one or more creative worlds (found $builder_voxel_pct/3)"

# /survival and /creative (mv tp ll:<world>) must stay usable by everyone.
default_ll="$(db -N -B <<'SQL'
SELECT COUNT(*) FROM luckperms_group_permissions
 WHERE name = 'default' AND value = 1 AND world = 'global'
   AND permission IN ('multiverse.teleport.self.ll.survival', 'multiverse.teleport.self.ll.creative');
SQL
)"
[[ "$default_ll" == "2" ]] || die "default is missing multiverse.teleport.self.ll.{survival,creative} (/survival, /creative)"

# Portals and /survival need access to every world; plain `/mv tp` is allowed into
# survival and the creative dimensions only, never into survival_nether/_the_end.
default_mv="$(db -N -B <<'SQL'
SELECT COUNT(*) FROM luckperms_group_permissions
 WHERE name = 'default' AND value = 1 AND world = 'global'
   AND permission IN ('multiverse.access.survival', 'multiverse.access.survival_nether',
     'multiverse.access.survival_the_end', 'multiverse.access.creative',
     'multiverse.access.creative_nether', 'multiverse.access.creative_the_end',
     'multiverse.teleport.self.w.survival', 'multiverse.teleport.self.w.creative',
     'multiverse.teleport.self.w.creative_nether', 'multiverse.teleport.self.w.creative_the_end');
SQL
)"
[[ "$default_mv" == "10" ]] || die "default is missing multiverse.access.<world> or multiverse.teleport.self.w.{survival,creative,creative_nether,creative_the_end} (found $default_mv/10)"
# Teleport allowlist for default and builder (any world/server context): the only
# multiverse.teleport* nodes allowed are the four w. and two ll. nodes below; no
# node ending in `*` may
# match a survival nether/end teleport node (catches `*`, `multiverse.*`, partial
# wildcards); no regex (r=) nodes; no parent group except builder -> default
# (catches group.admin). Prints "group<TAB>permission<TAB>world" per violation.
tp_violations="$(db -N -B <<'SQL'
SELECT name, permission, world FROM luckperms_group_permissions
 WHERE name IN ('default', 'builder') AND value = 1 AND (
   (permission LIKE 'multiverse.teleport%' AND permission NOT IN (
     'multiverse.teleport.self.w.survival', 'multiverse.teleport.self.w.creative',
     'multiverse.teleport.self.w.creative_nether', 'multiverse.teleport.self.w.creative_the_end',
     'multiverse.teleport.self.ll.survival', 'multiverse.teleport.self.ll.creative'))
   OR permission IN ('*', 'multiverse.*', 'group.admin')
   OR (permission LIKE '%*' AND (
     'multiverse.teleport.self.w.survival_nether' LIKE REPLACE(permission, '*', '%')
     OR 'multiverse.teleport.self.w.survival_the_end' LIKE REPLACE(permission, '*', '%')
     OR 'multiverse.teleport.self.ll.survival_nether' LIKE REPLACE(permission, '*', '%')
     OR 'multiverse.teleport.self.ll.survival_the_end' LIKE REPLACE(permission, '*', '%')))
   OR permission LIKE 'r=%'
   OR (permission LIKE 'group.%' AND NOT (name = 'builder' AND permission = 'group.default')))
 ORDER BY name, permission, world;
SQL
)"
[[ -z "$tp_violations" ]] \
  || die "default/builder have nodes outside the /mv tp allowlist (group permission world):"$'\n'"$tp_violations"

# /spawn, /home, /sethome, /delhome (trapaholics-spawn) must stay usable by everyone.
default_spawn_home="$(db -N -B <<'SQL'
SELECT COUNT(*) FROM luckperms_group_permissions
 WHERE name = 'default' AND value = 1 AND world = 'global'
   AND permission IN ('trapaholics.spawn', 'trapaholics.home', 'trapaholics.sethome', 'trapaholics.delhome');
SQL
)"
[[ "$default_spawn_home" == "4" ]] || die "default is missing trapaholics.{spawn,home,sethome,delhome} (found $default_spawn_home/4)"

echo "OK: only the allowed admin false nodes; builder FAWE/Voxel creative-only; default has no edit tools; default can /survival /creative /spawn /home /sethome /delhome; default/builder cannot /mv tp into survival_nether or survival_the_end"
log "Done. In game / console:  lp listgroups   lp group builder permission info"
echo "Promote a player:  docker exec $MC_CONTAINER rcon-cli \"lp user <name> parent add builder\""
echo "Note: admin * includes mv.bypass.gamemode.*, so admins keep their gamemode across worlds;"
echo "Multiverse-Inventories bypass is OFF so inventories still swap between survival and creative."
