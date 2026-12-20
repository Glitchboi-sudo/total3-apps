# Shared helpers for tools/*.sh. Source it; do not run it.
T3_TOOLS="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck disable=SC1091
. "$T3_TOOLS/env.sh" || exit 1

t3_die() { echo "$(basename "$0"): ERROR: $*" >&2; exit 1; }

# t3_adb SERIAL ARGS...: adb bound to one device.
t3_adb() {
  local serial="$1"; shift
  adb -s "$serial" "$@"
}

# t3_require_device SERIAL: abort unless that exact serial is attached and authorized.
# The serial is always explicit because other devices on this host belong to other agents.
t3_require_device() {
  local serial="$1" state
  [ -n "$serial" ] || t3_die "no serial given. List devices with 'adb devices -l' and pass -s <serial>."
  state="$(adb devices | awk -v s="$serial" '$1 == s {print $2}')"
  case "$state" in
    device) ;;
    "") t3_die "device $serial is not attached. Check the cable and 'adb devices -l'." ;;
    unauthorized) t3_die "device $serial has not authorized this host. Accept the prompt on its screen." ;;
    *) t3_die "device $serial is in state '$state'; it must be 'device'." ;;
  esac
  echo "device $serial: $(adb -s "$serial" shell getprop ro.product.vendor.manufacturer) $(adb -s "$serial" shell getprop ro.product.vendor.model), Android $(adb -s "$serial" shell getprop ro.build.version.release)"
}

# t3_foreground SERIAL: print the package of the resumed activity (who is using the screen).
t3_foreground() {
  adb -s "$1" shell dumpsys activity activities | sed -n 's/.*topResumedActivity=ActivityRecord{[^ ]* [^ ]* \([^/]*\)\/.*/\1/p' | head -1
}
