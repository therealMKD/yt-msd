# Album art, and `--help` for the exe — plan

Written 8 Dec 2026. **Not implemented.** Nothing in this file has been built; it is the plan, written down
before the first line, the way `feature-android-client-2026-11-26.md` was.

## 0. What is being asked

Three things, and they are one feature and one small one:

1. yt-msd learns what album art is: for every file it touches, if the file carries no picture inside it, find
   the picture and put it in the file. A file that already carries a picture is never touched.
2. The phone stops going to the internet for a picture it is standing next to: it reads the art the file
   carries, and only asks the web — Apple, Deezer, MusicBrainz — when the file has none.
3. `yt-msd-gui.exe --help` prints the flags and their meanings and exits. It does not open a window.

The reason 1 and 2 are one feature is the sentence that decided the design:

> **the file is the carrier.**

A picture written into a file crosses every boundary this program has — MusicBee's library, a sync chain,
`PULL_FILE` onto a phone, `MediaMetadataRetriever` in any player — without a single new wire message, new
cache, or version negotiation. A picture kept in a cache on one machine crosses nothing.

## 1. The decisions, as agreed

- **A file that already has art is never touched**, on either machine. Not re-fetched, not re-encoded, not
  "improved". That check comes before any network call.
- **The desktop does the work.** The phone is a battery on somebody's data plan, and its own code already
  treats a cover ask as the fragile thing it is — a thread of its own, timeouts, a token that throws the answer
  away if the person has moved on (§8). The desktop is wall-powered, and mutagen and Pillow are already in it.
  Fetching and embedding happens there; the phone only reads.
- **A checkbox in yt-msd's Settings**, underneath "Add Channel name when title has no artist", turns the art
  pass on for a normal run.
- **`--art` on the renamer means art and nothing else**: fetch a picture for every file in the chosen folder
  that does not have one, touch nothing else about them — no renames, no tags, no loudness, no trim.
- **`-help` / `--help` prints the flag list and exits** without building a window.

## 2. Measured on this desktop on 8 Dec 2026 — and two bugs that are already live

`tmp/album_art_probe.py` and `tmp/album_art_probe2.py` built silent 8 kHz mono audio with ffmpeg, wrote
artist/title with mutagen, embedded a 600×600 JPEG, and re-encoded it with the command `normalize_file`
actually builds — `build_af_chain()`, `-b:a 320k`, `-map_metadata 0`, `-movflags +faststart`, imported out of
`yt_msd.audio.normalize` rather than retyped — then read the result back with mutagen. Python 3.15.0,
mutagen 1.48.1, Pillow 13.0.0, the bundled ffmpeg 8.1.

| case | ffmpeg | the file that came out |
| --- | --- | --- |
| `.mp3`, no art | exit 0 | 18,811 B, no picture — the control |
| `.mp3` with an **18,380 B JPEG `APIC`** (in: 46,337 B) | exit 0 | **138,453 B**, and the picture inside it is now a **119,614 B PNG**: the file grew 3.0×, the cover grew 6.5× |
| `.m4a`, no art | exit 0 | 1,020 B, no picture — the control |
| `.m4a` with an **18,380 B JPEG `covr`** (in: 20,520 B) | **fails** | nothing. ffmpeg wrote no packets at all |

The mechanism is visible in `normalize.py:97-110`: the command says `-af`, the audio codec, `-b:a`,
`-map_metadata 0` — and **nothing about streams**. So ffmpeg's default stream selection applies, and a cover it
can decode arrives as a **video** stream. For MP4 it then tries to encode that stream and the muxer refuses, in
its own words:

```
[libx264 @ …] MB rate (129960000) > level limit (16711680)
[ipod  @ …] Could not find tag for codec h264 in stream #0, codec not currently supported in container
[out#0/ipod @ …] Could not write header (incorrect codec parameters ?): Invalid argument
Conversion failed!
```

For MP3 the muxer accepts a picture, but not the one it was given: it decodes the JPEG and writes **PNG**.

These are not hypothetical and they are not caused by this plan. They are in the program today, for a library
where art got in by any route at all — MusicBee, a ripper, a download that arrived with one:

- **the m4a loudness pass fails outright on every file that has art**, and reports one red line per file.
  The original is safe (`normalize_file` removes the temp file on a nonzero exit), which is exactly the kind
  of failure gotcha 5 (`AI Readme.md`) is about: nothing is lost, so nobody notices that nothing happened.
- **the mp3 loudness pass keeps the art and re-encodes it every run**: the 18,380 B JPEG cover came back as a
  119,614 B PNG, which is around 120 KB added to every arted song, every time the pass runs, in the wrong
  format.

Both are fixed in §4.6, and the fix is measured rather than argued: the identical command with **`-vn` added**
turns the m4a case into a success (1,020 B, byte-for-byte what the art-free control made) and makes the mp3
case come out at **18,811 B with no picture at all** — identical to the control. Which is the second half of
the finding: `-vn` stops ffmpeg mangling a cover by leaving it out of the output entirely, so the picture has
to be put back afterwards by mutagen. `-vn` alone would quietly delete a person's covers.


## 3. Why the phone cannot be the one that does this

Not a preference — four facts about the wire as it is written in `docs/sync-protocol.md`:

1. **There is no way for a host to write into a phone.** A phone is always the client. The only frames that
   move bytes at all are `PULL_FILE` (the phone asks, the host sends) and `PUSH_*` / `RESTORE_*` (the phone
   writes into a *host*). A desktop cannot put a picture into a file on a phone. The only place a desktop can
   put a picture where a phone will find it is in the file the phone is going to pull.
2. **The index is the phone's only tag channel and it is already tight.** `GET_INDEX` answers one JSON object
   with every file's name, size, mtime, sha256, artist and title, read with a 25-second timeout because the
   host is hashing a folder, not dead (`docs/sync-protocol.md` §5). Adding a base64 picture per file to that
   answer is 450 files × ~140 KB ≈ 63 MB through one JSON object — a thousandfold growth of the frame whose
   timeout is already the largest in the table. A second per-file field is not "just one field".
3. **A picture that arrives over the wire has no identity on the wire.** There are no request ids and replies
   come in order (§9.8), so an art answer is a second message in an exchange an older client expects to end —
   precisely the change §11 says raises `PROTOCOL_VERSION`. That means a protocol version bump, a re-recorded
   `fixtures/protocol/phone_session.json`, `ProtocolNamesTest`, `FixtureContractTest`, and two shipped
   versions in the field. Writing 140 KB into a file touches none of it.
4. **A picture has to be looked up on somebody's connection, and it is a paced one.** All three of the phone's
   services ask to be named and not hammered: MusicBrainz answers 503 to a caller that arrives unnamed
   (`MusicBrainz.kt:74-88`), and the app holds itself to 400 ms between asks of one service
   (`Artwork.kt:342-354`) on a thread it built deliberately so a picture never queues behind a sync
   (`SyncViewModel.kt:325-339`). A phone pays for that in battery, in data on somebody's plan, and in a cover
   that arrives a beat late. A wall-powered desktop pays for it in nothing.

The phone's existing chain — `Tags.kt` reading the two names out of the file (`id3TextTags`, `:152-213`) →
`CoverCache` asking its own key before it asks the web (`CoverCache.keyFor`, `:148-169`) → `ChainOfCoverSources`
running Apple, Deezer and MusicBrainz in order (`Artwork.kt:408-457`) — stays exactly as it is. It gains one
step in front of all three, and that step reads a file.

## 4. Desktop: the art pass

### 4.1 A new module

`GUI Source Code/yt_msd/audio/artwork.py`, the sibling of `tags.py` / `normalize.py` / `localmeta.py`, and the
only file in the program that knows what a picture is:

| function | what it answers |
| --- | --- |
| `read_art(path)` | the picture a file already carries — its bytes, mime and dimensions — or `None`. Cheap, and the first thing the pass asks |
| `cover_for(artist, title)` | the bytes of the cover, from the network, or `None`. Never called for a file that has art |
| `write_art(path, image, mime)` | the picture written in the file's own tag system, or an exception that names why |
| `run_art_pass(folder, …)` | the whole folder: read → skip / look up → write, and the counts |

Constants live in `constants.py` beside the others the same way, not in the module: `ART_SOURCES` (the ordered
tuple `("apple", "deezer", "musicbrainz")`, mirroring `CoverSources.phoneSources()`), `ART_PICTURE_SIZE = 600`,
`ART_MAX_PIXELS`, `ART_JPEG_QUALITY`, `ART_TIMEOUT_SECONDS`, and `ART_USER_AGENT` built from `APP_NAME` and
`APP_VERSION` (`constants.py:11`) the way `MusicBrainz.userAgentFor` builds the phone's (`MusicBrainz.kt:90-94`)
— every service here asks to be named.

Two containers, because that is all the renamer ever touches — `TAGGABLE_EXTENSIONS` is `{'.mp3', '.m4a'}` and
is derived from `DOWNLOAD_FORMATS` (`constants.py:137-146`), which is the rule that kept `aac`, `flac` and
`wav` from ever being offered as downloads:

- **`.mp3`** — an `APIC` frame through `mutagen.id3`, saved back **at the version the file's tag already is**,
  because moving a tag between versions is not the art pass's business. Measured on mutagen 1.48.1: the
  program's own tagger (`write_metadata_tags`, which is `EasyID3`) takes a v2.3 tag and leaves a **v2.4** one
  behind, and it leaves an existing `APIC` untouched. The second half is what the pass depends on — a file the
  rename pass has just re-tagged still has its picture for the art pass to skip on.
- **`.m4a`** — a `covr` atom through `mutagen.mp4.MP4Cover`, and nothing else about the file's other atoms.
  Measured the same way: `EasyMP4` round-trips `©ART`/`©nam` and leaves a `covr` alone, so the art pass and the
  tag pass cannot step on each other in either container.

`read_art` reads both containers plus, for reporting only, the wider `AUDIO_EXTENSIONS` set, so the pass can
say "3 files skipped: `.wma` and `.wav` have nowhere to put a picture" instead of saying nothing.
`MUTAGEN_TAGGABLE_EXTENSIONS` (`constants.py:157-161`) is the measured list of what mutagen opens at all.

### 4.2 Where a picture comes from

The desktop has never heard of any of it; the phone has, and recently. The desktop copies **the chain the phone
actually runs** (`CoverSources.phoneSources()`, `Artwork.kt:444-457`): Apple, then Deezer, then MusicBrainz.
And it copies the key the phone keys on — **artist and title, not artist and album** — because the phone has no
album tag to work from and nothing in the desktop has ever written one. `CoverCache.kt:11-16` says as much:
the two names a cover has to be found by are the two the app is certain of, and they are the right two, because
the same recording kept in two shapes on two PCs is one cover.

| the phone's stage | the desktop's copy |
| --- | --- |
| `CoverQuery(artist, title)`, and `isAskable` is a title that is not blank (`MusicBrainz.kt:39-48`) | the same two names, read by `read_metadata_tags` / `localmeta.read_audio_metadata`, which already prefer embedded tags over the filename and already know `Artist - Title`. A file with no title anywhere is counted "no title to search" and never asked about |
| `searchWordsFor` — `"artist - title"` as one phrase, the same shape sent to every service (`Artwork.kt:71-72`) | identical, for the reason written there: one URL shape to keep correct instead of three |
| `AppleMusicCoverSource` — one search, and the answer's `artworkUrl100` rewritten `100x100bb` → `600x600bb` (`Artwork.kt:90-128`) | the same endpoint, the same rewrite, `ART_PICTURE_SIZE = 600` — the phone's own number, chosen because it is a cover on a phone and not a download |
| `DeezerCoverSource` — `cover_big` (500 px), `cover_xl`, `cover_medium` in that order (`Artwork.kt:138-163`) | the same keys in the same order |
| `MusicBrainzCoverSource` **last** — recording search, releases lookup, Cover Art Archive front at 250 px, hand-followed redirects (`MusicBrainz.kt:4-24`) | the same three asks, last, for the same reason: four asks paced a second apart of a community database, and still the only ones with the art of what no storefront ever sold |
| `ArtworkGate.sameRecording` — the artist is the file's artist once accents and punctuation are gone; the title is the file's title once `(Remastered 2021)` and `[Official Video]` come off; the brace escapes that keep the JVM and Android's ICU engine both compiling the pattern (`Artwork.kt:191-259`) | **the part that is not optional.** See below |
| `DEFAULT_PACING_MS = 400` between asks of one service (`Artwork.kt:342-354`) | the same gap per service, which in a single-threaded desktop pass is a `time.sleep` and nothing else |
| `CoverCache.keyFor` — SHA-1 of `"who\nwhat"` lower-cased, 40 hex, `".jpg"` (`CoverCache.kt:148-169`) | the same key at `~/.yt-msd/artwork/<40 hex>.jpg`, so the two machines key a recording identically while neither reads the other's folder |
| `CoverOutcome` — `NONE` / `NOT_ASKABLE` / `RATE_LIMITED` / `FOUND`, and the bar's line naming which (`Artwork.kt:413`, `SyncViewModel.kt:1010-1019`) | the same four in the pass's summary, because "no cover exists" and "the service would not answer me" are two different sentences to tell a person |

**The gate is the part that cannot be dropped, and on a desktop it matters more than it does on a phone.** A
storefront answers the words it was given rather than the recording meant: `Artwork.kt:44-51` records Apple
answering `Celine Dion - Goodbye My Love` with "The Power of Love" and Deezer answering with Céline Dion's own
three other songs, and `L'Arc~en~Ciel - Honey` with four cover bands. A bar that painted its first hit hangs a
wrong cover on one track and a person can see it. A renamer that wrote its first hit's cover into forty files
in a folder has hung somebody else's album on a record collection, on every machine that folder ever syncs to,
and it cannot be unseen. So `folded`, `packed`, `titleKey`, `sameRecording` and `bestFor` are ported rule for
rule, the two regex engines' escaping included.

**Failures are remembered differently from answers.** The phone does not need this — its cache is a pile of
files and its process dies when the app is swiped away. The desktop writes decisions into a person's files, so
`index.json` holds `{state: found | none}` against the key, `found` pointing at the cached image, and a
`RATE_LIMITED` or a connect failure writes **nothing**: a folder of 450 files where Apple was having a bad
afternoon must not end with 450 entries that say, permanently, that those recordings have no cover. The first
service-level failure also stops the pass over the folder rather than waiting out 450 more timeouts, with the
files still unasked-about counted "not looked up".


### 4.3 What size, and where the bytes are kept

A picture bigger than it is ever drawn is a library that grows for no reason, and the app has already chosen
the number for a phone's square: Apple is asked at **600 px**, for the reason written at `Artwork.kt:97-102` —
the square is a little over 1000 device pixels across, the source art is usually 1000–3000, and 600 is the size
that is a cover on a phone and not a download. Deezer is taken at 500 and the Cover Art Archive path at 250. So:

- **write what the service gave**, which for Apple is already 600 px. Resampling a CDN's own JPEG costs quality
  for nothing;
- resample only what arrives over **`ART_MAX_PIXELS = 900`** — a Cover Art Archive full-size image, or a JPEG a
  person dropped in by hand — down with `Image.thumbnail()` (Lanczos). Never up;
- **a JPEG stays a JPEG at `ART_JPEG_QUALITY = 85`.** A PNG is kept only when it carries real transparency,
  because a PNG of a photograph is five times the bytes for the same picture: measured on this machine, a
  600×600 photograph-like image is **140,482 B as JPEG q85 and 823,781 B as PNG**. A flat gradient is the one
  case where PNG wins (14,911 B against 18,380 B), and a gradient is not a cover;
- 10 MB is the ceiling on a downloaded body, and an image Pillow cannot decode is not written.

At 140 KB a cover and 450 files, a fully arted library is 63 MB — and every later run costs nothing, because
every one of those files is then skipped for already having a picture.

### 4.4 Dependencies and the cache folder

**There is no new dependency and nothing to vendor**, which is the answer to gotcha 6 (`AI Readme.md`) before
it is asked. Pillow is already shipped: `build_gui_exe.py:32` names it among what the installer puts down, the
GUI itself does `from PIL import Image` at the top of the master source, and `yt_msd/ui/widgets.py` already
carries `pil_to_qpixmap` and `cover_thumbnail` — the program has been moving pictures between Pillow and Qt for
thumbnails all along. mutagen is already the tagger (`yt_msd/audio/tags.py`). And because the launcher restates
the `.pyw`'s imports while the `.spec` names every module of the package (`AI Readme.md:117`), a new module
under `yt_msd/` needs no build-file edit at all. ffmpeg's part in this is the opposite of a cover: keeping one
out (§4.6).

The cache lives at `~/.yt-msd/artwork/` — a sibling of the `~/.yt-msd/covers/` folder the *phone* app writes
into a host's own folder so an SD-card restore brings the covers with the tags (`paths.py:52-67`), with the
same "a folder we own, we create" rule and the same reason that folder must not be the app-data one. Desktop
and phone caches are separate and neither reads the other, because the file is the carrier.

### 4.5 Where the pass sits in a run

| step | where it is today | why it is where it is |
| --- | --- | --- |
| 1. rename + tag | `clean_and_tag_files`, `renamer.py:431` | unchanged. The artist and title the lookup is keyed by are what this step settles |
| 2. loudness + silence trim | `run_loudness_normalization`, `renamer.py:437-444` | unchanged in position, changed by §4.6 |
| 3. **album art** | new `run_art_pass(folder)`, after the normalization block, before `SESSION SUMMARY` | last, so nothing after it re-encodes the picture |
| 4. session summary | `renamer.py:451-462` | gains one line in the same style: `Album art: 12 added, 8 already had it, 3 not found, 1 failed` |

The ordering fact that decides this is §2: art written before normalization is destroyed outright (m4a) or
transcoded to PNG at six times its size (mp3); art written after is untouched, because nothing later in the
program ever opens the file again. A `--norm ask` answer of `n` is fine — the art pass still runs, which is the
point of step 3 not being inside step 2.

Nothing about the phone changes here: `normalize.py` has no Android equivalent, the phone never transcodes, so
a phone can only ever read art, never lose it.

### 4.6 The two normalization fixes, which ship whether or not the art pass does

Both in `normalize_file`, both small, both independent of the art pass:

1. **`-vn` on the one ffmpeg command** (`normalize.py:97-110`, where it is built). "Audio is what this pass is
   about" is a thing a command has to be told: today nothing says it, so ffmpeg's default stream selection picks
   the cover up as a video stream — for m4a that is the whole failure, and for mp3 it is an 18,380 B JPEG
   coming back as a 119,614 B PNG. Measured in §2, `-vn` on the same command makes the m4a case produce exactly
   what the art-free file produced.
2. **Re-embed what the pass cannot carry.** `-vn` fixes the mangling by leaving the picture out of the output
   altogether — measured, the mp3 came out at 18,811 B with no picture, byte-for-byte the size of the art-free
   control — so `-vn` on its own would quietly delete a person's covers. Before ffmpeg runs, `normalize_file`
   asks `artwork.read_art` for the input's picture and remembers it; after the copy is written, verified, and
   has replaced the original, it writes that same picture into the copy with `artwork.write_art`. A file that
   came in with art leaves with the *same* art — not a re-encode of it, and not none. That write failing is
   reported the way `normalize.py` reports everything else: one red line, one count, and the pass moves on.

These belong in `normalize.py` and not in the art pass, because a file that already has art can be normalized
by hand (`--norm on`) with the art pass switched off in Settings, and that file must not lose its picture.
This is gotcha 5 (`AI Readme.md`): a pass that quietly fails on part of the library and reports a count is a
bug the owner finds in the field.

**Landed 8 Dec 2026.** `-vn` is in the command (`normalize.py:117`), the read runs before anything touches the file (`:63`) and the
write runs after the tag tail has had its say (`:174-178`). The standing check is `probe_artwork.py` `AR-12`…`AR-18`, and it was
verified negatively once: with the re-embed suppressed, exactly `AR-14`, `AR-15` and `AR-18` failed and the other seventeen passed —
so the probe holds the carry-and-restore half on its own, and not merely the shape of the command line. Full gate green afterwards:
eleven scripts, 1544 checks.

### 4.7 Failure policy, which is the same on both sides

A picture is the least important thing about a file, and a pass that can hold up a rename or a loudness job by
waiting on a web server is the wrong shape of dependency:

- **The art pass never fails a run.** Every failure is one line in the console and one count in the summary.
  The renamer's exit path is unchanged.
- **Order of asks, cheapest first**: does the file already have a picture → does the index already know this
  `artist + title` → is the image file already on disk → only then the network. A folder of 450 files from
  three recordings makes **three** lookups at most, and a second run over the same folder makes **none**.
- **One request at a time, with the courtesy gap the services ask for** — the 400 ms per service the phone
  already holds itself to (`Artwork.kt:342-354`), which in a single-threaded desktop pass is one `time.sleep`.
- **The first service-level failure stops the folder**, with the sentence that names it, and every file still
  waiting on it is counted "not looked up" and is **not** remembered as "no cover for this recording". That is
  the phone's `RATE_LIMITED` against `NONE` distinction (`CoverOutcome`, read out at `SyncViewModel.kt:1015-1019`)
  and the reason it exists.
- **A write is atomic in the only way this program knows how**: mutagen's own `save()` to the file it opened,
  with the picture in the same frame, because a half-written tag file is a library that lies. There is no
  `.tmp` rename dance in mutagen's path, so the file is opened once, saved once, and any exception leaves the
  original as it was — the same rule `PULL_FILE` states for a socket transfer
  (`docs/sync-protocol.md` §5).
- **A file that is already arted is reported as "already had it", not skipped silently.** Counts that hide
  work are how a silent failure stays a silent failure.

## 5. The Settings checkbox

It goes in the right-hand column of the Settings dialog, directly under the channel-name box, which is the
block the owner pointed at — the widget there is `self.channel_prefix_cb`, "Add the channel name when a title
has no artist", `yt_msd/ui/dialogs.py:206-217`. The new box lands between that box's hint label (`:215-217`)
and the silence-pad row (`:219-228`), in the "MP3 RENAMER & NORMALIZER" column, and is written the same way its
neighbours are: a `QCheckBox`, a `setToolTip` that carries a worked example, a `toggled.connect` to a
`_toggle_*` handler, and a two-part `Segoe UI` 8 hint line under it.

```
[✓] Fetch album art for files that have none
    Found by artist and title  |  never touches a file that already carries a picture
```

The name of the setting is `fetch_album_art`, and like every other setting in this program it has to be wired
in **eight** places, because that is how many places `channel_prefix_rename` is wired in and a setting that is
missing from one of them misbehaves in a way that looks unrelated to it:

| # | where | what it is |
| --- | --- | --- |
| 1 | `yt_msd/ui/bootstrap.py:137` | the constructor's default, beside `channel_prefix_rename = True` |
| 2 | `yt-msd-gui.pyw:2138` | `load_config`: `bool(c.get('fetch_album_art', True))` |
| 3 | `yt-msd-gui.pyw:2221` | the `save_config` snapshot dict |
| 4 | `yt_msd/ui/dialogs.py:206-217` | the box itself, where it is seeded from `getattr(parent, …, True)` |
| 5 | `yt_msd/ui/dialogs.py:471` | the `_toggle_album_art` handler that writes the value back to `main_app` |
| 6 | `yt_msd/ui/settings_reset.py:38` | "reset to defaults" puts the value back to the default the constructor uses, not to off |
| 7 | `yt_msd/ui/settings_reset.py:127` | and re-checks the box to match — the trap being a box that shows one thing and a value that says another |
| 8 | `yt-msd-gui.pyw:2922-2929` | `_apply_imported_config`: read the key, then `setChecked` **outside** the `blockSignals` block, which is exactly the bug that made an imported setting look ignored |

The default is **on**, the same side as the box directly above it, and `--fetch-art=off` (§6) is the way to say
otherwise for one run.

Two things this touches that a checkbox usually does not:

- **`run_mp3_renamer` (`yt-msd-gui.pyw:5096-5124`) forwards it** to the console copy in the same
  `--key=value` shape the others already use, next to `--norm=` and `--silence-trim=`: `--fetch-art=on` when
  the box is ticked, `--fetch-art=off` when it is not. The renamer runs as a *second copy of the exe* and
  never reads `gui_config.json`, so a setting the GUI does not forward is a setting the renamer does not have.
- **`probe_windows.py`**: the suite's window fixtures set `self.channel_prefix_rename = True` at `:3119` and a
  new setting without a fixture line makes the harness's `MainApp` stand for an older program.

**The `.pyw` is the master and the `.pyx` is generated.** Every edit here is made to `yt-msd-gui.pyw`, then
`python build_gui_cython.py sync` and `verify`, then `python -m py_compile` on the `.pyw` (`AI Readme.md`
rules 1, 4, 9). The `.pyx` is never hand-edited, and a build that behaves oddly is a stale mirror before it is
anything else.

## 6. The renamer's flags

Two, in the parser at `renamer.py:377-392`, which is `add_help=False` today (that is why `--help` is ours to
write, §7):

| flag | what it does |
| --- | --- |
| `--art` | **art and nothing else.** Every file in the folder that has no picture gets one; nothing else about the folder is touched — no renames, no tags, no loudness, no trim, no prompts |
| `--fetch-art=on` / `=off` | the Settings checkbox on the command line: do / do not run the art pass at the end of a normal run. The GUI always forwards one or the other |

`--art` is a **bare switch and never takes a value**, so the folder keeps following the flag the way the
program's whole flag family works (`--renameronly D:\Music`, and the comment at `yt-msd-gui.pyx:6947-6952`
that says so). That is the reason the toggle needed a second name: a `--art` that could also swallow a value
would read `--art D:\Music` as an album called `D:\Music`, and the error it printed would look like a flag that
was ignored. `--art` with `--fetch-art=off` together is not a contradiction — the bare switch wins, and it is
listed in `--help` in that order.

The art-only path is a branch of its own inside `run_integrated_renamer_cli`, taken after the folder is
resolved (`renamer.py:415-419`, which keeps the folder picker and the typed-path fallback) and returning before
`clean_and_tag_files` is ever called:

```
banner → folder → run_art_pass(folder) → counts → "Press ENTER to exit"
```

It is a branch rather than a flag threaded through the existing passes because `--art` says *do nothing else*,
and a flag threaded through three passes is three chances to do something else. The `_pre_tagged` snapshot at
`renamer.py:421-429` is not taken, normalization is not offered, and the summary block prints the art line and
nothing else.

`--renameronly` is not in the parser at all — the launcher and the entry block fold its dashes and drop it
before argparse sees it (`constants.py:85-98`, `yt-msd-gui.pyw:6931`), so the full command a person types is:

```
yt-msd-gui.exe --renameronly --art "D:\Music\Test Songs"
```

## 7. `--help`, which prints and exits

`yt-msd-gui.exe --help` prints the flags and what each does, and the program ends there. No window, no tray
icon, no watchers, no single-instance conversation, no crash-log writing.

**It has to be answered in the launcher, and the reason is a Windows fact rather than a style choice.** The
exe is built `console=False` (`build_gui_exe.py:548`), so a windowed process has no console: `print()` from a
`--help` handler inside the compiled module writes to a stream that does not exist, and the person sees the
program start and stop. The launcher is the code that already solves this — `attach_console()`
(`build_gui_exe.py:300-346`) takes the terminal that started the copy if there is one, otherwise
`AllocConsole()` gives the copy a window of its own, then sets both console code pages to UTF-8 (the renamer's
banner draws box-drawing characters and a `✔`, and the same is true of any help text about them) and rebinds
`sys.stdout` / `sys.stderr` onto the handles. So `--help` is `attach_console()`, then print, then exit 0 — and
because that is exactly what the `--renamer` half already does (`run_renamer`, `build_gui_exe.py:348-360`),
`--help` works identically from a terminal, from a shortcut, and from a double-click, which is the case where a
person who has forgotten the flags most wants the list to appear and stay.

The four edits, and where each one goes:

| # | where | what |
| --- | --- | --- |
| 1 | `yt_msd/cli_help.py` (new) | `cli_help_text()` and `print_cli_help()`. The only place the words exist. It is a module under the package, so the spec's hidden-import list picks it up with no build-file edit (`AI Readme.md:117`) |
| 2 | `yt_msd/constants.py` | `HELP_FLAGS` and `is_help_arg(arg)`, folded the way `is_renamer_only_arg` already folds (`constants.py:85-98`) so `-h`, `-help`, `--help` and `--Help` are all one flag |
| 3 | `build_gui_exe.py`, the launcher template | a first branch ahead of both existing ones: `if any(is_help_arg(a) for a in sys.argv[1:]): attach_console(); print(help); sys.exit(0)`. `is_help_arg` is restated in the launcher beside the restatement of `is_renamer_only_arg`, for the reason already written at `build_gui_exe.py:279-283` — the launcher runs before anything is importable |
| 4 | `yt-msd-gui.pyw`, the entry block (`:6919-6934`) | the same branch, ahead of the renamer branch, so `python "GUI Source Code/yt-msd-gui.pyw" --help` from a terminal prints the same text in the terminal that asked. `collect_entry_block()` copies this block into the launcher, so the two cannot drift, and `probe_trace.py:385-391` is the existing pattern for asserting a flag is folded before Qt is handed `sys.argv` |

Ahead of the renamer branch, not after it, so `--renameronly --art --help` prints the help instead of opening
a console to prompt for a folder. And exit code 0, because asking for help is not an error.

**The text itself is written, not generated from argparse.** The parser cannot produce a true `usage:` line for
the exe — the launcher flags never reach it — and it has `add_help=False` precisely so that argparse does not
print a half-true list of its own. The words are built from the real constants so they cannot drift:
`APP_NAME`, `APP_VERSION`, `RENAMER_ONLY_FLAGS`, `DOWNLOAD_FORMATS`, and every flag string as the parser spells
it. The list, verified against `build_gui_exe.py:364-377`, `yt_msd/util/trace.py`, `yt-msd-gui.pyw:6919-6934`,
`bootstrap.py:45` and `renamer.py:377-392`:

| printed flag | what the line says it does |
| --- | --- |
| *(nothing)* | open the window |
| `--help`, `-help`, `-h` | this list, then exit. No window |
| `--console` | open the window **and** a console, which is how an error in the installed program is read |
| `--trace`, `-v`, `--trace=all` | that same console, plus every `ffmpeg` / `ffprobe` / `yt-dlp` command and every stream URL the copy hands off |
| `--renamer`, `-r`, `-renameronly`, `--renameronly` | the renamer in a console window, no GUI. The folder it works on follows the flag; left out, a folder picker asks |
| `folder` | the folder the renamer works on |
| `--norm=on\|off\|ask` | volume normalization: always, never, or ask (default `ask`) |
| `--auto` | accept every rename prediction, no prompts |
| `--silence-pad=SECONDS` | silence appended at the end of each normalized file |
| `--silence-trim=on\|off` | trim silence front and back (default `on`) |
| `--norm-threads=N` | worker threads for the loudness pass |
| `--custom-norm-cmd=CMD` | replace only the `loudnorm` part of the `ffmpeg -af` chain; the trim is unaffected |
| `--art` | **album art and nothing else**: a picture for every file in the folder without one |
| `--fetch-art=on\|off` | run, or do not run, the album-art pass at the end of a normal run |
| `--from-musicbee` | the MusicBee plugin's own flag. Not for typing |

Two note lines under the table, in the program's own voice: a flag never touches a file that already carries a
picture, and `--art` does nothing else at all.

One stale thing to correct while this is open: the launcher's comment at `build_gui_exe.py:354-356` lists
`--eq` as a flag the CLI's argparse reads. No parser in the program knows `--eq`. The help text lists what
parses, so the word comes out of the comment rather than being printed as a promise.

## 8. Android: read the file, and ask the web only when the file said nothing

The phone's cover machinery is not rewritten. It gets a first ask that costs nothing, and everything after it
stays exactly as shipped.

### 8.1 Where the one line of ordering goes

`coverAsk` (`SyncViewModel.kt:963-1030`) is the whole cover path, and today it runs: names → *is there a title
at all* → the phone's cache → Apple → Deezer → MusicBrainz. The embedded read goes in **after
`coverNamesOf` (`:970`) and before the `title.isBlank()` early return (`:973-978`)**, so the order becomes:

**the file → the phone's cache → apple → deezer → musicbrainz**

Four reasons for that exact spot, in order of weight:

1. **The file is the truth.** A person who put a picture on a file with MusicBee is a person who chose it, and
   a phone that fetched a storefront's picture over it has contradicted the library it was handed.
2. **It costs nothing and needs no signal.** The car-with-no-signal case that `CoverCache`'s whole header
   exists for is answered by a `FileInputStream`, and answered before anything else is asked.
3. **Before the `title.isBlank()` return, because a picture needs no name.** An arted file whose tags carry no
   title is a file the current code abandons at `:973` and never considers for a picture at all. Art is the one
   thing about such a file that is certain.
4. **Before the cache, so nothing is written into `album-covers/`.** A file's own picture copied into the
   phone's cache is the same bytes twice on a phone, and it would make the Settings line
   "N cover(s), X on this phone" (`CoverCache.albumArtCacheLine`, `CoverCache.kt:122-124`) count pictures the
   phone never fetched. The "Keep album art" switch keeps meaning *the covers this phone fetched*.

The answer is published through the same `publishCover` (`:1038`) as `Cover(bytes, artist, title)`, so the
bar's label and its accessibility announcement are unchanged, and the `token == coverToken.get()` guard is
honoured exactly as the cache branch does it at `:985`. `prefetchCover` (`:953`) becomes a cheap file read for
an arted file, which is the desired outcome: a prefetch that finds art asks the web nothing.

### 8.2 Reading a picture out of a file's bytes — a new `EmbeddedArt.kt`

**Not `MediaMetadataRetriever.getEmbeddedPicture()`,** for two reasons this codebase has already settled:

1. Under Robolectric the framework's native calls are not there. `Tags.kt:216-226` spells that out, and it is
   the reason `id3TextTags` (`:152-213`) reads ID3 words out of the file's own bytes instead — and the checks
   that matter most for this feature are byte-level ones: a v2.3 `APIC`, a v2.4 `APIC`, a `PIC` in a v2.2 tag,
   a `covr` under a `meta` atom that carries four version bytes before its children, a tag whose picture is its
   second frame. A picture reader built on the framework is a reader no check on this desktop can run.
2. `getEmbeddedPicture()` arrived at API 29 and this app's `minSdk` is 26 (`android/app/build.gradle.kts:96`),
   so the framework call needs a version guard and the app would then have two different answers about a
   person's own file depending on which phone they own.

So `EmbeddedArt.kt` is written in `id3TextTags`' idiom — no framework, no decoder, "give me the bytes and what
they are": `pictureOf(file): Picture?`, where `Picture(val bytes: ByteArray, val mime: String)`.

- **MP3.** The frame walker already exists and already gets the hard parts right: 3-character ids and 3-byte
  sizes for v2.2, plain 4-byte sizes for v2.3, synchsafe for v2.4, an extended header skipped, unsynchronisation
  undone, and a v2.4 data-length indicator counted inside the frame's own size. `APIC` is one more frame in the
  same loop: an encoding byte, the MIME as Latin-1 up to its NUL, one picture-type byte, the description in the
  declared encoding up to its NUL, and the image to the end of the frame. v2.2's name is `PIC` and it names its
  format with three characters (`JPG`, `PNG`) where v2.3 and later put a MIME string. Take the frame whose type
  byte is 3 — "cover (front)", which is what the desktop writes — else the first picture frame of any type.
- **MP4.** `moov → udta → meta → ilst → covr`, walking 8-byte atom headers, descending only into those four,
  then the `data` atom inside `covr`: its size, four version/flag bytes whose last one names the format
  (13 = JPEG, 14 = PNG), four ignored bytes, and the image. `meta` is the one container in MP4 whose header
  carries four version/flag bytes before its children, and an atom walk that does not special-case it comes
  back with nothing on every real file, so that single fact is a named check and not a comment.
- **The ceiling.** `MAX_TAG_BYTES` is 512 KB (`Tags.kt:86`) and is right for words — a cover this desktop writes
  is well inside it. A file arted by somebody else can carry a 3500 px multi-megabyte PNG, and a phone must not
  read a library's worth of those into memory in order to draw a 300 dp square. So the picture read has its own
  ceiling, `MAX_ART_BYTES = 2 MB`, answers `null` above it, and logs `too big`. The bar draws its placeholder
  rather than a third party's oversized image: the same rule `MusicBrainz.bytesOf` applies to an empty answer
  (`MusicBrainz.kt:108-114`) — a thing that is not a usable picture is not a picture.

The seam is left alone on purpose. `CoverQuery` (`MusicBrainz.kt:39-48`) carries two names and no file, and
`ChainOfCoverSources` (`Artwork.kt:408-442`) knows nothing about files. So `coverAsk` asks `EmbeddedArt` itself
and does **not** put a fifth source in the chain: `CoverQuery`, `ChainOfCoverSources`, `reportForChecks` and
every existing check stay exactly as they are, the file's answer gets its own line under `MusicBrainz.TAG`, and
`apple=… deezer=… musicbrainz=…` keeps naming the three services it names today.

### 8.3 What the phone must not start doing

- It must not write a file's own art into `album-covers/` — `SyncViewModel.kt:1026` is the only place a cover is
  kept, and the embedded branch returns before it.
- It must not skip the art of a file whose tags carry no title.
- It must not fetch a picture for a file that has one — which is the whole point, and the check that proves it is
  a chain that fails the test if it is ever called.
- And the "Keep album art" switch does **not** hide a file's own art. A picture inside a person's own file is not
  something the app was asked to keep, and a switch about the app's cache that removed their library's covers
  would be an app contradicting the files in front of it. The switch's tooltip says so in one line, because the
  alternative is a person turning a switch off to find covers gone that they put there themselves.

## 9. The checks

### 9.1 Desktop: an eleventh gate probe — landed 8 Dec 2026

`GUI Source Code/GUI Test Suite/probe_artwork.py`, 20 checks under labels `AR-1`…`AR-18` (`AR-2` runs once per ID3 version and
`AR-4` once per container, which is where the two extra checks come from), self-contained and **never on the network**: it makes its
own silent mp3 and m4a with this machine's ffmpeg, writes its own pictures into them, and runs the shipped `normalize_file` over the
result. `tmp/album_art_probe.py` is the working draft these checks came from and is where §2's numbers came from; the fetch side is
still stood behind a table of recorded answers, the way `ArtworkTest.kt` stands a storefront behind a fixture, so a check cannot fail
because Apple is down. It skips the loudness half when ffmpeg is not on PATH, the way `probe_trace.py` does.

| | what it holds still — **in the gate today** |
| --- | --- |
| AR-1 | an `APIC` written into an mp3 reads back byte for byte |
| AR-2 | writing a picture does not move a tag between versions: a file that came in v2.3 leaves v2.3, a file that came in v2.4 leaves v2.4 |
| AR-3 | a `covr` written into an m4a reads back byte for byte |
| AR-4 | the rename pass's own tagger leaves an existing `APIC` / `covr` exactly where it is — the fact the "already has art, skip it" rule leans on |
| AR-5 | a file with no picture is answered with no picture |
| AR-6 | a picture frame with nothing in it is no picture, not a zero-byte one |
| AR-7 | the bytes decide what a picture is (`image/jpeg`, `image/png`), not the label the container put on the frame |
| AR-8 | writing a picture replaces it: three writes, one picture frame, the last one's bytes |
| AR-9 | the front cover is the picture taken when a file carries several |
| AR-10 | a container with nowhere to put a picture says so instead of raising |
| AR-11 | a file mutagen cannot open has no cover, and does not raise |
| AR-12 | the loudness command carries `-vn` |
| AR-13 | an m4a that arrived with a `covr` normalizes instead of failing |
| AR-14 | …and that m4a still carries the same cover afterwards |
| AR-15 | an mp3 that arrived with a JPEG cover leaves with the same JPEG bytes, not ffmpeg's PNG re-encode |
| AR-16 | …and that mp3 really was re-encoded — the end pad the pass adds is on the file, so AR-15 is not a pass that did nothing |
| AR-17 | a file that arrived with no cover leaves with no cover: nothing is invented for it |
| AR-18 | a cover that cannot be put back is named in the report, and the file is still counted as normalized |

**What the art pass adds to the same file**, labels carried on from here:

| | what it will hold still |
| --- | --- |
| AR-19 | a file that already has art is not opened for writing at all: size and mtime unchanged, and a source stubbed to fail the check if it is called |
| AR-20 | a file with no title anywhere is counted and never asked about |
| AR-21 | two files of one recording make **one** lookup, and a second run over the same folder makes **none** |
| AR-22 | a 429/503 is **not** remembered as "no cover", it stops the folder, and the files still waiting are counted "not looked up" |
| AR-23 | nothing a lookup can do raises out of `run_art_pass`: it counts |
| AR-24 | the gate. `Celine Dion - Goodbye My Love` answered by "The Power of Love" is refused, `Snowdrop` and `snow drop` are one recording, `The Beginning` and `The Beginning of The Adventure` are two, `L'Arc~en~Ciel` matches `L'Arc-en-Ciel` |
| AR-25 | `--art` on the parser runs the art pass and nothing else — `clean_and_tag_files` and `run_loudness_normalization` replaced by things that fail the check if called |
| AR-26 | the summary line prints the four counts |
| AR-27 | `python yt-msd-gui.pyw --help` prints the flags, exits 0, and never opens a window — the check's own timeout is the window detector |

An eleventh probe moved the count in six places besides its own file, and all six were changed: the `GATE` tuple and the header
sentence in `run_suite.py`, the permit comment in the same file, `gateProbes` and three comment lines in
`android/harness/…/Main.kt`, two `detail` strings in `.vscode/tasks.json`, and three places in `AI Readme.md`. The measured gate is
**11 scripts / 1544 checks** (8 Dec 2026, green); the tuple's own counts sum to the same number, so no probe prints a drift
annotation. `GUI Test Suite/Test Suite README.md` still names the old ten and the old total — READMEs are the owner's to write
(`AI Readme.md` rule 2), so that file is left for him with the new number stated in the hand-off.

`--help` also gets two source-text checks in **`probe_shell.py`**, which is the probe that already reads the
launcher's template and asserts how `--renameronly` folds (`probe_shell.py:788-795`): that `is_help_arg` is
restated in the launcher beside the restatement of `is_renamer_only_arg`, and that the help branch sits **ahead**
of the renamer branch in the entry block, in both the `.pyw` and `build_gui_exe.py`.

### 9.2 Android

- **`TagsTest.kt`** already builds its tags out of bytes (`tag(…)`, `tag22(…)`, `fileOf(…)`, `:26-82`), so the
  picture frames go straight in beside the word frames: a v2.3 `APIC` with a Latin-1 MIME and type byte 3, a
  v2.4 `APIC` whose description is UTF-16, a v2.2 `PIC` naming `JPG`, a picture sitting as the *second* frame
  behind a `TPE1`, a picture over the ceiling, and a tag with no picture at all.
- **`EmbeddedArtTest.kt`**, new, for the MP4 walk: a `covr` under `moov.udta.meta.ilst` with `meta`'s four
  version bytes present (the fact that breaks every first attempt at an atom walk, so it is asserted by name),
  a `data` atom declaring PNG, an `ilst` where `covr` is not the first item, a file with no `moov`, and an atom
  whose size field lies.
- **`CoverFlowTest.kt` and `SyncViewModelTest.kt`**: a file with art paints and the chain is never asked (a
  source that fails the check if it is called); nothing is written to `album-covers/` and the Settings readout
  does not move; a file with art and no title still paints; a file **without** art still reaches Apple, Deezer
  and MusicBrainz exactly as it does today; and the token rule holds — an arted file whose ask has been
  overtaken does not move the bar off the recording somebody is hearing.
- **`ArtworkTest.kt` and `CoverCacheTest.kt` do not change.** The chain and the cache are untouched, and the
  desktop's copy of them lives in Python.

## 10. Building and verifying it

The order `AI Readme.md` rule 9 prescribes, because nothing reaches the exe out of order:

```
python build_gui_cython.py sync            # .pyw is master; the .pyx is generated, never hand-edited
python build_gui_cython.py verify          # a stale mirror is the usual cause of a build that misbehaves
python -m py_compile 'GUI Source Code\yt-msd-gui.pyw'      # then delete the __pycache__ it leaves
python "GUI Test Suite\run_suite.py"       # from GUI Source Code — the whole gate, now eleven probes
python build_gui_exe.py all                # the exe; self-sufficient: .pyd, launcher, .spec
python build_gui_exe.py installer          # then install to %LOCALAPPDATA%\Programs\yt-msd and run it

gradlew :app:testDebugUnitTest             # the "yt-msd: Android Window Checks" task (Robolectric, on this JVM)
gradlew :app:assembleDebug                 # "yt-msd: Build Android Debug"
                                           # -> %LOCALAPPDATA%\yt-msd-build\app\outputs\apk\debug\app-debug.apk
                                           # then push: "yt-msd: Harness Phone Scratch", to the real phone
```

Then by hand, on the installed exe and on the phone — the parts a check cannot see:

- `yt-msd-gui.exe --help` **from a terminal** (the list prints into that terminal and the prompt comes back) and
  **from a double-clicked shortcut** (a console window opens with the same list, and closing it is the only way
  out, which is what `attach_console` is for).
- `-h`, `-help` and `--HELP` are the same flag; `--renameronly --art --help` prints help rather than opening a
  console to ask for a folder.
- Settings shows the new box under the channel-name box, the tooltip carries a worked example, "reset to
  defaults" puts it back ticked, and an **imported** settings file moves the box as well as the value.
- The renamer's own console: a normal run with the box on fetches art **after** the loudness pass and prints the
  summary line; a run with the box off fetches none; `--renameronly --art "D:\Music\Test Songs"` renames
  nothing, normalizes nothing, asks nothing, and fills the folder's bare files.
- A folder where every file already has art is reported as "already had it" and costs no requests.
- Stream playback still works — the ladder, the preflight and the re-ask are what the last round shipped and
  nothing in this plan touches them, so it gets a listen.
- On the phone: a file the desktop has arted shows its own cover; "Keep album art" off does not hide it; a file
  with no art still fetches one through Apple or Deezer as it does today; and the covers-cached readout beside
  the switch does not start counting the pictures that live inside the files.

## 11. Every file the change touches

| file | change |
| --- | --- |
| `GUI Source Code/yt_msd/audio/artwork.py` | **new.** read / look up / write / the pass, keyed by artist + title |
| `GUI Source Code/yt_msd/cli_help.py` | **new.** the one copy of the flag words |
| `GUI Source Code/yt_msd/constants.py` | `ART_*` constants, `HELP_FLAGS`, `is_help_arg` |
| `GUI Source Code/yt_msd/audio/normalize.py` | `-vn`, and re-embed what the pass cannot carry (§4.6) — a bug fix in its own right |
| `GUI Source Code/yt_msd/audio/renamer.py` | `--art`, `--fetch-art=`, the art-only branch, the pass after normalization, the summary line |
| `GUI Source Code/yt_msd/ui/dialogs.py` | the checkbox under the channel-name box, and its handler |
| `GUI Source Code/yt_msd/ui/bootstrap.py` | the setting's default |
| `GUI Source Code/yt_msd/ui/settings_reset.py` | reset the value **and** re-check the box |
| `GUI Source Code/yt-msd-gui.pyw` | load / save the setting, `_apply_imported_config`, forward `--fetch-art=` from `run_mp3_renamer`, the `--help` branch in the entry block |
| `GUI Source Code/yt_msd_gui.pyx` | generated from the `.pyw` by `build_gui_cython.py sync`, never hand-edited |
| `build_gui_exe.py` | the launcher gains `is_help_arg` and a help branch ahead of both the others; the stale `--eq` in a comment goes |
| `GUI Source Code/GUI Test Suite/probe_artwork.py` | **new** probe, AR-1… |
| `GUI Source Code/GUI Test Suite/probe_shell.py` | two source-text checks for the `--help` branch |
| `GUI Source Code/GUI Test Suite/run_suite.py` | the eleventh `GATE` tuple and the total in its header sentence |
| `.vscode/tasks.json` | "The ten gate probes" → eleven |
| `android/harness/src/main/kotlin/dev/ytmsd/harness/Main.kt` | `gateProbes` gains the new probe's name |
| `AI Readme.md` | the probe count and whatever new fact this taught (it is the only doc an assistant may maintain) |
| `android/app/.../phone/EmbeddedArt.kt` | **new.** `APIC` / `PIC` / `covr`, read out of the file's own bytes |
| `android/app/.../phone/SyncViewModel.kt` | `coverAsk` asks the file first (§8.1) |
| `TagsTest.kt`, `EmbeddedArtTest.kt` (new), `CoverFlowTest.kt`, `SyncViewModelTest.kt` | the byte-level and the behaviour checks |
| `android/protocol/**`, `fixtures/protocol/phone_session.json`, `docs/sync-protocol.md` | **nothing.** No frame moves, so no version moves (§3) |
| the two READMEs | the owner's to write (`AI Readme.md` rule 2); the new numbers are handed to him instead |

**Landed 8 Dec 2026 — §4.6 only:** `GUI Source Code/yt_msd/audio/artwork.py` (**new**; the read/write pair, not yet the fetch pass),
`GUI Source Code/yt_msd/audio/normalize.py` (`-vn` + carry-and-restore), `GUI Test Suite/probe_artwork.py` (**new**, `AR-1`…`AR-18`),
`GUI Test Suite/run_suite.py`, `.vscode/tasks.json`, `android/harness/…/Main.kt`, and both `AI Readme.md` files. Nothing else in the
table above has been written.

## 12. Six things to say yes or no to before any of it is written

1. **`--art` stays a bare switch and the toggle becomes a second flag, `--fetch-art=on|off`.** A `--art` that
   could also take a value would read `--art D:\Music` as an album called `D:\Music`, and print an error that
   looks like a flag that was ignored. If only `--art` is wanted, then the folder cannot follow it and every
   existing habit with this flag has to change.
2. **The checkbox defaults to on**, like the box above it. Off means the feature is only ever reachable by
   `--art`, which is a strange thing to have shipped.
3. **The desktop starts calling `itunes.apple.com` and `api.deezer.com`**, the two services the phone has been
   calling all along. If the desktop is only ever to ask MusicBrainz, say so — the pass then takes four asks a
   second apart per recording instead of one, and finds covers for less of what a person's files came from.
4. **`.flac` / `.ogg` / `.opus` in somebody's library are left alone.** mutagen can carry a picture in all three,
   but the renamer's walk is `TAGGABLE_EXTENSIONS` — `.mp3` and `.m4a`, derived from `DOWNLOAD_FORMATS` — and
   widening that for art alone makes the renamer touch containers its tagger was never written for. They are
   reported as "nowhere to put a picture", not ignored in silence.
5. **A file the desktop arts is re-pulled once by every phone already holding it** — its size and hash changed,
   and re-fetching on that is the chain's own rule. That is the art arriving on the phone, which is the goal, but
   it is traffic, and worth knowing before a 400-file folder is arted.
6. **The program's tagger rewrites every v2.3 mp3 tag it touches as v2.4** (`write_metadata_tags` is `EasyID3`;
   measured 8 Dec 2026, mutagen 1.48.1). Nothing in this plan changes that, and the art pass deliberately will
   not touch versions either. But if Windows, MusicBee or any phone has ever been moaned about not seeing an
   artist or a title on a renamed file, this is where that moan starts, and pinning the tagger to v2.3 is a
   separate change with its own risk: it rewrites the tag version of files already sitting in libraries. Worth a
   decision of its own, not folded in here.

## 13. Tidying, in the same pass

- `tmp/` is gitignored (`.gitignore:23`), so the probe scripts are safe where they are — but their bodies belong
  **promoted into `probe_artwork.py`** rather than left beside it as a second copy of the same truth.
- The earlier round's scratch files go: `tmp/exe_carries_ladder.py`, `tmp/what_was_built.py`, and the
  `%TEMP%\ytmsd_art_probe*.py` set.
- `build_gui_exe.py:354-356` names a `--eq` flag no parser in the program has ever had (§7).
- `docs/README.md` indexes the other files in `docs/`; putting this one in that index is his edit, not mine.










