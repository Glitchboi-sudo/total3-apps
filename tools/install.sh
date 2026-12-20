#!/bin/bash
# Install an APK on one device and optionally launch it.
#   tools/install.sh -s <serial> [--launch] [--dry-run] <file.apk>
# Never uninstalls anything; a signature clash is reported, not resolved.
set -euo pipefail
. "$(dirname "$0")/lib.sh"
SERIAL=""; LAUNCH=0; DRY=0; APK=""
while [ $# -gt 0 ]; do
  case "$1" in
    -s) SERIAL="${2:-}"; shift 2 ;;
    --launch) LAUNCH=1; shift ;;
    --dry-run) DRY=1; shift ;;
    -*) echo "usage: $0 -s <serial> [--launch] [--dry-run] <file.apk>" >&2; exit 2 ;;
    *) APK="$1"; shift ;;
  esac
done
[ -n "$APK" ] && [ -f "$APK" ] || t3_die "APK not found: '${APK}'. Build it first with tools/build.sh."
t3_require_device "$SERIAL"
AAPT="$(ls -d "$ANDROID_HOME"/build-tools/*/aapt2 | sort -V | tail -1)"
PKG="$("$AAPT" dump packagename "$APK")"
FG="$(t3_foreground "$SERIAL")"
echo "package: $PKG; foreground now: ${FG:-none}"
if [ "$DRY" = 1 ]; then echo "dry run: would install $APK"; exit 0; fi
adb -s "$SERIAL" install -r "$APK" || \
  t3_die "install failed. If it says INSTALL_FAILED_UPDATE_INCOMPATIBLE, the installed $PKG was signed with another key: ask its owner before removing it."
if [ "$LAUNCH" = 1 ]; then
  adb -s "$SERIAL" shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null
  echo "launched $PKG"
fi
