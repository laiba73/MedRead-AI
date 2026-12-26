#!/usr/bin/env bash
# Boots the installed debug APK on an Android emulator and verifies that it does not crash on:
#  1. first launch (permission screen),
#  2. launch with permissions granted (camera preview screen),
#  3. tapping the preview to run a real CameraX -> ML Kit OCR -> TTS scan.
# The app process must stay alive, MainActivity must be the resumed activity, and the crash buffer/logcat
# must contain no FATAL EXCEPTION for com.medread.ai after each phase.
# Diagnostics (logcat, crash buffer, activity state, screenshots) are written to emulator-diagnostics/.
set -u

PKG="com.medread.ai"
ACTIVITY="$PKG/.MainActivity"
OUT="emulator-diagnostics"
mkdir -p "$OUT"

clear_logs() {
  adb logcat -c || true
  adb logcat -b crash -c || true
}

dump_crash() {
  local label="$1"
  adb logcat -d -b crash > "$OUT/crash-buffer-${label}.txt" 2>&1 || true
  adb logcat -d > "$OUT/logcat-${label}.txt" 2>&1 || true
  echo "================ CRASH BUFFER (${label}) ================"
  cat "$OUT/crash-buffer-${label}.txt" || true
  echo "================ CRASH-RELATED LOGCAT (${label}) ================"
  grep -nE "FATAL EXCEPTION|AndroidRuntime|Caused by|$PKG|MedRead|mlkit|MlKit|CameraX" "$OUT/logcat-${label}.txt" | tail -n 120 || true
}

fail() {
  local label="$1"
  local message="$2"
  echo "RESULT: FAIL - $message"
  dump_crash "$label"
  exit 1
}

# Verifies in one place that the app did not crash after a phase. A bare `pidof` check is not enough:
# Android can restart a crashed process or show the crash dialog over the launcher, so we also require
# MainActivity to be the resumed activity and inspect the crash buffer plus logcat.
assert_healthy() {
  local label="$1"
  local description="$2"

  adb logcat -d -b crash > "$OUT/crash-buffer-${label}.txt" 2>&1 || true
  adb logcat -d > "$OUT/logcat-${label}.txt" 2>&1 || true
  adb shell dumpsys activity activities > "$OUT/activities-${label}.txt" 2>&1 || true
  grep -E "mResumedActivity|topResumedActivity|ResumedActivity" "$OUT/activities-${label}.txt" | head -n 5 || true

  if grep -q "FATAL EXCEPTION" "$OUT/crash-buffer-${label}.txt" || grep -q "Process: $PKG" "$OUT/crash-buffer-${label}.txt"; then
    fail "$label" "a crash was recorded in the crash buffer after $description"
  fi
  if grep -q "FATAL EXCEPTION" "$OUT/logcat-${label}.txt" && grep -q "Process: $PKG" "$OUT/logcat-${label}.txt"; then
    fail "$label" "FATAL EXCEPTION for $PKG in logcat after $description"
  fi
  if grep -qE "ANR in $PKG" "$OUT/logcat-${label}.txt"; then
    fail "$label" "ANR for $PKG after $description"
  fi

  local pid
  pid="$(adb shell pidof "$PKG" | tr -d '\r')"
  if [ -z "$pid" ]; then
    fail "$label" "app process is not alive after $description"
  fi
  if ! grep -qE "(mResumedActivity|topResumedActivity|ResumedActivity).*$ACTIVITY" "$OUT/activities-${label}.txt"; then
    fail "$label" "MainActivity is not the resumed activity after $description"
  fi
  echo "RESULT: OK - $description (pid $pid, MainActivity resumed, no crash)"
}

adb wait-for-device
adb shell svc power stayon true || true
adb shell wm dismiss-keyguard || true
echo "device: $(adb shell getprop ro.build.version.release) (API $(adb shell getprop ro.build.version.sdk)), ABI $(adb shell getprop ro.product.cpu.abi)"

# Wait for boot, package manager and the camera service before launching the app.
for _ in $(seq 1 60); do
  if [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ]; then break; fi
  sleep 2
done
for _ in $(seq 1 30); do
  if adb shell pm path android >/dev/null 2>&1 && adb shell dumpsys media.camera 2>/dev/null | grep -q "Camera [0-9]"; then break; fi
  sleep 2
done
adb shell dumpsys media.camera > "$OUT/media-camera-before-launch.txt" 2>&1 || true
grep -E "Number of camera devices|Camera [0-9]|Camera device" "$OUT/media-camera-before-launch.txt" | head -n 20 || true
sleep 5

adb install -r apk/app-debug.apk > "$OUT/install.txt" 2>&1 || { cat "$OUT/install.txt"; exit 1; }
cat "$OUT/install.txt"

# ---------- 1. Cold first launch without permissions -> permission gate screen ----------
clear_logs
adb shell am start -W -n "$ACTIVITY" > "$OUT/launch-first.txt" 2>&1
cat "$OUT/launch-first.txt"
sleep 8
adb exec-out screencap -p > "$OUT/screen-first.png" || true
assert_healthy "first" "cold first launch (permission screen)"

# ---------- 2. Grant permissions -> camera preview main screen ----------
adb shell pm grant "$PKG" android.permission.CAMERA || true
adb shell pm grant "$PKG" android.permission.RECORD_AUDIO || true
adb shell am force-stop "$PKG"
clear_logs
adb shell am start -W -n "$ACTIVITY" > "$OUT/launch-main.txt" 2>&1
cat "$OUT/launch-main.txt"
sleep 15
adb exec-out screencap -p > "$OUT/screen-main.png" || true
assert_healthy "main" "main screen with camera and microphone granted"

# ---------- 3. Tap preview centre -> scan through CameraX + ML Kit + TTS ----------
SIZE_LINE="$(adb shell wm size | tr -d '\r' | grep -E 'Physical size|Override size' | tail -n 1)"
W="$(echo "$SIZE_LINE" | sed -E 's/.*: *([0-9]+)x([0-9]+).*/\1/')"
H="$(echo "$SIZE_LINE" | sed -E 's/.*: *([0-9]+)x([0-9]+).*/\2/')"
case "$W" in ''|*[!0-9]*) W=1080 ;; esac
case "$H" in ''|*[!0-9]*) H=2340 ;; esac
echo "screen size: ${W}x${H}; tapping preview centre"
MIDX=$((W / 2))
MIDY=$((H / 2))

clear_logs
adb shell input tap "$MIDX" "$MIDY"
sleep 4
adb exec-out screencap -p > "$OUT/screen-scanning.png" || true
assert_healthy "scan-start" "tap on preview starting a scan"
sleep 12
adb exec-out screencap -p > "$OUT/screen-after-scan.png" || true
assert_healthy "after-scan" "scan pipeline finishing (CameraX -> ML Kit OCR -> TTS/timeout)"

# ---------- 4. Log review (diagnostic only; crash decisions were already made above) ----------
echo "================ APP / CAMERA / OCR LOG LINES (main) ================"
grep -nE "MedRead|$PKG|mlkit|MlKit|CameraX|AndroidRuntime|FATAL EXCEPTION" "$OUT/logcat-main.txt" | tail -n 60 || true
echo "================ APP / CAMERA / OCR LOG LINES (scan) ================"
grep -nE "MedRead|$PKG|mlkit|MlKit|CameraX|AndroidRuntime|FATAL EXCEPTION" "$OUT/logcat-after-scan.txt" | tail -n 80 || true
echo "EMULATOR SMOKE TEST PASSED"
