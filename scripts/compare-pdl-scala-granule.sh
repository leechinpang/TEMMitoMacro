#!/usr/bin/env bash
# Run the PDL and the Scala insulin granule screen on the same candidates and compare every row.
# Fails when a row is missing, a class differs, or a feature is further apart than the last
# printed digits. Arguments go to both programs, for example:
#   scripts/compare-pdl-scala-granule.sh --images DIR --candidates CSV --cellmasks DIR --only DMSO-29
# Needs a perl with PDL (PERL=...), a JDK, mlr, Fiji's jars (FIJI_JARS=...) and a built plugin
# (JAR=..., a jar or a class folder, default dist/TEMMitoMacro-scala.jar).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PERL="${PERL:-perl}"
FIJI_JARS="${FIJI_JARS:-/Applications/Fiji/jars}"
JAR="${JAR:-$ROOT/dist/TEMMitoMacro-scala.jar}"
PROFILE="${PROFILE:-$ROOT/profiles/granule-4000x.profile}"
[[ $# -gt 0 ]] || { sed -n '2,8p' "$0"; exit 2; }
[[ -e "$JAR" ]] || { echo "no $JAR: run scripts/build-scala.sh" >&2; exit 2; }

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
"$PERL" "$ROOT/pdl/bin/classify-granule.pl" "$@" --profile "$PROFILE" --out "$WORK/pdl.csv" &
pdl=$!
java -Djava.awt.headless=true -cp "$JAR:$FIJI_JARS/*" temmitomacro.Main granule "$@" --profile "$PROFILE" --out "$WORK/scala.csv"
wait "$pdl"

mlr --icsv --ojson join -j file,cand_id --lp pdl_ --rp scala_ --np --ul --ur -f "$WORK/pdl.csv" "$WORK/scala.csv" > "$WORK/unpaired.json"
mlr --icsv --ojson join -j file,cand_id --lp pdl_ --rp scala_ -f "$WORK/pdl.csv" then put -q '
  begin { @rows = 0; @bad = 0 }
  @rows += 1;
  bad = $pdl_class != $scala_class;
  for (k in ["edge"]) { if ($["pdl_" . k] != $["scala_" . k]) { bad = true } }
  for (k in ["rim_rays", "rim_diam_nm", "rim_aspect", "rim_rough", "rim_halo", "rim_rise", "rim_halo_nm", "core_dark", "rim_score", "lum_rays", "lum_diam_nm", "lum_aspect", "lum_rough", "lum_weak", "lum_score"]) { if (abs($["pdl_" . k] - $["scala_" . k]) > 0.00002) { bad = true } }
  if (bad) { @bad += 1; tee > stderr, $* }
  end { emit (@rows, @bad) }' "$WORK/scala.csv" > "$WORK/paired.json"
rows=$(jq '.[0].rows // 0' "$WORK/paired.json")
bad=$(jq '.[0].bad // 0' "$WORK/paired.json")
lone=$(jq -s 'add // [] | length' "$WORK/unpaired.json")
echo "$rows rows compared, $bad differ, $lone in one output only"
[[ "$rows" -gt 0 && "$bad" -eq 0 && "$lone" -eq 0 ]]
