# 2026-11-30 — a chain's folder keeps its letters, and a row is read the renamer's way

Two parsing gaps were left behind when the phone's rows learned to read their tags, and both of them are a
name that is not plain ASCII. Both were measured against this desk's own library, with
`tmp/probe_adeela.py` - a probe that prints every non-ASCII character of every filename in
`C:\Users\mason\Music`, what each parser in this program makes of it, and what the phone's folder rule makes
of it.

## A chain's folder lost the letters of its name

`PhoneChain.folderName()` cut a name to `A-Za-z0-9._ -` and underscored everything else, so a chain named
for the folder a person named was filed under a name nobody typed:

| the chain is named | the folder was | the folder is |
|---|---|---|
| `ADÉLA` | `AD_LA` | `ADÉLA` |
| `Dawid Podsiadło` | `Dawid Podsiad_o` | `Dawid Podsiadło` |
| `Grimes - 4ÆM` | `Grimes - 4_M` | `Grimes - 4ÆM` |
| `IVE - 섬찟` | `IVE - __` | `IVE - 섬찟` |
| `Nico B. - Why's this dealer？` | `Nico B. - Why_s this dealer_` | the same - `？` (U+FF1F) and the apostrophe are not letters, and a folder is not the place for them |

`FolderNameChars` is `[^\\p{L}\\p{N}._ -]` now: letters and numbers of any script, the dot, the space and
the dash. Nothing about a folder's safety moved - a slash, a colon, a quote, an emoji and a fullwidth mark
are underscores exactly as they were - and a chain with no name anywhere is still named by its code.

## A row carrying an artist and no title threw the title away

`FileTags.label` answered with the tags it was given and fell back on the file's name **only when it carried
no tags at all**. The desktop's renamer does not work that way: `rename_from_metadata_dialog`
(`GUI Source Code/yt_msd/ui/dialogs.py`) reads `read_metadata_tags`, and asks `_split_artist_title` of the
file's name **only when no title was found**, taking the artist from the name in the same breath
(`artist = artist or guess_artist`, `title = title or guess_title`). A file with an artist tag, no title tag
and the name `ADÉLA - Ain't In LA.mp3` is `ADÉLA - Ain't In LA` on the renamer's grid and was `ADÉLA` on the
phone's row - the same file read one way on the PC that hosts it and another way on the phone that plays it.

`Tags.kt` now carries the split itself - `splitArtistTitle`, the phone's copy of `_split_artist_title`, cut
at the **first** ` - ` so `ADÉLA - Ain't In LA - 192k` is ADÉLA's `Ain't In LA - 192k` and not
`ADÉLA - Ain't In LA`'s `192k` - and `label` follows the renamer's order: tags first, the name second, and
the name consulted only when there is no title and only when its name carries the separator that says a name
is an artist and a title. A file carrying no tags at all, an artist and no separator, a title alone and a
file carrying both tags all read exactly as they read before this change; the case that changed is the one
the desktop had been answering alone.

## The tags themselves were checked and are clean

The row is built from the tags, so the tags were read frame by frame at the same time
(`tmp/probe_tags.py`, `tmp/id3_dump.py`). ADÉLA's two files are ID3 **v2.3** with `TPE1` in **UTF-16** and
`TIT2` in LATIN1, and `MediaMetadataRetriever` answers both correctly - `ADÉLA`, `Ain't In LA`, `Marijuana` -
which is what the emulator's row showed (`ADÉLA - Marijuana`, `docs/voice-2026-11-29-phone-sizes-and-windows.md`)
and what ffprobe answers on the same bytes. The encoding that would have shown `ADÃ‰LA` - a `TPE1` declaring
Latin-1 (encoding 0) while holding UTF-8 - is not what these files carry, so there was nothing to fix in the
reading; the only loss was the folder name and the row label above.

`_title_match_key` in `util/text.py` is lossy on the same names on purpose (`ADÉLA - Marijuana` is the key
`adlamarijuana`, `IVE - 섬찟` is `ive`): it is a *comparison* key, applied to both sides of a queue-title /
filename match, and both sides lose the same characters.

## Checks added, and the suite they ran in

`SyncViewModelTest` carries both rules:

* `a row whose file carries half its tags takes the rest from the file's own name` - the split, the first
  ` - `, the tags' precedence, and the two answers that must not change (an artist with a name carrying no
  separator, a title with a name carrying an artist).
* `a chain's folder keeps the letters of the name the person gave the chain` - the accented, stroked,
  ligatured and syllabled names above, a name carrying a path separator, the host's name used only when the
  phone named no name, and a chain with no name at all named by its code.

Run on 2026-11-30, on the build these changes came off:

| check | result |
|---|---|
| `:app:testDebugUnitTest` | **105 tests, 0 failures, 0 errors** — `SyncViewModelTest` 26 (was 24), `SyncPageTest` 19, `ChainSyncTest` 13, `PlayQueueTest` 16, `PlaybarTest` 12, `RowTapsTest` 8, `PlayerTabsTest` 6, `PhonePlayerTest` 5 |
| `:protocol:test` | **17 tests, 0 failures** (`LiveHostTest` and `LiveTranscodeTest` skip themselves with no host named, as designed) |
| desktop gate, `GUI Test Suite/run_suite.py` | **1465 / 1465 checks, 36.2 wall seconds**, exit 0 — nothing on the desktop side moved, and the phone's copy of `_split_artist_title` is checked against the desktop's own `_title_matches_filename` checks in `probe_sync` |

## The gate's fingerprint line, fixed on the way

`build_dir_cython/run_gate.ps1` asked `Get-FileHash -Algorithm SHA2512`, which is not an algorithm - the
line `DIST FINGERPRINT` in `gate-protocol.log` has been empty since the line was written. It is `SHA512`,
and the line carries a hash.
