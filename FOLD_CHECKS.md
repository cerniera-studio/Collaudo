# Still to see on the Fold

Things the emulator can't show, checked by hand on the Galaxy Z Fold 8 Ultra.

## The service

- [x] Switching on Collaudo in Accessibility, then Walk an app opens the app with the pill showing
- [x] Outside a walk, nothing: no pill, no ticks

## The walk

- [x] Each shape fills a step and ticks: cover upright, cover turned, main upright, main turned
- [x] Half-folded is recognised from the hinge (the coarse sensor reports about 90°)
- [x] The pill is never in the pictures
- [x] Tap the pill takes the shape again; hold finishes the walk
- [x] The tile walks the app in front, and closes the shade
- [x] An app that never stops moving (Solco's settings, Fold Widgets' previews) is still taken within a few seconds

## The findings

- [ ] Riserva on the main screen turned: Power saving, which the emulator wrongly flagged, is not flagged here
- [x] Bars: the status bar on the cover and the taskbar on the main screen are read as bars
- [ ] A walk begun on the main screen, then folded and turned: nothing on the cover reads as under the taskbar, and the cover shapes are taken without a long wait
- [x] No false "cut off" on long text that wraps normally

## To the end (Fino in fondo)

- [ ] Fold Taskbar on the cover turned: the switches and shape rows below the first screenful are now read, and anything wrong there is found
- [x] While a shape's lists are read, the pill says "Hold still: reading to the end", and each list is back at the top before the next shape is asked for
- [x] A long list (Fold Widgets' settings, Nodo's knots) is read in a few seconds, not tens
- [x] A fault lower down shows its own screenful when chosen in the results
- [x] Turning the phone mid-read stops reading, says so, and the shape isn't counted clean for Officina
- [ ] Switching off "Read every list to the end" in the Workshop gives the old walk, at rest only

## How it moves (Singhiozzo)

- [ ] Walk an app that has the new Kit: after its lists are read, the pill says "Hold still: timing its scroll", the page glides down and back by itself, and ends where it began
- [ ] An app that feels smooth under your thumb says "Scrolls smoothly" in every shape; one you know catches is flagged
- [ ] The numbers give a believable rate (up to 120 Hz) on both screens
- [ ] A fold that visibly pauses says "Slow into this shape"; an ordinary one says nothing
- [ ] An app not yet on the new Kit says "Not timed" and is walked as before

## Against the last walk (Riscontro)

- [x] Walking an app again after a new build opens on what changed, and the counts match what you see in the two builds
- [x] A view with a clock or a count in it reads as still there, not as one gone and one new
- [x] Hold a finding: the sheet rises with its reason, and the keyboard never covers the field or the button
- [x] Main screen upright: the splice between the two builds sits on the crease
- [ ] Main screen turned, and half-folded on its side: the build before above the crease, this one below
- [x] Back closes the question, then the walk, then Collaudo

## Your home screens (Cornice)

- [ ] Walk, Home screens: the home screen comes forward and the pill counts the widgets as they are read
- [ ] Every Cerniera widget on the cover is read, and the results show each hung in its frame with your own music, diary and weather in it <!-- giro: cover -->
- [ ] The same on the main screen, upright and turned <!-- giro: main -->
- [x] Smart Launcher's pages: Collaudo turns them itself, or asks for a swipe and carries on once you do
- [x] A widget stack: each card is read as it comes round, and none is caught half way
- [ ] A word that looks cut or crossed to your eye is in the list, and nothing in the list looks fine to your eye
- [ ] The outlines sit exactly on the words they name

## Officina

- [x] After a walk, the app's bench in Officina shows it, and the matching Shapes checks are ticked

## Shapes

- [x] Cover upright: the list, a walk in a sheet
- [x] Cover turned and main screen: list and walk side by side, each scrolling
