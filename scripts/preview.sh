#!/bin/sh
set -eu
preview_root="$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)"
preview_rider_home="${RIDER_HOME:-/Applications/Rider.app/Contents}"
if [ ! -d "$preview_rider_home" ]; then
  echo "Set RIDER_HOME to your Rider installation directory." >&2
  exit 1
fi
if [ -z "${JAVA_HOME:-}" ] && [ -x "$preview_rider_home/jbr/Contents/Home/bin/java" ]; then
  JAVA_HOME="$preview_rider_home/jbr/Contents/Home"
  export JAVA_HOME
fi
exec "$preview_root/gradlew" -p "$preview_root" runIde -Pdemo=true "-PlocalPlatform=$preview_rider_home" --no-daemon --console=plain
