#!/usr/bin/env bash
# Run the PDL and the Scala Golgi measurement on the same traces and compare every stack and cisterna.
# Fails when a row is missing, a class differs, or a value is further apart than the last
# printed digits. Arguments go to both programs, for example:
#   scripts/compare-pdl-scala-mito.sh --images DIR --traces CSV --cellmasks DIR --only h012
# Needs a perl with PDL (PERL=...), a JDK, mlr, Fiji's jars (FIJI_JARS=...) and a built plugin
# (JAR=..., a jar or a class folder, default dist/TEMMitoMacro-scala.jar).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PERL="${PERL:-perl}"
FIJI_JARS="${FIJI_JARS:-/Applications/Fiji/jars}"
JAR="${JAR:-$ROOT/dist/TEMMitoMacro-scala.jar}"
PROFILE="${PROFILE:-$ROOT/profiles/golgi-20000x.profile}"
[[ $# -gt 0 ]] || { sed -n '2,8p' "$0"; exit 2; }
[[ -e "$JAR" ]] || { echo "no $JAR: run scripts/build-scala.sh" >&2; exit 2; }

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
"$PERL" "$ROOT/pdl/bin/measure-golgi.pl" "$@" --profile "$PROFILE" --out "$WORK/pdl.csv" --each "$WORK/pdl-each.csv" &
pdl=$!
java -Djava.awt.headless=true -cp "$JAR:$FIJI_JARS/*" temmitomacro.Main golgi "$@" --profile "$PROFILE" --out "$WORK/scala.csv" --each "$WORK/scala-each.csv"
wait "$pdl"

status=0
for t in "" "-each"; do
  keys=file,condition,stack; [[ -z "$t" ]] || keys=$keys,line
  for v in pdl scala; do
    mlr --icsv --ojsonl reshape -r '^(x|y|cisternae|qualified|stacked|.*_um2?|.*_nm|lumen_found|contrast|align|straight|edge|qualifies|class)$' -o key,value "$WORK/$v$t.csv" > "$WORK/$v.jsonl"
  done
  if [[ ! -s "$WORK/pdl.jsonl" && ! -s "$WORK/scala.jsonl" && -n "$t" ]]; then continue; fi
  mlr --ijsonl --ojson join -j $keys,key --lp pdl_ --rp scala_ --np --ul --ur -f "$WORK/pdl.jsonl" "$WORK/scala.jsonl" > "$WORK/unpaired.json"
  mlr --ijsonl --ojson join -j $keys,key --lp pdl_ --rp scala_ -f "$WORK/pdl.jsonl" then put -q '
    begin { @values = 0; @bad = 0 }
    @values += 1;
    var bad = false;
    if ($key == "class") { bad = $pdl_value != $scala_value } else { bad = abs(float($pdl_value) - float($scala_value)) > 0.00002 }
    if (bad) { @bad += 1; tee > stderr, $* }
    end { emit (@values, @bad) }' "$WORK/scala.jsonl" > "$WORK/paired.json"
  values=$(jq '.[0].values // 0' "$WORK/paired.json")
  bad=$(jq '.[0].bad // 0' "$WORK/paired.json")
  lone=$(jq -s 'add // [] | length' "$WORK/unpaired.json")
  n=$(mlr --icsv --onidx count "$WORK/pdl$t.csv")
  what=stacks; [[ -z "$t" ]] || what=cisternae
  echo "$n $what, $values values compared, $bad differ, $lone in one output only"
  [[ "$values" -gt 0 && "$bad" -eq 0 && "$lone" -eq 0 ]] || status=1
done
exit $status
