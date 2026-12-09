# The cover that was fetched twice — 9 Dec 2026

A person's phone was fetching album art for tracks that already carry it, and keeping the fetched copy
beside the file that has it. Two fixes for this have been in the tree for a day (`EmbeddedCoverSource`
on the phone, `_carry_art` + `copy_rev` on the host), and the fetching went on. It turns out both halves
are correct, that the machine in the middle was the problem, and that one thing on the phone genuinely
needed doing after all.

## What was measured, on this machine, today

| | |
|---|---|
| the PC's own files | 470 audio files in `C:\Users\mason\Music`, **440 of them carry their own picture** (23 KB to 192 KB each) |
| the copies on the phone | 36 kept chain files, **none of them carries a picture** — every one is ffmpeg's own tag (`TSSE Lavf62…`) with no `APIC` in it, while 35 of the 36 have one on the PC |
| the two readers of a PC file | mutagen sees a picture in 440, this program's own `read_art` sees one in the same 440 — **no disagreement**, so the art pass's "already has one" gate and the carry's read of the source are both honest |
| a conversion made here, just now, by this tree | `…-96k-r2-…mp3`, **carries the source's own JPEG, byte for byte** (31,333 of them), as an `ID3v2.4` `APIC` of kind 3 — which is what `id3Picture` on the phone reads back as `front cover` |
| the host that is actually running | `...\Programs\yt-msd\yt-msd-gui.exe`, **built 8 Dec 2026 20:59**, answering `AUTH` with `{"chain_name","files_count","protocol_version","status"}` — **no `copy_rev` at all** |

That last row is the whole of it. The cover carry into a phone copy, the `r2` recipe tag in the
conversion cache's names, and the `copy_rev` the phone re-asks on are all **9 Dec work**. The installed
build that is answering the phone is 8 Dec, so:

  * its small copies are made with `-vn` and nothing lifts the picture across — the phone is handed a
    pictureless copy of a file that has one, exactly as before the fix; and
  * it names no `copy_rev`, so the phone reads `LEGACY_COPY_REV`, and `ChainSync.holdsTheBytes` keeps
    every copy it already holds — the pictureless ones included — because for a legacy host the size
    test is still the honest one.

So the phone does the only thing it can with a file that has no picture in it: it asks Apple, then
Deezer, and keeps the answer in `album-covers/`. Given the bytes it was handed, that is correct
behaviour. **The fix that is sitting in the tree never reached the machine that makes the copies.**

## What the phone now does about the space

Fixing the host stops the fetches. It does not take back the covers already fetched, and it does not
take back the covers that get fetched in the window between now and the next chain sync: a recording
whose file carries its own picture has no further use for a web answer about the same recording, and
nothing in the app noticed that.

`CoverCache.drop(artist, title, filenameHint)` takes one recording's kept cover back and answers with
the bytes it freed, through the same name guard every other read, count and delete runs through.
`SyncViewModel.coverAsk` calls it in the branch that found the file's own cover — which is the moment
the phone knows the kept copy is redundant, and the only moment anything does. The Settings line beside
the switch is republished from the numbers, so the number goes down as the duplicates go out.

Checks: `C14` in `CoverCacheTest` (one recording's cover, and only that recording's; a second asking
frees nought; a name with no key reaches no file), and a `CoverFlowTest` check that plays a recording
whose web answer is kept, finds the file carrying its own cover the second time, and lands with an empty
cache, an unchanged web ask count, and `No covers cached.` on the line.

## The trap in the measuring, which is worth writing down

Half of this was first read wrong, in the probe and not in the app: a hand-written ID3v2 walker that reads
a v2.4 frame's four size bytes plainly instead of synchsafe sizes a 31 KB cover at 95 KB, decides the frame
runs past the tag, stops walking, and reports a file with a cover on it as carrying nothing. `Tags.kt`'s
`id3Picture` gets this right (`version == 4 -> synchsafe(frames, at + 4)`); the probe that was meant to
replay it did not, and its first answers were nonsense. Any future walker of this tag - in a probe, in the
desktop, or in a second reader on the phone - has to keep the same split: **v2.3 frames are sized plainly,
v2.4 frames are sized seven-bits-a-byte**, and a frame whose size does not fit the block it is in is the end
of the walk, not a thing to clip.

## What was done on the PC, and what it answered before and after

Nothing in the source had to change - the installed app had to be replaced. `python build_gui_exe.py all`
(Cython, then PyInstaller, then Inno) produced a fresh `GUI Source Code\yt-msd-setup.exe`, the running
`yt-msd-gui` was closed, and the setup was run with `/VERYSILENT /SUPPRESSMSGBOXES /NORESTART` into the
same `%LOCALAPPDATA%\Programs\yt-msd` - `gui_config.json` is excluded from `[Files]`, so both hosted chains
survived the upgrade untouched.

`AUTH` answered by `host_rev_probe.py`, same machine, same port, minutes apart:

```
before: {"chain_name": "Other Playlist", "files_count": 470, "protocol_version": 1, "status": "OK"}
after:  {"chain_name": "Other Playlist", "copy_rev": 2, "files_count": 470, "protocol_version": 1, "status": "OK"}
```

The phone holds recipe-1 copies, so its next sync re-asks for the chain and gets copies that carry their
own covers; after that the file is asked first, the web is asked nothing, and `drop` clears what the old
days left behind as each recording is played. The re-ask is the whole chain, once - ~470 files on this
machine's chain - and it is the payment that stops the fetching.

The version the installed app reports is unchanged (3.5) - the desktop's own version number was not
touched by any of this, so `copy_rev` on `AUTH` is the number that says which build is answering.

## The probes, in `tmp/`, which say all of this again in ten seconds

| | |
|---|---|
| `art_survey.py` | how much of the PC's library carries a picture, and whether `read_art` agrees with mutagen about each one |
| `art_check.py` | the phone's copies (the first megabyte of each) against the PC's file of the same name: `FETCHED TWICE` is printed for a recording whose picture did not survive the trip. `--convert "<file>"` makes one copy here and reads it back |
| `carry_probe.py` | one conversion made end to end by this tree, in a cache folder of its own so a stale entry cannot be mistaken for the answer, and read back with the phone's walker - it exits 0 only when the copy carries the source's own bytes |
| `host_rev_probe.py` | one `AUTH` frame to the live host on 63350–63370, and the answer printed - the number the phone is being governed by |
| `tag_dump.py`, `tag_walk.py` | a tag taken apart frame by frame: every frame's four size bytes, what they mean read plainly and read synchsafe, and where each reading puts the next frame |
