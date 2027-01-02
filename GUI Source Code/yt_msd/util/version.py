# Open Source Software under the Apache License, Version 2.0
# Part of the yt-msd GUI package (yt_msd.util.version).
import os
import re

from yt_msd.constants import UPDATE_REPO


def _release_asset_file(asset):
    """(file name, download url) of one GitHub release asset, or ("", "") if it is unusable."""
    if not isinstance(asset, dict):
        return "", ""
    name = (asset.get("name") or "").strip()
    url = (asset.get("browser_download_url") or "").strip()
    return name, url



def select_release_asset(assets, wanted_name):
    """Choose which file of a release this build should download.
    A release page lists its files in whatever order the uploads happened to land in, so the first
    asset is not necessarily the one worth downloading.
    """
    wanted_name = (wanted_name or "").strip().lower()
    wanted_ext = os.path.splitext(wanted_name)[1]
    setup_like = None
    same_ext = None
    for asset in assets or []:
        name, url = _release_asset_file(asset)
        if not name or not url:
            continue
        lowered = name.lower()
        if lowered == wanted_name:
            return name, url
        if not lowered.endswith(wanted_ext):
            continue
        if same_ext is None:
            same_ext = (name, url)
        if wanted_ext == ".exe" and "setup" in lowered and setup_like is None:
            setup_like = (name, url)
    return setup_like or same_ext or ("", "")



# The packaged GUI has no console of its own, so the renamer is run by starting a second copy of the
# same exe with --renamer (see run_mp3_renamer).


def _extract_version_number(text):
    """Isolate the full numeric version (including decimals) from a tag like 'RELEASE-3.0' -> (3, 0)."""
    tokens = re.findall(r"\d+(?:\.\d+)*", text or "")
    if not tokens:
        return (0,)
    # Prefer the token that looks most like a complete version (most dots, then longest).
    token = max(tokens, key=lambda s: (s.count("."), len(s)))
    parts = [int(p) for p in token.split(".") if p.isdigit()]
    return tuple(parts) if parts else (0,)



def _version_is_newer(latest, current):
    """Return True if 'latest' is a greater version than 'current' (shorter tuple zero-padded)."""
    n = max(len(latest), len(current))
    latest = tuple(list(latest) + [0] * (n - len(latest)))
    current = tuple(list(current) + [0] * (n - len(current)))
    return latest > current


# How a release on GitHub is named in this repository: the version the app carries, with "RELEASE-" in
# front of it ("RELEASE-3.4", "RELEASE-3.2").
RELEASE_TAG_PREFIX = "RELEASE-"


def release_notes_url(version):
    """The release page holding the notes for a version of yt-msd."""
    base = f"https://github.com/{UPDATE_REPO}/releases"
    tokens = re.findall(r"\d+(?:\.\d+)*", str(version or ""))
    if not tokens:
        return base
    number = max(tokens, key=lambda s: (s.count("."), len(s)))
    parts = number.split(".")
    if len(parts) > 2 and parts[-1] == "0":
        number = ".".join(parts[:-1])
    return f"{base}/tag/{RELEASE_TAG_PREFIX}{number}"


def version_notes_are_due(current_version, seen_version):
    """Whether a copy running 'current_version' should say out loud that it is now on that version."""
    current = _extract_version_number(current_version)
    if not re.search(r"\d", str(current_version or "")):
        # Nothing to announce, and nothing worth recording as announced.
        return False
    seen_text = str(seen_version or "").strip()
    if not seen_text:
        return True
    return _version_is_newer(current, _extract_version_number(seen_text))
