#!/usr/bin/env bash
# Boots the installed debug APK on an Android emulator and verifies that it does not crash on:
#  1. first launch (permission screen),
#  2. launch with permissions granted (camera preview screen),
#  3. tapping the preview to run a real CameraX -> ML Kit OCR -> TTS scan.
# Diagnostics (logcat, crash buffer, screenshots) are written to emulator-diagnostics/ and uploaded by CI.
set -u

PKG="com.medread.ai"
OUT="emulator-diagnostics"
mkdir -p "$OUT"

dump_crash() {
  local label="$1"
  adb logcat -d -b crash > "$OUT/crash-${label}.txt" 2>&1 || true
  adb logcat -d > "$OUT/logcat-${label}.txt" 2>&1 || true
  echo "================ CRASH BUFFER (${label}) ================"
  cat "$OUT/crash-${label}.txt" || true
  echo "================ CRASH-RELATED LOGCAT (${label}) ================"
  grep -nE "FATAL EXCEPTION|AndroidRuntime|Caused by|$PKG|mlkit|MlKit" "$OUT/logcat-${label}.txt" | tail -n 120 || true
}

adb wait-for-device
echo "device: $(adb shell getprop ro.build.version.release) (API $(adb shell getprop ro.build.version.sdk)), ABI $(adb shell getprop ro.product.cpu.abi)"

# Give the emulator a moment to finish booting after the runner reports ready.
for _ in $(seq 1 30); do
  if [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ]; then break; fi
  sleep 2
done

adb install -r apk/app-debug.apk > "$OUT/install.txt" 2>&1 || { cat "$OUT/install.txt"; exit 1; }
cat "$OUT/install.txt"

# ---------- 1. Cold first launch without permissions -> permission gate screen ----------
adb logcat -c || true
adb shell am start -W -n "$PKG/.MainActivity" > "$OUT/launch-first.txt" 2>&1
cat "$OUT/launch-first.txt"
sleep 8
adb logcat -d > "$OUT/logcat-first.txt" || true
adb exec-out screencap -p > "$OUT/screen-first.png" || true
adb shell dumpsys activity activities | grep -E "mResumedActivity|topResumedActivity" > "$OUT/resumed-first.txt" 2>&1 || true
cat "$OUT/resumed-first.txt"
PID1="$(adb shell pidof "$PKG" | tr -d '\r')"
if [ -z "$PID1" ]; then
  echo "RESULT: app process is NOT alive after first launch"
  dump_crash "first"
  exit 1
fi
if ! adb shell dumpsys activity activities | grep -q "$PKG/.MainActivity"; then
  echo "RESULT: app process alive but MainActivity is not in the activity stack"
  dump_crash "first"
  exit 1
fi
echo "RESULT: first launch alive (pid $PID1)"

# ---------- 2. Grant permissions -> camera preview main screen ----------
adb shell pm grant "$PKG" android.permission.CAMERA || true
adb shell pm grant "$PKG" android.permission.RECORD_AUDIO || true
adb logcat -c || true
adb shell am force-stop "$PKG"
adb shell am start -W -n "$PKG/.MainActivity" > "$OUT/launch-main.txt" 2>&1
cat "$OUT/launch-main.txt"
sleep 12
adb logcat -d > "$OUT/logcat-main.txt" || true
adb exec-out screencap -p > "$OUT/screen-main.png" || true
adb shell dumpsys activity activities | grep -E "mResumedActivity|topResumedActivity" > "$OUT/resumed-main.txt" 2>&1 || true
PID2="$(adb shell pidof "$PKG" | tr -d '\r')"
if [ -z "$PID2" ]; then
  echo "RESULT: app process is NOT alive on the main camera screen"
  dump_crash "main"
  exit 1
fi
echo "RESULT: main screen alive (pid $PID2)"

# ---------- 3. Tap preview centre -> scan through CameraX + ML Kit + TTS ----------
SIZE="$(adb shell wm size | tr -d '\r' | awk -F'[: x]+' '{print $3" "$4}' | tail -n 1)"
W="$(echo "$SIZE" | awk '{print $1}')"
H="$(echo "$SIZE" | awk '{print $2}')"
echo "screen size: ${W}x${H}"
MIDX=$((W / 2))
MIDY=$((H / 2))
adb shell input tap "$MIDX" "$MIDY"
sleep 4
adb exec-out screencap -p > "$OUT/screen-scanning.png" || true
adb logcat -d > "$OUT/logcat-scanning.txt" || true
sleep 14
adb logcat -d > "$OUT/logcat-after-scan.txt" || true
adb exec-out screencap -p > "$OUT/screen-after-scan.png" || true
PID3="$(adb shell pidof "$PKG" | tr -d '\r')"
if [ -z "$PID3" ]; then
  echo "RESULT: app process is NOT alive after tapping the preview to scan"
  dump_crash "scan"
  exit 1
fi
echo "RESULT: alive after scan (pid $PID3)"

# ---------- 4. Basic launch/permission/camera/OCR log review ----------
echo "================ APP / OCR LOGCAT LINES ================"
grep -nE "MedRead|$PKG|mlkit|MlKit|CameraX|AndroidRuntime|FATAL EXCEPTION" "$OUT/logcat-main.txt" | tail -n 80 || true
echo "================ POST-SCAN APP LOGCAT LINES ================"
grep -nE "MedRead|$PKG|mlkit|MlKit|CameraX|AndroidRuntime|FATAL EXCEPTION" "$OUT/logcat-after-scan.txt" | tail -n 80 || true
echo "EMULATOR SMOKE TEST PASSED"
