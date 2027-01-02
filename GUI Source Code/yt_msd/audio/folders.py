# Open Source Software under the Apache License, Version 2.0
# Part of the yt-msd GUI package (yt_msd.audio.folders).
"""Which files a pass sees: the folder it was given, and everything under it when it is told to look."""
import os
from pathlib import Path

from yt_msd.constants import TAGGABLE_EXTENSIONS


def audio_files(folder, include_subfolders=False, extensions=TAGGABLE_EXTENSIONS):
    """The files of `folder` whose suffix is in `extensions`, in the order a pass should walk them.
    `folder` that cannot be read raises `OSError`, which is what every caller here already handled:
    the album-art pass answers it with "Could not read the folder" and the renamer has refused the
    path long before.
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
        # Sorted in place, which is the only way `os.walk` is told the order to go down in, and the
        # order a person expects when a pass prints one line per file: `Christian` before `Kpop` before
        # `New`.
        dirnames.sort()
        for name in sorted(filenames):
            path = Path(dirpath) / name
            if path.suffix.lower() in wanted:
                found.append(path)
    return found
