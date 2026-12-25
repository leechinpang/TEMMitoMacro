#!/usr/bin/env bash
# Compile and run the Scala unit and integration tests.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"

export PATH="${HOME}/.local/share/coursier/bin:${PATH}"
if ! command -v scala-cli >/dev/null 2>&1; then
  echo "scala-cli is required to run the Scala tests." >&2
  exit 1
fi

# ROI Manager cannot start in true headless mode.
if [[ -z "${DISPLAY:-}" ]] && command -v xvfb-run >/dev/null 2>&1; then
  xvfb-run -a scala-cli test "$ROOT/scala/src" "$ROOT/scala/test"
else
  scala-cli test "$ROOT/scala/src" "$ROOT/scala/test"
fi
