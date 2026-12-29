#!/usr/bin/env bash
# Run the Scala EM-MitoMorph plugin. ROI Manager needs a display, so this wraps
# Fiji in xvfb when no DISPLAY is available.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
if [[ -z "${FIJI:-}" ]]; then
  if [[ -x /Applications/Fiji/fiji ]]; then
    FIJI=/Applications/Fiji/fiji
  elif [[ -x /home/ubuntu/Fiji/fiji ]]; then
    FIJI=/home/ubuntu/Fiji/fiji
  else
    FIJI=fiji
  fi
fi
INPUT="${1:-}"
CONDITION="${2:-}"
SUFFIX="${3:-.tif}"
PROFILE="${4:-}"

if [[ -z "$INPUT" || -z "$CONDITION" ]]; then
  echo "Usage: $0 INPUT_DIR CONDITION [SUFFIX] [PROFILE]" >&2
  exit 1
fi
if [[ -x "$FIJI" ]]; then
  :
elif command -v "$FIJI" >/dev/null 2>&1; then
  FIJI="$(command -v "$FIJI")"
elif [[ -x /home/ubuntu/Fiji/fiji ]]; then
  FIJI="/home/ubuntu/Fiji/fiji"
else
  echo "Fiji launcher not found. Set FIJI=/path/to/fiji." >&2
  exit 1
fi
if [[ ! -f "$ROOT/dist/TEMMitoMacro-scala.jar" ]]; then
  "$ROOT/scripts/build-scala.sh"
fi

PLUGIN_DIR="$(mktemp -d)"
trap 'rm -rf "$PLUGIN_DIR"' EXIT
cp "$ROOT/dist/TEMMitoMacro-scala.jar" "$PLUGIN_DIR/"

profile_arg=()
if [[ -n "$PROFILE" ]]; then
  profile_arg=(--profile "$PROFILE")
fi

run_fiji() {
  "$FIJI" --allow-multiple --plugins "$PLUGIN_DIR" \
    --main-class temmitomacro.Main -- \
    mito --input "$INPUT" --condition "$CONDITION" --suffix "$SUFFIX" "${profile_arg[@]}"
}

if [[ -z "${DISPLAY:-}" ]] && command -v xvfb-run >/dev/null 2>&1; then
  xvfb-run -a "$FIJI" --allow-multiple --plugins "$PLUGIN_DIR" \
    --main-class temmitomacro.Main -- \
    mito --input "$INPUT" --condition "$CONDITION" --suffix "$SUFFIX" "${profile_arg[@]}"
else
  run_fiji
fi
