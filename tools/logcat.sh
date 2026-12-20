#!/bin/bash
# Capture logcat from one device into a file (and the terminal).
#   tools/logcat.sh -s <serial> [-p <package>] [-t <seconds>] [-o <file>] [logcat filters...]
# -p limits output to that package's process (it must be running). -t stops after N seconds
# (default 30; 0 = dump the current buffer and exit). Default output: data/logcat-<time>.txt (git-ignored).
set -euo pipefail
. "$(dirname "$0")/lib.sh"
SERIAL=""; PKG=""; SECS=30; OUT=""
while [ $# -gt 0 ]; do
  case "$1" in
    -s) SERIAL="${2:-}"; shift 2 ;;
    -p) PKG="${2:-}"; shift 2 ;;
    -t) SECS="${2:-}"; shift 2 ;;
    -o) OUT="${2:-}"; shift 2 ;;
    *) break ;;
  esac
done
t3_require_device "$SERIAL" >&2
ARGS=(-v threadtime)
if [ -n "$PKG" ]; then
  PID="$(adb -s "$SERIAL" shell pidof "$PKG" | tr -d '\r' | awk '{print $1}' || true)"
  [ -n "$PID" ] || t3_die "$PKG is not running on $SERIAL. Launch it first (tools/install.sh --launch)."
  ARGS+=(--pid "$PID")
fi
if [ -z "$OUT" ]; then
  mkdir -p "$T3_TOOLS/../data"
  OUT="$T3_TOOLS/../data/logcat-$(date +%Y%m%d-%H%M%S).txt"
fi
if [ "$SECS" = 0 ]; then
  adb -s "$SERIAL" logcat -d "${ARGS[@]}" "$@" | tee "$OUT"
else
  adb -s "$SERIAL" logcat "${ARGS[@]}" "$@" | tee "$OUT" &
  sleep "$SECS"
  kill %1 2>/dev/null || true
  wait 2>/dev/null || true
fi
echo "saved: $OUT" >&2
