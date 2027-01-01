#!/usr/bin/env bash
# Adaptive quality, Tier 3 (claude/adaptive-quality.md): Collaudo in a pop-up window on the main
# screen. Wide, the walk sits in its own pane; shrunk to half width, it becomes one column with the
# walk still open (in its sheet); widened again, two panes and the same walk. Then a turn keeps the
# walk (in a full window, where the emulator will not turn a pop-up). Runs last: it reboots the emulator. Results in windows.txt; any ::error:: fails the run, and
# a check the emulator can't set up is a ::warning:: (read them).
source tools/emu.sh
: > windows.txt
say() { echo "$1" | tee -a windows.txt; }

adb shell settings put global enable_freeform_support 1
adb shell settings put global force_resizable_activities 1
adb reboot
adb wait-for-device
for i in $(seq 1 90); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && break; sleep 2; done
sleep 25
adb shell input keyevent 82
adb logcat -c
adb shell settings put system accelerometer_rotation 0
turn 0
for k in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $k 0; done
adb shell settings put global hide_error_dialogs 1
adb shell cmd overlay enable com.android.internal.systemui.navbar.threebutton
adb shell am force-stop com.google.android.apps.nexuslauncher
sleep 3
adb shell wm density 280; adb shell wm size 1503x1568
sleep 3

latest=$(timeout 15 adb shell run-as $PKG cat files/runs/latest.json 2>/dev/null | python3 -c "import sys,json;print(json.load(sys.stdin)['id'])" 2>/dev/null)
[ -n "$latest" ] || { say "::warning::windows: no walk to open (skipped)"; exit 0; }

adb shell am start -W --windowingMode 5 -n $PKG/.MainActivity --es open latest >/dev/null
sleep 6
task=$(timeout 15 adb shell dumpsys activity activities | grep -E "\* Task\{.*A=[0-9]+:$PKG" | head -1)
id=$(echo "$task" | grep -o '#[0-9]\+' | head -1 | tr -d '#')
if [ -z "$id" ] || ! echo "$task" | grep -q "mode=freeform"; then
  say "::warning::windows: Collaudo didn't open in a pop-up window (skipped): $task"; exit 0
fi

# What the layout says: wide, the chosen walk, and whether the walk is drawn
read_layout() { layout | python3 -c "import sys,json;d=json.load(sys.stdin);print(json.dumps(d['wide']), d['chosen'], 'results' in d['parts'])" 2>/dev/null; }

resize() { adb shell run-as $PKG rm -f files/layout.json; timeout 15 adb shell am task resize "$id" 100 100 $((100 + $1)) 1400; sleep 5; }

resize 1300; set -- $(read_layout); [ "$1" = true ] && [ "$2" = "$latest" ] && [ "$3" = True ] \
  && say "::notice::Pop-up window at 1300 px: two panes, the walk in its pane" \
  || say "::error::Pop-up window at 1300 px: expected two panes with walk $latest, got wide=$1 chosen=$2 drawn=$3"
shot win-wide
resize 740; set -- $(read_layout); [ "$1" = false ] && [ "$2" = "$latest" ] && [ "$3" = True ] \
  && say "::notice::Shrunk to 740 px: one column, the walk still open" \
  || say "::error::Shrunk to 740 px: expected one column with walk $latest still open, got wide=$1 chosen=$2 drawn=$3"
shot win-narrow
resize 1250; set -- $(read_layout); [ "$1" = true ] && [ "$2" = "$latest" ] \
  && say "::notice::Widened to 1250 px: two panes again, the same walk" \
  || say "::error::Widened to 1250 px: expected two panes with walk $latest, got wide=$1 chosen=$2"
resize 740
# With a pop-up open this emulator has never turned: until 1 Jan 2027 this check said "kept" of a display still upright.
# So the turn is made sure of, and where the pop-up won't have it, it is tried with Collaudo in a full window
how="in the pop-up"
if ! turn 1 12 >/dev/null; then
  turn 0 12 >/dev/null; how="in a full window"
  adb shell am force-stop $PKG; sleep 2
  adb shell am start -W --windowingMode 1 -n $PKG/.MainActivity --es open latest >/dev/null; sleep 6
  before=$(read_layout)
  turn 1 20 >/dev/null || how=""
fi
if [ -z "$how" ]; then say "::warning::Turned: not tried, as this emulator would not turn with pop-up windows allowed (before: $before)"
else
  sleep 6; set -- $(read_layout); [ "$2" = "$latest" ] && [ "$3" = True ] \
    && say "::notice::Turned $how: the walk kept" \
    || say "::error::Turned $how: the walk was lost (chosen=$2 drawn=$3)"
fi
shot win-turned
turn 0

adb logcat -d > windows-log.txt
if grep -A2 "FATAL EXCEPTION" windows-log.txt | grep -q "Process: $PKG"; then say "::error::Collaudo crashed in a pop-up window"; fi
grep -q "::error::" windows.txt && exit 1
exit 0
