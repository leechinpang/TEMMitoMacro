#!/usr/bin/env bash
# Hold the PDL and the Scala version together without a micrograph: synthetic frames from
# pdl/t/lib, then the lamellar screen on points and the mitochondria measurement on contours
# and on points, each through its own compare script. About 30 s. Needs what those scripts need.
#   scripts/compare-pdl-scala-synthetic.sh            JAR=... as for the other two
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PERL="${PERL:-perl}"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
"$PERL" "$ROOT/pdl/t/lib/write_frames.pl" "$WORK"
common=(--images "$WORK/frames" --cellmasks "$WORK/frames" --bar 0)
"$ROOT/scripts/compare-pdl-scala-lamellar.sh" "${common[@]}" --candidates "$WORK/points.csv"
"$ROOT/scripts/compare-pdl-scala-mito.sh" "${common[@]}" --contours "$WORK/contours.csv"
"$ROOT/scripts/compare-pdl-scala-mito.sh" "${common[@]}" --candidates "$WORK/points.csv"
