#!/usr/bin/env bash
# Offline test of setup.sh --no-world against a stubbed docker/mariadb (sqlite).
#   1. partial: admin has only weight+displayname for the first reads → waits, passes
#   2. missing: one admin false node never appears → fails, names the node
#   3. stale:   an extra node not in groups.lp → unset over RCON, then passes
#   4. tp-*:    groups.lp variants granting /mv tp into survival_nether/_the_end
#               (direct, ll:, exact-location, coarse, wildcards, regex, group.admin)
#               → setup.sh fails and names the node
# Usage: scripts/luckperms/test/test-setup-wait.sh   (needs sqlite3)
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SETUP="$HERE/../setup.sh"
GROUPS_FILE="$HERE/../groups.lp"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
mkdir -p "$TMP/bin"; cp "$HERE/stub-docker" "$TMP/bin/docker"; chmod +x "$TMP/bin/docker"
fail=0

# Builds a sqlite db with every node a groups.lp defines (same parse as LuckPerms).
make_full_db() { # db [groups.lp]
  local db="$1" groups="${2:-$GROUPS_FILE}"
  sqlite3 "$db" "CREATE TABLE luckperms_groups(name TEXT PRIMARY KEY);
    CREATE TABLE luckperms_group_permissions(id INTEGER PRIMARY KEY, name TEXT,
      permission TEXT, value INTEGER, server TEXT, world TEXT, expiry INTEGER, contexts TEXT);
    INSERT INTO luckperms_groups VALUES ('default'),('builder'),('admin');"
  awk '$1=="lp" && $2=="group" {
      g=$3; s="global"; w="global"; v=1
      if ($4=="setweight") n="weight." $5
      else if ($4=="setdisplayname") n="displayname." $5
      else if ($4=="parent") n="group." $6
      else if ($4=="permission") { n=$6; i=7
        if ($7=="false") { v=0; i=8 } else if ($7=="true") i=8
        for (; i<=NF; i++) if ($i ~ /^world=/) w=substr($i,7) }
      else next
      printf "INSERT INTO luckperms_group_permissions(name,permission,value,server,world,expiry,contexts) VALUES (\x27%s\x27,\x27%s\x27,%d,\x27%s\x27,\x27%s\x27,0,\x27{}\x27);\n", g,n,v,s,w
    }' "$groups" | sqlite3 "$db"
}

run_case() { # name expect_rc env...
  local name="$1" want="$2"; shift 2
  echo "=== case: $name (expect exit $want)"
  env PATH="$TMP/bin:$PATH" STUB_DIR="$TMP/$name" LP_POLL_INTERVAL=1 LP_STABLE_READS=3 \
    "$@" bash "${CASE_SETUP:-$SETUP}" --no-world >"$TMP/$name/out" 2>&1
  local rc=$?
  sed 's/^/    /' "$TMP/$name/out"
  if [[ "$want" == 0 && $rc -ne 0 ]] || [[ "$want" != 0 && $rc -eq 0 ]]; then
    echo "FAIL: $name exited $rc"; fail=1; return 1
  fi
  echo "--- $name: exit $rc as expected"
}

# 1. partial for the first 3 db reads, then complete.
d="$TMP/partial"; mkdir -p "$d"
make_full_db "$d/final.db"; cp "$d/final.db" "$d/live.db"
sqlite3 "$d/live.db" "DELETE FROM luckperms_group_permissions WHERE name='admin'
  AND permission NOT LIKE 'weight.%' AND permission NOT LIKE 'displayname.%';"
if run_case partial 0 STUB_PARTIAL_CALLS=3 LP_WAIT_TIMEOUT=30; then
  grep -q 'waiting (0s): 3 missing' "$d/out" || { echo "FAIL: partial did not wait"; fail=1; }
  grep -q 'LuckPerms settled' "$d/out" || { echo "FAIL: partial never settled"; fail=1; }
fi

# 2. a node that never shows up.
d="$TMP/missing"; mkdir -p "$d"
make_full_db "$d/live.db"
sqlite3 "$d/live.db" "DELETE FROM luckperms_group_permissions WHERE name='admin' AND permission='essentials.vanish.pickup';"
if run_case missing 1 LP_WAIT_TIMEOUT=4; then
  grep -q $'admin\tessentials.vanish.pickup\t0\tglobal\tglobal' "$d/out" \
    || { echo "FAIL: missing node not named"; fail=1; }
  grep -q 'did not settle in MariaDB within 4s' "$d/out" || { echo "FAIL: no timeout error"; fail=1; }
fi

# 3. a stale node gets unset (and nothing is cleared).
d="$TMP/stale"; mkdir -p "$d"
make_full_db "$d/live.db"
sqlite3 "$d/live.db" "INSERT INTO luckperms_group_permissions(name,permission,value,server,world,expiry,contexts)
  VALUES ('default','essentials.fly',1,'global','creative',0,'{}');"
if run_case stale 0 LP_WAIT_TIMEOUT=10; then
  grep -qx 'lp group default permission unset essentials.fly world=creative' "$d/rcon.log" \
    || { echo "FAIL: stale node not unset"; fail=1; }
  ! grep -q ' clear$' "$d/rcon.log" || { echo "FAIL: a group was cleared"; fail=1; }
fi

# 4. /mv tp allowlist: each groups.lp line below must make setup.sh fail.
tp_case() { # name groups.lp-line expected-violation
  local name="$1" line="$2" want="$3" d="$TMP/$1" repo="$TMP/$1/repo/scripts/luckperms"
  mkdir -p "$repo"
  cp "$SETUP" "$repo/setup.sh"
  { grep -vx 'lp sync' "$GROUPS_FILE"; printf '%s\nlp sync\n' "$line"; } >"$repo/groups.lp"
  make_full_db "$d/live.db" "$repo/groups.lp"
  if CASE_SETUP="$repo/setup.sh" run_case "$name" 1 LP_WAIT_TIMEOUT=10; then
    grep -q 'outside the /mv tp allowlist' "$d/out" || { echo "FAIL: $name: allowlist did not fire"; fail=1; }
    grep -qF "$want" "$d/out" || { echo "FAIL: $name: violation '$want' not named"; fail=1; }
  fi
}
tp_case tp-w-nether 'lp group default permission set multiverse.teleport.self.w.survival_nether true' \
  $'default\tmultiverse.teleport.self.w.survival_nether\tglobal'
tp_case tp-w-end-ctx 'lp group builder permission set multiverse.teleport.self.w.survival_the_end true world=creative' \
  $'builder\tmultiverse.teleport.self.w.survival_the_end\tcreative'
tp_case tp-ll-nether 'lp group default permission set multiverse.teleport.self.ll.survival_nether true' \
  $'default\tmultiverse.teleport.self.ll.survival_nether'
tp_case tp-exact 'lp group default permission set multiverse.teleport.self.e.survival_nether true' \
  $'default\tmultiverse.teleport.self.e.survival_nether'
tp_case tp-coarse 'lp group default permission set multiverse.teleport true' $'default\tmultiverse.teleport\t'
tp_case tp-self 'lp group builder permission set multiverse.teleport.self true' $'builder\tmultiverse.teleport.self\t'
tp_case tp-self-w 'lp group default permission set multiverse.teleport.self.w true' $'default\tmultiverse.teleport.self.w\t'
tp_case tp-star 'lp group default permission set * true' $'default\t*\t'
tp_case tp-mv-star 'lp group builder permission set multiverse.* true' $'builder\tmultiverse.*\t'
tp_case tp-partial 'lp group default permission set multiverse.teleport.self.w.survival_* true' \
  $'default\tmultiverse.teleport.self.w.survival_*'
tp_case tp-regex 'lp group default permission set r=multiverse\.teleport\..* true' $'default\tr=multiverse'
tp_case tp-admin-parent 'lp group builder parent add admin' $'builder\tgroup.admin'
tp_case tp-default-parent 'lp group default parent add builder' $'default\tgroup.builder'

if (( fail )); then echo "SOME FAILED"; exit 1; fi
echo "ALL PASS"
