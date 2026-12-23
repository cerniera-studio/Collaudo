#!/usr/bin/env bash
# The main screen's taskbar, left on the cover (23 Dec 2026). The launcher is slowed right down as the test
# page goes from the main screen to the turned cover, so its taskbar can stay lying across the page's foot.
# (Stopped outright it won't do: Android hides a window that doesn't redraw for a turn.) The walk must wait
# for it: First and Second, at the foot, are not under any bar. This happened by itself in builds 51 and
# 53, when the launcher fell behind. Whether it is left behind is up to the launcher, so a walk that never
# met it is said, not failed. Results in left.txt.
source tools/emu.sh
: > left.txt
say() { echo "$1" | tee -a left.txt; }
RUN=${RUN:-0.05}; REST=${REST:-0.45}   # the launcher runs this long, then rests this long, in seconds
trace() { timeout 15 adb shell run-as $PKG cat files/fondo-trace.txt 2>/dev/null; }
took() { for i in $(seq 1 ${2:-45}); do trace | grep -q "^$1: taken" && return 0; sleep 1; done; }
home=$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tail -1 | cut -d/ -f1 | tr -d '\r')
adb shell run-as $PKG rm -f files/fondo-trace.txt files/runs/latest.json

shape 1503x1568 280 0
adb shell am start -n $PKG/.MainActivity --es walk fixture >/dev/null
took main-upright ${WAIT:-45}
pid=$(adb shell pidof "$home" | tr -d '\r' | cut -d' ' -f1)
adb shell dumpsys window windows | grep -q "Window{.*Taskbar" || say "::warning::Left behind: the main screen has no taskbar, so there is nothing to leave"
adb shell "su 0 sh -c 'for i in \$(seq 1 ${BEATS:-28}); do kill -STOP $pid; sleep $REST; kill -CONT $pid; sleep $RUN; done'" &
slowed=$!; sleep 2
shape 823x1920 320 1
sleep 5; shot left-behind
took cover-turned ${WAIT:-45}
wait $slowed; adb shell su 0 kill -CONT "$pid"
turn 0; took cover-upright ${WAIT:-45}
shape 1503x1568 280 1
json=""
for i in $(seq 1 20); do
  sleep 3; json=$(timeout 15 adb shell run-as $PKG cat files/runs/latest.json 2>/dev/null)
  case "$json" in "{"*) break ;; esac; json=""
done
trace >> left.txt
python3 - "$json" "$(trace)" <<'PY' | tee -a left.txt
import sys, json
try: run = json.loads(sys.argv[1])
except Exception: print("::error::Left behind: the walk never ended"); sys.exit(0)
shots = {s["shape"]: s for s in run["shots"]}
s = shots.get("cover-turned")
if not s: print("::error::Left behind: the turned cover wasn't walked"); sys.exit(0)
under = [f["label"] for f in s["findings"] if "taskbar" in f["detail"]]
waited = "waiting for the main screen's taskbar" in sys.argv[2]
if under: print(f"::error::Left behind: on the turned cover, read as under the main screen's taskbar: {under}")
elif not waited: print("::notice::Left behind: the launcher kept up this time, so there was nothing to wait for")
elif "has gone, after" not in sys.argv[2]: print("::error::Left behind: the walk waited, but never saw the taskbar go")
else: print("::notice::Left behind: the walk waited for the main screen's taskbar, and nothing on the turned cover reads as under it")
PY
turn 0
adb shell wm size reset; adb shell wm density reset
sleep 3
