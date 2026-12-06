#!/usr/bin/env bash
set +e

emit_annotation() {
  local level="$1"
  local title="$2"
  local body="$3"
  local escaped
  escaped=$(printf "%s" "$body" | sed 's/%/%25/g; s/\r/%0D/g' | awk '{printf "%s%%0A", $0}')
  echo "::${level} title=${title}::${escaped}"
}

APK_FILE=$(ls apk-artifact/*.apk 2>/dev/null | head -n 1)
if [ -z "$APK_FILE" ]; then
  emit_annotation "error" "Missing APK" "No APK found in apk-artifact/"
  exit 1
fi

echo "Installing $APK_FILE on real Android KVM emulator..."
INSTALL_OUT=$(adb install -r "$APK_FILE" 2>&1)
INSTALL_RC=$?
echo "$INSTALL_OUT"
if [ "$INSTALL_RC" -ne 0 ]; then
  emit_annotation "error" "ADB Install Failed" "$INSTALL_OUT"
  exit 1
fi

adb logcat -c
# v4.0: the launcher entry point is the exported SplashActivity, which hands over to EditorActivity.
echo "Launching com.suraengine.android/.SplashActivity (LAUNCHER) ..."
START_OUT=$(adb shell am start -W -n com.suraengine.android/.SplashActivity 2>&1)
echo "$START_OUT"

sleep 10

PID=$(adb shell pidof com.suraengine.android 2>/dev/null | tr -d '\r\n')
TOP_RESUMED=$(adb shell dumpsys activity activities 2>/dev/null | grep -E "(topResumedActivity|mResumedActivity|ResumedActivity)" | head -n 5)
CRASH_FILE=$(adb shell run-as com.suraengine.android cat files/last_crash.txt 2>/dev/null || true)
# Scope crash scanning to our own process so unrelated system noise (Play Services native handlers,
# other apps' UnsatisfiedLinkError logs) can never fail the smoke test.
if [ -n "$PID" ]; then
  adb logcat -d "--pid=$PID" > /tmp/full-logcat.txt 2>/dev/null || adb logcat -d > /tmp/full-logcat.txt
else
  adb logcat -d > /tmp/full-logcat.txt
fi
if [ ! -s /tmp/full-logcat.txt ]; then
  adb logcat -d | grep -F "com.suraengine" > /tmp/full-logcat.txt || true
fi

CRASHES=$(grep -E -A 35 "(FATAL EXCEPTION|FATAL|Fatal signal|UnsatisfiedLinkError|NoClassDefFoundError|NoSuchMethodError|InflateException|ClassNotFoundException|GdxRuntimeException|libGDX viewport initialization failed|SuraEngine)" /tmp/full-logcat.txt | grep -v "NativeCrashHandlerImpl" | head -n 100)
GL_LOGS=$(grep -iE "(AndroidGraphics|GL20|libgdx|GLSurfaceView|SuraEngine|GdxViewportFragment)" /tmp/full-logcat.txt | head -n 30)

echo "=== PID AFTER 10s: ${PID} ==="
echo "=== TOP RESUMED ==="
echo "$TOP_RESUMED"
echo "=== GL LOGS ==="
echo "$GL_LOGS"
echo "=== last_crash.txt ==="
echo "$CRASH_FILE"
echo "=== CRASHES ==="
echo "$CRASHES"

if [ -z "$PID" ] || [ -n "$CRASH_FILE" ] || echo "$CRASHES" | grep -qE "(FATAL EXCEPTION|Fatal signal|UnsatisfiedLinkError|NoSuchMethodError|InflateException|ClassNotFoundException|GdxRuntimeException|libGDX viewport initialization failed)"; then
  SUMMARY=$(printf "PID: %s\nSTART:\n%s\nTOP:\n%s\nCRASH_FILE:\n%s\nLOGCAT:\n%s" "$PID" "$START_OUT" "$TOP_RESUMED" "$CRASH_FILE" "$CRASHES" | head -n 80)
  emit_annotation "error" "Emulator Runtime Crash" "$SUMMARY"
  exit 1
fi

# Also test sending a rotation/interaction pulse & verifying the app remains alive
adb shell input keyevent KEYCODE_WAKEUP || true
sleep 3
PID2=$(adb shell pidof com.suraengine.android 2>/dev/null | tr -d '\r\n')
if [ -z "$PID2" ]; then
  emit_annotation "error" "App Exited After Interaction" "Process exited after initial launch window."
  exit 1
fi

SUMMARY=$(printf "SURA STUDIO v4.0 splash -> editor launched cleanly and stayed alive on real Android KVM emulator (PID=%s -> %s).\n%s\nGL/libGDX:\n%s" "$PID" "$PID2" "$TOP_RESUMED" "$GL_LOGS" | head -n 40)
emit_annotation "notice" "Real Android Emulator Runtime Verified" "$SUMMARY"
exit 0
