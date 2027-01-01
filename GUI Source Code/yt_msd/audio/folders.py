# Open Source Software under the Apache License, Version 2.0
# Part of the yt-msd GUI package (yt_msd.audio.folders).
"""Which files a pass sees: the folder it was given, and everything under it when it is told to look.

Four passes walk a folder - rename/tag, the pre-tagged snapshot the normalization pass is handed, the
loudness pass itself, and album art - and every one of them used to write its own
`sorted(folder.iterdir())`. That is how "subfolders are ignored" came to be true four times over with
nobody having decided it four times, and it is why `-sub` is one flag and not four: the answer to "which
files" is asked by every pass and should be given once.

The answer is deliberately not recursive by default. A person who points the renamer at a folder means
that folder, and a pass that went looking on its own would re-tag and re-encode folders he never picked -
which for the loudness pass means a lossy re-encode of every file under it. So `include_subfolders` is
opt-in, and when it is on, the order is the order a person reads a folder listing in: the files of one
folder first, then its folders in name order, each of those the same way.

Nothing here opens a file, and nothing here decides what counts as audio - the caller names the
extensions, because the album-art pass counts a file of a kind it cannot tag and the rename pass does not
even see it.
"""
import os
from pathlib import Path

from yt_msd.constants import TAGGABLE_EXTENSIONS


def audio_files(folder, include_subfolders=False, extensions=TAGGABLE_EXTENSIONS):
    """The files of `folder` whose suffix is in `extensions`, in the order a pass should walk them.

    `folder` that cannot be read raises `OSError`, which is what every caller here already handled: the
    album-art pass answers it with "Could not read the folder" and the renamer has refused the path long
    before. A missing folder is reported rather than answered with an empty list, because an empty list
    reads as "nothing to do" and that is the wrong answer to give about a folder that does not exist.

    `include_subfolders` walks, and `os.walk` is what walks: a folder it cannot enter is left out of the
    list and out of the pass rather than ending it, which is the ordinary state of a library folder that
    spans a network drive somebody else mounted.
    """
    root = Path(folder)
    wanted = set(extensions)
    if not include_subfolders:
        return [path for path in sorted(root.iterdir())
                if path.is_file() and path.suffix.lower() in wanted]
    if not root.is_dir():
        raise OSError("Not a folder: %s" % root)
    found = []
    for dirpath, dirnames, filenames in os.walk(str(root)):
        # Sorted in place, which is the only way `os.walk` is told the order to go down in, and the order
        # a person expects when a pass prints one line per file: `Christian` before `Kpop` before `New`.
        dirnames.sort()
        for name in sorted(filenames):
            path = Path(dirpath) / name
            if path.suffix.lower() in wanted:
                found.append(path)
    return found
