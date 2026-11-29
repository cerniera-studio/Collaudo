# Sourced by the emulator scripts. shot NAME, shape SIZE DENSITY ROTATION, layout, crashed
PKG=com.cerniera.collaudo
shot() { timeout 20 adb exec-out screencap -p > "shot-$1.png"; }
shape() { adb shell wm density "$2"; adb shell wm size "$1"; adb shell settings put system user_rotation "$3"; sleep 3; }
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
crashed() { adb logcat -d | grep -A2 "FATAL EXCEPTION" | grep -q "Process: $PKG"; }
