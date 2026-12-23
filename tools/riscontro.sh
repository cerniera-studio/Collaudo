#!/usr/bin/env bash
# Riscontro (20 Dec 2026): the test page walked as two builds. In the second the tiny target is put
# right, a small Reset appears, and the long words are reworded where they stood. The walk must open
# saying exactly that: Reset new in every shape, Tiny gone, the rest still there, the reworded words
# not taken for new. Run after deep.sh, while the service is still bound; results in riscontro.txt.
source tools/emu.sh
: > riscontro.txt

# Each shape is held until Collaudo says it has taken it (files/fondo-trace.txt), not for a set time: after
# the main screen the emulator's launcher can take 15 s or more to clear its taskbar off the cover, and
# Collaudo rightly waits for that (builds 51 and 53 read First and Second as under it, 20 to 22 Dec)
took() { # SHAPE
  for i in $(seq 1 45); do
    timeout 15 adb shell run-as $PKG cat files/fondo-trace.txt 2>/dev/null | grep -q "^$1: taken" && return 0
    sleep 1
  done
  echo "::warning::Riscontro: $1 wasn't taken within 45 s"
}
round() { # EDITION BUILD
  adb shell run-as $PKG rm -f files/fondo-trace.txt
  shape 823x1920 320 0
  adb shell am start -n $PKG/.MainActivity --es walk fixture --ei edition "$1" --ei as-build "$2"
  took cover-upright
  turn 1; took cover-turned
  shape 1503x1568 280 0; took main-upright
  turn 1
  # The walk ends by itself once the fourth shape is taken
  for i in $(seq 1 20); do
    sleep 3
    timeout 15 adb shell run-as $PKG cat files/runs/latest.json 2>/dev/null | grep -q "\"version\":$2[,}]" && return 0
  done
  echo "::error::Riscontro: the walk of build $2 never ended" | tee -a riscontro.txt
}
# What the walk waited for, kept with the result
said_trace() { echo "Walk $1:" >> riscontro.txt; timeout 15 adb shell run-as $PKG cat files/fondo-trace.txt 2>/dev/null | tee -a riscontro.txt; }
round 1 900001; said_trace 1
adb shell run-as $PKG rm -f files/riscontro.json
round 2 900002; said_trace 2
sleep 5; shot riscontro-ended

said=$(timeout 15 adb shell run-as $PKG cat files/riscontro.json 2>/dev/null)
python3 - "$said" <<'PY' | tee -a riscontro.txt
import sys, json
try:
    d = json.loads(sys.argv[1])
except Exception:
    print("::error::Riscontro: the second walk never opened held against the first (no files/riscontro.json)"); sys.exit(0)
print(d["report"])
bad = []
if (d["then"], d["build"]) != (900001, 900002): bad.append(f'build {d["build"]} was held against {d["then"]}')
if d["NEW"] != ["SMALL Reset"]: bad.append(f'new should be Reset alone, got {d["NEW"]}')
if d["GONE"] != ["SMALL Tiny"]: bad.append(f'gone should be Tiny alone, got {d["GONE"]}')
if not any("Reworded" in x for x in d["STILL"]): bad.append(f'the reworded words should still be there, got {d["STILL"]}')
if d["BACK"] or d["OPEN"] or d["ASIDE"]: bad.append(f'nothing should have come back, be left out or set aside: {d["BACK"]} {d["OPEN"]} {d["ASIDE"]}')
if d["left"]: bad.append(f'every shape was walked twice, yet left out: {d["left"]}')
print(("::error::" if bad else "::notice::") + "Riscontro: " + ("; ".join(bad) if bad else d["words"]))
PY
turn 0
adb shell wm size reset; adb shell wm density reset
sleep 3
