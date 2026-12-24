#!/usr/bin/env bash
# Package the Scala Fiji plugin with sbt. sbt-imagej supplies ijRun for a sandbox ImageJ.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
# shellcheck source=scala-env.sh
source "$ROOT/scripts/scala-env.sh"
OUT_DIR="$ROOT/dist"
OUT_JAR="$OUT_DIR/TEMMitoMacro-scala.jar"

if ! command -v sbt >/dev/null 2>&1; then
  echo "sbt is required. See https://www.scala-sbt.org/ and scala/project/plugins.sbt." >&2
  exit 1
fi

mkdir -p "$OUT_DIR"
jar_path="$(
  cd "$ROOT/scala" && sbt -batch "show packageBin" | sed -n 's/^\[info\] \(.*\.jar\)$/\1/p' | tail -n 1
)"
if [[ -z "$jar_path" || ! -f "$jar_path" ]]; then
  echo "sbt did not report a plugin JAR." >&2
  exit 1
fi
cp "$jar_path" "$OUT_JAR"

echo "Wrote $OUT_JAR"
echo "Copy it into Fiji/plugins and restart Fiji."
echo "Or, from scala/, run: sbt ijRun"
echo "Headless batch:"
echo "  $ROOT/scripts/run-scala-headless.sh DIR CONDITION .tif"
