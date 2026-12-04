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
#   3. Ensures Multiverse-Inventories groups are loaded; prints LuckPerms result.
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

# gp_set_claims_modes <config.yml> "<world>=<mode> ...": prints the file with those
# GriefPrevention.Claims.Mode entries set (missing ones appended to the block).
gp_set_claims_modes() {
  awk -v want="$2" '
    BEGIN { n = split(want, a, " "); for (i = 1; i <= n; i++) { split(a[i], kv, "="); W[kv[1]] = kv[2] } }
    function flush() { if (mode && !done) { for (k in W) if (!(k in seen)) print "      " k ": " W[k]; done = 1 } }
    /^[^ #]/ { flush(); top = $1; claims = mode = 0; print; next }
    /^  [^ #]/ { flush(); claims = (top == "GriefPrevention:" && $1 == "Claims:"); mode = 0; print; next }
    /^    [^ #]/ { flush(); mode = (claims && $1 == "Mode:"); print; next }
    mode && /^      [^ #]/ { k = $1; sub(/:$/, "", k); if (k in W) { print "      " k ": " W[k]; seen[k] = 1; next } }
    { print }
    END { flush() }' "$1"
}

# rcon_batch <container>: runs one command per stdin line in a single rcon-cli
# session and prints one reply line per command (stdin mode prefixes each "> ").
rcon_batch() {
  docker exec -i "$1" rcon-cli | sed 's/\x1b\[[0-9;]*m//g' | sed -n 's/^> \(.\)/\1/p'
}

# mv_world_spawn <world>: prints "<dimension> <x> <y> <z>" of the world's spawn in
# Multiverse-Core's worlds.yml. Entries are keyed by dimension id; the vanilla
# nether is `minecraft:the_nether` with `legacy-world-name: survival_nether`.
mv_world_spawn() {
  awk -v w="$1" '
    function flush() { if (k != "" && (k == w || k == "minecraft:" w || l == w)) { print k, x, y, z; n++ } }
    /^[^ #]/ { flush(); k = $1; sub(/:$/, "", k); l = x = y = z = ""; s = 0; next }
    /^  [^ ]/ { s = ($1 == "spawn-location:") }
    s && $1 == "x:" { x = $2 }
    s && $1 == "y:" { y = $2 }
    s && $1 == "z:" { z = $2 }
    $1 == "legacy-world-name:" { l = $2 }
    END { flush(); exit n != 1 }' "$MC_DATA_DIR/plugins/Multiverse-Core/worlds.yml"
}

floor_int() { awk -v v="$1" 'BEGIN { f = int(v); if (f > v) f--; print f }'; }

# chunk_load <dim> <x> <z>: force-loads every chunk within 2 blocks of x,z that is not
# force-loaded yet and waits until blocks there can be read. Prints the chunks it
# added (pass them to chunk_unload). Returns 1 if they don't load within 60s.
chunk_load() {
  local dim="$1" x="$2" z="$3" added="" c cx cz ok
  local -a corners=("$((x - 2)) $((z - 2))" "$((x + 2)) $((z - 2))" "$((x - 2)) $((z + 2))" "$((x + 2)) $((z + 2))")
  for c in "${corners[@]}"; do
    read -r cx cz <<<"$c"
    if rcon "$MC_CONTAINER" "execute in $dim run minecraft:forceload query $cx $cz" | grep -q 'is not marked'; then
      rcon "$MC_CONTAINER" "execute in $dim run minecraft:forceload add $cx $cz" >/dev/null
      added+="$cx:$cz "
    fi
  done
  for _ in $(seq 1 60); do
    ok=1
    for c in "${corners[@]}"; do
      read -r cx cz <<<"$c"
      rcon "$MC_CONTAINER" "execute in $dim if block $cx 0 $cz minecraft:air" | grep -qE '^Test (passed|failed)' || ok=0
    done
    if (( ok )); then echo "$added"; return 0; fi
    sleep 1
  done
  echo "chunks around $x,$z in $dim did not load within 60s" >&2
  return 1
}

# chunk_unload <dim> <chunks printed by chunk_load>
chunk_unload() {
  local c
  for c in $2; do
    rcon "$MC_CONTAINER" "execute in $1 run minecraft:forceload remove ${c%%:*} ${c#*:}" >/dev/null
  done
}

NETHER_SPAWN_MAX_Y=120
NETHER_SPAWN_FLOORS=('#minecraft:base_stone_nether' '#minecraft:nylium' '#minecraft:soul_fire_base_blocks')
END_SPAWN_FLOORS=(minecraft:obsidian minecraft:end_stone)
SPAWN_PROBE_TAG=trapaholics_spawn_probe

# spot_safe <dim> <x> <y> <z> <max_y> <floor block or #tag>...: feet and head are
# air, the floor is one of the given blocks, feet are below max_y, and no lava or
# fire is in the 3x3 columns from the floor to one block above the head. Prints the
# reason and returns 1 when unsafe; returns 2 if the server's replies are unusable.
# The chunks must be loaded (chunk_load).
spot_safe() {
  local dim="$1" x="$2" y="$3" z="$4" max_y="$5" f dx dy dz i r nf
  shift 5
  nf=$#
  local -a replies
  (( y < max_y )) || { echo "feet y=$y is not below y=$max_y"; return 1; }
  mapfile -t replies < <({
    printf 'execute in %s if block %d %d %d #minecraft:air\n' "$dim" "$x" "$y" "$z"
    printf 'execute in %s if block %d %d %d #minecraft:air\n' "$dim" "$x" "$((y + 1))" "$z"
    for f in "$@"; do
      printf 'execute in %s if block %d %d %d %s\n' "$dim" "$x" "$((y - 1))" "$z" "$f"
    done
    for dy in -1 0 1 2; do for dx in -1 0 1; do for dz in -1 0 1; do
      for f in minecraft:lava '#minecraft:fire'; do
        printf 'execute in %s if block %d %d %d %s\n' "$dim" "$((x + dx))" "$((y + dy))" "$((z + dz))" "$f"
      done
    done; done; done
  } | rcon_batch "$MC_CONTAINER")
  if (( ${#replies[@]} != 2 + nf + 72 )); then
    echo "checking $dim $x,$y,$z: expected $((2 + nf + 72)) replies, got ${#replies[@]}: ${replies[*]}" >&2
    return 2
  fi
  for r in "${replies[@]}"; do
    [[ "$r" =~ ^Test\ (passed|failed)$ ]] || { echo "checking $dim $x,$y,$z: unexpected reply: $r" >&2; return 2; }
  done
  [[ "${replies[0]}" == "Test passed" ]] || { echo "feet block at y=$y is not air"; return 1; }
  [[ "${replies[1]}" == "Test passed" ]] || { echo "head block at y=$((y + 1)) is not air"; return 1; }
  r=1
  for (( i = 2; i < 2 + nf; i++ )); do [[ "${replies[i]}" == "Test passed" ]] && r=0; done
  (( r == 0 )) || { echo "floor at y=$((y - 1)) is not one of: $*"; return 1; }
  for (( i = 2 + nf; i < ${#replies[@]}; i++ )); do
    [[ "${replies[i]}" == "Test passed" ]] && { echo "lava or fire next to the spot"; return 1; }
  done
  return 0
}

# check_spot <spot_safe args>: spot_safe in this shell, reason in SPOT_WHY; dies if
# the spot could not be checked.
check_spot() {
  local rc=0
  SPOT_WHY="$(spot_safe "$@")" || rc=$?
  (( rc != 2 )) || die "could not check $1 $2,$3,$4 (see above)"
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

# current_spawn_safe <world> <max_y> <floor>...: sets SPAWN_DIM/SPAWN_X/Y/Z from
# worlds.yml and checks the spot with check_spot (reason in SPOT_WHY when unsafe).
current_spawn_safe() {
  local world="$1" spawn sx sy sz added rc=0
  shift
  spawn="$(mv_world_spawn "$world")" || die "no single spawn-location for $world in Multiverse-Core worlds.yml"
  read -r SPAWN_DIM sx sy sz <<<"$spawn"
  SPAWN_X="$(floor_int "$sx")"; SPAWN_Y="$(floor_int "$sy")"; SPAWN_Z="$(floor_int "$sz")"
  added="$(chunk_load "$SPAWN_DIM" "$SPAWN_X" "$SPAWN_Z")" || die "cannot load $world spawn chunks"
  check_spot "$SPAWN_DIM" "$SPAWN_X" "$SPAWN_Y" "$SPAWN_Z" "$@" || rc=1
  chunk_unload "$SPAWN_DIM" "$added"
  return "$rc"
}

# ensure_nether_spawn <world>: keeps the world's Multiverse spawn if it is safe;
# otherwise (e.g. the default 0,128,0 on the bedrock roof) has vanilla
# spreadplayers place a marker on ground under y=118 within 16, 32, 64, then 128
# blocks of 0,0, checks that spot and sets it. A re-run finds it safe and keeps it.
ensure_nether_spawn() {
  local world="$1" dim x y z added added0 radius attempt found=""
  local kill_probe="minecraft:kill @e[type=minecraft:marker,tag=$SPAWN_PROBE_TAG]"
  local -a replies xyz
  if current_spawn_safe "$world" "$NETHER_SPAWN_MAX_Y" "${NETHER_SPAWN_FLOORS[@]}"; then
    echo "$world spawn $SPAWN_X,$SPAWN_Y,$SPAWN_Z is safe; unchanged"
    return 0
  fi
  dim="$SPAWN_DIM"
  echo "$world spawn $SPAWN_X,$SPAWN_Y,$SPAWN_Z is unsafe ($SPOT_WHY); searching near 0,0"
  added0="$(chunk_load "$dim" 0 0)" || die "cannot load chunks at 0,0 in $dim"
  for radius in 16 32 64 128; do
    for attempt in 1 2 3; do
      mapfile -t replies < <(printf '%s\n' "$kill_probe" \
        "execute in $dim run minecraft:summon minecraft:marker 0.5 64 0.5 {Tags:[\"$SPAWN_PROBE_TAG\"]}" \
        "execute in $dim run minecraft:spreadplayers 0 0 0 $radius under $((NETHER_SPAWN_MAX_Y - 2)) false @e[type=minecraft:marker,tag=$SPAWN_PROBE_TAG]" \
        "minecraft:data get entity @e[type=minecraft:marker,tag=$SPAWN_PROBE_TAG,limit=1] Pos" \
        "$kill_probe" | rcon_batch "$MC_CONTAINER")
      if [[ "${replies[2]:-}" != Spread* ]]; then
        echo "  radius $radius: ${replies[2]:-no reply}"
        continue 2
      fi
      mapfile -t xyz < <(grep -oE -- '-?[0-9]+(\.[0-9]+)?d' <<<"${replies[3]:-}" | tr -d d)
      (( ${#xyz[@]} == 3 )) || die "could not read the probe position in $dim: ${replies[3]:-no reply}"
      x="$(floor_int "${xyz[0]}")"; y="$(floor_int "${xyz[1]}")"; z="$(floor_int "${xyz[2]}")"
      added="$(chunk_load "$dim" "$x" "$z")" || die "cannot load chunks at $x,$z in $dim"
      check_spot "$dim" "$x" "$y" "$z" "$NETHER_SPAWN_MAX_Y" "${NETHER_SPAWN_FLOORS[@]}" && found=1
      chunk_unload "$dim" "$added"
      [[ -n "$found" ]] && break 2
      echo "  radius $radius try $attempt: $x,$y,$z rejected ($SPOT_WHY)"
    done
  done
  chunk_unload "$dim" "$added0"
  [[ -n "$found" ]] || die "no safe spawn found in $world within 128 blocks of 0,0; set one with /mv setspawn"
  set_mv_spawn "$world" "$x" "$y" "$z"
}

# ensure_end_spawn <world>: the default End spawn sits on the main island at 0,0,
# where the exit portal's bedrock pillar is generated on first entry. Unless the
# spawn is already safe and away from that podium, set it to 100,49,0 on the
# obsidian platform vanilla builds there for every portal arrival (the same 5x5
# floor at y=48 with 3 blocks of air above is placed here first).
ensure_end_spawn() {
  local world="$1" dim added
  if current_spawn_safe "$world" 256 "${END_SPAWN_FLOORS[@]}"; then
    if (( SPAWN_X < -4 || SPAWN_X > 4 || SPAWN_Z < -4 || SPAWN_Z > 4 )); then
      echo "$world spawn $SPAWN_X,$SPAWN_Y,$SPAWN_Z is safe; unchanged"
      return 0
    fi
    SPOT_WHY="on the exit portal podium at 0,0"
  fi
  dim="$SPAWN_DIM"
  echo "$world spawn $SPAWN_X,$SPAWN_Y,$SPAWN_Z is unsafe ($SPOT_WHY); using the obsidian platform at 100,49,0"
  added="$(chunk_load "$dim" 100 0)" || die "cannot load chunks at 100,0 in $dim"
  rcon "$MC_CONTAINER" "execute in $dim run minecraft:fill 98 48 -2 102 48 2 minecraft:obsidian" >/dev/null
  rcon "$MC_CONTAINER" "execute in $dim run minecraft:fill 98 49 -2 102 51 2 minecraft:air" >/dev/null
  check_spot "$dim" 100 49 0 256 "${END_SPAWN_FLOORS[@]}" \
    || die "$world obsidian platform at 100,48,0 is not safe after placing it: $SPOT_WHY"
  chunk_unload "$dim" "$added"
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
  ! grep -qE '^ +- +-bed_spawn' "$mvinv_groups" \
    || die "$mvinv_groups excludes bed_spawn; keep shares: [all]"
  grep -qE '^ +validate-bed-anchor-respawn-location: +false$' "$mvinv_cfg" \
    || die "validate-bed-anchor-respawn-location is not false in $mvinv_cfg"
  echo "Multiverse-Inventories: creative group has its nether/end, bed_spawn shared, respawn validation off"

  # GriefPrevention writes its own Claims.Mode (Creative for creative worlds) for a
  # world created after it loaded, and itzg's /config sync then skips the file
  # because the live copy is newer. Put the repo's modes back, gpreload, re-read.
  gp_repo="$ROOT/config/minecraft/plugins/GriefPreventionData/config.yml"
  gp_live="$MC_DATA_DIR/plugins/GriefPreventionData/config.yml"
  [[ -f "$gp_live" ]] || die "missing $gp_live (is GriefPrevention installed?)"
  gp_want=""
  for w in survival survival_nether survival_the_end creative creative_nether creative_the_end; do
    m="$(gp_claims_modes "$gp_repo" | awk -v w="$w" '$1 == w { print $2 }')"
    [[ -n "$m" ]] || die "$gp_repo has no GriefPrevention.Claims.Mode for $w"
    gp_want+="$w=$m "
  done
  gp_live_modes="$(gp_claims_modes "$gp_live")"
  [[ -n "$gp_live_modes" ]] || die "no GriefPrevention.Claims.Mode block in $gp_live"
  gp_drift=""
  for kv in $gp_want; do
    grep -qxF "${kv%%=*} ${kv#*=}" <<<"$gp_live_modes" || gp_drift+="${kv%%=*} "
  done
  if [[ -n "$gp_drift" ]]; then
    echo "GriefPrevention Claims.Mode differs from the repo for: $gp_drift(live: $(paste -sd, <<<"$gp_live_modes"))"
    gp_set_claims_modes "$gp_live" "$gp_want" >"$gp_live.new"
    mv "$gp_live.new" "$gp_live"
    rcon "$MC_CONTAINER" gpreload >/dev/null
    gp_live_modes="$(gp_claims_modes "$gp_live")"
    for kv in $gp_want; do
      grep -qxF "${kv%%=*} ${kv#*=}" <<<"$gp_live_modes" \
        || die "GriefPrevention Claims.Mode for ${kv%%=*} is not ${kv#*=} in $gp_live after gpreload"
    done
    echo "GriefPrevention Claims.Mode corrected and reloaded (gpreload)"
  fi
  echo "GriefPrevention Claims.Mode matches the repo: $gp_want"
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
survival_ne_tp="$(db -N -B <<'SQL'
SELECT CONCAT(name, ' ', permission, ' world=', world) FROM luckperms_group_permissions
 WHERE name IN ('default', 'builder') AND value = 1
   AND permission IN ('multiverse.teleport.self.w.survival_nether',
     'multiverse.teleport.self.w.survival_the_end', 'multiverse.teleport.self.w.*',
     'multiverse.teleport.self.*', 'multiverse.teleport.*', 'multiverse.*');
SQL
)"
[[ -z "$survival_ne_tp" ]] || die "default/builder can /mv tp into survival_nether/survival_the_end: $survival_ne_tp"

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
