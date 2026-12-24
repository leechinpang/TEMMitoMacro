#!/usr/bin/env bash
# JDK for this sbt build. Scala 2.13.18 runs on 17, 21, and 25.
# Fiji's bundled JDK is used when the default java is older than that.

scala_env_java_major() {
  "$1" -version 2>&1 | sed -n 's/.* version "\([0-9][0-9]*\).*/\1/p' | head -n 1
}

scala_env_ok() {
  [[ "$1" == "17" || "$1" == "21" || "$1" == "25" ]]
}

scala_env_use_home() {
  export JAVA_HOME="$1"
  export PATH="${JAVA_HOME}/bin:${PATH}"
}

if [[ -n "${JAVA_HOME:-}" && -x "${JAVA_HOME}/bin/java" ]] && scala_env_ok "$(scala_env_java_major "${JAVA_HOME}/bin/java")"; then
  scala_env_use_home "$JAVA_HOME"
elif command -v java >/dev/null 2>&1 && scala_env_ok "$(scala_env_java_major java)"; then
  :
else
  found=""
  for root in /Applications/Fiji/java "${HOME}/Fiji/java" /home/ubuntu/Fiji/java; do
    if [[ -d "$root" ]]; then
      found="$(find "$root" -maxdepth 6 -type f -name java 2>/dev/null | head -n 1 || true)"
      if [[ -n "$found" ]]; then
        break
      fi
    fi
  done
  if [[ -z "$found" ]]; then
    echo "This Scala build needs JDK 17, 21, or 25. Set JAVA_HOME, or install Fiji." >&2
    exit 1
  fi
  scala_env_use_home "$(cd "$(dirname "$found")/.." && pwd)"
  major="$(scala_env_java_major "${JAVA_HOME}/bin/java")"
  if ! scala_env_ok "$major"; then
    echo "Found ${JAVA_HOME} (JDK ${major}). This Scala build needs JDK 17, 21, or 25." >&2
    exit 1
  fi
fi
