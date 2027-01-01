# Collaudo

*The acceptance test and test drive a car gets before it leaves the factory.* Collaudo walks a Cerniera app through every shape the mandate asks for, on the real Fold: the cover and the main screen, each upright and turned, and half-folded. In each shape it takes a picture, reads every list to its end, and flags what is **cut off**, **under a bar**, **too small to tap** or has **taps that overlap**. The result goes to Officina, which shows it on the app's bench and ticks the matching lines of its checklist. A Cerniera app, built to the Bellezza Necessaria mandate on the shared Kit.

## A walk

1. Switch on Collaudo's accessibility service once (Settings › Accessibility › Installed apps › Collaudo). Outside a walk it reads nothing.
2. In Collaudo, choose an app under **Walk an app**. Collaudo opens it, and a small pill low on the glass asks for each shape in turn: hold the phone that way and keep still; the step fills and the phone ticks.
3. Tap the pill to take the shape again; hold it to finish early. The walk ends by itself once every shape is taken, and opens its results.
4. For any other app: add Collaudo's tile to quick settings, then pull down the shade with that app in front and tap the tile.

## What it checks

| Fault | When |
|---|---|
| Cut off | A view past its window or the screen; drawn smaller than it was laid out (its parent clips it); text whose last characters aren't on screen (marked "check the end": Android doesn't say a line was ellipsised) |
| Under a bar | Words or a tap target with more than a third of itself under the status bar, navigation bar or taskbar. After the main screen, the cover is read only once the main screen's taskbar has left it |
| Too small to tap | A tap target under 48 dp either way, unless a larger tap target around it catches the near miss |
| Taps overlap | Two tap targets, neither inside the other, sharing a quarter of the smaller |

The checks are plain Kotlin (`Rules.kt`) with tests run on every build.

## To the end (Fino in fondo)

At rest a shape shows only its first screenful. So once a shape is taken at rest, Collaudo scrolls every list in it (up to six, those that scroll down first) to its end, a screenful at a time, and runs the four checks on each screenful. After each scroll, the row cut by the list's top edge is brought fully into view first, so no row falls between two screenfuls. A fault already found in the shape isn't counted again lower down; a screenful with something new keeps its own picture. Then the list goes back to the top before the next shape is asked for. The pill says "Hold still: reading to the end" meanwhile. Turning the phone or leaving the app stops the reading, says so, and that shape isn't handed to Officina as clean. A list is read for at most 24 screenfuls. Switch it off under Workshop › Read every list to the end. The plain parts are in `Fondo.kt`, tested on every build; the emulator test walks a long page (`FixtureLong`) with two faults far down.

## How it moves (Singhiozzo)

Last in each shape, the app scrolls its own lists (the two largest) down and back at the pace of a brisk flick, and times every frame it draws. Its lateness is added up: more than 10 ms for each second of movement flags the shape as **Stutters** (red). It must stutter twice running, and the better of the two counts, so an interruption from elsewhere on the phone is no fault. A fold or turn that took the app more than 400 ms to draw again is said on a line of its own, **Slow into this shape**, and flags nothing. Frame counts stay folded under The numbers.

Android lets no app see another's frames, so each app times itself: the Kit's `SinghiozzoProvider`, in debug builds only (the ones Officina installs; Google Play's never carry it), answering Collaudo alone by its signing certificate. The glide is the app's too, so nothing on the page is pressed or dragged. An app on an older Kit says **Not timed**. Switch it off under Workshop › Time every scroll. What the frames mean is plain Kotlin (`Singhiozzo.kt`), tested on every build; the emulator test (`tools/hiccup.sh`) walks the long page smooth and with a hiccup in it.

Not timed: lists that draw their own scrolling, live wallpapers, overlays such as Fold Taskbar's bar, and anything drawn on a surface of its own (video). Officina's builds run a little slower than a Play build would.

## Against the last walk (Riscontro)

A walk opens on what changed since the last walk of the same app on an older build (or, if there is none, the walk before), shape by shape: **new**, **gone**, **still there**. A fault is counted once, however many shapes it is in. A shape not walked both times is left out, and so is anything lower down a list that wasn't read to its end both times; the walk says so. A view with no id is known by its class and words, then by its place, so a clock or a reworded button isn't one gone and one new.

Hold a finding to **set it aside**: Meant, False alarm or Later, with a few words if they help. It stays quiet until it gets worse (smaller, more cut off) or turns up in another shape; Later ends with the next build. Everything set aside is under Workshop › Set aside. The matching and the rules are plain Kotlin (`Riscontro.kt`), tested on every build; the emulator test walks the test page as two builds.

Collaudo keeps the newest 24 walks, and never fewer than each app needs to be held against its last build.

## Your home screens (Cornice)

The first row, **Home screens**, walks the widgets themselves: every Cerniera widget where it hangs, on the cover and the main screen, each upright and turned, with your own music, diary and weather in it. In each shape Collaudo waits for each widget to come to rest, takes a picture and checks its words, then turns to the next page where the launcher lets it (otherwise it asks for a swipe). The cards of a stack are read as they come round. A shape is done when every widget the launcher holds has been read; tap the pill when some of them belong to the other screen, which the next walk then knows. Hold the pill to finish.

| Fault | When |
|---|---|
| **Words collide** (red) | The ink of two runs of words overlaps by more than 1.5 dp both ways. Two on one book's jacket may cross by design |
| **Past the frame** (red) | Ink more than 1 dp beyond the widget's edge, or cut away before it reached the glass |
| **Cut short** (red) | Shortened inside a word: "Meeting wi…" |
| **Ends early** (champagne) | Shortened on a whole word: "Meeting with…" |

A widget is a picture, so its words are what the app that drew it says they are: the Kit's `Cornice` notes each word as it is drawn, marks the picture with the widget and size on show, and answers Collaudo alone (known by its signing certificate). A widget that can't say its words, or that wasn't met, is named, and the walk then says "Part read", never "Clean". Not checked: rows of the diary scrolled out of sight. The report you share holds the words it found fault with, so it can hold a diary entry. These walks aren't handed to Officina.

The plain parts are in `Hang.kt`, tested on every build; the walking is in `HomeWalk.kt`. The emulator test (`tools/cornice.sh`) hosts every family widget on a stand-in home screen (`FixtureHome`), beside a test widget with one of each fault and a clean one.

## Results

The two builds share one strip of film, spliced at the crease on the main screen: the build before on the left and this one on the right, or above and below when turned. On the cover, one large frame and a switch between the builds. Faults are outlined by where they stand (rosso: new or come back; champagne: still there; green, in the build before: gone; grey: set aside). Choose a fault and the same view is ringed in every frame where it appears, in both builds. **The numbers** (boxes, sizes, densities) stay folded until opened. **Share the report** gives plain words to paste into a chat.

## Officina

Each walk of a Cerniera app is handed to Officina (an explicit broadcast with Collaudo's identity shared, Android 14+; nothing leaves the phone). Officina shows it on the app's bench and ticks the lines of the app's `FOLD_CHECKS.md` under a heading containing "Shapes" that name only shapes the walk found clean. A shape clean but for what was set aside is handed over as such ("clean, 1 set aside"), never as plainly clean, and setting a finding aside hands the app's newest walk over again. Switch it off under Workshop.

## Limits

- A screen an app keeps private (FLAG_SECURE) comes back black.
- Google Play allows accessibility services only for accessibility tools, so a store release would need another route.
- The emulator has no hinge, so the emulator test walks four shapes; half-folded is walked on the Fold.

## Get the APK

Every build on main is published as a release with `Collaudo.apk`; branch builds are pre-releases. Officina installs it.
