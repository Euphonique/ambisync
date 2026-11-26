#!/usr/bin/env bash
# Phase 1 spike: build the capture helper, start it on the TV via ADB and
# receive frames on the PC.
#
# Usage: scripts/helper-spike.sh [label] [helper options...]
#   label            name prefix for saved PNGs (e.g. plex, hdmi)
#   helper options   key=value passed to the helper, e.g. width=160 fps=30
#
# Env: ANDROID_SERIAL (default 192.168.10.10:5555), SECONDS_TO_RECORD (default 10),
#      SKIP_BUILD=1 to reuse the last build.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SERIAL="${ANDROID_SERIAL:-192.168.10.10:5555}"
PORT=27183
SOCKET=ambisync
REMOTE_JAR=/data/local/tmp/ambisync-helper.jar
LABEL="${1:-capture}"
shift || true
HELPER_ARGS=("$@")

export JAVA_HOME="${JAVA_HOME:-$HOME/.local/share/jdk/jdk-17.0.21.1+2}"
ADB=(adb -s "$SERIAL")

if [[ "$SERIAL" == *:* ]]; then
  adb connect "$SERIAL" >/dev/null
fi

if [[ "${SKIP_BUILD:-0}" != 1 ]]; then
  (cd "$ROOT" && ./gradlew -q --console=plain :capture-helper:assembleRelease)
fi
APK="$ROOT/capture-helper/build/outputs/apk/release/capture-helper-release-unsigned.apk"

"${ADB[@]}" push "$APK" "$REMOTE_JAR" >/dev/null
"${ADB[@]}" forward tcp:$PORT localabstract:$SOCKET >/dev/null

# Start the helper in the background; its log goes to the terminal.
"${ADB[@]}" shell "CLASSPATH=$REMOTE_JAR app_process / app.ambisync.helper.CaptureHelper socket=$SOCKET ${HELPER_ARGS[*]:-}" &
HELPER_PID=$!
cleanup() {
  kill "$HELPER_PID" 2>/dev/null || true
  "${ADB[@]}" forward --remove tcp:$PORT 2>/dev/null || true
}
trap cleanup EXIT

python3 "$ROOT/tools/receive_frames.py" --port $PORT --seconds "${SECONDS_TO_RECORD:-10}" \
  --out "$ROOT/frames" --label "$LABEL"

# The helper exits by itself once the receiver disconnects.
wait "$HELPER_PID" 2>/dev/null || true
