# Sourced by the emulator scripts. shot NAME, shape SIZE DENSITY ROTATION, layout, crashed
PKG=com.cerniera.collaudo
shot() { timeout 20 adb exec-out screencap -p > "shot-$1.png"; }
shape() { adb shell wm density "$2"; adb shell wm size "$1"; turn "$3"; sleep 3; }
# turn 0|1: turns the display and checks that it turned. On some runs (builds 43 and 47) the setting
# alone never took, the whole walk stayed upright and every later check failed for it.
turn() {
  want=$([ "$1" = 1 ] && echo ROTATION_90 || echo ROTATION_0)
  for try in 1 2 3 4 5 6; do
    adb shell settings put system accelerometer_rotation 0
    adb shell settings put system user_rotation "$1"
    [ "$try" -gt 1 ] && adb shell wm user-rotation lock "$1" >/dev/null 2>&1
    for i in 1 2 3; do
      sleep 1
      adb shell dumpsys window displays | grep -o 'mDisplayRotation=ROTATION_[0-9]*' | head -1 | grep -q "$want" && return 0
    done
    adb shell settings put system user_rotation $((1 - $1)); adb shell input keyevent KEYCODE_WAKEUP; sleep 1
  done
  echo "::warning::The emulator would not turn to $want: $(adb shell dumpsys window displays | grep -iE 'rotation' | head -12 | tr -s ' ' | tr '\n' ';')"
  return 1
}
# files/layout.json, read a few times: just after another app opens it can come back empty, and a
# missing file comes back as an error message, so only output starting with { counts
layout() {
  for try in 1 2 3 4 5 6 7 8; do
    out=$(timeout 15 adb shell run-as $PKG cat files/layout.json 2>/dev/null)
    case "$out" in "{"*) echo "$out"; return 0 ;; esac
    sleep 1
  done
  return 1
}
# took SHAPE [SECONDS]: waits until Collaudo says it has taken the shape (files/fondo-trace.txt)
took() {
  for i in $(seq 1 "${2:-60}"); do
    timeout 15 adb shell run-as $PKG cat files/fondo-trace.txt 2>/dev/null | grep -q "^$1: taken" && return 0
    sleep 1
  done
  echo "::warning::$1 wasn't taken within ${2:-60} s"
}
crashed() { adb logcat -d | grep -A2 "FATAL EXCEPTION" | grep -q "Process: $PKG"; }
