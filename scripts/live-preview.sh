#!/bin/sh
set -eu
preview_root="$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)"
preview_rider_home="${RIDER_HOME:-/Applications/Rider.app/Contents}"
if [ ! -d "$preview_rider_home" ]; then
  echo "Set RIDER_HOME to your Rider installation directory." >&2
  exit 1
fi
if [ -z "${JAVA_HOME:-}" ]; then
  # Prefer the matching IDE's bundled JDK; support macOS and Linux layouts.
  for preview_jdk in "$preview_rider_home/jbr/Contents/Home" "$preview_rider_home/jbr"; do
    if [ -x "$preview_jdk/bin/javac" ]; then
      JAVA_HOME="$preview_jdk"
      break
    fi
  done
  if [ -z "${JAVA_HOME:-}" ] && [ -x /usr/libexec/java_home ]; then
    JAVA_HOME="$(/usr/libexec/java_home -F -v 21+ 2>/dev/null || true)"
  fi
fi
if [ -z "${JAVA_HOME:-}" ] || [ ! -x "$JAVA_HOME/bin/java" ] || [ ! -x "$JAVA_HOME/bin/javac" ]; then
  echo "Install JDK 21 or newer and set JAVA_HOME to its installation directory, then retry." >&2
  exit 1
fi
preview_java_version="$("$JAVA_HOME/bin/javac" -version 2>&1)"
case "$preview_java_version" in
  "javac 1."*|"javac "[0-9]|"javac "[0-9][.-]*|"javac "1[0-9]|"javac "1[0-9][.-]*|"javac 20"|"javac 20"[.-]*)
    echo "ProStacked requires JDK 21 or newer; JAVA_HOME provides $preview_java_version. Set JAVA_HOME to JDK 21+ or unset it to use the IDE's bundled JDK." >&2; exit 1 ;;
  *) ;;
esac
export JAVA_HOME
echo "Building preview with JDK: $JAVA_HOME"
live_root="${1:-$preview_root/../prostacked-live-demo}"
if [ "$#" -gt 0 ]; then shift; fi
if ! git -C "$live_root" rev-parse --git-dir >/dev/null 2>&1; then
  echo "Pass an existing Git project directory: ./scripts/live-preview.sh /path/to/project" >&2
  exit 1
fi
exec "$preview_root/gradlew" -p "$preview_root" runIde -Pdemo=false "-PliveRoot=$live_root" "-PlocalPlatform=$preview_rider_home" --no-daemon --console=plain "$@"
