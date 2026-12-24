#!/usr/bin/env bash
# Collaudo in the four shapes of the phone (cover 411 x 960 dp, main 859 x 896 dp, each turned).
# First the list of apps: one column on the upright cover, two panes elsewhere. Then the newest walk,
# opened: a sheet on the upright cover, elsewhere the whole window, its counts and first finding in
# view, and on the main screen the two builds' frames either side of the crease. Last, a finding is
# held and set aside, and the walk must say so.
source tools/emu.sh
: > shapes.txt

check() { # NAME WIDE PARTS CREASE
  json=$(layout) || json=""
  python3 - "$1" "$2" "$3" "$4" "$json" <<'PY'
import sys, json
name, wide, parts, crease = sys.argv[1], sys.argv[2] == "1", sys.argv[3].split(","), sys.argv[4]
try:
    d = json.loads(sys.argv[5])
except Exception:
    print(f"::error::{name}: no layout recorded"); sys.exit(0)
vw, vh = d["view"]; ox, oy = d["origin"]; ib = d["insets"][3]
bad, seen = [], []
if d["wide"] != wide: bad.append(("wide" if wide else "narrow") + " expected, got " + ("wide" if d["wide"] else "narrow"))
for k in parts:
    if k not in d["parts"]: bad.append(f"{k} not laid out"); continue
    l, t, r, b = d["parts"][k]
    l -= ox; r -= ox; t -= oy
    if l < 0 or t < 0 or r > vw + 1 or t > vh - ib: bad.append(f"{k} at {[l, t, r]} starts outside the view {vw}x{vh}")
    else: seen.append(k)
if crease != "-" and "then" in d["parts"] and "now" in d["parts"]:
    a, b = d["parts"]["then"], d["parts"]["now"]
    i = 0 if crease == "down" else 1
    mid = (ox + vw / 2) if crease == "down" else (oy + vh / 2)
    if a[i + 2] > mid + 2 or b[i] < mid - 2: bad.append(f"the two builds don't meet at the crease ({mid}): then {a}, now {b}")
    else: seen.append("the two builds either side of the crease")
print(("::error::" if bad else "::notice::") + f"{name}: " + ("; ".join(bad) if bad else ", ".join(seen) + f" in view {vw}x{vh}"))
PY
}

open() { # extras
  adb shell run-as $PKG rm -f files/layout.json files/riscontro.json
  adb shell am force-stop $PKG
  adb shell am start -W -n $PKG/.MainActivity "$@" >/dev/null
  sleep 6
}

for s in "cover-upright 823x1920 320 0 0 counts,first-finding,frame -" "cover-turned 823x1920 320 1 1 counts,first-finding,frame -" \
         "main-upright 1503x1568 280 0 1 counts,first-finding,then,now down" "main-turned 1503x1568 280 1 1 counts,first-finding,then,now across"; do
  set -- $s
  shape "$2" "$3" "$4"
  open; shot "home-$1"
  [ "$5" = 1 ] && home=apps,first-app,results || home=apps,first-app
  check "The list, $1" "$5" "$home" - | tee -a shapes.txt
  open --es open latest; shot "shape-$1"
  check "A walk, $1" "$5" "$6" "$7" | tee -a shapes.txt
done

# Held and set aside, on the upright cover
said() { timeout 15 adb shell run-as $PKG cat files/riscontro.json 2>/dev/null; }
middle() { layout | python3 -c "import sys,json;l,t,r,b=json.load(sys.stdin)['parts']['$1'];print((l+r)//2,(t+b)//2)" 2>/dev/null; }
shape 823x1920 320 0
open --es open latest
before=$(said)
set -- $(middle first-finding)
x=$1; y=$2
# Held again if the question didn't rise: on a slow emulator a hold can be lost while the walk is still being drawn
for try in 1 2 3; do
  echo "Hold $try at $x,$y; in front: $(adb shell dumpsys window | grep -m1 mCurrentFocus | tr -d '\r')" | tee -a shapes.txt
  adb shell input swipe "$x" "$y" "$x" "$y" 1400; sleep 4
  set -- $(middle judge); [ -n "$1" ] && break
done
shot set-aside
[ -n "$1" ] && adb shell input tap "$1" "$2"; sleep 3; shot set-aside-done
python3 - "$before" "$(said)" <<'PY' | tee -a shapes.txt
import sys, json
try:
    a, b = json.loads(sys.argv[1]), json.loads(sys.argv[2])
except Exception:
    print("::error::Setting aside: the walk said nothing"); sys.exit(0)
ok = len(b["ASIDE"]) == 1 and b["asking"] == a["asking"] - 1 and "1 set aside" in b["words"]
print(("::notice::" if ok else "::error::") + f'Setting aside: "{a["words"]}", then "{b["words"]}" ({b["ASIDE"]})')
PY

turn 0
adb shell wm size reset; adb shell wm density reset
sleep 3
