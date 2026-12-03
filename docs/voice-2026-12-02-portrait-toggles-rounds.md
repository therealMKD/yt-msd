# 2026-12-02 — the phone keeps one direction, the two Settings ticks become switches, and every button wears the desktop's rounded box

A person asked for three things on the phone side: keep the app in portrait, put toggle switches
where the Settings page used square ticks, and give the phone's buttons the desktop's rounded
style. All three are in, the checks around the changed parts were rewritten where the old behaviour
they spelled out has moved, and the unit checks stand at 156 passing.

The same person then looked at what the three produced and asked for the shape to be pulled back: the
outlines off the Settings gear and the search glass, because a box is only worth rounding where there
is a background to round; the corners a quarter smaller, because they had gone massive; and the
switches drawn the way a phone's own settings screens draw a thing with two sides - a body, and a
circle the body's own height - and not as Android's groove with a knob standing above it, which is the
look that makes an app read as a generic Android app. Those are in too, and the sections below say
where each of them is written down.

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

`developerBox` and `shuffleTabsBox` on `MainActivity` are now `Switch` where they were `CheckBox`, and they
are drawn by the new `android/app/src/main/kotlin/dev/ytmsd/phone/Toggle.kt` - its `ToggleSwitch` class - and
not by the platform's switch style. The framework's switch is a groove with a knob standing above it - the knob
taller than the groove, the groove thin, both painted with the theme's accent - and that is the shape that
makes a screen of Android switches read as Android's, which is the look the person asked to be away from.

The framework cannot be asked for the shape that was asked for. The setting that puts a knob *inside* its body
is `setThumbTrack`, and `setThumbTrack`, `setThumb` and `setTrack` are not in the public API - `javap` on
`android-36`'s `android.jar` answers `setThumbDrawable`, `setTrackDrawable` and `setSplitTrack`, and no
thumb-track - and with the public API alone a knob is drawn travelling the whole width of the groove and
ending outside it. So `ToggleSwitch` is a `Switch` that draws its own shape. It keeps everything the window and
the checks read off a switch - its label, its press, its checked state, its `Switch` accessibility class, and
the watcher that puts a tick where the model ended up - it puts the framework's groove and knob away
(`setTrackDrawable(null)`, `setThumbDrawable(null)`), and it draws in their place: a body 51 dp by 27 dp with
its corners the body's own half-height, the groove's grey (`DesktopPalette.GROOVE`) with the setting off, the
app's accent with it on and the desktop's disabled grey with nothing to switch; and a white circle 27 dp across
- the body's own height, so it fills the body from its top edge to its bottom edge and is not a knob standing on
a groove. The circle travels the width the body has over it, 24 dp, in 150 ms. The room the label is measured
in is widened by the body and a 12 dp gap (`getCompoundPaddingRight`), the `ON`/`OFF` words a framework switch
draws inside its body are switched off - the circle's place is what says which side a setting is on - and the
label rides on the body's middle line.

Two things come along with the shape. The body is 27 dp tall and the 44 dp touch floor every press in
this app stands on is the row's height, so it is the row that carries it -
`column.addView(developerBox, LinearLayout.LayoutParams(MATCH_PARENT, dp(44)))` - with the body centred
in it, where the first pass grew the control's own minimum to the floor. And `ShuffleTabsTest`'s helper
that found a page's tick by its caption now returns a `Switch`, because the control it is looking for is
one; the caption it reads is the caption on the control, which is why the caption is set on the switch
as it was on the tick.

The behaviour is unchanged in every respect the checks read: developer mode shows the log entry in full
and opens the chain field and the Sync log button, and hides them when it is off, with the field's text
and the box's state kept across a window's re-creation; "Shuffle across tabs" shuffles the whole set of
playlists when it is on and the current tab alone when it is off, and its value is written to and read
back from the saved settings under the same name as before. `PhoneStyleTest`'s last check presses the
switches drawn this way and reads the setting back, so the shape is proved not to have cost the press.


## Every button wears the desktop's rounded box

`android/app/src/main/kotlin/dev/ytmsd/phone/Rounded.kt` is new, and it is the one place the shape is
written down. `Rounded.RADIUS_DP` is **7.5 dp**. The desktop's `QPushButton` corner is 4 px on a box
about 28 px tall (`ui/stylesheet.py:114-119`) - 14 percent of the box it rounds - and the first pass
here scaled the corner up by the phone's 44 dp touch floor and drew 10 dp, which is 23 percent of a
press and reads on a phone as a press modelled in clay. A quarter off it is 7.5 dp, 17 percent, nearer
the desktop's own proportion. (`desktop/yt_msd/ui.py`'s `_STYLE` carries `"radius": 10`, which is the
number the first pass copied without carrying the desktop's box height with it.) Two shapes come out
of the radius.

`Rounded.round(button)` rounds a press that carries a word, and it is called in the three places the
phone builds one: `topButton`, which makes the header's Sync, Cancel Sync and Add Chain;
`fileButton`, which makes a chain card's cross, its Force Sync, its file presses and its Wi-Fi
press, and the Add-chain page's Scan, Connect and Save; and the YouTube tab's Search press. The
bar's transport, volume, shuffle and stop-after, the bar's Open-file, Search-YT, Park, Boost and
Loop row, the tab strip's Play, Shuffle and Stop after, and the Sync log's Clear, Open-log and
Copy-log keep the radii they were painted with before this file existed - 4 dp and 8 dp on the
boxes they sit in - and the comment above `RADIUS_DP` is where that is written down. The dialogs
are the framework's own `AlertDialog`s, and are left as the framework draws them.

`Rounded.glyphOnly(button, glyph, size)` draws the three presses that are a glyph and carry no word:
the header's gear, the tab's magnifying glass, and the clear-everything cross inside the search field.
They carry their glyph and **no box at all** - no fill and no border in any state - because a box is
drawn, and so rounded, only where there is a background to round, and these have none. The first pass
gave them the desktop's outlined press, a transparent middle with a thin line around it; the line is
gone. What is left is the shape the phone had before `Rounded.kt` existed - the framework's grey box
cleared away - with the desktop's `btn_hover` wash put back under a finger and under a keyboard focus,
because a press with no box and no answer to a touch is a press that says nothing at all. All three
still draw their glyph in the button's *background* and not beside it: a compound drawable with no
caption draws in the box's upper band, which is how the glass came to sit above the tab captions it
shares its row with and why the gear needed a 4 dp margin, and a background lands the glyph on the
middle line, so the margin stays gone.

No colour is invented for the fill. The box takes the colour the live theme paints a button's box
with - `android.R.attr.colorButtonNormal`, read out of the theme, with the framework's Material grey
for the day the theme answers with a colour resource the resources cannot name - so the presses keep
the dark theme's grey that `setTheme(Theme_Material_NoActionBar)` gives the app, and only their
corners are the app's own. The wash and the focus ring come from `DesktopPalette`: `HOVER` for the wash
a glyph press puts under a finger and under a keyboard focus, and `accent` for the ring a press that has
a box wears when a keyboard stands on it - the 1 dp border around its box, which is the phone's nearest
thing to the ring the desktop draws around a focused control. The 2 dp ring the first pass drew around
the glyph presses went away with their outlines.

The shape is a `StateListDrawable` of `GradientDrawable`s, so it answers a press, a focus, a disabled
press, and the resting state on its own. The presses that carry a word keep the word colour the theme
paints them with. The clear-everything cross is the one press that had a colour of its own written
down: it cleared the framework's box and drew its own dark `ColorDrawable` so a white glyph would read
against it, and the glyph was kept legible by switching the box's tint off. The dark box, the white
glyph and the tint switch are all gone: the cross is drawn the way the gear and the glass are, the
page's own glyph colour with no box behind it, on the page's own dark window.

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
`android/`, on the dev profile, with the test task forced to run again: 156 unit checks across 14
suites, 0 failures - `SyncViewModelTest` 28, `SyncPageTest` 20, `PlaybarTest` 16, `PlayQueueTest` 16,
`ChainSyncTest` 13, `RotationTest` 12, `TagsTest` 11, `ShuffleTabsTest` 9, `PlayerTabsTest` 8,
`RowTapsTest` 8, `PhonePlayerTest` 5, `YouTubeSearchTest` 4, `PhoneStyleTest` 4, `ParkedWarmTest` 2. The
rotation suite's first check, which reads the manifest, and its check for the window the phone has made
short, which reads the window's own request, are both in that count; so are the four checks of
`PhoneStyleTest`, which read the corner off a box that has a background, read the gear, the glass and the
clear cross as a glyph over a space that is transparent until a finger or a focus ring washes it, read the
two Settings switches as a body and a circle the body's own height - the three colours the body is drawn
in, the width the circle travels, the framework's groove and knob answered for as gone, the 44 dp standing
on the row and not on the body - and press the two switches to prove the shape has not cost the press.

A check that sampled the pixels a switch paints was written, run, and taken out. `Robolectric 4.15.1`'s
canvas on this desktop paints a `drawRect` and leaves a `drawRoundRect`, a `drawOval` and a `drawPath`
unpainted, so a bitmap painted by `ToggleSwitch.onDraw` comes back empty of everything the drawing is.
The toggle's shape is therefore checked as the numbers the drawing works from - the width, the height,
the radius, the travel, the three colours - which is what the drawing is written out of; the paint itself
is for the phone to show.

`lintRelease` reports 1 error and 98 warnings, and `lintDebug` reports the same 1 and 98. The one error is
`GestureBackNavigation` on
`MainActivity`'s `onBackPressed` - the phone's own back press, which is in the tree before this change
and is untouched by it. `Rounded.kt`, `Toggle.kt`, the two switches, `PhoneStyleTest` and the two rewritten
rotation checks add no finding of their own.

The portrait request does raise two warnings of its own, both on `AndroidManifest.xml:50`:
`LockedOrientationActivity`, which would prefer the app took any orientation, and `DiscouragedApi`,
which says a fixed orientation is ignored in a foldable's flex mode and in a freeform window from
Android 16 - which is the reason `MainActivity.onCreate` locks the window as well as the manifest
asking, and the reason both are accepted rather than argued. The other `DiscouragedApi` is the
timer's `scheduleAtFixedRate` at `SyncViewModel.kt:982`, older than this change. The report is
written outside OneDrive, at `%LOCALAPPDATA%\yt-msd-build\app\reports\lint-results-release.html`;
lint fails the build on the one error, so the combined command above stops at lint before the unit
checks run. Run on its own - `:app:compileDebugKotlin :app:testDebugUnitTest`, then
`:app:lintDebug :app:lintRelease --continue` - the checks ran in 50 s on a warm tree, and the two lint
tasks in 21 s.

## What to look at by eye

Turn the phone sideways: nothing moves, and the page you were reading is the page still in front of
you. Settings: two toggles - a grey body with a white circle the body's own height standing at its left
end, the body in the app's accent colour with the circle at its right end when the setting is on - the
log entry in full below them, and the chain field with its Sync log button. Press Open-file: the
corners are rounded, a quarter off what they were, and the box darkens under a finger. Press the gear,
the glass and the clear cross: a glyph on the page with nothing around it, and a wash where the finger
was. Tab to a press that carries a word with a keyboard attached: a 1 dp border in the app's accent
colour around its box; tab to a glyph press and it takes the same wash a finger leaves.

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
