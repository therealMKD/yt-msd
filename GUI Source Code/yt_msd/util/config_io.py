# Open Source Software under the Apache License, Version 2.0
# Part of the yt-msd GUI package (yt_msd.util.config_io).
import json
import os
import re
import shutil
import time


# ============================================================
# THE SETTINGS FILE, WRITTEN SO THAT IT SURVIVES A BAD READ
# ============================================================

CONFIG_FILE_NAME = "gui_config.json"

# The last settings file that read all the way through. Written from the file in place only when that
# file parsed, so this name never comes to mean "the last broken one".
BACKUP_SUFFIX = ".bak"

# Dated copies kept by snapshot_config(): gui_config.reset-20261228-203105.json,
# gui_config.before-import-...json, gui_config.corrupt-...json.
SNAPSHOT_PREFIX = "gui_config."
SNAPSHOT_SUFFIX = ".json"
SNAPSHOT_KEEP = 10
_SNAPSHOT_NAME = re.compile(r"^gui_config\.[a-z0-9_-]+-\d{8}-\d{6}(-\d+)?\.json$")

# The side name a write goes to before it is moved into place. One name, because every writer of this
# file holds _CONFIG_WRITE_LOCK while it writes.
_TEMP_SUFFIX = ".writing"


def read_config(path):
    """(ok, data, why_not) for the settings file at `path`.
    Answers (True, {}, "") when there is no file at all: that is a first run, and a first run is
    allowed to write settings.
    """
    if not path or not os.path.exists(path):
        return True, {}, ""
    try:
        with open(path, "r", encoding="utf-8") as handle:
            data = json.load(handle)
    except Exception as exc:
        return False, {}, "%s: %s" % (type(exc).__name__, exc)
    if not isinstance(data, dict):
        # A file that parses but holds a list, a string or a number is not this program's settings.
        # Reading it as settings would empty the window out and write the emptiness back.
        return False, {}, "it holds %s, not a settings object" % type(data).__name__
    return True, data, ""


def write_config(path, data, roll_backup=True):
    """Put `data` at `path`, or leave the file that is there exactly as it was."""
    temp_path = "%s%s" % (path, _TEMP_SUFFIX)
    try:
        with open(temp_path, "w", encoding="utf-8") as handle:
            json.dump(data, handle, indent=4)
            handle.flush()
            os.fsync(handle.fileno())
        if roll_backup:
            roll_backup_from(path)
        os.replace(temp_path, path)
        return True
    except Exception:
        try:
            os.remove(temp_path)
        except OSError:
            pass
        return False


def roll_backup_from(path):
    """Copy the settings file in place onto gui_config.json.bak, if it can be read.
    A backup of a file that cannot be read is not the last-known-good settings, and overwriting a
    good backup with a broken file would turn one recoverable mistake into none.
    """
    ok, _data, _reason = read_config(path)
    if not ok:
        return False
    try:
        shutil.copy2(path, "%s%s" % (path, BACKUP_SUFFIX))
        return True
    except OSError:
        return False


def backup_path(path):
    """The name of the rolling backup beside `path`, whether or not it exists yet."""
    return "%s%s" % (path, BACKUP_SUFFIX)


def snapshot_config(path, reason="copy"):
    """Keep a dated copy of the file that is in place, and prune the oldest ones.
    Called by everything that throws settings away on purpose: a reset to defaults, a whole-config
    import, and the repair path for a file that cannot be read.
    """
    if not path or not os.path.exists(path):
        return ""
    words = re.sub(r"[^a-z0-9_-]", "-", str(reason or "copy").lower().strip()) or "copy"
    stem = "%s%s-%s" % (SNAPSHOT_PREFIX, words, time.strftime("%Y%m%d-%H%M%S"))
    folder = os.path.dirname(path) or "."
    target = os.path.join(folder, stem + SNAPSHOT_SUFFIX)
    n = 1
    while os.path.exists(target):
        # Two snapshots in the same second, or a name somebody else already used: the older one is never
        # overwritten, because a snapshot that can be overwritten is not a backup.
        target = os.path.join(folder, "%s-%d%s" % (stem, n, SNAPSHOT_SUFFIX))
        n += 1
    try:
        shutil.copy2(path, target)
        # copy2 carries the settings file's own last-saved timestamp across with the bytes, so several
        # snapshots taken within a minute of each other all claim to have been taken at the same instant
        # - and prune_snapshots() keeps "the newest ten", which on ties is a coin toss that is quite
        # happy to drop the snapshot that was taken a moment ago.
        os.utime(target, None)
    except OSError:
        return ""
    prune_snapshots(folder)
    return target


def prune_snapshots(folder):
    """Keep the newest SNAPSHOT_KEEP snapshots in `folder` and drop the rest.
    Ten is plenty to go back to something, and a folder holding a copy of every settings file the
    program ever wrote is a folder nobody reads.
    """
    try:
        names = [n for n in os.listdir(folder) if _SNAPSHOT_NAME.match(n)]
    except OSError:
        return
    dated = []
    for name in names:
        try:
            dated.append((os.path.getmtime(os.path.join(folder, name)), name))
        except OSError:
            continue
    dated.sort(reverse=True)
    for _mtime, name in dated[SNAPSHOT_KEEP:]:
        try:
            os.remove(os.path.join(folder, name))
        except OSError:
            pass


def repair_from_backup(path):
    """The live settings file cannot be read and the backup can: put the backup back.
    Keeps the unreadable file first, as a `corrupt` snapshot, so the bytes that would not parse are
    still there for somebody to read afterwards - then copies the backup into place.
    """
    backup = backup_path(path)
    if not os.path.exists(backup):
        return "", ""
    ok, _data, _reason = read_config(backup)
    if not ok:
        return "", ""
    kept = snapshot_config(path, "corrupt")
    try:
        # Copied, not moved: the backup still exists after a repair, so a second bad write to the
        # repaired file has somewhere to go back to as well.
        shutil.copy2(backup, path)
    except OSError:
        return kept, ""
    return kept, backup
