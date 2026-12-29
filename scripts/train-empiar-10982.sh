#!/usr/bin/env bash
# Fit an optional mask profile on EMPIAR-10982's 100 TEM images.
# Pancreas rows are held out. The macro defaults are not changed.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
# shellcheck source=scala-env.sh
source "$ROOT/scripts/scala-env.sh"
DATA="$ROOT/data/empiar-10982"
OUT="$ROOT/scala/trained"

if [[ ! -d "$DATA/tem_benchmark/images" ]]; then
  "$ROOT/scripts/fetch-empiar-10982.sh"
fi
if ! command -v sbt >/dev/null 2>&1; then
  echo "sbt is required." >&2
  exit 1
fi

mkdir -p "$OUT"
(cd "$ROOT/scala" && sbt -batch "runMain temmitomacro.EmpiarTrain $DATA $OUT")
