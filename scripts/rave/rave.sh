#!/usr/bin/env bash
# Runs scripts/rave/rave.py in its pinned tool image, using only Docker on the host.
#
# Usage: scripts/rave/rave.sh add <id> <file.mp3> [--title T] [--artist A]
#        scripts/rave/rave.sh analyze <id>
#        scripts/rave/rave.sh compose <id> [--force]
#        scripts/rave/rave.sh assets
#        scripts/rave/rave.sh stage
#        scripts/rave/rave.sh sync
#
# After adding tracks: list them under `playlist` in
# config/minecraft/plugins/trapaholics-rave/config.yml, rebuild and release the
# resource packs (scripts/build-resourcepack.sh).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
IMAGE="trapaholics-rave-tools:1"

die() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }
command -v docker >/dev/null || die "docker is required"
[[ $# -ge 1 ]] || die "usage: $0 add <id> <file> [--title T] [--artist A] | analyze <id> | compose <id> [--force] | assets | stage | sync"

docker build -q -t "$IMAGE" "$ROOT/scripts/rave" >/dev/null

mounts=(-v "$ROOT:/repo")
args=("$@")
if [[ "$1" == "add" ]]; then
  [[ $# -ge 3 ]] || die "usage: $0 add <id> <file> [--title T] [--artist A]"
  src="$(realpath "$3")"
  [[ -f "$src" ]] || die "not a file: $3"
  if [[ "$src" == "$ROOT/"* ]]; then
    args[2]="/repo/${src#"$ROOT"/}"
  else
    mounts+=(-v "$(dirname "$src"):/input:ro")
    args[2]="/input/$(basename "$src")"
  fi
fi

docker run --rm --user "$(id -u):$(id -g)" "${mounts[@]}" \
  -v "$ROOT/scripts/rave:/opt/rave:ro" -w / \
  "$IMAGE" python /opt/rave/rave.py "${args[@]}"
