#!/usr/bin/env bash
# Bring up an Android emulator inside a cloud session container, so a change can
# be checked against the real Telephony provider instead of FakeTelephonyProvider.
#
# Read docs/07 section 5, "An emulator inside a cloud session", before trusting
# anything this produces. In short: behaviour yes, timing never.
#
# Every command here was run in a cloud session and seen to work. Nothing in it
# is a guess.
#
#   tools/emulator/cloud-emulator.sh setup     # install the SDK pieces, create the AVD
#   tools/emulator/cloud-emulator.sh start     # boot it and wait for it
#   tools/emulator/cloud-emulator.sh prepare   # install the debug APK, take the SMS role
#   tools/emulator/cloud-emulator.sh release   # hand the SMS role back (needed before tests)
#   tools/emulator/cloud-emulator.sh stop
#
# build-tools 36.0.0 is installed too: Gradle fails with "Failed to find Build Tools revision 36.0.0" without it (observed 2026-12-16).
#
# Build BEFORE starting the emulator. Gradle and the emulator share the
# container's four CPUs, and running both at once ANR'd the system UI.

set -euo pipefail

SDK="${ANDROID_HOME:-/opt/android}"
AVD="${AVD_NAME:-smoke}"
# API 34, not our compileSdk. The API 36 image boots in this container but its
# system_server restarts repeatedly under software emulation (IActivityManager
# NPE, "Can't find service: window", DeadObjectException). Observed at 2 GB and
# at 4 GB.
IMAGE="system-images;android-34;default;x86_64"
PKG="${APP_ID:-app.smsorganizer.debug}"
ADB="$SDK/platform-tools/adb"
SERIAL="${ANDROID_SERIAL:-emulator-5554}"

setup() {
  mkdir -p "$SDK"
  if [ ! -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]; then
    echo "Install the Android command-line tools into $SDK/cmdline-tools/latest first." >&2
    exit 1
  fi
  export ANDROID_HOME="$SDK" ANDROID_SDK_ROOT="$SDK"
  yes | "$SDK/cmdline-tools/latest/bin/sdkmanager" --install \
    "platform-tools" "emulator" "$IMAGE" \
    "platforms;android-37.2" "build-tools;37.0.0" "build-tools;36.0.0"
  echo no | "$SDK/cmdline-tools/latest/bin/avdmanager" create avd \
    -n "$AVD" -k "$IMAGE" -d pixel_6 --force
}

start() {
  export ANDROID_HOME="$SDK" ANDROID_SDK_ROOT="$SDK"
  # The container has no KVM (emulator -accel-check reports no vmx/svm), and the
  # emulator refuses -accel off without this variable.
  export ANDROID_I_WANT_MY_TCG=yes
  # -wipe-data because -no-snapshot does NOT wipe userdata: provider rows
  # survive a restart of the same AVD, and a leftover row read as a fresh one
  # already produced one wrong finding. Pass KEEP_DATA=1 to keep them.
  local wipe=-wipe-data
  [ -n "${KEEP_DATA:-}" ] && wipe=
  # shellcheck disable=SC2086
  nohup "$SDK/emulator/emulator" -avd "$AVD" \
    -no-window -no-audio -no-boot-anim -no-snapshot $wipe \
    -gpu swiftshader_indirect -accel off -memory 4096 \
    > /tmp/emulator.log 2>&1 &
  # Cold boot took about 4 minutes at 4096 MB and about 5.5 at the 2048 default.
  for _ in $(seq 1 60); do
    if [ "$("$ADB" -s "$SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; then
      echo "booted"
      # Software emulation misses frame deadlines, so Android raises ANR dialogs
      # that have nothing to do with the app. They cover the screen otherwise.
      "$ADB" -s "$SERIAL" shell settings put global hide_error_dialogs 1
      return 0
    fi
    sleep 20
  done
  echo "did not boot within 20 minutes; see /tmp/emulator.log" >&2
  exit 1
}

holder() { "$ADB" -s "$SERIAL" shell cmd role get-role-holders android.app.role.SMS | tr -d '\r'; }

# cmd role prints a TimeoutException on a slow emulator whether or not it worked,
# so the exit status says nothing. Ask for the holder instead, and keep asking.
take_role() {
  local want="$1"
  # Slow to take on a freshly wiped device: six attempts over a minute all left
  # the holder unchanged once, and it succeeded about two minutes later.
  for _ in $(seq 1 20); do
    "$ADB" -s "$SERIAL" shell cmd role add-role-holder android.app.role.SMS "$want" >/dev/null 2>&1 || true
    sleep 10
    [ "$(holder)" = "$want" ] && { echo "SMS role holder: $want"; return 0; }
  done
  echo "SMS role never moved to $want (holder: $(holder))" >&2
  return 1
}

prepare() {
  "$ADB" -s "$SERIAL" install -r -g app/build/outputs/apk/debug/app-debug.apk
  take_role "$PKG"
}

release() {
  # connectedAndroidTest reinstalls the app, and the package cannot be removed
  # while it holds the SMS role: the uninstall fails with
  # DELETE_FAILED_INTERNAL_ERROR, and the run then fails to find its target
  # package. Hand the role back first.
  take_role com.android.messaging
}

stop() { "$ADB" -s "$SERIAL" emu kill || true; }

case "${1:-}" in
  setup) setup ;;
  start) start ;;
  prepare) prepare ;;
  release) release ;;
  stop) stop ;;
  *) sed -n '1,20p' "$0"; exit 2 ;;
esac
