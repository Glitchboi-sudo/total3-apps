#!/bin/bash
# Build an app with its own Gradle wrapper and the pinned toolchain.
#   tools/build.sh <app-dir> [gradle args...]      default task: assembleDebug
# Example: tools/build.sh apps/knownfc
set -euo pipefail
. "$(dirname "$0")/lib.sh"
[ $# -ge 1 ] || { echo "usage: $0 <app-dir> [gradle args...]" >&2; exit 2; }
APP="$1"; shift
[ -x "$APP/gradlew" ] || t3_die "$APP has no gradlew. Pass the directory of a Gradle project."
cd "$APP"
if [ $# -eq 0 ]; then set -- assembleDebug; fi
./gradlew "$@"
find . -path '*/build/outputs/apk/*' -name '*.apk' -newer gradlew -print 2>/dev/null | sed 's/^/apk: /' || true
