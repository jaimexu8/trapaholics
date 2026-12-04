#!/usr/bin/env bash
# Zips resourcepack/ into ".build/Taco Bell.zip" and prints its SHA-1 for
# resource-pack-sha1 in server.properties.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="$ROOT/.build/Taco Bell.zip"

mkdir -p "$(dirname "$OUT")"
rm -f "$OUT" "$ROOT/.build/trapaholics-resourcepack.zip"
(cd "$ROOT/resourcepack" && zip -qrX "$OUT" pack.mcmeta pack.png assets)
printf '%s\n' "$OUT"
sha1sum "$OUT" | cut -d' ' -f1
