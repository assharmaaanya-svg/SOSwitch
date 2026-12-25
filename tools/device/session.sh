#!/bin/bash
# helper for experiments 007 and 008 (docs/experiments/repeat-protocol-007-008.md).
# it only reads from the phone, apart from "arm", which launches the app with the protocol's
# extras exactly as section 6 prescribes. it never changes a device setting, never installs or
# stops the app, and never overwrites an evidence folder that already has files in it
#
#   session.sh check [folder]       record the conditions the protocol asks for before an arm
#   session.sh arm exp007 to exp013, l1  launch the app armed for that arm, then press Start yourself
#   session.sh verify-arm            show the first rows of the newest transitions file
#   session.sh retrieve <folder>     save exit-info first, then pull and checksum every file

set -euo pipefail
PKG=com.soswitch.app
ADB="${ADB:-$HOME/Library/Android/sdk/platform-tools/adb}"

one_device() {
  local n
  n=$("$ADB" devices | tr -d '\r' | awk 'NR>1 && $2=="device"' | wc -l | tr -d ' ')
  if [ "$n" != "1" ]; then
    echo "expected exactly one connected device, found $n" >&2
    exit 2
  fi
}

sh() { "$ADB" shell "$@" | tr -d '\r'; }

conditions() {
  echo "recorded_at=$(date '+%Y-%m-%dT%H:%M:%S%z')"
  echo "model=$(sh getprop ro.product.model)"
  echo "android_sdk=$(sh getprop ro.build.version.sdk)"
  echo "app_version=$(sh dumpsys package $PKG | awk -F= '/versionName=/{print $2; exit}')"
  echo "app_last_update=$(sh dumpsys package $PKG | awk -F= '/lastUpdateTime=/{print $2; exit}')"
  echo "app_running_pid=$(sh pidof $PKG || true)"
  sh dumpsys battery | awk '/^ *level:|AC powered:|USB powered:|Wireless powered:|status:/{gsub(/^ +/,""); print "battery_" $0}'
  echo "battery_saver=$(sh settings get global low_power)"
  if sh dumpsys deviceidle whitelist | grep -q "$PKG"; then echo "battery_optimisation_exempt=yes"; else echo "battery_optimisation_exempt=no"; fi
  echo "screen=$(sh dumpsys power | awk -F= '/mWakefulness=/{print $2; exit}')"
  echo "doze_deep=$(sh dumpsys deviceidle get deep || true)"
}

case "${1:-}" in
  check)
    one_device
    if [ -n "${2:-}" ]; then
      mkdir -p "$2"
      out="$2/conditions-$(date '+%H%M%S').txt"
      conditions | tee "$out"
      echo "saved $out"
    else
      conditions
    fi
    ;;
  arm)
    one_device
    case "${2:-}" in
      exp007) label=exp007-lock_off; lock=false ;;
      exp008) label=exp008-lock_on; lock=true ;;
      exp009) label=exp009-lock_on; lock=true ;;
      exp010) label=exp010-lock_off; lock=false ;;
      exp011) label=exp011-lock_on; lock=true ;;
      exp012) label=exp012-lock_off; lock=false ;;
      exp013) label=exp013-lock_on; lock=true ;;
      l1) label=L1-lease_on; lock=true ;;
      l1smoke) label=L1smoke-lease_on; lock=true ;;
      *) echo "arm takes exp007 to exp013, l1 or l1smoke" >&2; exit 2 ;;
    esac
    "$ADB" shell am start -n $PKG/.MainActivity --es session_label "$label" --ez wake_lock_enabled "$lock"
    echo "armed $label (wake lock $lock). press Start in the app, then run: $0 verify-arm"
    ;;
  verify-arm)
    one_device
    f=$(sh run-as $PKG ls -t no_backup | grep '^transitions-' | head -1)
    echo "$f"
    sh run-as $PKG cat "no_backup/$f" | head -3
    ;;
  retrieve)
    one_device
    dest="${2:?retrieve needs a destination folder}"
    if [ -d "$dest" ] && [ -n "$(ls -A "$dest" 2>/dev/null | grep -v '^conditions-')" ]; then
      echo "$dest already holds evidence; choose a new folder" >&2
      exit 2
    fi
    mkdir -p "$dest/no_backup"
    # android keeps a short exit history, so this is saved before anything else can push it out
    sh dumpsys activity exit-info $PKG > "$dest/exit-info.txt"
    sh run-as $PKG ls -l no_backup > "$dest/device-listing.txt"
    # only the experiment's own csv files. workmanager keeps its database in the same folder
    # and that file changes while it is being copied, so it would fail the checksum
    # passed as one string so the pattern is expanded inside the app's folder on the phone
    sh "run-as $PKG sh -c 'cd no_backup && sha256sum heartbeat-*.csv transitions-*.csv'" > "$dest/device-sha256.txt"
    for f in $(awk '{print $2}' "$dest/device-sha256.txt"); do
      "$ADB" exec-out run-as $PKG cat "no_backup/$f" > "$dest/no_backup/$f"
    done
    (cd "$dest/no_backup" && shasum -a 256 * > ../local-sha256.txt)
    if diff <(awk '{print $1, $2}' "$dest/device-sha256.txt" | sort -k2) \
            <(awk '{print $1, $2}' "$dest/local-sha256.txt" | sort -k2) > "$dest/sha256-diff.txt"; then
      echo "all $(wc -l < "$dest/local-sha256.txt" | tr -d ' ') files match the device by sha-256"
    else
      echo "CHECKSUM MISMATCH, see $dest/sha256-diff.txt" >&2
      exit 1
    fi
    ;;
  *)
    sed -n '2,11p' "$0"
    exit 2
    ;;
esac
