# 2026-12-02 — turning the phone sideways is the same app, still playing

The report from the phone was: *changing the screen orientation completely breaks everything, tracks start
playing that you can never stop, the app starts lagging.* All three words of it are in the code, and each one
is a different cause, so the fix is four changes and not one.

Nothing in the app had ever been written for a phone that changes its own screen. A phone destroys a window
and builds a new one whenever its screen changes — turned sideways, split with another app, put in dark mode,
given a bigger font, a keyboard, a language. That is the phone behaving normally. The manifest declared
nothing about it, so a rotation was a destroy and a create, and everything the window owned went with it.

| the symptom | the cause, in the code |
|---|---|
| sound dies mid-track, then a track nobody pressed starts by itself | `MainActivity.onDestroy` called `player.release()`, and the new window's `onCreate` built a second `PhonePlayer` |
| a track that cannot be stopped | `SyncViewModel._streamRequest` is a `StateFlow`, so the last YouTube play order **stands there**; a window that starts reading — a rotation, a screen that came back — is handed it again and `playYouTubeStream` is `prepare()` with `playWhenReady` |
| the bar cannot stop it | the bar works off the window's own session (`playingTrack`, `queue.index`, `finishedHit`), all of it Activity fields, none of it saved: the rebuilt bar has no target for the sound that just started |
| the lag | every rotation left behind a set of player listeners writing a window that is gone, a `PhoneSync` whose socket and reader thread no longer had an owner (`model.init` ran per `onCreate` and replaced it), a volume receiver, a 250 ms ticker, ten flow watchers, and a rebuild of all four pages of the window |
| a crash when a take landed | a take's callback is aimed at the window that pressed it; on a window the rotation destroyed, `player.play(file)` met a **released** ExoPlayer, which answers `IllegalStateException` on the window's own thread |

## The window handles its screen's *size* changes

`app/src/main/AndroidManifest.xml` now declares, on `.MainActivity`:

```xml
android:configChanges="orientation|screenSize|screenLayout|smallestScreenSize|keyboardHidden"
```

The window is framework views laid with weights inside a frame that takes the insets, so a new *size* needs
nothing from the code beyond a re-layout: rotation, split-screen and a foldable unfolding are the window's own
business from here on, and that is the half of the report — the sound, the row, the shuffle, the page — that a
turn sideways used to take away.

The language, its direction, the font size, light-and-dark and the density are deliberately **not** on the
list. On Android 14 and above a change of that kind is handed to the window as a *partial* update with its
resources rewritten underneath it, on the platform's explicit expectation that the app reacts. This window's
`onConfigurationChanged` re-shapes the bar's strip and the player page's lines for a window that has gotten
short (see the landscape note, `voice-2026-12-02-phone-landscape.md`); it has no way to re-solve dp metrics,
insets and theme resources for a screen it is no longer on — the fonts, the density and the theme are baked
into views that are already built. Asking the phone to rebuild the window is the answer for those, and
rebuilding is safe now: the player belongs to the view model, the window's reports on the player are handed
back when it goes, the session is written down and put back, a YouTube play order is played once by the window
that pressed it, and `SyncViewModel.init` is idempotent so a second window does not leave a second socket and
a second timer running behind the first. `R1` is the check on the list, `R11` is the check that a rebuild
touches nothing that is playing, and `R12` is the check on the shape a sideways window lays itself into.

## The player belongs to the view model, not to the window

The player is the app's, built once with the **application** context (an Activity context cannot be, because
a listener can outlive the window it was built from), taken by every window that opens through
`SyncViewModel.playerFor(context)`, and put away in exactly two places: `SyncViewModel.onCleared` — the app
going — and `MainActivity.onDestroy` **when `isFinishing`** — the person leaving. A rebuild is not a leaving.

With the player outliving the window, the window's reports on it have to be detachable, because they write
the window's views. `PhonePlayer.reportErrors`, `reportState`, `reportPlayback` and `reportFinished` each
return an `AutoCloseable` that removes the listener; the window keeps them in `playerHooks` and closes every
one in `onDestroy`. That is the leak the lag was made of.

The gain the volume bar raises above the phone's dial lives on the renderers factory's processor, so it
outlives the window too: a slider set to 130 percent is still 130 percent after the screen turns.

## A play order is played once

`StreamPlay` carries an `order` number the view model increments for each press. The window plays an order
whose number it has not played and remembers the number (`playedStreamOrder`), which is saved with the rest
of the session.

The trigger nobody noticed is the everyday one, not the rotation: `readFlows` watches the flows under
`repeatOnLifecycle(STARTED)`, so a screen going dark, or a switch to another app, cancels the watchers, and
the way back re-subscribes them — and a `StateFlow` hands its standing value to every watcher as it starts.
Every screen-off-and-on in the middle of a YouTube stream was that stream starting again. `R4` is the check
on exactly that pair, and it is the check that would have caught this first.

## The session is written down and put back

`MainActivity.onSaveInstanceState` writes what *this window* is in the middle of, and `restoreSession` /
`applyRestoredPage` put it back before the flows paint: the page a person is standing on (player, Sync, Add
Chain, Settings), the row the bar works on, the row the player is playing, the finished track, the search
tab's finished flag, shuffle, the square's state, the row the search session stands on, the port and shape
the Add Chain page is about to write, the words in the list's search box and whether the box is open, and the
last play order that was played.

The view model keeps what the phone *knows* — chains, tabs, interval, developer mode, "always" — and always
did. What was never kept was what a person is in the middle of, which is the part a rebuild throwing away
feels like: a window that goes back to the player page from the Sync page you were on, with a list with
nothing checked and a bar with nothing to press.

Two rules keep the restore honest:

* The row the bar works on and the row the player is playing are **separate** facts. One press on a row
  stands the bar on it and plays nothing; that row is what the bar's Play takes next. Both are saved, and
  the restore that only knew the playing row lost the bar's target (`R5` caught exactly that).
* `applyRestoredPage` stands `lastShownKey` on the tab the window came back to, because a tab change is the
  only thing that clears the search field, and the flows paint the tab *after* the restore. Without it, the
  words a person typed were cleared by the window's own first paint of its own tab (`R6`).

## The two smaller fixes

`SyncViewModel.init` is idempotent — the window calls it from every `onCreate`, and a phone's `onCreate` is
not one. Re-running it replaced `PhoneSync` with a fresh connection and left the previous one's socket and
reader thread running with nothing owning them, and re-armed the sync timer on top of the armed one
(`initCallsForChecks` and `syncForChecks()` are the seams `R9` reads).

A take that lands on a window that is going away now returns before it writes anything: it has no window to
answer, and the player may be released with it. That is the `IllegalStateException` the rotation used to end
in when it arrived mid-pull.

## The checks — `RotationTest`, R1-R12

`android/app/src/test/kotlin/dev/ytmsd/phone/RotationTest.kt`, Robolectric, with a `CountingPlayer` handed to
the window through `SyncViewModel.playerFactoryForChecks`, and the window's view model named before
`onCreate` through `MainActivity.modelFactoryForChecks`. What is being measured is "was `prepare()` with
`playWhenReady` called again", and no check should have to put a decoder, a file and a speaker on this
machine to read it. `PhonePlayer` and `YouTubeExtractor` are `open` for the same reason `PlayQueue` and
`ChainSync` are testable with no window.

| | what it holds the app to |
|---|---|
| R1 | the manifest hands the window the screen's five **size** changes, in words a reader can see — and hands the language, its direction, the font size, light-and-dark and the density back to the phone, because a window that declares a change it has no handling for keeps the screen it was built on |
| R2 | a rotation leaves the **same window** standing (Robolectric honours `configChanges`, so `onDestroy` is never called), on the same player, unreleased, on the Sync page it was on |
| R3 | a rotation does not start the last stream a second time |
| R4 | a screen going out and coming back does not start it a second time either |
| R5 | across a window that really is rebuilt: the list, the row the bar stands on, the shuffle, the square |
| R6 | so does the page a person was on, and the words in the list's search box, with the box open as it was |
| R7 | a screen change does not put the player away; leaving the app does, and leaves nothing on the view model |
| R8 | a window that goes away leaves **no** reports on the player (it had four) |
| R9 | a second window on the same view model does not re-start it, replace the connection, or re-arm the timer |
| R10 | the last order a person pressed is not pressed again by the window that comes back — and the next press a person makes **is** |
| R11 | a window rebuilt for a new screen is the same window's session on the same player, and touches **nothing** that is playing: no pause, no stop, no release, no second play of the standing file — and `onStop` with `isChangingConfigurations` is what a rebuild is, so leaving the app is the one thing that pauses the track |
| R12 | a phone on a sideways screen keeps its window, its player, its file, its row, its shuffle and its words in the search box, and lays itself for the shape it has: the bar a band (its strip at 24 dp, its controls at the 44 dp floor), the two lines of news on the one row they get, and the list of files the rest of the window |

R3, R4, R5 and R10 each fail on the code as it was before this change; they are the ones that reproduce the
report. R2's same-window assert and R5's list assert are the pair that a future edit to the manifest's list
breaks first.

## Measured on this desk

| check | result |
|---|---|
| `:app:testDebugUnitTest` (all 13 suites) | **152 tests, 0 failures, 0 errors** — `SyncViewModelTest` 28, `SyncPageTest` 20, `PlaybarTest` 16, `PlayQueueTest` 16, `RotationTest` 12, `ChainSyncTest` 13, `TagsTest` 11, `ShuffleTabsTest` 9, `PlayerTabsTest` 8, `RowTapsTest` 8, `PhonePlayerTest` 5, `YouTubeSearchTest` 4, `ParkedWarmTest` 2 |
| `:protocol:test` | **18 tests, 0 failures** — nothing on the wire moved |
| `:app:assembleDebug` | clean; the app builds with the rotation, landscape and pool code in it |
| `:app:compileDebugKotlin` | clean; the only warnings are the ones the build already had (`SOFT_INPUT_ADJUST_*`, `WifiInfo.connectionInfo`, the glyph deprecation in `PlaybarGlyphs`) |
| `:app:assembleDebug :app:testDebugUnitTest :protocol:test` in one invocation | `BUILD SUCCESSFUL in 35 s`, 64 tasks |

`RotationTest` costs about 10 s of that, on the Robolectric the suite already warms. The landscape and shuffle
across tabs work that followed this one is `voice-2026-12-02-phone-landscape.md`; its numbers are in that
document, and `R11` / `R12` above are the rotation checks it grew.

## What this does not do

* **It is not background playback.** The window still pauses the player in `onStop`, and there is no
  foreground service. A phone whose screen goes dark while the app is in front of it keeps playing; a phone
  that goes to another app stops the file and comes back to a paused bar — with the stream now not starting
  by itself, which is the half of the report `R4` proves.
* **Rotation is measured, not run on a phone.** These checks run on this desk's JVM, and R2's same-window
  assert is Robolectric honouring the manifest's list. The turn to do by hand on the emulator is: play a
  file, turn the phone sideways, and the file is still playing, on the same row, with the square and the
  shuffle where they were.
* **A process the system kills mid-playback** is restored by the same saved session, and the player is built
  fresh, because a decoder does not survive its process. The row, the page, the shuffle and the square come
  back; the position inside the file does not.
* `onNewIntent` still returns a relaunch to the player page — a relaunch is a person asking for the app. A
  *rebuild* is not a relaunch, and does not move them.
