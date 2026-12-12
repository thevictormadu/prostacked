#!/bin/sh
set -eu
preview_root="$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)"
preview_rider_home="${RIDER_HOME:-/Applications/Rider.app/Contents}"
if [ ! -d "$preview_rider_home" ]; then
  echo "Set RIDER_HOME to your Rider installation directory." >&2
  exit 1
fi
if [ -z "${JAVA_HOME:-}" ]; then
  # Build with JDK 21. Rider's bundled runtime can be newer than Kotlin supports.
  if [ -x /usr/libexec/java_home ]; then
    JAVA_HOME="$(/usr/libexec/java_home -F -v 21 2>/dev/null || true)"
  fi
  if [ -z "${JAVA_HOME:-}" ]; then
    echo "Install JDK 21 and set JAVA_HOME to its installation directory, then retry." >&2
    exit 1
  fi
  export JAVA_HOME
fi
if [ ! -x "$JAVA_HOME/bin/java" ] || [ ! -x "$JAVA_HOME/bin/javac" ]; then
  echo "JAVA_HOME must point to an installed JDK (Java 21 recommended): $JAVA_HOME" >&2
  exit 1
fi
echo "Building preview with JDK: $JAVA_HOME"
exec "$preview_root/gradlew" -p "$preview_root" runIde -Pdemo=true "-PlocalPlatform=$preview_rider_home" --no-daemon --console=plain "$@"
