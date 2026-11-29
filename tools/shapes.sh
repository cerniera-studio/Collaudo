#!/usr/bin/env bash
# The results screen in the four shapes of the phone (cover 411 x 960 dp, main 859 x 896 dp, each
# turned), opened on the newest walk. The upright cover is one column with the walk in a sheet; every
# other shape is two panes. In each, the apps and the walk must be in view.
source tools/emu.sh
: > shapes.txt

check() {
  json=$(layout) || json=""
  python3 - "$1" "$2" "$json" <<'PY'
import sys, json
name, wide = sys.argv[1], sys.argv[2] == "1"
try:
    d = json.loads(sys.argv[3])
except Exception:
    print(f"::error::{name}: no layout recorded"); sys.exit(0)
vw, vh = d["view"]; ox, oy = d["origin"]; ib = d["insets"][3]
bad, seen = [], []
if d["wide"] != wide: bad.append(("two panes" if wide else "one column") + " expected, got " + ("two panes" if d["wide"] else "one column"))
for k in ("apps", "first-app", "results"):
    if k not in d["parts"]: bad.append(f"{k} not laid out"); continue
    l, t, r, b = d["parts"][k]
    l -= ox; r -= ox; t -= oy
    if l < 0 or t < 0 or r > vw + 1 or t > vh - ib: bad.append(f"{k} at {[l, t, r]} starts outside the view {vw}x{vh}")
    else: seen.append(k)
print(("::error::" if bad else "::notice::") + f"{name}: " + ("; ".join(bad) if bad else ", ".join(seen) + f" in view {vw}x{vh}"))
PY
}

for s in "cover-upright 823x1920 320 0 0" "cover-turned 823x1920 320 1 1" "main-upright 1503x1568 280 0 1" "main-turned 1503x1568 280 1 1"; do
  set -- $s
  shape "$2" "$3" "$4"
  adb shell run-as $PKG rm -f files/layout.json
  adb shell am force-stop $PKG
  adb shell am start -W -n $PKG/.MainActivity --es open latest >/dev/null
  sleep 6
  shot "shape-$1"
  check "Results, $1" "$5" | tee -a shapes.txt
done

adb shell settings put system user_rotation 0
adb shell wm size reset; adb shell wm density reset
sleep 3
