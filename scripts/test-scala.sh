#!/usr/bin/env bash
# Compile and run the Scala unit and integration tests.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"

if ! command -v scala-cli >/dev/null 2>&1; then
  echo "scala-cli is required to run the Scala tests." >&2
  exit 1
fi

scala-cli test "$ROOT/scala/src" "$ROOT/scala/test"
