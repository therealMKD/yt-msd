# Open Source Software under the Apache License, Version 2.0
# Part of the yt-msd GUI package (yt_msd.subproc).
import os
import sys
import subprocess



def _hidden_window_kwargs():
    """subprocess kwargs that stop helper programs from flashing a console window."""
    if sys.platform != "win32":
        return {}
    startupinfo = subprocess.STARTUPINFO()
    startupinfo.dwFlags |= subprocess.STARTF_USESHOWWINDOW
    return {"startupinfo": startupinfo, "creationflags": 0x08000000}



def _child_utf8_env():
    """Ask child programs for UTF-8 so titles and JSON survive non-ASCII text."""
    env = dict(os.environ)
    env["PYTHONIOENCODING"] = "utf-8"
    return env


def windowed_python():
    """The interpreter that starts another copy of this program with no console window of its own."""
    exe = os.path.abspath(sys.executable)
    if os.path.basename(exe).lower() == "python.exe":
        candidate = os.path.join(os.path.dirname(exe), "pythonw.exe")
        if os.path.exists(candidate):
            return candidate
    return exe


def reopen_program_window():
    """Start a fresh window of this program and let go of it."""
    if getattr(sys, "frozen", False):
        argv = [os.path.abspath(sys.executable)]
    else:
        # Only the source half needs `program_file`, and only in the source half is asking for it cheap:
        # the module that holds it belongs to the window, and brings Qt along with it.
        from yt_msd.paths import program_file
        started_as = program_file()
        if not started_as:
            return
        argv = [windowed_python(), started_as]
    try:
        # Started the way the program is started by double-clicking it: no console, and no
        # `_hidden_window_kwargs()` - those are for helpers that must not show anything, and this is the
        # one copy of the program that exists in order to be seen.
        subprocess.Popen(argv)
    except OSError:
        pass      # a window that cannot be started is the state the person was already in
