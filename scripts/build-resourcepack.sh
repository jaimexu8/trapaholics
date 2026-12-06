#!/usr/bin/env bash
# Builds the Taco Bell resource pack for both editions and prints each SHA-1:
#   .build/Taco Bell.zip      Java pack from resourcepack/ (resource-pack-sha1)
#   .build/taco-bell.mcpack   Bedrock pack from resourcepack-bedrock/ plus the
#                             Java textures under their Bedrock names and the
#                             rave audio (Geyser)
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
JAVA="$ROOT/resourcepack"
BUILD="$ROOT/.build"
JAVA_OUT="$BUILD/Taco Bell.zip"
BEDROCK_OUT="$BUILD/taco-bell.mcpack"
STAGE="$BUILD/resourcepack-bedrock"

declare -A BEDROCK_TEXTURE=(
  [golden_apple]=apple_golden
  [golden_carrot]=carrot_golden
  [bread]=bread
  [cooked_chicken]=chicken_cooked
  [rotten_flesh]=rotten_flesh
  [apple]=apple
  [cooked_salmon]=fish_salmon_cooked
  [cooked_cod]=fish_cooked
  [cooked_mutton]=mutton_cooked
  [baked_potato]=potato_baked
  [pumpkin_pie]=pumpkin_pie
  [cookie]=cookie
  [cooked_porkchop]=porkchop_cooked
  [cooked_beef]=beef_cooked
  [mushroom_stew]=mushroom_stew
  [cooked_rabbit]=rabbit_cooked
  [chorus_fruit]=chorus_fruit
)

mkdir -p "$BUILD"
rm -f "$JAVA_OUT" "$BEDROCK_OUT"
(cd "$JAVA" && zip -qrX "$JAVA_OUT" pack.mcmeta pack.png assets)

rm -rf "$STAGE"
cp -r "$ROOT/resourcepack-bedrock" "$STAGE"
mkdir -p "$STAGE/textures/items"
cp "$JAVA/pack.png" "$STAGE/pack_icon.png"
for java_name in "${!BEDROCK_TEXTURE[@]}"; do
  cp "$JAVA/assets/minecraft/textures/item/$java_name.png" \
     "$STAGE/textures/items/${BEDROCK_TEXTURE[$java_name]}.png"
done
mkdir -p "$STAGE/sounds"
cp -r "$JAVA/assets/trapaholics/sounds/rave" "$STAGE/sounds/rave"
(cd "$STAGE" && zip -qrX "$BEDROCK_OUT" .)

if command -v sha1sum >/dev/null 2>&1; then
  sha1_of() { sha1sum "$1" | cut -d' ' -f1; }
else
  sha1_of() { shasum -a 1 "$1" | cut -d' ' -f1; }
fi

for f in "$JAVA_OUT" "$BEDROCK_OUT"; do
  printf '%s  %s\n' "$(sha1_of "$f")" "$f"
done
