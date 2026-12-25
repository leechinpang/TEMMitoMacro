#!/usr/bin/env bash
# Build the Scala Fiji plugin JAR. Requires scala-cli on PATH.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT_DIR="$ROOT/dist"
OUT_JAR="$OUT_DIR/TEMMitoMacro-scala.jar"
STAGE="$(mktemp -d)"
trap 'rm -rf "$STAGE"' EXIT

mkdir -p "$OUT_DIR"

export PATH="${HOME}/.local/share/coursier/bin:${PATH}"
if ! command -v scala-cli >/dev/null 2>&1; then
  echo "scala-cli is required to build the Scala plugin." >&2
  exit 1
fi

scala-cli --power package "$ROOT/scala/src" \
  --assembly \
  --preamble=false \
  -o "$STAGE/plugin.jar" \
  --force

# ImageJ/Fiji already provides ij.jar. Drop it from the assembly to avoid clashes.
mkdir -p "$STAGE/unpacked"
(
  cd "$STAGE/unpacked"
  jar xf "$STAGE/plugin.jar"
  rm -rf ij images ij.properties IJ_Props.txt module-info.class META-INF/versions
  # Drop ImageJ multi-release leftovers and the assembly manifest.
  rm -f META-INF/MANIFEST.MF
  find META-INF -name '*.SF' -o -name '*.RSA' -o -name '*.DSA' | xargs -r rm -f
  cp "$ROOT/scala/resources/plugins.config" plugins.config
  jar cf "$OUT_JAR" .
)

echo "Wrote $OUT_JAR"
echo "Copy it into Fiji/plugins and restart Fiji, or run:"
echo "  fiji --allow-multiple --plugins $OUT_DIR --main-class temmitomacro.Main -- mito --input DIR --condition NAME"
echo "ROI Manager needs a display; use xvfb-run if the session has no screen."
