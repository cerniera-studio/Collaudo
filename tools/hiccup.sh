#!/usr/bin/env bash
# Singhiozzo (1 Jan 2027): the long page walked twice in one shape, as it is and hesitating as it scrolls (about one
# frame in ten held up for 160 ms). Both must be timed; the hesitating one must be flagged, with a worst
# frame at least as late as it was made to be, and must be far later than the plain one's worst; and the list must be back
# at the top. The plain one is NOT required to be smooth: this emulator has no graphics chip, so its own frames are late.
# Then a turn, whose redraw must have been timed. Run while the service is still bound; results in hiccup.txt.
source tools/emu.sh
: > hiccup.txt
latest() { timeout 15 adb shell run-as $PKG cat files/runs/latest.json 2>/dev/null; }

go() { # NAME HICCUP
  adb shell run-as $PKG rm -f files/fondo-trace.txt files/fixture-scroll.txt
  shape 823x1920 320 0
  adb shell am start -n $PKG/.MainActivity --es walk fixture-long --ez hiccup "$2"
  took cover-upright 90
  turn 1; took cover-turned 90
  adb shell run-as $PKG cat files/fixture-scroll.txt > "hiccup-$1-scroll.txt" 2>/dev/null
  adb shell am start -n $PKG/.MainActivity --es walk stop
  sleep 6; latest > "hiccup-$1.json"; shot "hiccup-$1"
  { echo "$1:"; timeout 15 adb shell run-as $PKG cat files/fondo-trace.txt 2>/dev/null | grep -E "glided|timed|taken"; } >> hiccup.txt
}
go plain false
go hiccup true
cat hiccup.txt

python3 - <<'PY' | tee -a hiccup.txt
import json
bad, got = [], {}
for name in ("plain", "hiccup"):
    try: run = json.load(open(f"hiccup-{name}.json"))
    except Exception: bad.append(f"the {name} walk was never saved"); continue
    shots = {s["shape"]: s for s in run["shots"]}
    for k in ("cover-upright", "cover-turned"):
        t = shots.get(k, {}).get("timing")
        if not t: bad.append(f"{name}, {k}: no timing kept"); continue
        if t["why"] or len(t["glides"]) != 1: bad.append(f'{name}, {k}: {t["why"] or str(len(t["glides"])) + " lists glided"}'); continue
        got[name, k] = t["glides"][0], [f for f in shots[k]["findings"] if f["kind"] == "STUTTER"], t["turn"]
    if (name, "cover-turned") in got and got[name, "cover-turned"][2] < 0: bad.append(f"{name}: the turn's redraw wasn't timed")
    if (name, "cover-upright") in got and got[name, "cover-upright"][2] >= 0: bad.append(f"{name}: a turn was timed in the first shape, where there was none")
    y = open(f"hiccup-{name}-scroll.txt").read().strip()
    if y != "0": bad.append(f"{name}: the list was left at {y or 'no place it told'}, not at the top")
for k in ("cover-upright", "cover-turned"):
    if ("plain", k) not in got or ("hiccup", k) not in got: continue
    p, h = got["plain", k], got["hiccup", k]
    if not h[1]: bad.append(f"{k}: the hiccup wasn't flagged ({h[0]})")
    if h[0]["worst"] < 100: bad.append(f'{k}: the worst frame came only {h[0]["worst"]:.0f} ms late, though frames were held up 160 ms')
    if h[0]["worst"] < p[0]["worst"] * 1.5: bad.append(f'{k}: the hiccup\'s worst frame is {h[0]["worst"]:.0f} ms late and the plain page\'s {p[0]["worst"]:.0f}')
for (n, k), (g, f, t) in got.items(): print(f'::notice::{n}, {k}: {g["late"]} of {g["frames"]} frames late, worst {g["worst"]:.0f} ms, {g["hitch"]:.1f} ms a second at {g["hz"]} Hz, {"flagged" if f else "not flagged"}, turn {t}')
for b in bad: print("::error::Singhiozzo: " + b)
if not bad: print("::notice::Singhiozzo: both walks timed, the hiccup caught in both shapes")
PY
turn 0
adb shell wm size reset; adb shell wm density reset
sleep 3
