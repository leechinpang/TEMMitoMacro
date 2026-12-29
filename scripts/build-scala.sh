#!/usr/bin/env bash
# Package the Scala Fiji plugin with sbt. sbt-imagej supplies ijRun for a sandbox ImageJ.
# Without sbt, compile with a scalac of the version in scala/build.sbt against Fiji's ij.jar
# (FIJI_JARS=..., default /Applications/Fiji/jars). Same sources and compiler version.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
# shellcheck source=scala-env.sh
source "$ROOT/scripts/scala-env.sh"
OUT_DIR="$ROOT/dist"
OUT_JAR="$OUT_DIR/TEMMitoMacro-scala.jar"

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
if command -v sbt >/dev/null 2>&1; then
  jar_path="$(
    cd "$ROOT/scala" && sbt -batch "show packageBin" | sed -n 's/^\[info\] \(.*\.jar\)$/\1/p' | tail -n 1
  )"
  if [[ -z "$jar_path" || ! -f "$jar_path" ]]; then
    echo "sbt did not report a plugin JAR." >&2
    exit 1
  fi
else
  version="$(sed -n 's/^scalaVersion := "\(.*\)"/\1/p' "$ROOT/scala/build.sbt")"
  if ! command -v scalac >/dev/null 2>&1 || ! scalac -version 2>&1 | grep -qF "version $version "; then
    echo "Needs sbt (https://www.scala-sbt.org/), or scalac $version on PATH." >&2
    exit 1
  fi
  ij=("${FIJI_JARS:-/Applications/Fiji/jars}"/ij-[0-9]*.jar)
  [[ -f "${ij[0]}" ]] || { echo "no ij-*.jar: set FIJI_JARS to Fiji's jars folder" >&2; exit 1; }
  echo "No sbt: compiling with scalac $version against ${ij[0]}"
  mkdir "$WORK/classes"
  scalac -unchecked -deprecation -feature -classpath "${ij[0]}" -d "$WORK/classes" "$ROOT"/scala/src/main/scala/temmitomacro/*.scala
  cp -R "$ROOT/scala/src/main/resources/." "$WORK/classes/"
  jar_path="$WORK/plugin.jar"
  jar --create --file "$jar_path" -C "$WORK/classes" .
fi
mkdir -p "$OUT_DIR"
cp "$jar_path" "$OUT_JAR"

echo "Wrote $OUT_JAR"
echo "Copy it into Fiji/plugins and restart Fiji."
echo "Or, from scala/, run: sbt ijRun"
echo "Headless batch:"
echo "  $ROOT/scripts/run-scala-headless.sh DIR CONDITION .tif"
