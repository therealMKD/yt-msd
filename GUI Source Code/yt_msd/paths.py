# Open Source Software under the Apache License, Version 2.0
# Part of the yt-msd GUI package (yt_msd.paths).
import os
import sys
from PySide6.QtGui import QIcon


# ============================================================
# APPLICATION ICON (title bar, taskbar, system tray)
# ============================================================

def program_file():
    """The file this program was started as: the.pyw in the source tree, the exe once installed.
    Deliberately not `__file__`.
    """
    if getattr(sys, "frozen", False):
        return os.path.abspath(sys.executable)
    entry = getattr(sys.modules.get("__main__"), "__file__", None)
    if not entry and sys.argv:
        entry = sys.argv[0]
    if not entry:
        return ""
    return os.path.abspath(entry)



def program_folder():
    """The folder the program itself was started from. gui_config.json, icon-256x256.ico, a bundled
    yt-dlp.exe and yt-msd-crash.log all live beside the file the program was started as - the.pyw in
    the source tree, the exe once installed.
    """
    started_as = program_file()
    return os.path.dirname(started_as) if started_as else ""



def _app_icon_path():
    """Absolute path to icon-256x256.ico: inside the packaged app when frozen, next to the program otherwise."""
    if getattr(sys, "frozen", False):
        base = getattr(sys, "_MEIPASS", os.path.dirname(os.path.abspath(sys.executable)))
    else:
        base = program_folder()
    return os.path.join(base, "icon-256x256.ico")



def app_icon():
    """The application icon, or None when icon-256x256.ico is missing or unreadable."""
    path = _app_icon_path()
    if os.path.isfile(path):
        icon = QIcon(path)
        if not icon.isNull():
            return icon
    return None



def is_packaged_build():
    """True when yt-msd is running as the packaged exe, False when it is running the source file."""
    return bool(getattr(sys, 'frozen', False))
