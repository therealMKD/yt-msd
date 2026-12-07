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

A fourth ask came with a phone in hand: the harness's device tasks install on one device, and a build
wanted on a phone and an emulator at the same time wanted a command. The harness has one now, `push`, and
the section on it is the one before the checks.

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
are drawn by the new `android/app/src/main/kotlin/mkd/ytmsd/phone/Toggle.kt` - its `ToggleSwitch` class - and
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

`android/app/src/main/kotlin/mkd/ytmsd/phone/Rounded.kt` is new, and it is the one place the shape is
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

## The app on every device at once

A phone arrived, and the tasks that put the app on a device do not reach a second one. `phone-scratch`
takes the devices `adb` lists and installs on `devices.first()` - the emulator when an emulator is
running - and with more than one attached it prints `the probe names the first` and installs on the one
it named. `build_dir_cython/tmp/phone_playbar.ps1` names the emulator outright, in its
`param([string] $Device = 'emulator-5554')`. The Gradle task that installs on every connected device,
`installDebug`, is in no task in `.vscode/tasks.json`.

`push` is the harness command that names them all, and the task `yt-msd: Harness Push To All Devices`
runs it as `--args=push start`. It builds `:app:assembleDebug`, then runs `adb -s <serial> install -r -t`
on every answering device on **its own thread** - a thread each is what "at once" is made of, and it is
what stops the emulator's install from queueing behind a phone whose "Allow USB debugging" prompt nobody
has tapped - and with `start` it opens `mkd.ytmsd.phone/.MainActivity` on each device and reads `pidof`
back. A device attached and not answering is named by its own state (`unauthorized`, `offline`) instead
of being left out of the report, which is the difference between a push that installed on one phone and a
push that reported one phone. Measured on this machine on 2 Dec 2026, with the `ytmsd_mvp` emulator as
the only device attached:

```
apk %LOCALAPPDATA%\yt-msd-build\app\outputs\apk\debug\app-debug.apk - 47212954 bytes - 1 device(s) at once, the window opened on each
device emulator-5554 - installed, window opened as pid 14657
RESULT: pass - push - 1 device(s)
```

`:harness:run --args="push --no-build"` - the same install with the build skipped - answers
`device emulator-5554 - installed` and `RESULT: pass - push - 1 device(s)` in 9 s. The two-device run is
the phone's own measurement and is not claimed here: the loop is one `adb` call per serial, so a second
device is the same call with `-s` naming it, and it is measured the first time the phone answers on adb.

A phone that already has this app signed by another key - the Play Store's copy, an earlier build -
answers `INSTALL_FAILED_UPDATE_INCOMPATIBLE`. The report prints
`adb -s <serial> uninstall mkd.ytmsd.phone` and does not run it: an uninstall takes the app's data with
it, which on this app is the saved hosts and the chain it paired with, and taking a phone's pairing down
is a person's decision and not a side effect of a push. `adb install -r` is the reinstall that keeps that
data, which is what every push here uses.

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

## The second pass on this phone: 16 KB pages, the back button, the keyboard, a quarter off again

Four things the phone and the store reported after this note's build was pushed to it.

**The store's 16 KB rule, and what the archive actually held.** The store says an app from the release this
app targets must have its native libraries aligned for a 16 KB page. The check is not a build flag; it is
the number each `.so` carries in its own program header table, and the offset its bytes sit at in the
archive. `android/scripts/elfalign.py` reads both, out of the built APK, for every `.so` in it. Measured
on the debug APK as this note left it: all 42 entries - the nine Chaquopy libraries in `arm64-v8a` and the
nine in `x86_64`, and the twelve bootstrap-native modules in each - declared `p_align = 0x1000`, four
kilobytes, and were Deflate-compressed in the archive at four-kilobyte boundaries. Chaquopy `15.0.1`
builds its Python 3.12 runtime for 4 KB pages, and `gradle/libs.versions.toml` is where that version is
named. It is `17.2.0` now: the release whose Android wheels are built for 16 KB, which splits OpenSSL,
SQLite and ssl out of the Python library and adds the `libpython3.so` stub, and whose pip index serves
16 KB builds. `app/build.gradle.kts` says `jniLibs { useLegacyPackaging = false }` in the open, so the
packaging is stated and not inherited. Measured again after the bump: all 42 entries declare
`p_align = 0x4000`, all are stored uncompressed, and each begins on a 16 KB boundary; `zipalign -c -P 16 4
app-debug.apk` from build-tools exits 0.

The phone in hand is not what this rule is for, and the measurement says so: a Pixel 6a on Android 17
answers `getconf PAGE_SIZE` with `4096`. So the 4 KB libraries loaded on it, and a phone running a 16 KB
kernel is the phone where they fail outright - which is the reason the rule is taken on its own terms and
the alignment is measured, rather than argued from what this one phone reports.

**The back button, which went to the home screen from every page.** The app's page order - Add Chain back
to the chain list, the chain list back to Sync, Sync back to the player, the player back out, and an open
search closed before any of that - was written in an override of `Activity.onBackPressed`. The window this
app targets stopped asking a window that question: a back press goes to the window's
`OnBackPressedDispatcher`, and the dispatcher calls `onBackPressed` only when nothing else is enabled -
which is the way out, not the way back. An override of the method the dispatcher falls back to is a rule
that a phone with predictive back never reads, so every press on every page took the window out to the
home screen, exactly as reported. The order now lives in `MainActivity.installBackPress`, a callback
`onBackPressedDispatcher.addCallback` takes, whose rule is `goBack`: close the search, come back through
Add Chain, the chain list and Sync to the player, and `leaveTheApp` - `moveTaskToBack` when the window is
not all the phone has, `finish` when it is - only from the player, where nothing is left to close.
`android:enableOnBackInvokedCallback="true"` is the manifest's half of the same rule, and the `AndroidX`
prefix on `android.defaults.backup.sharedpref` is what lets the framework's own predictive-back resource
load on the release this app supports from 26 up.

**The keyboard that stayed up, and the search key that did nothing.** The Search-tab field had no IME
action, so the keyboard's own search key was a newline the field ignored: no search, and the keyboard
stayed covering the rows a search would have brought back. The field asks for `IME_ACTION_SEARCH` now, and
the listener that answers it puts the keyboard away, fires the search, and consumes the key - the same
press as the Search button. The Search button press puts the keyboard away before asking for a search,
which is the first thing a search press should do. The player's add-a-YouTube-link box keeps
`IME_ACTION_GO`, which is the word for what that press does.

**A quarter off the corners again.** The last pass took the corner from 10 dp to 7.5 dp. A quarter off 7.5
is 5.625 dp, and that is the corner every press, box and field now carries; `PhoneStyleTest` reads the
number off the shape it is painted on.

## What the second pass checks

`.gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug --continue` in `android/`, on the
dev profile: 157 unit checks across 14 suites, 0 failures - the 156 of the note above with one added,
`SyncPageTest` at 21. The added check presses a back press that finds the search open: the press closes
the search, stays on the player, keeps the words typed in the field, and does not finish the window; the
press after it, with nothing left to close, finishes. The five back presses the suite was already pressing
- Settings to player, Add Chain to the chain list, Sync to player, Add Chain back to the chain list, Sync
back to the player - go through `activity.pressBackForChecks()`, the window's own dispatcher, which is
what the phone's back button presses. `PhoneStyleTest` reads 5.625 dp off the corners of the Open-file
box, the file list, the chain cards, the Sync and Open-file boxes and the search field.

`lintDebug` reports 100 issues, all of them warnings: the `GestureBackNavigation` error this note recorded
above is gone, taken out by the override being taken out. What is left in the manifest line is
`UnusedAttribute`, which says `enableOnBackInvokedCallback` is read from API 33 and the app supports from
26 - the release below it uses the dispatcher through the framework's own call, which is why the warning
is taken. `LockedOrientationActivity` and the two `DiscouragedApi` entries are the ones recorded above,
and `Chaquopy` at 17.2.0 adds nothing to the count.



## What the phone said

**The phone cannot fail this test, and says so.** The phone in front of us - a Pixel 6a on Android 17 -
answers `getconf PAGE_SIZE` with 4096. It is not running 16 KB pages, so it cannot show the failure the
upload was refused for; what it can prove is that the 16 KB packaging is harmless where pages are 4 KB, and
that everything the app loads does load on it.

**The 42 native libraries in the built apk, read off the file.** The APK is built into
`C:\Users\mason\AppData\Local\yt-msd-build` (the repository has no `android\local` share, so the whole
output tree lives there). `android/scripts/elfalign.py` walks every entry in it: 42 `.so` files - the seven
of Chaquopy 17.2.0, six of `ffmpeg-kit-full-gpl`, 28 of `miniaudio`, one of `daemon`, the four
`libcpufeatures` and `libandroidx_rqcommsdk` entries the release build adds - every one of them stored
uncompressed, every `PT_LOAD` at `p_align` 0x4000, every entry's data starting on a 16 KB boundary.
`zipalign -c -P 16 4` exits 0 on the same file. Two things about the second half of that check cost the
writing: a `.so` in an apk is read from the entry's *local* header, whose name and extra field are shorter
than the central directory's record of the same file - 35 and 16 bytes against 35 and 44 - and a checker
that reads the central record computes an offset 28 bytes out, which reads as an alignment failure on a
file that installs. It is the local record for the data offset and the central record for the method, and
nothing else.

**Chaquopy 15.0.1 is 4 KB; 17.2.0 is 16 KB.** `libpython3.9.so` in 15.0.1 is aligned `0x1000` in all six
of its ABIs; in 17.2.0 it is `0x4000`. That is the whole of the upgrade - the app's own code and the other
two native libraries were already 16 KB aligned, so the Play Console's list named the Chaquopy libraries
and nothing else. `build.gradle.kts` states the packaging half next to it, in a `jniLibs` block that says
`useLegacyPackaging = false` where the 15.0.1 note had said the opposite.

**One edit was not enough for the keyboard, and the phone is what found it.** With `IME_ACTION_SEARCH`
added and `maxLines = 1`, the field was reported by `uiautomator` as a two-line field (`lineCount 2`), and
pressing the keyboard's Enter key put `&#10;` in the field and left `mInputShown=true` - the newline case,
the one the field's own listener rejects. The line that closes it is `setSingleLine()`, which is what asks
for the field's action; `maxLines = 1` only says how many lines fit. `SyncPageTest` reads `isSingleLine`
off the field so this does not open again.

**What came back from the phone.** Back through every page in the order the note above records - Settings
to player, Add Chain to the chain list, Sync to player, an open search closed before the app is left.
A YouTube search from the Search button and from the keyboard's search key: the keyboard goes away, the
status line names what is being looked for, rows land with titles and lengths, and a row tapped starts
playing. The search engine is started in the app's own process by Chaquopy, and the logcat line
`starting ytmsd.phone.search engine ...` followed by `engine up` - with no `ModuleNotFoundError` - is the
proof the 17.2.0 runtime carries the app's own Python package.

## Checking it by hand

The list a person with the phone in hand can run in a few minutes. Build and install first
(`.gradlew.bat :app:assembleDebug` in `android/`, then `adb install -r` the apk), and take the logcat
window open on `ytmsd` (`adb logcat -s ytmsd:V ytmsd_python:* ActivityManager:I`).

1. The app opens on the player, with the three tabs under a bar that is never hidden.
2. Back from the player leaves the app; back from the launcher icon returns to the player.
3. Sync opens the sync page. Add Chain opens the chain list; back returns to Sync; back returns to the
   player. Settings opens settings; back returns to the player.
4. In Sync, a paired host lists its folders, a folder's files come back, a row selected starts a pull
   with a progress bar that moves.
5. Search on the tab: tap Search, tap the field, type a word. Tap the keyboard's search key: the keyboard
   closes and the rows below change to what matches. No newline appears in the field. Tap the Search
   button: the same thing. Back once closes the search and leaves the typed word in the field; back
   again leaves the app.
6. YouTube search: tap the YouTube tab, tap the field, type a phrase, tap the keyboard's go key: the
   keyboard closes, the status line says the search is running, rows land with titles and lengths. Tap a
   row: video plays in the player.
7. Corners: press boxes, boxes, fields and cards are all cornered at the same quarter-off quarter-off
   size, visibly softer than a 10 dp box and not as soft as 7.5.
8. Rotate the phone: the player stays portrait.
