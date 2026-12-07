#!/usr/bin/env bash
# Builds/downloads the plugin jars that are NOT pulled from Modrinth by compose,
# using only Docker on the host (JDK 25 builder image, see scripts/plugins/).
#
#   CoreProtect CE 25.0      -> plugins-built/minecraft/  (source build, Paper 26.3)
#   mcMMO 2.3.003-SNAPSHOT   -> plugins-built/minecraft/  (source build, Paper 26.3)
#   EssentialsX(+Spawn) dev  -> plugins-built/minecraft/  (sha256-verified)
#   Floodgate Spigot         -> plugins-built/minecraft/  (sha256-verified)
#   LibreLogin Next          -> plugins-built/minecraft/  (sha256-verified)
#   GrimEscalation (ours)    -> plugins-built/minecraft/  (plugins-src/grim-escalation, Gradle, unit-tested)
#   trapaholics-spawn (ours) -> plugins-built/minecraft/  (plugins-src/trapaholics-spawn, Gradle, unit-tested)
#   trapaholics-predator (ours) -> plugins-built/minecraft/ (plugins-src/trapaholics-predator, Gradle, unit-tested)
#   trapaholics-rave (ours)  -> plugins-built/minecraft/  (plugins-src/trapaholics-rave, Gradle, unit-tested)
#   Geyser Standalone        -> plugins-built/geyser/     (sha256-verified)
#
# Pins live in scripts/plugins/versions.env. Output dirs are gitignored.
# minecraft jars are mounted read-only at /plugins; the itzg image copies them
# into /data/plugins on start. The Geyser jar is mounted into the geyser container.
#
# Usage: scripts/build-plugins.sh            # build everything (re-runnable)
#        scripts/build-plugins.sh --clean    # also wipe source checkouts + caches
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source-path=SCRIPTDIR source=plugins/versions.env
. "$ROOT/scripts/plugins/versions.env"

IMAGE="trapaholics-plugin-builder:1"
WORK="${BUILD_WORK_DIR:-$ROOT/.build}"
OUT="$ROOT/plugins-built"

log() { printf '\n==> %s\n' "$*"; }
die() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }

command -v docker >/dev/null || die "docker is required"

if [[ "${1:-}" == "--clean" ]]; then
  log "Removing $WORK"
  rm -rf "$WORK"
fi

mkdir -p "$WORK/src" "$WORK/home" "$WORK/cache/m2" "$WORK/cache/gradle" \
         "$OUT/minecraft" "$OUT/geyser"

log "Building builder image $IMAGE"
docker build -q -t "$IMAGE" "$ROOT/scripts/plugins" >/dev/null

# Run a command inside the builder as the invoking user, with /work = .build/.
# Bypass the maven image entrypoint: it defaults MAVEN_CONFIG to /root/.m2 and
# fails (noisily) under --user. We already point the local repo at /work/cache/m2.
in_builder() {
  docker run --rm \
    --user "$(id -u):$(id -g)" \
    --entrypoint "" \
    -e HOME=/work/home \
    -e GRADLE_USER_HOME=/work/cache/gradle \
    -e MAVEN_OPTS="-Dmaven.repo.local=/work/cache/m2" \
    -v "$WORK:/work" -w /work \
    "$IMAGE" "$@"
}

# checkout <dir> <repo> <ref> <commit>
# Fetches exactly <commit>, checks it out clean, and verifies it. When <ref> is
# a tag, also verifies the remote tag still points at <commit>.
checkout() {
  local dir="$1" repo="$2" ref="$3" commit="$4"
  log "Checking out $dir @ $ref ($commit)"
  # shellcheck disable=SC2016  # expanded inside the container
  in_builder bash -euo pipefail -c '
    dir="$1"; repo="$2"; ref="$3"; commit="$4"
    if [ ! -d "src/$dir/.git" ]; then
      git init -q "src/$dir"
      git -C "src/$dir" remote add origin "$repo"
    fi
    cd "src/$dir"
    git remote set-url origin "$repo"
    tag_sha="$(git ls-remote origin "refs/tags/$ref^{}" "refs/tags/$ref" | head -n1 | cut -f1)"
    if [ -n "$tag_sha" ] && [ "$tag_sha" != "$commit" ]; then
      echo "Tag $ref points at $tag_sha, expected $commit" >&2; exit 1
    fi
    git fetch -q --depth 1 origin "$commit"
    git -c advice.detachedHead=false checkout -q --force FETCH_HEAD
    git clean -q -fdx
    head="$(git rev-parse HEAD)"
    [ "$head" = "$commit" ] || { echo "HEAD $head != $commit" >&2; exit 1; }
  ' _ "$dir" "$repo" "$ref" "$commit"
}

# fetch_verified <url> <sha256> <dest-in-.build>
fetch_verified() {
  local url="$1" sha="$2" dest="$3"
  log "Downloading $(basename "$dest")"
  # shellcheck disable=SC2016  # expanded inside the container
  in_builder bash -euo pipefail -c '
    curl -fsSL --retry 3 -o "$3.tmp" "$1"
    echo "$2  $3.tmp" | sha256sum -c --quiet -
    mv "$3.tmp" "$3"
  ' _ "$url" "$sha" "$dest"
}

# --- CoreProtect ------------------------------------------------------------
checkout coreprotect "$COREPROTECT_REPO" "$COREPROTECT_REF" "$COREPROTECT_COMMIT"
log "Building CoreProtect @ $COREPROTECT_COMMIT"
# Master CE builds leave project.branch empty; CoreProtect refuses to enable
# until it is set. "-Dproject.branch=development" writes branch: development
# into plugin.yml (EDITION_BRANCH=-development), which VersionCheckService accepts.
in_builder bash -euo pipefail -c '
  cd src/coreprotect
  mvn -B -q -DskipTests -Dproject.branch=development package
'
cp_jar="$(find "$WORK/src/coreprotect/target" -maxdepth 1 -name 'CoreProtect-*.jar' \
          ! -name '*-shaded.jar' ! -name 'original-*' | head -n1)"
[[ -n "$cp_jar" && -f "$cp_jar" ]] || die "CoreProtect jar not found in target/"

# --- mcMMO -----------------------------------------------------------------
checkout mcmmo "$MCMMO_REPO" "$MCMMO_REF" "$MCMMO_COMMIT"
log "Building mcMMO @ $MCMMO_COMMIT"
in_builder bash -euo pipefail -c '
  cd src/mcmmo
  mvn -B -q -DskipTests package
'
mcmmo_jar="$(find "$WORK/src/mcmmo/target" -maxdepth 1 -name 'mcMMO*.jar' \
          ! -name 'original-*' ! -name '*-sources.jar' ! -name '*-javadoc.jar' | head -n1)"
[[ -n "$mcmmo_jar" && -f "$mcmmo_jar" ]] || die "mcMMO jar not found in target/"

# --- EssentialsX ------------------------------------------------------------
enc_ver="${ESSENTIALSX_VERSION//+/%2B}"
fetch_verified "$ESSENTIALSX_BUILD_URL/EssentialsX-${enc_ver}.jar" \
  "$ESSENTIALSX_SHA256" "EssentialsX.jar"
fetch_verified "$ESSENTIALSX_BUILD_URL/EssentialsXSpawn-${enc_ver}.jar" \
  "$ESSENTIALSXSPAWN_SHA256" "EssentialsXSpawn.jar"

# --- GrimEscalation ---------------------------------------------------------
log "Building GrimEscalation (plugins-src/grim-escalation)"
rm -rf "$WORK/src/grim-escalation"
mkdir -p "$WORK/src/grim-escalation"
tar -C "$ROOT/plugins-src/grim-escalation" --exclude=.gradle --exclude=.gradle-home --exclude=build -cf - . \
  | tar -C "$WORK/src/grim-escalation" -xf -
in_builder bash -euo pipefail -c '
  cd src/grim-escalation
  ./gradlew --no-daemon --console=plain build
'
ge_jar="$(find "$WORK/src/grim-escalation/build/libs" -maxdepth 1 -name 'GrimEscalation-*.jar' | head -n1)"
[[ -n "$ge_jar" && -f "$ge_jar" ]] || die "GrimEscalation jar not found in build/libs"

# --- trapaholics-spawn ------------------------------------------------------
log "Building trapaholics-spawn (plugins-src/trapaholics-spawn)"
rm -rf "$WORK/src/trapaholics-spawn"
mkdir -p "$WORK/src/trapaholics-spawn"
tar -C "$ROOT/plugins-src/trapaholics-spawn" --exclude=.gradle --exclude=.gradle-home --exclude=build -cf - . \
  | tar -C "$WORK/src/trapaholics-spawn" -xf -
in_builder bash -euo pipefail -c '
  cd src/trapaholics-spawn
  ./gradlew --no-daemon --console=plain build
'
ts_jar="$(find "$WORK/src/trapaholics-spawn/build/libs" -maxdepth 1 -name 'trapaholics-spawn-*.jar' | head -n1)"
[[ -n "$ts_jar" && -f "$ts_jar" ]] || die "trapaholics-spawn jar not found in build/libs"

# --- trapaholics-predator ---------------------------------------------------
log "Building trapaholics-predator (plugins-src/trapaholics-predator)"
rm -rf "$WORK/src/trapaholics-predator"
mkdir -p "$WORK/src/trapaholics-predator"
tar -C "$ROOT/plugins-src/trapaholics-predator" --exclude=.gradle --exclude=.gradle-home --exclude=build -cf - . \
  | tar -C "$WORK/src/trapaholics-predator" -xf -
in_builder bash -euo pipefail -c '
  cd src/trapaholics-predator
  ./gradlew --no-daemon --console=plain build
'
tp_jar="$(find "$WORK/src/trapaholics-predator/build/libs" -maxdepth 1 -name 'trapaholics-predator-*.jar' | head -n1)"
[[ -n "$tp_jar" && -f "$tp_jar" ]] || die "trapaholics-predator jar not found in build/libs"

# --- trapaholics-rave --------------------------------------------------------
log "Building trapaholics-rave (plugins-src/trapaholics-rave)"
rm -rf "$WORK/src/trapaholics-rave" "$WORK/config/minecraft/plugins/trapaholics-rave"
mkdir -p "$WORK/src/trapaholics-rave" "$WORK/config/minecraft/plugins/trapaholics-rave"
cp "$ROOT/config/minecraft/plugins/trapaholics-rave/stage.schem" \
   "$ROOT/config/minecraft/plugins/trapaholics-rave/fixtures.yml" \
   "$WORK/config/minecraft/plugins/trapaholics-rave/"
tar -C "$ROOT/plugins-src/trapaholics-rave" --exclude=.gradle --exclude=.gradle-home --exclude=build -cf - . \
  | tar -C "$WORK/src/trapaholics-rave" -xf -
in_builder bash -euo pipefail -c '
  cd src/trapaholics-rave
  ./gradlew --no-daemon --console=plain build
'
tr_jar="$(find "$WORK/src/trapaholics-rave/build/libs" -maxdepth 1 -name 'trapaholics-rave-*.jar' | head -n1)"
[[ -n "$tr_jar" && -f "$tr_jar" ]] || die "trapaholics-rave jar not found in build/libs"

# --- Floodgate, LibreLogin Next, Geyser -------------------------------------
fetch_verified "$FLOODGATE_URL" "$FLOODGATE_SHA256" "floodgate-spigot.jar"
fetch_verified "$LIBRELOGIN_URL" "$LIBRELOGIN_SHA256" "LibreLoginNext.jar"
fetch_verified "$GEYSER_URL" "$GEYSER_SHA256" "Geyser-Standalone.jar"

# --- Install into output dirs ----------------------------------------------
log "Installing jars into $OUT"
rm -f "$OUT"/minecraft/*.jar "$OUT"/geyser/*.jar
cp "$WORK/EssentialsX.jar"      "$OUT/minecraft/EssentialsX-${ESSENTIALSX_VERSION}.jar"
cp "$WORK/EssentialsXSpawn.jar" "$OUT/minecraft/EssentialsXSpawn-${ESSENTIALSX_VERSION}.jar"
cp "$cp_jar"                    "$OUT/minecraft/$(basename "$cp_jar")"
cp "$mcmmo_jar"                 "$OUT/minecraft/$(basename "$mcmmo_jar")"
cp "$ge_jar"                    "$OUT/minecraft/$(basename "$ge_jar")"
cp "$ts_jar"                    "$OUT/minecraft/$(basename "$ts_jar")"
cp "$tp_jar"                    "$OUT/minecraft/$(basename "$tp_jar")"
cp "$tr_jar"                    "$OUT/minecraft/$(basename "$tr_jar")"
cp "$WORK/floodgate-spigot.jar" "$OUT/minecraft/floodgate-spigot-${FLOODGATE_VERSION}.jar"
cp "$WORK/LibreLoginNext.jar"   "$OUT/minecraft/LibreLoginNext-${LIBRELOGIN_VERSION}.jar"
cp "$WORK/Geyser-Standalone.jar" "$OUT/geyser/Geyser-Standalone.jar"

(
  cd "$OUT"
  {
    echo "# Generated by scripts/build-plugins.sh on $(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "# trapaholics-spawn $(basename "$ts_jar")"
    echo "# trapaholics-predator $(basename "$tp_jar")"
    echo "# trapaholics-rave $(basename "$tr_jar")"
    echo "# CoreProtect $COREPROTECT_REF @ $COREPROTECT_COMMIT"
    echo "# mcMMO $MCMMO_REF @ $MCMMO_COMMIT"
    echo "# EssentialsX $ESSENTIALSX_VERSION"
    echo "# Floodgate $FLOODGATE_VERSION"
    echo "# LibreLogin Next $LIBRELOGIN_VERSION"
    echo "# Geyser Standalone $GEYSER_VERSION"
    if command -v sha256sum >/dev/null 2>&1; then
      find minecraft geyser -name '*.jar' -type f -print0 | sort -z | xargs -0 sha256sum
    else
      find minecraft geyser -name '*.jar' -type f -print0 | sort -z | xargs -0 shasum -a 256
    fi
  } > MANIFEST.txt
)
cat "$OUT/MANIFEST.txt"
log "Done."
