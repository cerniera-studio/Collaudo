#!/usr/bin/env bash
# TEMPORARY (23 Dec 2026): the two-build comparison over and over at the old pace, WHICH = old | new
source tools/emu.sh
adb install -r app.apk; adb shell settings put system accelerometer_rotation 0
for k in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $k 0; done
shape 823x1920 320 0
adb shell settings put secure enabled_accessibility_services $PKG/$PKG.Probe; adb shell settings put secure accessibility_enabled 1
adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 8
if [ "$WHICH" = old ]; then git show origin/main:tools/riscontro.sh > tools/r.sh
else sed 's/^took() { # SHAPE/took() { sleep 9/' tools/riscontro.sh > tools/r.sh; fi
for n in 1 2 3 4 5 6 7 8 9; do
  bash tools/r.sh > pass.txt 2>&1
  waits=$(grep -c "waiting for the main screen" riscontro.txt); gone=$(grep -o "has gone, after [0-9]* ms" riscontro.txt | tr '\n' ','); stays=$(grep -c "still here after" riscontro.txt)
  echo "RESULT $WHICH pass $n | waited $waits ($gone) gave up $stays | $(grep -oE '::(notice|error)::Riscontro.*' riscontro.txt | sed 's/^:://;s/::/ /' | tr '\n' ';')"
done
exit 0
