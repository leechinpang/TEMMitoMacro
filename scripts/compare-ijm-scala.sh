#!/usr/bin/env bash
# Run the original EM-MitoMorph processing steps and the Scala port on the same
# synthetic folder and compare particle measurements. Requires Fiji, and sbt or
# a scalac of the version in scala/build.sbt (as scripts/build-scala.sh does).
# ROI Manager needs a display. Linux without DISPLAY uses xvfb-run. macOS Aqua
# has no DISPLAY and no xvfb, so the launcher runs directly.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
# shellcheck source=scala-env.sh
source "$ROOT/scripts/scala-env.sh"
if [[ -z "${FIJI:-}" ]]; then
  if [[ -x /Applications/Fiji/fiji ]]; then
    FIJI=/Applications/Fiji/fiji
  elif [[ -x /home/ubuntu/Fiji/fiji ]]; then
    FIJI=/home/ubuntu/Fiji/fiji
  else
    FIJI=fiji
  fi
fi
WORKDIR="${1:-$(mktemp -d)}"
MACRO_DIR="$WORKDIR/macro"
SCALA_DIR="$WORKDIR/scala"

if [[ -x "$FIJI" ]]; then
  :
elif command -v "$FIJI" >/dev/null 2>&1; then
  FIJI="$(command -v "$FIJI")"
else
  echo "Fiji launcher not found at $FIJI. Set FIJI=/path/to/fiji." >&2
  exit 1
fi
version="$(sed -n 's/^scalaVersion := "\(.*\)"/\1/p' "$ROOT/scala/build.sbt")"
if ! command -v sbt >/dev/null 2>&1; then
  if ! command -v scalac >/dev/null 2>&1 || ! scalac -version 2>&1 | grep -qF "version $version "; then
    echo "Needs sbt, or scalac $version on PATH." >&2
    exit 1
  fi
fi

if [[ ! -f "$ROOT/dist/TEMMitoMacro-scala.jar" ]]; then
  "$ROOT/scripts/build-scala.sh"
fi

mkdir -p "$MACRO_DIR" "$SCALA_DIR" "$WORKDIR/plugins"
if command -v sbt >/dev/null 2>&1; then
  (cd "$ROOT/scala" && sbt -batch --error "Test/runMain temmitomacro.WriteFixtures $MACRO_DIR") >/dev/null
else
  # No sbt: compile the two fixture sources against the built plugin and Fiji's jars.
  jars="$(dirname "$FIJI")/jars"
  mkdir -p "$WORKDIR/fixtures"
  scalac -classpath "$ROOT/dist/TEMMitoMacro-scala.jar:$jars/*" -d "$WORKDIR/fixtures" \
    "$ROOT"/scala/src/test/scala/temmitomacro/SyntheticFixtures.scala "$ROOT"/scala/src/test/scala/temmitomacro/WriteFixtures.scala
  java -cp "$WORKDIR/fixtures:$ROOT/dist/TEMMitoMacro-scala.jar:$jars/*" temmitomacro.WriteFixtures "$MACRO_DIR" >/dev/null
fi
cp -a "$MACRO_DIR/." "$SCALA_DIR/"

# Headless stand-in for the interactive .ijm dialogs. Processing steps are copied
# from EM-MitoMorphMacr-windows.ijm so the comparison is against current macro behaviour.
cat > "$WORKDIR/run-macro-headless.ijm" << EOF
input = "$MACRO_DIR/";
condition = "control";
suffix = ".tif";
File.makeDirectory(input+"Count Masks");
run("Clear Results");
roiManager("reset");
setBatchMode(true);
list = getFileList(input);
for (i = 0; i < list.length; i++) {
  if (File.isDirectory(input + list[i])) continue;
  if (!endsWith(list[i], suffix)) continue;
  image = substring(list[i], 0, lengthOf(list[i]) - lengthOf(suffix));
  roiFile = input+"ROIs"+File.separator+"ROIs-"+image+".zip";
  if (!File.exists(roiFile)) continue;
  open(input+list[i]);
  maskId = getImageID();
  run("Invert");
  run("Subtract Background...", "rolling=60");
  run("Subtract...", "value=100");
  run("Bandpass Filter...", "filter_large=60 filter_small=8 suppress=Vertical tolerance=5 autoscale saturate");
  setAutoThreshold("MaxEntropy dark");
  setOption("BlackBackground", false);
  run("Convert to Mask");
  run("Dilate");
  run("Fill Holes");
  run("Dilate");
  run("Dilate");
  run("Dilate");
  run("Close-");
  run("Erode");
  run("Erode");
  run("Erode");
  run("Erode");
  run("Open");
  rename("Mask");
  roiManager("reset");
  roiManager("open", roiFile);
  run("Set Measurements...", "area perimeter fit shape feret's add redirect=None decimal=5");
  n = roiManager("Count");
  dupIds = newArray(n);
  countIds = newArray(n);
  for (j = 0; j < n; ++j) {
    m = j+1;
    selectImage(maskId);
    roiManager("Select", j);
    roiName = call("ij.plugin.frame.RoiManager.getName", j);
    run("Duplicate...", " ");
    dupIds[j] = getImageID();
    selectImage(dupIds[j]);
    firstRow = nResults;
    run("Analyze Particles...", "size=600-Infinity pixel show=[Count Masks] display exclude");
    countId = getImageID();
    if (countId == dupIds[j]) countIds[j] = 0;
    else countIds[j] = countId;
    for (r = firstRow; r < nResults; r++) {
      setResult("Condition", r, condition);
      setResult("Image", r, image);
      setResult("ROI", r, m);
      setResult("ROIName", r, roiName);
    }
    updateResults();
  }
  saveAs("Results", input+condition+"-Results.csv");
  for (j = 0; j < n; ++j) {
    m = j+1;
    selectImage(dupIds[j]);
    run("Close");
    if (countIds[j] != 0) {
      selectImage(countIds[j]);
      run("3-3-2 RGB");
      saveAs("tiff", input+"Count Masks"+File.separator+image+"-CountMask-"+m);
    }
  }
  roiManager("reset");
  selectImage(maskId);
  close();
}
nParticles = nResults;
if (nParticles > 0) {
  for (i = 0; i < nParticles; i++) {
    a = getResult("Area", i);
    p = getResult("Perim.", i);
    ff = (p*p) / (4 * PI * a);
    setResult("FormFactor", i, ff);
  }
  updateResults();
}
saveAs("Results", input+condition+"-Results with FF.csv");
eval("script", "System.exit(0);");
EOF

run_fiji() {
  if [[ -n "${DISPLAY:-}" ]]; then
    "$@"
  elif command -v xvfb-run >/dev/null 2>&1; then
    xvfb-run -a "$@"
  else
    "$@"
  fi
}

run_fiji "$FIJI" --allow-multiple -macro "$WORKDIR/run-macro-headless.ijm"

cp "$ROOT/dist/TEMMitoMacro-scala.jar" "$WORKDIR/plugins/"
run_fiji "$FIJI" --allow-multiple --plugins "$WORKDIR/plugins" \
  --main-class temmitomacro.Main -- \
  mito --input "$SCALA_DIR" --condition control --suffix .tif

python3 - "$MACRO_DIR/control-Results with FF.csv" "$SCALA_DIR/control-Results with FF.csv" << 'PY'
import csv, sys

def load(path):
    with open(path, newline="") as fh:
        return list(csv.DictReader(fh))

macro_rows = load(sys.argv[1])
scala_rows = load(sys.argv[2])
if len(macro_rows) != len(scala_rows):
    raise SystemExit(f"particle count differs: macro={len(macro_rows)} scala={len(scala_rows)}")

keys = ["Area", "Perim.", "FormFactor", "Major", "Minor", "Condition", "Image", "ROI", "ROIName"]
tol = 1e-4
for i, (a, b) in enumerate(zip(macro_rows, scala_rows)):
    for key in keys:
        if key not in a or key not in b:
            raise SystemExit(f"missing column {key}")
        try:
            if abs(float(a[key]) - float(b[key])) > tol:
                raise SystemExit(f"row {i} {key} differs: macro={a[key]} scala={b[key]}")
        except ValueError:
            if a[key] != b[key]:
                raise SystemExit(f"row {i} {key} differs: macro={a[key]} scala={b[key]}")
print(f"Matched {len(macro_rows)} particles within {tol}")
PY
