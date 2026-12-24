#!/usr/bin/env bash
# Download the 100-image TEM half of EMPIAR-10982. The volume-EM stacks are not used.
# Images stay under data/ and are not committed.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DEST="$ROOT/data/empiar-10982"
BASE="http://ftp.ebi.ac.uk/empiar/world_availability/10982/data"
mkdir -p "$DEST/tem_benchmark/images" "$DEST/tem_benchmark/masks"

curl -fsSL --retry 4 -o "$DEST/tem_benchmark_metadata.csv" "$BASE/tem_benchmark_metadata.csv"
curl -fsSL --retry 4 -o /tmp/empiar-10982-images.html "$BASE/tem_benchmark/images/"
curl -fsSL --retry 4 -o /tmp/empiar-10982-masks.html "$BASE/tem_benchmark/masks/"

fetch_list() {
  local kind="$1"
  local html="$2"
  local dir="$DEST/tem_benchmark/$kind"
  local urlbase="$BASE/tem_benchmark/$kind"
  perl -ne 'while (m/href="([^"]+\.tiff?)"/gi) { print "$1\n" }' "$html" |
    xargs -P 6 -n 1 -I{} bash -c '
      dest="$1/{}"
      url="$2/{}"
      if [[ -s "$dest" ]]; then exit 0; fi
      curl -fsSL --retry 4 --retry-delay 2 -o "$dest.part" "$url" && mv "$dest.part" "$dest"
    ' _ "$dir" "$urlbase"
}

fetch_list images /tmp/empiar-10982-images.html
fetch_list masks /tmp/empiar-10982-masks.html
echo "EMPIAR-10982 TEM benchmark is in $DEST"
