#!/usr/bin/env bash
# Fino in fondo (10 Dec 2026): walks the long test page through the four shapes the emulator can
# make. At rest it shows only clean rows; far below are words cut off and a tap target too small. In
# every shape both must be found lower down (on a screenful after the first, with its picture), no
# clean row may be flagged, the shape must be read to the end, and the list must be back at the top
# when the walk ends. Run after the first walk; results in deep.txt.
source tools/emu.sh
: > deep.txt

latest() {
  for try in $(seq 1 10); do
    out=$(timeout 15 adb shell run-as $PKG cat files/runs/latest.json 2>/dev/null)
    case "$out" in "{"*) echo "$out"; return 0 ;; esac
    sleep 2
  done
  return 1
}

# The service must still be bound for the walk to start
if adb shell dumpsys accessibility | grep -q "$PKG/.Probe\|$PKG/$PKG.Probe"; then echo "::notice::Fino in fondo: the service is bound" | tee -a deep.txt
else echo "::error::Fino in fondo: Collaudo's service isn't bound, so the long walk can't start" | tee -a deep.txt; fi

before=$(latest | python3 -c "import sys,json;print(json.load(sys.stdin)['id'])" 2>/dev/null)
adb shell run-as $PKG rm -f files/fixture-scroll.txt
adb shell run-as $PKG rm -f files/fondo-trace.txt

shape 823x1920 320 0
adb shell am start -n $PKG/.MainActivity --es walk fixture-long
took cover-upright 90; shot deep-cover-upright
turn 1; took cover-turned 90; shot deep-cover-turned
shape 1503x1568 280 0; took main-upright 90; shot deep-main-upright
turn 1; took main-turned 90; shot deep-main-turned
sleep 8; shot deep-ended

json=$(latest) || json=""
id=$(echo "$json" | python3 -c "import sys,json;print(json.load(sys.stdin)['id'])" 2>/dev/null)
pictures=$(timeout 15 adb shell run-as $PKG ls files/runs/$id 2>/dev/null)
scroll=$(timeout 15 adb shell run-as $PKG cat files/fixture-scroll.txt 2>/dev/null)
python3 - "$json" "$before" "$pictures" "$scroll" <<'PY' | tee -a deep.txt
import sys, json
try:
    run = json.loads(sys.argv[1])
except Exception:
    print("::error::Fino in fondo: the long walk never ended (no files/runs/latest.json)"); sys.exit(0)
if str(run["id"]) == sys.argv[2]:
    print(f"::error::Fino in fondo: no new walk was saved for the long page (newest walk: {run['title']}, {len(run['shots'])} shapes)"); sys.exit(0)
pics, scroll = sys.argv[3].split(), sys.argv[4].strip()
shots = {s["shape"]: s for s in run["shots"]}
for k in ["cover-upright", "cover-turned", "main-upright", "main-turned"]:
    s = shots.get(k)
    if s is None:
        print(f"::error::{k}: the long page wasn't walked"); continue
    low = s.get("lower")
    # Its frames are another check's (hiccup.sh): this emulator, with no graphics chip, is slow at all of them
    fs = [f for f in s["findings"] if f["kind"] != "STUTTER"]
    found = "; ".join(f'{f["kind"]} {f["label"][:30]!r} on screenful {f.get("page", 0) + 1}' for f in fs) or "nothing"
    bad = []
    if not low: bad.append("the lists weren't read lower down")
    else:
        if low["screens"] < 2: bad.append(f'only {low["screens"]} screenful read')
        if low.get("interrupted"): bad.append(f'reading was cut short ({low.get("stopped")})')
    if any(f.get("page", 0) == 0 for f in fs): bad.append("something was found at rest, where every row is clean")
    if any(f["label"].startswith("Row ") for f in fs): bad.append("a clean row was flagged")
    deep = [f for f in fs if f.get("page", 0) > 0]
    if not any(f["kind"] == "CUT" and f["label"].startswith("Deep down") for f in deep): bad.append("the cut-off words far down weren't found")
    if not any(f["kind"] == "SMALL" and f["label"] == "Tiny at the end" for f in deep): bad.append("the small tap target at the end wasn't found")
    for p in s.get("pages", []):
        if not p.get("picture") or p["picture"] not in pics: bad.append(f'screenful {p["n"] + 1} has no picture saved')
    read = f'{low["screens"]} screenfuls in {low["lists"]} list(s)' if low else "not read lower down"
    print(("::error::" if bad else "::notice::") + f"{k}: " + ("; ".join(bad) + ". " if bad else "") + f"Read {read}. Found: {found}")
print(("::notice::" if scroll == "0" else "::error::") + f"The list after the walk: scrolled to {scroll or 'nowhere (it never moved)'}; it must be back at 0")
PY

# What reading lower down did, as one annotation
trace=$(timeout 15 adb shell run-as $PKG cat files/fondo-trace.txt 2>/dev/null | head -80)
echo "$trace" >> deep.txt
echo "::warning::Fino in fondo trace:%0A$(echo "$trace" | sed ':a;N;$!ba;s/\n/%0A/g')"

turn 0
adb shell wm size reset; adb shell wm density reset
sleep 3
