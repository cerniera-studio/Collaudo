# Sourced by the emulator scripts. shot NAME, shape SIZE DENSITY ROTATION, layout, crashed
PKG=com.cerniera.collaudo
shot() { timeout 20 adb exec-out screencap -p > "shot-$1.png"; }
shape() { adb shell wm density "$2"; adb shell wm size "$1"; turn "$3"; sleep 3; }
# turn 0|1: turns the display and checks that it turned, and stays turned. On some runs (builds 43 and 47) the
# setting alone never took, the whole walk stayed upright and every later check failed for it. On others (90 and 106)
# it took, and two seconds later the display fell back, with the script already waiting for a shape that was gone.
turn() {
  WANT=$1
  unblock
  want=$([ "$1" = 1 ] && echo ROTATION_90 || echo ROTATION_0)
  for try in 1 2 3 4 5 6; do
    adb shell settings put system accelerometer_rotation 0
    adb shell settings put system user_rotation "$1"
    [ "$try" -gt 1 ] && adb shell wm user-rotation lock "$1" >/dev/null 2>&1
    held=0
    for i in 1 2 3 4 5 6 7; do
      sleep 1
      if turned "$want"; then held=$((held + 1)); [ "$held" -ge 3 ] && return 0; else held=0; fi
    done
    adb shell settings put system user_rotation $((1 - $1)); adb shell input keyevent KEYCODE_WAKEUP; sleep 1
  done
  echo "::warning::The emulator would not turn to $want: $(adb shell dumpsys window displays | grep -iE 'rotation' | head -12 | tr -s ' ' | tr '\n' ';')"
  return 1
}
turned() { adb shell dumpsys window displays | grep -o 'mDisplayRotation=ROTATION_[0-9]*' | head -1 | grep -q "$1$"; }
# Another app's "isn't responding" lies over everything until someone answers it, and nobody is here to (builds 94 and
# 102: Google's launcher, for a whole walk). That app is stopped. Collaudo's own is a fault, and is left for all to see.
unblock() {
  for p in $(adb shell dumpsys window windows | grep -oE 'Application (Not Responding|Error): [A-Za-z0-9_.]+' | sed 's/.*: //' | sort -u); do
    if [ "$p" = "$PKG" ]; then echo "::error::Collaudo stopped responding"; continue; fi
    echo "::warning::$p had stopped responding, and its dialog was in the way: stopped"
    adb shell am force-stop "$p"; sleep 2
  done
}
# While waiting for something: the display is still as it was turned, and nothing lies over it
steady() {
  # PROOF ONLY
  echo "$(adb shell date +%T) want $WANT $(adb shell dumpsys window displays | grep -o 'mDisplayRotation=ROTATION_[0-9]*' | head -1) $(adb shell dumpsys window windows | grep -oE 'Not Responding: [a-zA-Z.]+|mCurrentFocus=.*' | sort -u | tr '\n' ' ') launcher $(adb shell ps -o S,PID,NAME -A | grep nexuslauncher | tr -s ' ')" >> watch.txt
  unblock
  [ -z "$WANT" ] && return 0
  want=$([ "$WANT" = 1 ] && echo ROTATION_90 || echo ROTATION_0)
  turned "$want" || { echo "::warning::The display had fallen back from $want: turned again"; turn "$WANT"; }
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
    [ $((i % 10)) = 0 ] && steady
    sleep 1
  done
  echo "::warning::$1 wasn't taken within ${2:-60} s"
}
crashed() { adb logcat -d | grep -A2 "FATAL EXCEPTION" | grep -q "Process: $PKG"; }
