#!/usr/bin/env bash
# Run the PDL and the Scala mitochondria measurement on the same bodies and compare every row.
# Fails when a row is missing, a class differs, or a value is further apart than the last
# printed digits. Arguments go to both programs, for example:
#   scripts/compare-pdl-scala-mito.sh --images DIR --contours CSV --cellmasks DIR --only DMSO-32
# Needs a perl with PDL (PERL=...), a JDK, mlr, Fiji's jars (FIJI_JARS=...) and a built plugin
# (JAR=..., a jar or a class folder, default dist/TEMMitoMacro-scala.jar).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PERL="${PERL:-perl}"
FIJI_JARS="${FIJI_JARS:-/Applications/Fiji/jars}"
JAR="${JAR:-$ROOT/dist/TEMMitoMacro-scala.jar}"
PROFILE="${PROFILE:-$ROOT/profiles/mito-4000x.profile}"
[[ $# -gt 0 ]] || { sed -n '2,8p' "$0"; exit 2; }
[[ -e "$JAR" ]] || { echo "no $JAR: run scripts/build-scala.sh" >&2; exit 2; }

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
"$PERL" "$ROOT/pdl/bin/measure-mito.pl" "$@" --profile "$PROFILE" --out "$WORK/pdl.csv" &
pdl=$!
java -Djava.awt.headless=true -cp "$JAR:$FIJI_JARS/*" temmitomacro.Main mito-contours "$@" --profile "$PROFILE" --out "$WORK/scala.csv"
wait "$pdl"

for v in pdl scala; do
  mlr --icsv --ojsonl reshape -r '^(vertices|.*_um2?|aspect|form_factor|edge|u_mean|contrast|rim|speckle|fold_.*|score|class)$' -o key,value "$WORK/$v.csv" > "$WORK/$v.jsonl"
done
mlr --ijsonl --ojson join -j file,body,key --lp pdl_ --rp scala_ --np --ul --ur -f "$WORK/pdl.jsonl" "$WORK/scala.jsonl" > "$WORK/unpaired.json"
mlr --ijsonl --ojson join -j file,body,key --lp pdl_ --rp scala_ -f "$WORK/pdl.jsonl" then put -q '
  begin { @values = 0; @bad = 0 }
  @values += 1;
  var bad = false;
  if ($key == "class") { bad = $pdl_value != $scala_value } else { bad = abs($pdl_value - $scala_value) > 0.00002 }
  if (bad) { @bad += 1; tee > stderr, $* }
  end { emit (@values, @bad) }' "$WORK/scala.jsonl" > "$WORK/paired.json"
values=$(jq '.[0].values // 0' "$WORK/paired.json")
bad=$(jq '.[0].bad // 0' "$WORK/paired.json")
lone=$(jq -s 'add // [] | length' "$WORK/unpaired.json")
bodies=$(mlr --icsv --onidx count "$WORK/pdl.csv")
echo "$bodies bodies, $values values compared, $bad differ, $lone in one output only"
[[ "$values" -gt 0 && "$bad" -eq 0 && "$lone" -eq 0 ]]
