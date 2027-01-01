#!/usr/bin/env bash
# Cornice (24 Dec 2026): the home screens walked. Collaudo's own page stands in for the launcher, hosting real
# widgets through AppWidgetHost on several pages. On the first, a test widget with one of each fault, and beside
# it a clean one; after them every family widget whose app is installed (widgets/*.apk). In each of the four shapes
# the faults must all be found, the clean widget left alone, every page turned to and every widget read. Then the
# phone's real launcher is walked, with no family widget on it: it must say so, not pass it for clean.
# Results in cornice.txt. It has an emulator of its own, booted at a phone's size: Android caps a
# widget's pictures by the screen it booted with, and on the others' small one real widgets were refused.
source tools/emu.sh
: > cornice.txt
adb install -r Collaudo.apk
for a in widgets/*.apk; do [ -s "$a" ] && adb install -r "$a"; done
adb shell appwidget grantbind --package $PKG --user 0
adb logcat -c
adb shell settings put system accelerometer_rotation 0
for k in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $k 0; done
shape 823x1920 320 0
adb shell settings put secure enabled_accessibility_services $PKG/$PKG.Probe
adb shell settings put secure accessibility_enabled 1
# The test widget is switched on by the app itself; Android tells launchers of it some seconds later
adb shell am start -W -n $PKG/.MainActivity --ez fixture-widget true
for try in $(seq 1 20); do adb shell dumpsys accessibility | grep -q "$PKG/.Probe\|$PKG/$PKG.Probe" && break; sleep 1; done
sleep 25
say() { echo "$1" | tee -a cornice.txt; }
# Google's own launcher has no part in the walk of the stand-in, and was behind every stall of it: on the main screen it
# takes its taskbar away and back without end, until it stops responding, turns the display back or runs out of memory
# (builds 90, 94, 102, 106). Off until its own turn, at the end.
LAUNCHER=com.google.android.apps.nexuslauncher
if [ "$PROVOKE" != 1 ]; then adb shell pm disable-user --user 0 $LAUNCHER; sleep 4; else
  # PROOF ONLY: the launcher frozen and poked until Android says so, its dialog left up; then the walk begun beneath it
  adb root; sleep 4; adb wait-for-device; sleep 2
  adb shell input keyevent KEYCODE_HOME; sleep 4
  adb shell kill -STOP $(adb shell pidof $LAUNCHER)
  adb shell input tap 400 300
  for k in $(seq 1 25); do adb shell dumpsys window windows | grep -q "Not Responding" && break; sleep 2; done
  adb shell dumpsys window windows | grep -oE "Not Responding: [a-z.]+" | head -1 | sed 's/^/::notice::PROVOKED /'; shot cornice-provoked
fi
took() { # SHAPE
  for i in $(seq 1 300); do
    timeout 15 adb shell run-as $PKG cat files/fondo-trace.txt 2>/dev/null | grep -q "^$1: taken" && return 0
    [ $((i % 10)) = 0 ] && steady
    sleep 1
  done
  say "::warning::Cornice: $1 wasn't taken within 300 s"
}
latest() { for t in $(seq 1 10); do o=$(timeout 15 adb shell run-as $PKG cat files/runs/latest.json 2>/dev/null); case "$o" in "{"*) echo "$o"; return;; esac; sleep 2; done; }

adb shell run-as $PKG rm -f files/fondo-trace.txt
[ "$PROVOKE" = 1 ] || shape 823x1920 320 0
adb shell am start -n $PKG/.MainActivity --es walk fixture-home
sleep 4; shot cornice-pill
took cover-upright; turn 1; took cover-turned
shape 1503x1568 280 0
[ "$PROVOKE" = 1 ] && { adb shell settings put system user_rotation 1; echo "::notice::PROVOKED the display turned away"; }
took main-upright
turn 1; took main-turned
sleep 6; shot cornice-ended
# If a shape was never finished, end the walk with what it has, so there is something to read
adb shell am start -n $PKG/.MainActivity --es walk stop >/dev/null; sleep 6
latest > cornice.json
id=$(python3 -c "import json;print(json.load(open('cornice.json'))['id'])" 2>/dev/null)
pics=$(timeout 15 adb shell run-as $PKG ls files/runs/$id 2>/dev/null | tr -d '\r')
mkdir -p cornice-pages
for f in $pics; do case "$f" in *.jpg) adb exec-out run-as $PKG cat files/runs/$id/$f > "cornice-pages/$f";; esac; done
{ echo "Trace:"; timeout 15 adb shell run-as $PKG cat files/fondo-trace.txt; } >> cornice.txt
installed=$(for p in com.fergusonconsultancy.foldwidgets com.cerniera.nodo com.cerniera.dorso com.cerniera.riserva; do adb shell pm path $p >/dev/null 2>&1 && echo -n "$p "; done)
python3 - "$pics" "$installed" <<'PY' | tee -a cornice.txt
import sys, json
pics, installed = sys.argv[1].split(), sys.argv[2].split()
try: run = json.load(open("cornice.json"))
except Exception: print("::error::Cornice: the walk never ended"); sys.exit(0)
if run["package"] != "home-screens": print(f'::error::Cornice: the newest walk is of {run["title"]}'); sys.exit(0)
print("Builds:", run["builds"])
shots = {s["shape"]: s for s in run["shots"]}
for k in ["cover-upright", "cover-turned", "main-upright", "main-turned"]:
    s = shots.get(k)
    if s is None: print(f"::error::{k}: the home screen wasn't walked"); continue
    hung, bad = s.get("hung", []), []
    own = [h for h in hung if h["title"] == "Test widget"]
    by = {h["key"]: [f["kind"] for f in s["findings"] if f["key"].startswith(h["key"] + ":")] for h in own}
    full = [x for x in by.values() if x]
    if len(own) != 2: bad.append(f"{len(own)} of the two test widgets were read")
    if sorted(full[0] if full else []) != ["COLLIDE", "EARLY", "PAST", "SHORT"]: bad.append(f"the faults found were {full}")
    if len(full) > 1: bad.append("the clean widget was flagged")
    if any(h["why"] for h in own): bad.append(f"unread: {own}")
    if installed and not s.get("pages"): bad.append("no page was turned to")
    for line in filter(None, (s.get("note") or "").split("\n")):
        # An app whose build is from before Cornice is said, not failed
        if "say its words yet" in line: print(f"::warning::{k}: {line}")
        else: bad.append(line)
    for p in [s["picture"]] + [p["picture"] for p in s.get("pages", [])]:
        if p not in pics: bad.append(f"no picture {p}")
    print(("::error::" if bad else "::notice::") + f"{k}: " + ("; ".join(bad) + ". " if bad else "") + f'{len(hung)} widgets on {len(s.get("pages", [])) + 1} pages: ' + ", ".join(h["title"] for h in hung))
    for f in s["findings"]: print(f'   {k} {f["kind"]} {f["label"]} ({f["detail"]}) {f["box"]}')
if "half-folded" in run["missed"]: print("::error::Half-folded was asked for")
PY

# How the walk reads, in each shape. am start alone: a force-stop would unbind the service
for s in "cover-upright 823x1920 320 0" "cover-turned 823x1920 320 1" "main-upright 1503x1568 280 0" "main-turned 1503x1568 280 1"; do
  set -- $s; shape "$2" "$3" "$4"
  adb shell am start -W -n $PKG/.MainActivity --es open latest >/dev/null; sleep 5; shot "cornice-$1"
done

# The real launcher, with no family widget on it
adb shell run-as $PKG rm -f files/fondo-trace.txt
shape 823x1920 320 0
adb shell pm enable --user 0 $LAUNCHER; sleep 2
adb shell input keyevent KEYCODE_HOME; sleep 15; unblock
adb shell am start -n $PKG/.MainActivity --es walk home-screens
took cover-upright; shot cornice-launcher
timeout 15 adb shell run-as $PKG cat files/fondo-trace.txt >> cornice.txt
# Ended by hand, keeping what it has; its results open, so the next walk isn't begun beneath them
adb shell am start -n $PKG/.MainActivity --es walk stop >/dev/null; sleep 8
latest | python3 -c "
import sys, json
r = json.load(sys.stdin); s = r['shots'][0]
ok = r['package'] == 'home-screens' and not s['hung'] and 'No Cerniera widgets' in s.get('note', '')
print(('::notice::' if ok else '::error::') + 'The real launcher, with none of the widgets on it: ' + repr(s.get('note')))" | tee -a cornice.txt
adb logcat -d > cornice-log.txt
if crashed; then say "::error::Collaudo crashed"; fi
if grep -q "::error::" cornice.txt; then exit 1; fi
exit 0
