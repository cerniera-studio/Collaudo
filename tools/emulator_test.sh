#!/usr/bin/env bash
# Run by the emulator job. Proves the walk on the test page: Collaudo's service is switched on from
# the shell, the page is walked through the four shapes the emulator can make (it has no hinge, so
# half-folded is skipped and says why), and every shape must find each of the four faults the page
# carries. Then the results screen in all four shapes. Fails on any ::error:: line or a crash.
set -x
source tools/emu.sh
: > walk.txt

adb install -r Collaudo.apk
adb logcat -c
adb shell settings put system accelerometer_rotation 0
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0

# The cover's shape first, then Collaudo's service on (never force-stop after this: it unbinds the service)
shape 823x1920 320 0
adb shell settings put secure enabled_accessibility_services $PKG/$PKG.Probe
adb shell settings put secure accessibility_enabled 1
adb shell am start -W -n $PKG/.MainActivity
for try in $(seq 1 20); do
  adb shell dumpsys accessibility | grep -q "$PKG/.Probe\|$PKG/$PKG.Probe" && break; sleep 1
done
sleep 4; shot home

# The walk: the test page in front, then each shape in turn
adb shell am start -n $PKG/.MainActivity --es walk fixture
sleep 8; shot walk-cover-upright
turn 1; sleep 8; shot walk-cover-turned
shape 1503x1568 280 0; sleep 8; shot walk-main-upright
turn 1; sleep 10; shot walk-main-turned
sleep 6; shot walk-ended

json=""
for try in $(seq 1 10); do
  json=$(timeout 15 adb shell run-as $PKG cat files/runs/latest.json 2>/dev/null)
  case "$json" in "{"*) break ;; esac
  json=""; sleep 2
done
id=$(echo "$json" | python3 -c "import sys,json;print(json.load(sys.stdin)['id'])" 2>/dev/null)
pictures=$(timeout 15 adb shell run-as $PKG ls -l files/runs/$id 2>/dev/null)
echo "$pictures" > pictures.txt
python3 - "$json" "$pictures" <<'PY' | tee -a walk.txt
import sys, json
try:
    run = json.loads(sys.argv[1])
except Exception:
    print("::error::The walk never ended: no files/runs/latest.json"); sys.exit(0)
pics = sys.argv[2]
want = ["cover-upright", "cover-turned", "main-upright", "main-turned"]
shots = {s["shape"]: s for s in run["shots"]}
for k in want:
    s = shots.get(k)
    if s is None:
        print(f"::error::{k}: not walked"); continue
    kinds = sorted({f["kind"] for f in s["findings"]})
    miss = [x for x in ("CUT", "BAR", "SMALL", "OVERLAP") if x not in kinds]
    found = "; ".join(f'{f["kind"]} {f["label"]!r} ({f["detail"]})' for f in s["findings"])
    if not s["picture"] or s["picture"] not in pics:
        print(f"::error::{k}: no picture saved ({s.get('note')})")
    if miss: print(f"::error::{k}: didn't find {', '.join(miss)}. Found: {found}")
    else: print(f"::notice::{k}: found all four faults. {found}")
    if any(f["label"] == "Fine" for f in s["findings"]):
        print(f"::error::{k}: the clean button was flagged")
half = run.get("missed", {}).get("half-folded")
print(("::notice::" if half else "::error::") + f"half-folded: {half or 'neither walked nor explained'}")
PY

# Fino in fondo's long page, while the service is still bound (shapes.sh force-stops Collaudo)
bash tools/deep.sh
# The main screen's taskbar lying on the cover: waited for, not read
# TEMPORARY proof: the same test at three speeds on main's build 53, then on this one
curl -sSL -o old.apk https://github.com/cerniera-studio/Collaudo/releases/download/build-53/Collaudo.apk
: > all-left.txt
for apk in old.apk Collaudo.apk; do
  adb install -r -d $apk; sleep 6; w=45; [ $apk = old.apk ] && w=20
  for duty in "0.05 0.45 28" "0.15 0.35 32" "0.02 0.25 48"; do
    set -- $duty
    WAIT=$w RUN=$1 REST=$2 BEATS=$3 bash tools/left_behind.sh | sed "s/::error::/::notice::$apk $duty RED: /; s/::notice::Left/::notice::$apk $duty: Left/"
    { echo "##### $apk $duty"; cat left.txt; } >> all-left.txt
  done
done
sed 's/::error::/ERROR /' all-left.txt > left.txt
# The page walked as two builds, one held against the other
bash tools/riscontro.sh
bash tools/shapes.sh

adb logcat -d > app-log.txt
grep -q "::error::" walk.txt shapes.txt deep.txt left.txt riscontro.txt && { echo "::error::A walk or shape check failed (walk.txt, shapes.txt, deep.txt, left.txt, riscontro.txt)"; exit 1; }
if crashed; then echo "::error::Collaudo crashed"; exit 1; fi
exit 0
