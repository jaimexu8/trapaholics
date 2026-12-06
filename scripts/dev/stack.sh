#!/usr/bin/env bash
# Local dev stack (minecraft + mariadb + a resource pack server) for testing in game from a
# development machine. Never run on the production host.
#
# Usage: scripts/dev/stack.sh up       build the resource pack, (re)start the stack
#        scripts/dev/stack.sh down     stop it, keep the world and databases
#        scripts/dev/stack.sh reset    stop it and delete .dev-data/
#        scripts/dev/stack.sh logs     follow the Paper log
#        scripts/dev/stack.sh rcon ... run a console command, e.g. `rcon op YourName`
#
# Build the plugins first (scripts/build-plugins.sh); the stack mounts plugins-built/minecraft.
# Needs a .env with throwaway values (see HANDOFF.md), bash 4+, zip and sha1sum (or shasum).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT"

PROJECT=trapaholics-dev
DATA="$ROOT/.dev-data"
COMPOSE=(docker compose -p "$PROJECT" -f docker-compose.yml -f scripts/dev/docker-compose.dev.yml)

die() { printf 'dev stack: %s\n' "$*" >&2; exit 1; }

for p in minecraft geyser mariadb; do
  [[ ! -e "$ROOT/$p" ]] || die "./$p exists: this looks like the production host"
done
if [[ -n "$(docker ps -aq --filter label=com.docker.compose.project=trapaholics)" ]]; then
  die "compose project 'trapaholics' has containers: this looks like the production host"
fi
for p in minecraft geyser mariadb frpc; do
  if docker ps -a --format '{{.Names}}' | grep -qx "$p"; then
    die "a container named '$p' exists: this looks like the production host"
  fi
done
[[ -f .env ]] || die ".env missing (throwaway values, see HANDOFF.md)"

export DEV_RESOURCE_PACK_SHA1="${DEV_RESOURCE_PACK_SHA1:-unset}"

case "${1:-}" in
  up)
    [[ -d plugins-built/minecraft ]] || die "plugins-built/minecraft missing: run scripts/build-plugins.sh"
    "$BASH" scripts/build-resourcepack.sh
    mkdir -p "$DATA/minecraft" "$DATA/mariadb" "$DATA/pack" "$DATA/patches"
    cp ".build/Taco Bell.zip" "$DATA/pack/taco-bell.zip"
    cp config/patches/minecraft/*.json "$DATA/patches/"
    cat >"$DATA/patches/paper-global.json" <<'JSON'
{
  "file": "/data/config/paper-global.yml",
  "ops": [
    { "$set": { "path": "$.proxies['proxy-protocol']", "value": false, "value-type": "bool" } }
  ]
}
JSON
    if command -v sha1sum >/dev/null 2>&1; then
      DEV_RESOURCE_PACK_SHA1="$(sha1sum "$DATA/pack/taco-bell.zip" | cut -d' ' -f1)"
    else
      DEV_RESOURCE_PACK_SHA1="$(shasum -a 1 "$DATA/pack/taco-bell.zip" | cut -d' ' -f1)"
    fi
    export DEV_RESOURCE_PACK_SHA1
    "${COMPOSE[@]}" up -d --force-recreate mariadb minecraft pack
    echo "Starting. Connect a Java client to localhost once 'Done' shows in: scripts/dev/stack.sh logs"
    ;;
  down)
    "${COMPOSE[@]}" down --remove-orphans
    ;;
  reset)
    "${COMPOSE[@]}" down -v --remove-orphans
    if [[ -d "$DATA" ]] && ! rm -rf "$DATA" 2>/dev/null; then
      docker run --rm -v "$DATA:/d" alpine:3.20 sh -c 'rm -rf /d/* /d/.[!.]*'
      rm -rf "$DATA"
    fi
    ;;
  logs)
    "${COMPOSE[@]}" logs -f minecraft
    ;;
  rcon)
    shift
    "${COMPOSE[@]}" exec minecraft rcon-cli -- "$*"
    ;;
  *)
    sed -n '2,12p' "$0" | sed 's/^# \{0,1\}//'
    exit 1
    ;;
esac
