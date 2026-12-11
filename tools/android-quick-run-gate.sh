#!/usr/bin/env bash
# The Quick run's background gate (QuickRunGate, debug builds only) on a disposable emulator: CI's android-emulator
# job, after `./gradlew :app-android:assembleDebug -Pautoflow.emulatorAbi=x86_64`. Started with `am start` in the app's
# own process (not an instrumentation, which Android lets start foreground work from the background).
set -euo pipefail
APP=io.github.alalkipgen.autoflow
adb wait-for-device
adb install -r app-android/build/outputs/apk/debug/app-android-debug.apk
adb logcat -c
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard || true
adb shell am start -W -n "$APP/.android.QuickRunGateActivity"
gate_log() { adb logcat -d -s QuickRunGate:I; }
wait_for() { # <pattern> <seconds>
  for _ in $(seq 1 "$2"); do gate_log | grep -q "$1" && return 0; sleep 1; done
  return 1
}
if wait_for 'HELD\|FAIL: ' 90; then
  # The app leaves the screen and the screen goes off.
  adb shell input keyevent KEYCODE_HOME
  adb shell input keyevent KEYCODE_SLEEP
  wait_for 'PASS: \|FAIL: ' 900 || echo "no result in 15 min"
fi
gate_log | tee quick-run-gate.txt
# Whether the steps' jobs reached the foreground themselves or ran under the Quick run's (AiWorker logs a refusal; the
# control's one is expected). Both as notes on the run.
refused=$(adb logcat -d -s AiWorker:W | grep -c 'foreground refused' || true)
echo "::notice title=Quick run gate::$(grep -m1 -o 'PASS: .*\|FAIL: .*' quick-run-gate.txt | cut -c1-300 || echo 'no result')"
echo "::notice title=AiWorker foreground refusals::$refused (the control's one expected)"
adb logcat -d -s AiWorker:W QuickRunService:W AndroidQuickPresence:W WM-WorkerWrapper:I | tail -30 || true
adb shell input keyevent KEYCODE_WAKEUP || true
grep -q 'PASS: Quick run gate' quick-run-gate.txt
