# 2026-12-02 — the sideways window, and a shuffle that reaches across the tabs

Two things from the phone, both of them about a window that is not the shape it was built for: **the
landscape layout** (the play bar should be a band and the list of files should get the rest), and **shuffle
across tabs** (a phone whose person asked for it picks out of every chain's files, not the ones on the tab it
is showing). The rotation work this sits on top of is `voice-2026-12-02-phone-rotation.md`: the player belongs
to the view model, the session is written down and put back, and a play order is played once.

## The sideways window, measured before anything was laid for it

The player page is one column, and its list of files is the weighted child. Everything else in the column
takes what it needs and the list gets what is left. Laid out on a sideways window of 800 x 400 dp — Robolectric,
density 1.0, so dp and px are the same numbers, the page's own measured children — the column that had only
ever been laid for a phone standing up spent the window like this:

| the player page's parts | standing up (400 x 800) | sideways, laid for a portrait screen |
|---|---|---|
| the header row (the mark, Sync, the gear) | 61 | 61 |
| the two lines of news | 78 | 78 |
| the tab row (tabs + the search glass) | 56 | 56 |
| the search row, open | 50 | 50 |
| **the play bar** | **104** | **104** |
| the page's own padding, top and bottom | 24 | 24 |
| **the list of files** | **427** | **27** |

27 dp of a 400 dp window is two rows of files. The bar was the worst of it: 104 dp, a quarter of the window,
of which 44 dp is the box the progress strip sits in — a box sized for a thumb reaching the bottom edge of a
phone standing up, and empty air above and below a strip that is 4 dp of groove and 16 dp of handle. The two
lines of news were the other half: each of them measured 41 dp because each was allowed two lines of wrapped
14 sp text, and on a window 800 dp wide neither of them needs a second line.

## What a short window lays itself into

`MainActivity.isShortWindow()` is the rule, and it is a rule about the window's height and not about an
orientation: `resources.configuration.screenHeightDp < SHORT_WINDOW_DP` (480). A phone lying sideways is 340-400;
a window sharing its screen with another app is a half of either axis; a foldable in the half of itself is
under it; a phone standing up is 600 and above.

`applyWindowShape()` runs from `onCreate` (a window that opens sideways is laid sideways from its first
layout) and from `onConfigurationChanged` (the window that is already open is told its size changed, and the
manifest declares that change). It moves three things:

* **The bar's strip** — `Playbar.setBand(compact)`: the strip's box comes down from the 44 dp touch floor
  (`Playbar.MIN_TOUCH_DP`) to `Playbar.STRIP_BAND_DP` = 24 dp, the height the groove and the handle are drawn
  in. The strip's press is taken **along its length**, and in a window that is sideways the length is the wide
  axis, so the press does not need 44 dp of height to be hit. The bar's row of controls keeps its 44 dp floor
  in every shape — a thumb lands on a button from any direction, and a 24 dp button is a button a palm
  presses by accident — and the bar's edges keep their 8 dp / 4 dp padding. The whole of what a short window
  takes back from the bar is the empty air above and below the strip: 104 dp → 84 dp.
* **The two lines of news** — they travel in a block of their own (`statusBlock`). Standing up the block is a
  column, each line full width with up to 2 lines of text, and the pair reads as one block at the top of the
  page. In a short window the block turns side by side: the two lines become two weighted halves of **one
  row**, each capped at 1 line and ellipsised, 78 dp → 41 dp.
* Nothing else. The header, the tab row, the search row and the list of files are laid exactly as they always
  were; the list stays the weighted child, so every dp the bar and the news give up is a dp the files get.

| the player page's parts | standing up | sideways, laid for itself |
|---|---|---|
| the header row | 61 | 61 |
| the two lines of news | 78 | **41** |
| the tab row | 56 | 56 |
| the search row, open | 50 | 50 |
| **the play bar** | 104 (strip 44) | **84** (strip **24**) |
| the page's padding | 24 | 24 |
| **the list of files, search open** | 427 | **84** |
| **the list of files, search closed** | 427 + 50 = 477 | **134** |

So the bar is 21 percent of the sideways window instead of 26, the news is one row instead of two, and the
list goes from 27 dp — two rows of files — to 84 with the search box open and 134 with it closed: 5 rows and
8 rows, on a window nobody asked to be made smaller.

`onConfigurationChanged` touches nothing else on purpose. The session, the page, the row, the shuffle, the
square and the words in the search box are the reason the manifest declares the size changes; a re-layout
that also rebuilt state is the bug the rotation doc is about. The bar's height changing is not a reason to
pause, stop, release, or play anything, and `R12` counts it: `onConfigurationChanged` on a phone that is
playing leaves `pauses`, `stops` and `releases` at zero and `plays` where it was.

`R12` is the check on all of it, on a window opened on `sw360dp-w800dp-h400dp-land`: the same window and the
same player after the phone reports its sideways screen, the same file playing, the same file standing, the
same row index, the same checked row, shuffle on, the words in the search box, one row in the list — and the
shape measured above: the bar under a third of the window, its strip exactly 24 dp, the news block on one
row (≤ 44 dp), and the list of files at least as much of the window as the bar takes.

## Shuffle across tabs: the tick, the pool, and the window that draws out of it

The plan's rule is the desktop's: shuffle picks a file the person has not heard yet. The phone's version of
"the files" is the tab it is showing — one PC's folder — so the ask is what the pool is, and the pool is a
setting.

**The tick.** The Settings page carries a `CheckBox` captioned *Shuffle across tabs* beside developer mode,
and the line under them says `Sync … . Developer mode Off. Shuffle across tabs off.`, in
`ChainSettings.shuffleAcrossWords`. It ships **off**: the person who put on a chain's folder is listening to
that PC's folder, and a shuffle that crossed into another PC's files without being asked takes them out of
the folder they chose. It is the phone's answer and not a session's, so it goes through
`SyncViewModel.setShuffleAcrossTabs` into `ChainStore` — the same store the interval and developer mode live
in — and a window rebuilt on it, or a phone restarted, shuffles the same way. The bar's own line says what
its Next does, out of `PlaybackWords.shuffleWords(shuffled, acrossTabs)`: with the tick on, *"Shuffle across
tabs is on - each Next is a file of any chain tab that has not been played yet."*

The watcher on the tick does **not** repaint the Settings page at startup. It used to, and a startup repaint
of a page that is not the one showing is a page painted for a window that is not looking at it; the page
paints itself from the model when it is shown.

**The pool.** `ShufflePool` (in `PlayQueue.kt`) names a pooled file `chainKey + "\u0000" + file name` — the
chain is named and not implied, because `Sermon 12.mp3` can exist on two PCs and a shuffle that picked by name
alone plays one and checks the row of the other. A chain key is `ip:port:code` and a file name is a file name,
so the two are told apart by the separator and not by shape. The pool is **every chain tab's files, in the
order the tabs are in**, built from the phone's own folders — the files this phone is holding — and the
YouTube search tab is never in it, because its rows are the words a search answered with and a shuffle that
picked one would be a shuffle whose Next asks an extractor. The words in the search box narrow the pool: a
person who typed `three` and presses Next is asking for a file the word names out of the pool, not for a file
their screen is hiding, and taking the word away opens the pool back up.

**The window draws out of it.** `reseedSession()` seeds the session from the rows the view model is showing,
and from the pool when the phone is pooled, keeping the file the session stands on
(`standingChainKey()`, `standingIsOnTheShownTab()`). Four behaviours follow from it:

* A **row press** in a pooled session stands the bar on that row's *place in the pool* (`sessionIndexForRow()`),
  not on the row's number: with the tabs in recency order the Front Room's first row is not the pool's first
  place, and a bar that took the row's number has a Next that skips to the wrong file and a Play that plays a
  file nobody pressed.
* A **bar Next** that lands on another chain's file **moves the window to that chain's tab**, checks the file's
  row, and shows that chain's rows; Previous walks back the same way. The list always shows one chain's files,
  so the window goes to the list of the file it is playing.
* **Moving the tick** — on, off — moves the session between the pool and its tab's rows *standing on the file
  it stood on*: the playing file, the standing file and the checked row all survive the press of the setting.
* A **window rebuilt** on a pooled session — a rotation, a slept screen, a system kill — comes back on the tab
  of the file it is playing (not the tab it last showed, when a person pressed a tab of their own mid-track),
  with its place in the pool, the pool itself, and the row checked.

**A word typed into the search box does not take the standing track away.** `PlayQueue.reseed(names, keep)`
takes a new list that does not hold the standing file and puts that file on **at the end of it**. The rows on
the screen keep the numbers they had, the standing file is the one extra name, and a Next that has walked the
visible rows comes back around to it. `pickedAt()` reads the session's own list (`queue.names`) and maps a
plain file name to the shown row, so pressing a row, a bar Play and a bar Next all walk the same list the
session walks. A session that answered a narrowing by standing on nothing was a bar that had stopped knowing
what it was playing — which is what a rotation did to a phone with a search word typed in.

## The checks

`android/app/src/test/kotlin/dev/ytmsd/phone/ShuffleTabsTest.kt` — 9 checks, Robolectric, two chains with
their files on the phone, the tests named in the words a person uses: the tick on the Settings page and off
for a phone that has never been asked; the tick kept through `ChainStore` and through a window rebuilt;
shuffle with the tick off drawing out of its own tab and only that tab; with the tick on drawing out of every
chain tab in the order the tabs are, never the search tab; the words in the search box narrowing the pool and
opening it back up; a shuffle that lands on another chain's file moving the window to that tab, checking the
row and playing it, and Previous walking back; a row press standing the bar on the row's place in the pool
(with the check proving the place is not the row's number); the tick moving the session onto the pool and back
standing on the file it stood on; a window rebuilt on a pooled session coming back on the tab of the file it
is playing.

`RotationTest` grew to 12. `R11` (*a window rebuilt for a new screen does not touch the sound it is playing*)
rebuilds the window through `onPause` → `onStop` → `onSaveInstanceState` → `onDestroy` → `onCreate` on the same
view model and reads the same Activity, the same player, the same playing file, the same queue index, the same
checked row, the same live player hooks — and `pauses`, `stops`, `releases` and `plays` all still zero; then
leaves the app, and the pause arrives, which is the pair that tells a rebuild from a leaving. `R12` is the
sideways window above.

`PlayQueueTest` grew to 16 with the narrowed list: the standing track is appended at the end, the visible rows
keep their places, and a Next walks the visible rows and comes back around to the standing track.
`SyncPageTest` holds the Settings line's words (*"… Developer mode Off. Shuffle across tabs off."*) where they
always held them.

## Measured on this desk

| check | result |
|---|---|
| `:app:assembleDebug` | **BUILD SUCCESSFUL** — the APK builds with the shape code in it |
| `:app:testDebugUnitTest` | **152 tests, 0 failures, 0 errors** over 13 suites — `SyncViewModelTest` 28, `RotationTest` 12, `SyncPageTest` 20, `PlaybarTest` 16, `PlayQueueTest` 16, `ChainSyncTest` 13, `ShuffleTabsTest` 9 (new), `TagsTest` 11, `PlayerTabsTest` 8, `RowTapsTest` 8, `PhonePlayerTest` 5, `YouTubeSearchTest` 4, `ParkedWarmTest` 2 |
| `:protocol:test` | **18 tests, 0 failures** — nothing on the wire moved |
| the whole thing in one invocation | `BUILD SUCCESSFUL in 35 s`, 64 tasks |

The landscape numbers in the tables above are measured, not designed: they came out of the page's own
`measure` at 400 x 800 and 800 x 400 on Robolectric's density-1.0 screen, dumped from a temporary check that
was run, read, and taken out again. `R12` asserts the shape they describe, so they cannot drift out of date in
silence.

## What this does not do

* **It is measured on this desk, not run on a phone.** The band, the one-row news block and the list's share
  are Robolectric measurements of the window's real views. What to do by hand on the emulator: play a file,
  turn the phone sideways, and the file is still playing, the bar is a band, and the list has more than two
  rows in it.
* **It is a shape, not a landscape layout file.** There is no `-land` resource, no second layout, and nothing
  is rebuilt when the shape changes: the same views are re-laid, which is why the sound, the session, the page
  and the search words are untouched, and why a shape change cannot cost a player.
* The rule is the window's **height**, so a split-screen phone and a foldable in the half of itself get the
  band too, at the same 480 dp. A square-ish window (a tablet in the middle of its rotation) is over it and
  keeps the portrait bar.
* The bar's controls stay 44 dp in every shape, the header, tab row and search row are unchanged, and the
  strip keeps its 0-10000 axis, its press-to-seek and its scrub painting: only its box moves.
* **The pool is the files this phone is holding.** A chain tab whose files have not been taken to the phone
  has no rows in the pool. The pool is built from the phone's folders, the way the tabs' lists are.
* **It is not background playback.** The window still pauses the player in `onStop` when the phone is really
  being left, and there is no foreground service (see the rotation doc).
