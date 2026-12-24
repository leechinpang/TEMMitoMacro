#!/usr/bin/env bash
# Compile and run the Scala unit and integration tests.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
# shellcheck source=scala-env.sh
source "$ROOT/scripts/scala-env.sh"

if ! command -v sbt >/dev/null 2>&1; then
  echo "sbt is required to run the Scala tests." >&2
  exit 1
fi

(cd "$ROOT/scala" && sbt -batch test)
