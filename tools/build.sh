#!/bin/bash
# Build an app with its own Gradle wrapper and the pinned toolchain.
#   tools/build.sh <app-dir> [gradle args...]      default task: assembleDebug
# Example: tools/build.sh apps/knownfc
set -euo pipefail
. "$(dirname "$0")/lib.sh"
[ $# -ge 1 ] || { echo "usage: $0 <app-dir> [gradle args...]" >&2; exit 2; }
APP="$1"; shift
[ -x "$APP/gradlew" ] || t3_die "$APP has no gradlew. Pass the directory of a Gradle project."
# Sign with the stable key when it exists (docs/signing/README.md). The password comes from
# KeePass and is only exported to Gradle, never printed.
T3_KEYSTORE_FILE="${T3_KEYSTORE_FILE:-$HOME/Library/Android/keys/total3-apps.jks}"
if [ -f "$T3_KEYSTORE_FILE" ]; then
  T3_KEYSTORE_PASSWORD="$("${KPI:-$HOME/.local/bin/kpi}" pass "total3-apps firma Android (keystore)" 2>/dev/null || true)"
  [ -n "$T3_KEYSTORE_PASSWORD" ] || t3_die "keystore found but its password could not be read from KeePass (kpi). Check 'kpi get \"total3-apps firma Android (keystore)\"'."
  export T3_KEYSTORE="$T3_KEYSTORE_FILE" T3_KEYSTORE_PASSWORD
  echo "signing: stable key ($T3_KEYSTORE_FILE)"
else
  echo "signing: debug key (no $T3_KEYSTORE_FILE)"
fi
cd "$APP"
# Default task when the caller passed no task name (flags such as -q alone do not count).
HAS_TASK=0
for a in "$@"; do case "$a" in -*) ;; *) HAS_TASK=1 ;; esac; done
[ "$HAS_TASK" = 1 ] || set -- "$@" assembleDebug
./gradlew "$@"
find . -path '*/build/outputs/apk/*' -name '*.apk' -newer gradlew -print 2>/dev/null | sed 's/^/apk: /' || true
