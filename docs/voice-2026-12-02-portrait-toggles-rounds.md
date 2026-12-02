# 2026-12-02 — the phone keeps one direction, the two Settings ticks become switches, and every button wears the desktop's rounded box

A person asked for three things on the phone side: keep the app in portrait, put toggle switches
where the Settings page used square ticks, and give the phone's buttons the desktop's rounded
style. All three are in, the checks around the changed parts were rewritten where the old behaviour
they spelled out has moved, and the unit checks stand at 152 passing.

---

## The phone keeps one direction

`android/app/src/main/AndroidManifest.xml` names `screenOrientation="portrait"` on the one activity,
and `orientation` has come out of the `configChanges` list it was in. The list mattered only for the
direction: the activity declared that a turn is its own affair, so the window kept its pages and its
state and re-laid them out sideways. With a portrait-only activity there is no turn to declare, and
leaving the word in would say the activity re-lays out for a direction it is never given. What is left
on the list is the four the platform names for a change of the screen's size, in the order the
manifest declares them - `screenSize`, `screenLayout`, `smallestScreenSize`, `keyboardHidden`, for a
screen split with another app, a foldable unfolding, and the keyboard - and the language, its
direction, the font size, light-and-dark and the density stay off it, where they were.

`MainActivity` also locks the direction at runtime beside the manifest's answer. Early in
`onCreate`, before the view model is initialised and before the window's content is set, the
activity sets `requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED`. The manifest is the
answer the system reads before the window is built; this is the app's own instruction on the way
in, before there is a window to turn, and between the two a turn has nowhere to go.

What that buys, in the words the rotation checks carry: the pages stay upright, the page a person is
reading stays the page they are reading, and a sync in progress and a take in progress are untouched
because nothing is destroyed by a turn at all.

`RotationTest` was rewritten where it spelled out the old behaviour, not extended to ignore it. Its
first check - `the window asks for the screen's size, and hands the rest of its changes back` - read
the manifest's `android:configChanges` line and asked for the four changes the platform names for
"do not rebuild this window for a change of the screen's size", `orientation` among them. It now
reads `android:screenOrientation` out of the same manifest (`manifestText()` takes the file from
wherever a unit test's working directory happens to be) and reads back `portrait`, and the list the
`configChanges` line is asked for has `screenOrientation` on the end of it - which is what the
merged manifest carries, `orientation` having come off the front. The check for a window the phone
has made short - `a window the phone has made short keeps its window, its track, its row, its shuffle
and its search words`, named for the shape and not for a turn - reads the direction back off the
live window, `ActivityInfo.SCREEN_ORIENTATION_LOCKED`, before it lays the rows out and the bar on
them: the app's own request is checked in the same check that checks the shape the request is made
for, on a window that is short because it was never asked to turn.

## The Settings ticks become switches

`developerBox` and `shuffleTabsBox` on `MainActivity` are now `Switch` where they were `CheckBox`,
built with the theme's own `android.R.attr.switchStyle` so the track and thumb are the platform's
and not colours written down here. The behaviour is unchanged in every respect the checks read:
developer mode shows the log entry in full and opens the chain field and the Sync log button, and
hides them when it is off, with the field's text and the box's state kept across a window's
re-creation; "Shuffle across tabs" shuffles the whole set of playlists when it is on and the current
tab alone when it is off, and its value is written to and read back from the saved settings under
the same name as before.

Two things come along with the shape. A switch row on the Settings page asks for the 44 dp touch
floor the page asks of its rows, where a tick row asked for the page's 48 dp row height - a switch's
own box is shorter than a tick box's, so the row is grown to the floor rather than sitting under it.
And `ShuffleTabsTest`'s helper that found a page's tick by its caption now returns a `Switch`,
because the control it is looking for is one; the caption it reads is the caption on the control,
which is why the caption is set on the switch as it was on the tick.


## Every button wears the desktop's rounded box

`android/app/src/main/kotlin/dev/ytmsd/phone/Rounded.kt` is new, and it is the one place the shape is
written down: `Rounded.RADIUS_DP` is 10 dp, the radius the desktop asks its buttons for
(`desktop/yt_msd/ui.py`, `_STYLE`'s `"radius": 10`). Two shapes come out of it.

`Rounded.round(button)` rounds a press that carries a word, and it is called in the three places the
phone builds one: `topButton`, which makes the header's Sync, Cancel Sync and Add Chain;
`fileButton`, which makes a chain card's cross, its Force Sync, its file presses and its Wi-Fi
press, and the Add-chain page's Scan, Connect and Save; and the YouTube tab's Search press. The
bar's transport, volume, shuffle and stop-after, the bar's Open-file, Search-YT, Park, Boost and
Loop row, the tab strip's Play, Shuffle and Stop after, and the Sync log's Clear, Open-log and
Copy-log keep the radii they were painted with before this file existed - 4 dp and 8 dp on the
boxes they sit in - and the comment above `RADIUS_DP` is where that is written down. The dialogs
are the framework's own `AlertDialog`s, and are left as the framework draws them.

`Rounded.glyphChip(button, glyph, size)` makes the box for the three presses that are a glyph and
carry no word: the header's gear, the tab's magnifying glass, and the clear-everything cross inside
the search field. Those are outlined - transparent in the middle, a thin line in the page's foreground
colour, a wash of the same colour under a finger - which is the desktop's outlined press for a box with
no word in it, drawn with the glyph in the box and not beside it. All three drew their glyph as a
compound drawable pinned to the box's top band, and the gear needed a 4 dp margin to be nudged back
onto the line the logo and the Sync press stand on; the glyph now rides in the box's background, which
fills the box and lands the glyph on its middle line, so the margin is gone.

No colour is invented for the fill. The box takes the colour the live theme paints a button's box
with - `android.R.attr.colorButtonNormal`, read out of the theme, with the framework's Material grey
for the day the theme answers with a colour resource the resources cannot name - so the presses keep
the dark theme's grey that `setTheme(Theme_Material_NoActionBar)` gives the app, and only their
corners are the app's own. The outline, the wash and the focus ring come from `DesktopPalette`:
FOREGROUND for the outline and the wash under a finger, `accent` for the ring a focused press
wears - 2 dp on the outlined chips, the 1 dp border on a press that carries a word - which is the
phone's nearest thing to the ring the desktop draws around a focused control.

The shape is a `StateListDrawable` of `GradientDrawable`s, so it answers a press, a focus, a disabled
press, and the resting state on its own. The presses that carry a word keep the word colour the theme
paints them with. The clear-everything cross is the one press that had a colour of its own written
down: it cleared the framework's box and drew its own dark `ColorDrawable` so a white glyph would read
against it, and the glyph was kept legible by switching the box's tint off. The outlined box the
desktop gives a box with no word in it does that job with a border and the page's own dark glyph, so
the dark box, the white glyph and the tint switch are all gone, and the cross reads the way the gear
and the glass read.

The search box keeps its own box. It is a field and not a press, and it keeps the framework's own
focus affordance, the phone's nearest thing to the ring the desktop draws around a focused control;
what it lacked was a floor to sit on - a field asked to hold a single
line without `minLines` is drawn one line short at its bottom edge - so the YouTube tab's box carries
the floor now, and its word size, its padding and its margins are exactly what they were.

One note for whoever builds this on a machine like this one: the platform jar here has no
`android.graphics.ColorUtils` on its compile classpath, and no `TypedValue.TYPE_RESOURCE` either, so
the alpha arithmetic is written out in `Rounded.kt` directly, and the theme's button colour is read by
the `resourceId` the answer carries rather than by a type number.

## What the checks prove

`.\gradlew.bat :app:compileDebugKotlin :app:testDebugUnitTest :app:lintRelease --console=plain` in
`android/`, on the dev profile, with the test task forced to run again: 152 unit checks across 13
suites, 0 failures - `SyncViewModelTest` 28, `SyncPageTest` 20, `PlaybarTest` 16, `PlayQueueTest` 16,
`ChainSyncTest` 13, `RotationTest` 12, `TagsTest` 11, `ShuffleTabsTest` 9, `PlayerTabsTest` 8,
`RowTapsTest` 8, `PhonePlayerTest` 5, `YouTubeSearchTest` 4, `ParkedWarmTest` 2. The rotation suite's
first check, which reads the manifest, and its check for the window the phone has made short, which
reads the window's own request, are both in that count.

`lintRelease` reports 1 error and 98 warnings. The one error is `GestureBackNavigation` on
`MainActivity`'s `onBackPressed` - the phone's own back press, which is in the tree before this change
and is untouched by it. `Rounded.kt`, the two switches and the two rewritten rotation checks add no
finding of their own.

The portrait request does raise two warnings of its own, both on `AndroidManifest.xml:50`:
`LockedOrientationActivity`, which would prefer the app took any orientation, and `DiscouragedApi`,
which says a fixed orientation is ignored in a foldable's flex mode and in a freeform window from
Android 16 - which is the reason `MainActivity.onCreate` locks the window as well as the manifest
asking, and the reason both are accepted rather than argued. The other `DiscouragedApi` is the
timer's `scheduleAtFixedRate` at `SyncViewModel.kt:982`, older than this change. The report is
written outside OneDrive, at `%LOCALAPPDATA%\yt-msd-build\app\reports\lint-results-release.html`;
lint fails the build on the one error, so the combined command above stops at lint, and the unit
checks are the part that speaks for this change - they ran in 37 s on a warm tree, and the lint task
took 1 m 5 s.

## What to look at by eye

Turn the phone sideways: nothing moves, and the page you were reading is the page still in front of
you. Settings: two switches, the log entry in full below them, and the chain field with its
Sync log button. Press Open-file: corners are round, the box darkens under a finger. Press
the gear and the glass: outlined rounded chips, a wash under a press.
Tab to a glyph chip with a keyboard attached: a 2 dp ring in the app's accent colour; a press that
carries a word takes the same colour in the 1 dp border around its box.

## Where this leaves today's two rotation notes

`voice-2026-12-02-phone-rotation.md` made a turn survivable: the player moved to the view model, the
window's session - the page a person is on, the row the bar stands on, shuffle, stop-after, the
search words - is written down and put back, and a YouTube play order is played once by the window
that pressed it. `voice-2026-12-02-phone-landscape.md` laid the sideways window out for the first
time, measured on an 800 x 400 dp window. This note takes the turn away for a phone and leaves both
of those answers standing. The rotation note's session is what a rebuild on a phone standing up
puts back, and its suite is the one that reads today's portrait request out of the manifest and the
window's own lock. The landscape note stays where it is, with its numbers; the window it measured
is the window this note takes away, and the checks that were written for it are the checks that now
read a short window instead.
