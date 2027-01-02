r"""The shell of the program: one copy at a time, and where an unhandled error goes.

Sections SH-A..SH-E cover the two pieces of `GUI Source Code/yt-msd-gui.pyw` that exist before any
window does - the local name that keeps a second copy from starting, and the reporting that catches
what nothing else caught - and, since wave 5e moves them into `yt_msd.instance` and `yt_msd.crash`,
it is also the check that the move did not break the routes into them.

Recipe (AI Readme section 20): the `.pyw` is copied to a throwaway `.py` in this folder's `copy/` and
imported, then driven directly. Anything replaced goes through harness_seam.py; nothing is written
into the entry point by hand.

What is stood in for, and why:

  - `crash_log_folders`. Left alone it points at the folder this program sits in and at
    %LOCALAPPDATA%\yt-msd, and every check below writes a crash - so the log the checks write would
    land in the real log a user reads. It is replaced through the seam for the length of the logging
    sections, with the fixture folders of this suite as the answer, and its own behaviour is checked
    against `seam.original`, which is the one the program calls.
  - `QMessageBox` while a crash dialog is raised, and `os` for the one name `open_crash_log` uses.
    `box.exec()` blocks until someone dismisses it, and a stand-in for the box is the only way to
    read what the dialog says and to press its own button. `os` is replaced with
    `harness_seam.partial_module`, so every other attribute of `os` - `startfile` excepted - stays
    the genuine one.
  - `sys.stderr` is redirected with `contextlib.redirect_stderr` rather than patched, because it is
    the interpreter's own stream and not a name the program owns.
  - `sys.excepthook`, `threading.excepthook` and `sys.unraisablehook` are saved before
    `install_crash_reporting()` replaces them and put back at the end. They are the interpreter's
    state, not module-level names, so the seam has nothing to restore for them.

Two things are done for real rather than replaced. The single-instance check uses the program's own
`QLocalServer` and `QLocalSocket` under its own name - no LAN address is bound and no packet is put
on a network, which is probe_sync's rule, and a named local pipe is the mechanism the program itself
uses. And the reporter bridge is driven from a real background thread, because the whole reason
`CrashReporter` exists is that a thread cannot raise a dialog on its own.

Everything written lands in `copy/shell_fixture/`, rebuilt at the start of the run and deleted at the
end. The crash log written by the checks is written there, never to the real one.
"""
import ast
import contextlib
import gc
import importlib.util
import io
import os
import re
import shutil
import sys
import threading
import time
import types

from pathlib import Path

from PySide6.QtWidgets import QApplication

HERE = os.path.dirname(os.path.abspath(__file__))              # .../GUI Source Code/GUI Test Suite
SRC = os.path.join(os.path.dirname(HERE), "yt-msd-gui.pyw")    # the master copy, one folder up
SRC_DIR = os.path.dirname(SRC)       # GUI Source Code, which now also holds the yt_msd package
if SRC_DIR not in sys.path:
    sys.path.insert(0, SRC_DIR)      # the copy below imports that package, so it must be reachable
COPY_DIR = os.path.join(HERE, "copy")
os.makedirs(COPY_DIR, exist_ok=True)
TMP_PY = os.path.join(COPY_DIR, "yt_msd_shell_under_test.py")
shutil.copyfile(SRC, TMP_PY)
_spec = importlib.util.spec_from_file_location("yt_msd_shell_under_test", TMP_PY)
mod = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(mod)

import harness_seam as seam

seam.install(mod, SRC_DIR)

# The log a real copy of this program would write to, snapshotted before anything below can write.
# No check in this suite is allowed to land a crash in it: every write is redirected into the
# fixture folder instead, and SH-E12 proves the difference.
_REAL_LOGS = [Path(folder) / mod.CRASH_LOG_NAME for folder in seam.original("crash_log_folders")()]
_REAL_LOG_WAS = {log: (log.read_bytes() if log.exists() else None) for log in _REAL_LOGS}

CHECKS = 0
FAILS = []


def check(label, cond, detail=""):
    global CHECKS
    CHECKS += 1
    if cond:
        print(f"ok   {label}")
    else:
        FAILS.append(label)
        print(f"FAIL {label} {detail}")


FIXTURE_ROOT = Path(COPY_DIR) / "shell_fixture"
shutil.rmtree(FIXTURE_ROOT, ignore_errors=True)
FIXTURE_ROOT.mkdir(parents=True, exist_ok=True)


def fixture(name):
    """A folder under the fixture root, always fresh."""
    folder = FIXTURE_ROOT / name
    shutil.rmtree(folder, ignore_errors=True)
    folder.mkdir(parents=True, exist_ok=True)
    return folder


LOG_FOLDER = fixture("crash log")
# A folder this machine will not make: the name itself is illegal on Windows, so no drive
# or permission setting can accidentally make it writable.
_UNWRITABLE = str(Path(COPY_DIR) / "not:a:usable:folder")
_UNWRITABLE_EXISTS = Path(_UNWRITABLE).exists()


def _capture(statement):
    """Run one statement and hand back the exception it raised, as sys.exc_info() does.

    exec rather than eval, because the statements this suite needs include `raise ...`, and
    BaseException rather than Exception, because KeyboardInterrupt is one of the routes checked and
    is precisely the one the program hands back to the interpreter untouched.
    """
    try:
        exec(compile(statement, __file__, "exec"), {})
    except BaseException:
        return sys.exc_info()
    return (None, None, None)

_QT_APP = QApplication.instance() or QApplication([])

# ===========================================================================
# SH-A: one copy at a time
# ===========================================================================
# The round trip below is real - a local server and a socket, the mechanism the program
# itself uses - but it is done under a name belonging to this suite rather than the
# program's own. Left as the program's name, a running copy of yt-msd on this machine would
# have its name taken away by the probe. The name itself is checked separately.
check("SH-A1 the name a second copy looks for is the program's own, spelled out rather than composed",
      mod.SINGLE_INSTANCE_NAME == "yt-msd-gui-single-instance", mod.SINGLE_INSTANCE_NAME)

_PROBE_NAME = "yt-msd-shell-probe-single-instance"
seam.patch("SINGLE_INSTANCE_NAME", _PROBE_NAME)


class AttentionWindow:
    """The window a second copy is answered with: it records being asked to come forward."""

    def __init__(self):
        self.attention_requested = 0

    def request_attention(self):
        self.attention_requested += 1


check("SH-A2 with nothing holding the name, asking finds nobody - which is what lets the first copy carry on",
      mod.ask_running_instance_to_show() is False)

_server = mod.take_single_instance_name()
check("SH-A3 claiming the name hands back a server that is actually listening on that name",
      _server is not None and _server.isListening() and _server.serverName() == _PROBE_NAME,
      (_server, getattr(_server, "serverName", lambda: None)()))

_window = AttentionWindow()
check("SH-A4 with the name claimed, a second copy finds the first - and finds it without creating anything of its own",
      mod.ask_running_instance_to_show() is True and _server.isListening(), _server)
check("SH-A5 and asking does not disturb the copy holding it: the server is still listening afterwards",
      _server.isListening(), _server)

_server.close()
_stale = mod.take_single_instance_name()
check("SH-A6 a name left behind by a copy that was killed rather than closed is dropped first, so a crash cannot lock the program out of starting again",
      _stale is not None and _stale.isListening(), _stale)
_stale.close()

check("SH-A7 with the name released again, asking finds nobody again - the answer follows the name, not the history of who held it",
      mod.ask_running_instance_to_show() is False)

check("SH-A8 a window that has been asked nothing yet starts at nothing, so what the next check counts is the program's answer and not its own history",
      _window.attention_requested == 0)

# The arrival only lands once the event loop is given a turn, because that is how the listening end
# notices it. A running copy of the program is already in its loop; this suite is not, so it turns
# the loop here rather than measuring its own pacing.
_arrivals = []
_server = mod.take_single_instance_name()
_server.newConnection.connect(lambda: _arrivals.append(True))


def _arrival_has_landed(up_to_seconds=3.0):
    deadline = time.time() + up_to_seconds
    while not _arrivals and time.time() < deadline:
        QApplication.processEvents()
        time.sleep(0.01)
    return bool(_arrivals)


mod.ask_running_instance_to_show()
_landed = _arrival_has_landed()
mod.accept_instance_request(_server, _window)
check("SH-A9 an arrival is read, the arriving end of it is let go, and the window is asked to come forward",
      _landed and _window.attention_requested == 1, (_landed, _window.attention_requested))
mod.accept_instance_request(_server, _window)
check("SH-A10 with nobody waiting, accepting answers nobody: the window is not asked a second time for a request that was never made",
      _window.attention_requested == 1, _window.attention_requested)
_server.close()


class _FailedServer:
    """A server that cannot take the name, standing in for a machine where it is refused."""

    def __init__(self):
        self.asked_to_listen = 0

    @staticmethod
    def removeServer(name):
        return True

    def listen(self, name):
        self.asked_to_listen += 1
        return False


class _ThrowingServer(_FailedServer):
    def listen(self, name):
        raise OSError("this machine will not hand out that name")


seam.patch("QLocalServer", _FailedServer)
_refused = mod.take_single_instance_name()
seam.patch("QLocalServer", _ThrowingServer)
_thrown = mod.take_single_instance_name()
seam.restore("QLocalServer")
check("SH-A11 a name that is refused is answered with None, not with a half-built server or an exception - so the copy carries on instead of not opening",
      _refused is None and _thrown is None, (_refused, _thrown))

_entry_source = Path(TMP_PY).read_text(encoding="utf-8")
_entry_block = _entry_source.split('if __name__ == "__main__":', 1)[-1]
_asking_line = next((i for i, line in enumerate(_entry_block.splitlines())
                     if "ask_running_instance_to_show()" in line), None)
_window_line = next((i for i, line in enumerate(_entry_block.splitlines())
                     if "MainApp()" in line), None)
check("SH-A12 the entry block asks the running copy before it builds a window, so a second copy never opens a second set of watchers, LAN services or settings file",
      _asking_line is not None and _window_line is not None and _asking_line < _window_line
      and "sys.exit" in _entry_block.splitlines()[_asking_line + 1],
      (_asking_line, _window_line))

check("SH-A13 the window this answers is asked through Qt's own bring-to-front pair, which the program's window has",
      hasattr(mod.MainApp, "request_attention") and callable(mod.MainApp.request_attention),
      [name for name in ("raise_", "activateWindow", "request_attention")
       if hasattr(mod.MainApp, name)])
seam.restore("SINGLE_INSTANCE_NAME")
check("SH-A14 the name this suite borrowed is handed back, and nothing of the program's is left claimed",
      seam.read("SINGLE_INSTANCE_NAME") == "yt-msd-gui-single-instance"
      and not seam.is_patched("SINGLE_INSTANCE_NAME"), seam.read("SINGLE_INSTANCE_NAME"))



# ===========================================================================
# SH-B: where a crash is written
# ===========================================================================
# Every write below goes through a stand-in for the folders the log may live in, so the
# crashes these checks invent cannot land in the log a user reads. The function's own
# answer is checked against the original the program calls.
_LOG_WRITES = []
seam.patch("crash_log_folders", lambda: [_UNWRITABLE, str(LOG_FOLDER)])

_real_folders = seam.original("crash_log_folders")()
_started_from = os.path.dirname(os.path.abspath(__file__))
_reports_from = os.path.dirname(os.path.abspath(
    seam.original("crash_log_folders").__code__.co_filename))
check("SH-B1 the log may live in the folder the program was started from, and in the per-user folder under %LOCALAPPDATA% as the fallback",
      _real_folders and _real_folders[0] == _started_from
      and any(folder.endswith(os.path.join("yt-msd")) for folder in _real_folders),
      (_real_folders, _started_from))
check("SH-B1b and it is the folder the program was started from rather than the folder the reporting code itself now lives in, which is where the log would go if the folder were still taken from `__file__` after the move",
      _reports_from != _started_from and _reports_from not in _real_folders,
      (_reports_from, _real_folders))
check("SH-B2 nothing unusable is on that list: no empty entry, no folder named twice",
      all(folder for folder in _real_folders) and len(set(_real_folders)) == len(_real_folders),
      _real_folders)

check("SH-B3 the traceback a crash reports is the real one - the file, the line and the error are all in it",
      "ZeroDivisionError" in mod.traceback_text(*_capture("1 // 0"))
      and "probe_shell.py" in mod.traceback_text(*_capture("1 // 0")),
      mod.traceback_text(*_capture("1 // 0")))

class _Unformattable(Exception):
    """An error whose traceback cannot be walked at all - the case traceback_text exists for."""


check("SH-B4 an error whose traceback will not format is still reported, as itself rather than as nothing",
      "could not be formatted" in mod.traceback_text(_Unformattable, _Unformattable("broken"),
                                                     "not a traceback at all"),
      mod.traceback_text(_Unformattable, _Unformattable("broken"), "not a traceback at all"))

_first = mod.write_crash_log("First fault", "the detail of the first fault")
check("SH-B5 a crash is written into the first folder that will take it, and the folder it landed in is said out loud",
      _first is not None and os.path.basename(_first) == mod.CRASH_LOG_NAME
      and os.path.dirname(_first) == str(LOG_FOLDER), _first)
check("SH-B6 the folder it could not write to is skipped rather than reported as the place it was written",
      _first is not None and _UNWRITABLE not in _first and not Path(_UNWRITABLE).exists(),
      (_first, _UNWRITABLE_EXISTS))
_written = Path(_first).read_text(encoding="utf-8")
check("SH-B7 an entry names the fault, the program, the build it came from and the detail, so a log read later is readable",
      "First fault" in _written and "yt-msd" in _written and str(mod.APP_VERSION) in _written
      and "the detail of the first fault" in _written and "python source" in _written,
      _written)
check("SH-B8 it says which machine it happened on and how the program was started, which is what a log without them cannot answer",
      "Python " in _written and "Started as:" in _written, _written)
check("SH-B9 every entry is set apart from the one before it, so two crashes do not read as one",
      "=" * 72 in _written, _written)

mod.write_crash_log("Second fault", "and the detail of the second")
_written = Path(_first).read_text(encoding="utf-8")
check("SH-B10 a second crash is added to the log rather than replacing the first - the log is the history, not the last word",
      "First fault" in _written and "Second fault" in _written
      and _written.index("First fault") < _written.index("Second fault"), _written)

_entry_shape = mod.crash_log_entry("Verbatim entry", "the exact detail")
check("SH-B11 one entry is built as a block - the rule, the header naming what happened, the machine, how it was started, the detail, then a blank line - so entries can be read apart from each other",
      _entry_shape.startswith("=" * 72) and _entry_shape.splitlines()[1].count(" | ") == 3
      and "Started as:" in _entry_shape and "the exact detail" in _entry_shape
      and _entry_shape.endswith("\n"), _entry_shape)

_small = Path(fixture("small log")) / mod.CRASH_LOG_NAME
_small.write_text("a log that is well under the limit\n", encoding="utf-8")
_before_small = _small.read_bytes()
mod.trim_crash_log(_small)
check("SH-B12 a log under the limit is left exactly as it was - trimming is not tidying",
      _small.read_bytes() == _before_small, _small.stat().st_size)

_big = Path(fixture("big log")) / mod.CRASH_LOG_NAME
_big.write_bytes(b"old half\n" + b"x" * (mod.CRASH_LOG_MAX + 4096))
mod.trim_crash_log(_big)
_after_big = _big.read_bytes()
check("SH-B13 past the limit the older half is dropped and the newer half is kept, because a log no one can open reports nothing",
      len(_after_big) < mod.CRASH_LOG_MAX + 4096
      and b"oldest entries were dropped" in _after_big and b"old half" not in _after_big
      and _after_big.endswith(b"x" * 1024), len(_after_big))

Path(_first).write_bytes(b"the oldest part\n" + b"x" * (mod.CRASH_LOG_MAX + 4096))
mod.write_crash_log("After a long log", "written into a log that had to be trimmed")
_after_write = Path(_first).read_bytes()
check("SH-B14 the log is kept under the limit as it is written, not only when someone remembers to trim it, and the new crash is still in it",
      len(_after_write) < mod.CRASH_LOG_MAX + 4096 and b"After a long log" in _after_write
      and b"oldest entries were dropped" in _after_write, len(_after_write))
check("SH-B15 and a trim that cannot be done is not an error - a failing program is not asked to report a second one",
      mod.trim_crash_log(Path(str(fixture("no log here"))) / mod.CRASH_LOG_NAME) is None)

_nowrite = None
seam.patch("crash_log_folders", lambda: [_UNWRITABLE])
try:
    _nowrite = mod.write_crash_log("Nowhere to write", "detail with nowhere to go")
finally:
    seam.patch("crash_log_folders", lambda: [_UNWRITABLE, str(LOG_FOLDER)])
check("SH-B16 when no folder will take it, the writer says so with None instead of raising or claiming a file",
      _nowrite is None and not Path(_UNWRITABLE).exists(), _nowrite)

# crash_log_folders stays replaced through the rest of this suite: the routes in SH-D write
# crashes too, and none of them may reach the log a user reads. It is handed back in SH-E.

# ===========================================================================
# SH-C: the dialog, and the guards that decide whether it is raised
# ===========================================================================
class _Signal:
    def __init__(self):
        self.slots = []

    def connect(self, slot):
        self.slots.append(slot)

    def emit(self):
        for slot in self.slots:
            slot()


class _FakeButton:
    def __init__(self, text, role):
        self.text = text
        self.role = role
        self.clicked = _Signal()

    def press(self):
        self.clicked.emit()


class _FakeBox:
    """A message box that can be read and pressed without anyone having to dismiss it."""
    Critical = 16
    Warning = 14
    ActionRole = 2
    Ok = 1
    built = []

    def __init__(self, parent=None):
        self.parent_arg = parent
        self.built_in = threading.current_thread()
        self.icon = None
        self.title = ""
        self.text = ""
        self.informative = ""
        self.detailed = ""
        self.buttons = []
        self.standard = None
        self.exec_calls = 0
        _FakeBox.built.append(self)

    def setIcon(self, icon):
        self.icon = icon

    def setWindowTitle(self, title):
        self.title = title

    def setText(self, text):
        self.text = text

    def setInformativeText(self, text):
        self.informative = text

    def setDetailedText(self, text):
        self.detailed = text

    def addButton(self, text, role):
        button = _FakeButton(text, role)
        self.buttons.append(button)
        return button

    def setStandardButtons(self, which):
        self.standard = which

    def exec(self):
        self.exec_calls += 1
        return 0


_OS_REAL = seam.original("os")
_opened_logs = []


_DIALOG_GUARD = False


def guard_dialogs():
    """Hold the stand-in box up while the program's own handlers are installed.

    Once install_crash_reporting() has run, an error raised by this suite is an error the program
    catches: it would raise the real dialog and wait for someone to dismiss it. The guard is lifted
    again at SH-E, where the hooks are handed back to the interpreter.
    """
    global _DIALOG_GUARD
    seam.patch("QMessageBox", _FakeBox)
    _DIALOG_GUARD = True


def unguard_dialogs():
    global _DIALOG_GUARD
    seam.restore("QMessageBox")
    _DIALOG_GUARD = False


def raising(what="Something stopped", detail="the traceback of what stopped", path=None,
            press=None, box_class=None):
    """Raise the program's crash dialog against a box the suite can read and press.

    The stand-ins stay in place while the dialog is raised *and* while `press` runs, because the
    dialog offers to open the log through the program's own open-the-log function: pressing that
    after the stand-ins were handed back would open a file on the machine running the suite.
    `box_class` stands in a box that misbehaves, for the checks about what happens then.
    """
    box_class = box_class or _FakeBox
    _FakeBox.built.clear()
    _opened_logs.clear()
    mod._crash_state["dialog_times"] = []
    seam.patch("QMessageBox", box_class)
    seam.patch("os", seam.partial_module(_OS_REAL, startfile=lambda log_path: _opened_logs.append(log_path)))
    try:
        raised = mod.show_crash_dialog(what, detail, path)
        box = _FakeBox.built[0] if _FakeBox.built else None
        pressed = press(box) if (press is not None and box is not None) else None
        return raised, box, pressed
    finally:
        seam.restore("QMessageBox")
        seam.restore("os")
        if _DIALOG_GUARD:
            seam.patch("QMessageBox", _FakeBox)


def _press_log_button(box):
    log_buttons = [button for button in box.buttons if "log" in button.text.lower()]
    if log_buttons:
        log_buttons[0].press()
    return log_buttons


_raised, _box, _log_buttons = raising("Search thread died", "Traceback...\nValueError: no results",
                                      str(LOG_FOLDER / mod.CRASH_LOG_NAME), press=_press_log_button)
check("SH-C1 with a window up, a crash is shown as well as written, and the dialog is raised rather than only described",
      _raised is True and _box is not None and _box.exec_calls == 1, (_raised, _box))
check("SH-C2 it says out loud what stopped, and that what was running when it happened stopped with it",
      "Search thread died" in _box.text and "stopped" in _box.text.lower(), _box.text)
check("SH-C3 the log it wrote is named on the dialog, so the user is not left searching for the file",
      mod.CRASH_LOG_NAME in _box.informative and str(LOG_FOLDER) in _box.informative,
      _box.informative)
check("SH-C4 the traceback itself is behind Show Details, which is where a crash is readable without a terminal",
      _box.detailed == "Traceback...\nValueError: no results", _box.detailed)
check("SH-C5 the window is marked as an error rather than as a question or a note",
      _box.icon == _FakeBox.Critical, _box.icon)
check("SH-C6 it is raised without a parent window, because the fault may have taken that window with it",
      _box.parent_arg is None, _box.parent_arg)
check("SH-C7 it can always be dismissed - it ends with an OK - so a crash cannot leave the program waiting for a click",
      _box.standard == _FakeBox.Ok, _box.standard)
check("SH-C8 when a log was written the dialog offers to open it, and pressing it opens that file and no other",
      len(_log_buttons) == 1 and _opened_logs == [str(LOG_FOLDER / mod.CRASH_LOG_NAME)],
      ([button.text for button in _box.buttons], _opened_logs))

_no_path_raised, _no_path_box, _ = raising("No log possible", "detail with no file", None)
check("SH-C9 when nothing could be written it says so and points at Show Details, rather than naming a file that does not exist",
      _no_path_raised is True and "could not be written" in _no_path_box.informative
      and not any("log" in button.text.lower() for button in _no_path_box.buttons)
      and _opened_logs == [], (_no_path_box.informative, [b.text for b in _no_path_box.buttons]))

class _BoxThatCannotOpen(_FakeBox):
    """A window that fails at the moment it is shown - showing a crash is not itself a crash."""

    def exec(self):
        raise RuntimeError("the window refused to open")


mod._crash_state["in_dialog"] = True
_second_raised, _second_box, _ = raising("While another is open", "detail")
check("SH-C10 a second dialog is not raised on top of the one already open - a fault that opens a window per fault is a queue, not a report",
      _second_raised is False and _second_box is None, (_second_raised, _second_box))
mod._crash_state["in_dialog"] = False

_broke_raised, _broke_box, _ = raising("A fault while opening the report", "detail",
                                       box_class=_BoxThatCannotOpen)
check("SH-C11 a dialog that fails to open does not become a second fault, and having one open is cleared either way, so a program is never left permanently unable to report",
      _broke_raised is False and mod._crash_state["in_dialog"] is False, (_broke_raised, mod._crash_state))

mod._crash_state["dialog_times"] = []
_allowed = [mod.crash_dialog_allowed() for _ in range(mod.MAX_CRASH_DIALOGS_PER_MINUTE)]
_blocked = mod.crash_dialog_allowed()
check("SH-C12 a fault that repeats is dialogued a few times and then only logged, so a fault inside a repaint or a one-second timer cannot fill the screen",
      all(_allowed) and _blocked is False and len(_allowed) == mod.MAX_CRASH_DIALOGS_PER_MINUTE,
      (_allowed, _blocked))
mod._crash_state["dialog_times"] = [time.time() - 61.0]
check("SH-C13 a minute old is old: the count is not a lifetime total, so a program that faults once an hour keeps telling its user",
      mod.crash_dialog_allowed() is True and mod._crash_state["dialog_times"][0] > 0,
      mod._crash_state["dialog_times"])

mod.silence_crash_dialogs()
_silenced_raised, _silenced_box, _ = raising("During shutdown", "detail while closing")
check("SH-C14 once the window is on its way out no dialog is raised - one held open during shutdown would keep the process alive until someone dismissed it",
      _silenced_raised is False and _silenced_box is None, (_silenced_raised, _silenced_box))
_log_before = Path(_first).read_text(encoding="utf-8").count("=" * 72)
with contextlib.redirect_stderr(io.StringIO()):
    mod.report_crash("Fault during shutdown", "logged while dialogs are silenced", want_dialog=False)
_log_after = Path(_first).read_text(encoding="utf-8")
check("SH-C15 silencing the dialogs silences only the dialogs: the logging half keeps working, and that is the only record of a fault at exit",
      _log_after.count("=" * 72) > _log_before and "Fault during shutdown" in _log_after,
      _log_after[-300:])
mod._crash_state["dialogs_allowed"] = True
_lifted, _lifted_box, _ = raising("After the shutdown silence", "detail once dialogs are allowed again")
check("SH-C16 the silence is lifted again here, so the program this suite drove is left able to report what it finds",
      _lifted is True and _lifted_box is not None and mod._crash_state["dialogs_allowed"] is True,
      (_lifted, mod._crash_state))

# ===========================================================================
# SH-D: the roads an unhandled error takes
# ===========================================================================
# install_crash_reporting() replaces three hooks the interpreter itself holds. They are not names
# the seam can hand back, so they are saved here and put back in SH-E. The log those handlers write
# is still the fixture log: crash_log_folders has been replaced since SH-B and is only handed back
# at the end of this file.
_LOG_PATH = Path(_first)
_STATE_WAS = {key: (list(value) if isinstance(value, list) else value)
              for key, value in mod._crash_state.items()}


def log_text():
    """The crash log this suite has been writing, as it stands."""
    return _LOG_PATH.read_text(encoding="utf-8") if _LOG_PATH.exists() else ""


def log_entry_count():
    return log_text().count("=" * 72)


def spin_until(what_is_wanted, up_to_seconds=3.0):
    """Turn the event loop until `what_is_wanted()` is true, or the turns run out.

    A signal emitted by a background thread is delivered the next time the GUI thread runs its loop,
    which a running copy of the program does by sitting in app.exec(). The checks about a fault in a
    thread are about that delivery, so the loop is turned here rather than the delivery ignored.
    """
    deadline = time.time() + up_to_seconds
    while time.time() < deadline:
        QApplication.processEvents()
        if what_is_wanted():
            return True
        time.sleep(0.01)
    return what_is_wanted()


_HOOKS_WERE = (sys.excepthook, threading.excepthook, getattr(sys, "unraisablehook", None))
guard_dialogs()
_REPORTER = mod.install_crash_reporting()

check("SH-D1 all three roads an unhandled error can take lead to the program's own handler once reporting is installed",
      sys.excepthook is mod.handle_unhandled_error
      and threading.excepthook is mod.handle_thread_error
      and getattr(sys, "unraisablehook", None) is mod.handle_unraisable_error,
      (sys.excepthook, threading.excepthook, getattr(sys, "unraisablehook", None)))
check("SH-D2 the interpreter's own handler is kept rather than replaced, because it is what still runs when the program's own reporting is not enough",
      sys.__excepthook__ is _HOOKS_WERE[0], sys.__excepthook__)
_reporting_function = seam.original("install_crash_reporting")
_reporting_home = next(module for module in seam.owners("install_crash_reporting")
                       if module.__name__ == _reporting_function.__module__)
_stale_reporters = [module.__name__ for module in seam.owners("_crash_reporter")
                    if getattr(module, "_crash_reporter", _REPORTER) is not _REPORTER]
check("SH-D3 the reporter a thread emits through is held by the module that defines the function which rebinds it, and nowhere is there a second copy still holding the value from before the rebinding - which is what `global _crash_reporter` has to mean once that function lives in a package",
      _REPORTER is not None and getattr(_reporting_home, "_crash_reporter", None) is _REPORTER
      and not _stale_reporters, (_reporting_home.__name__, _stale_reporters))

# Every dialog below is raised against a stand-in box: the real one blocks until someone dismisses
# it, and nobody is sitting here to dismiss one. guard_dialogs() keeps it standing until SH-E.
mod._crash_state["dialog_times"] = []
_FakeBox.built.clear()
_entries_before = log_entry_count()
with contextlib.redirect_stderr(io.StringIO()) as _console:
    mod.handle_unhandled_error(*_capture("1 // 0"))
check("SH-D4 an error nothing caught is written as a crash naming what stopped, with its real traceback in it",
      log_entry_count() == _entries_before + 1 and "Unhandled error" in log_text()
      and "ZeroDivisionError" in log_text()
      and "Traceback (most recent call last)" in log_text(), log_text()[-500:])
check("SH-D5 and it is shown as well as written, saying the same thing in both places",
      len(_FakeBox.built) == 1 and "Unhandled error" in _FakeBox.built[0].text
      and "ZeroDivisionError" in _FakeBox.built[0].detailed,
      (_FakeBox.built[0].text if _FakeBox.built else None, _FakeBox.built[0].detailed if _FakeBox.built else None))
check("SH-D6 while a window is up the error is not also printed anywhere, because the installed program has nowhere to print it",
      _console.getvalue() == "", _console.getvalue())

_entries_before = log_entry_count()
_boxes_before = len(_FakeBox.built)
with contextlib.redirect_stderr(io.StringIO()) as _console:
    mod.handle_unhandled_error(*_capture("raise KeyboardInterrupt()"))
check("SH-D7 a Ctrl-C is not written as a crash and is not dialogued: it is handed to the interpreter's own handler, which is the thing that stops the program",
      log_entry_count() == _entries_before and len(_FakeBox.built) == _boxes_before
      and "KeyboardInterrupt" in _console.getvalue(), (log_text()[-200:], _console.getvalue()))

def _fault_in_a_background_job():
    1 // 0


_entries_before = log_entry_count()
_boxes_before = len(_FakeBox.built)
_job = threading.Thread(target=_fault_in_a_background_job, name="probe background job")
_job.start()
_job.join()
check("SH-D8 a background job that dies on its own is reported with the job named, which is the one thing a log without the thread name cannot tell you afterwards",
      log_entry_count() == _entries_before + 1
      and "Background thread error (probe background job)" in log_text()
      and "ZeroDivisionError" in log_text(), log_text()[-500:])
_reached = spin_until(lambda: len(_FakeBox.built) > _boxes_before)
_new_boxes = _FakeBox.built[_boxes_before:]
check("SH-D9 and the window for it belongs to the thread that runs the event loop and not to the thread that faulted, which is the only reason the reporter exists",
      _reached and len(_new_boxes) == 1 and _new_boxes[0].built_in is threading.main_thread()
      and "Background thread error" in _new_boxes[0].text,
      (_new_boxes[0].built_in if _new_boxes else None, _new_boxes[0].text if _new_boxes else None))

mod._crash_state["dialog_times"] = []
_boxes_before = len(_FakeBox.built)
_entries_before = log_entry_count()
seam.patch("_crash_reporter", None)
with contextlib.redirect_stderr(io.StringIO()) as _console:
    mod.report_crash("Fault with no window", "detail with nowhere to show it")
seam.restore("_crash_reporter")
check("SH-D10 with no reporter - the renamer console, a --console run, a fault so early there is no window yet - the detail goes to the console instead, and the log is still written",
      "Fault with no window" in _console.getvalue()
      and "detail with nowhere to show it" in _console.getvalue()
      and log_entry_count() == _entries_before + 1 and len(_FakeBox.built) == _boxes_before,
      (_console.getvalue(), log_text()[-300:]))

_entries_before = log_entry_count()
_boxes_before = len(_FakeBox.built)


class _FaultyCleanup:
    """An object whose own clean-up faults - the case sys.unraisablehook exists for."""

    def __del__(self):
        raise RuntimeError("cleanup fault")


with contextlib.redirect_stderr(io.StringIO()):
    _transient = _FaultyCleanup()
    del _transient
    gc.collect()
check("SH-D11 an error the interpreter cannot hand to anyone - a fault during clean-up - is written down too, and named as what it is",
      log_entry_count() == _entries_before + 1 and "Unraisable error" in log_text()
      and "cleanup fault" in log_text(), log_text()[-500:])
check("SH-D12 and it is written without a window to interrupt anything, because a fault during clean-up is rarely the reason something stopped",
      len(_FakeBox.built) == _boxes_before,
      [box.text for box in _FakeBox.built[_boxes_before:]])


def _writer_that_cannot_write(what, detail):
    raise RuntimeError("the log itself could not be written")


mod._crash_state["dialog_times"] = []
_boxes_before = len(_FakeBox.built)
seam.patch("write_crash_log", _writer_that_cannot_write)
try:
    with contextlib.redirect_stderr(io.StringIO()):
        mod.handle_unhandled_error(*_capture("1 // 0"))
    _survived = True
except BaseException as _error:
    _survived = _error
finally:
    seam.restore("write_crash_log")
_new_boxes = _FakeBox.built[_boxes_before:]
check("SH-D13 a log that cannot be written does not turn into a second fault, and the error still reaches the screen because the log was never the only copy of it",
      _survived is True and len(_new_boxes) == 1
      and "could not be written" in _new_boxes[0].informative
      and "ZeroDivisionError" in _new_boxes[0].detailed,
      (_survived, _new_boxes[0].informative if _new_boxes else None))

_entry_lines = Path(TMP_PY).read_text(encoding="utf-8").split('if __name__ == "__main__":', 1)[-1].splitlines()
_installs = [i for i, line in enumerate(_entry_lines) if "install_crash_reporting()" in line]
_builds = [i for i, line in enumerate(_entry_lines) if "MainApp()" in line]
_renames = [i for i, line in enumerate(_entry_lines) if "run_integrated_renamer_cli()" in line]
check("SH-D14 the entry block installs the reporting before either thing it covers starts, so a fault in the first lines of startup is caught rather than missed",
      _installs and _builds and _renames and min(_installs) < min(_renames)
      and min(_installs) < min(_builds), (_installs, _renames, _builds))

def _body_after(name):
    """The lines of a method's body, stopping at the next def at the same indent."""
    lines = Path(TMP_PY).read_text(encoding="utf-8").splitlines()
    for i, line in enumerate(lines):
        if line.strip() == "def %s(self):" % name:
            indent = len(line) - len(line.lstrip())
            body = []
            for offset, following in enumerate(lines[i + 1:], start=1):
                if following.strip() and (len(following) - len(following.lstrip())) <= indent:
                    break
                body.append((offset, following))
            return body
    return []


_shutdown_body = _body_after("shutdown_for_exit")
_silenced_at = next((offset for offset, line in _shutdown_body
                     if "silence_crash_dialogs()" in line), None)
_saves_at = next((offset for offset, line in _shutdown_body if "save_config()" in line), None)
_stops_timers_at = next((offset for offset, line in _shutdown_body if "player_timer" in line), None)
check("SH-D15 the window silences the dialogs at the top of its shutdown, before the settings save and the timer stops that can themselves fault on the way out",
      _silenced_at is not None and _saves_at is not None and _stops_timers_at is not None
      and _silenced_at < _saves_at and _silenced_at < _stops_timers_at,
      (_silenced_at, _saves_at, _stops_timers_at))

# The phone-copy cache: the small copies this machine's host made for phones, which are derived audio
# and which nobody is serving any more once the LAN services are down. Where the clear sits in the
# shutdown is the whole of the promise - after the services, so no host thread is mid-write to a file
# being deleted, and on this thread, because the interpreter exits moments later and takes its daemon
# threads with it.
_clear_cache_at = next((offset for offset, line in _shutdown_body
                        if "_clear_phone_copies_for_exit()" in line), None)
_lan_stopped_at = next((offset for offset, line in _shutdown_body
                        if "'udp_beacon', 'sync_host_server'" in line), None)
_watchers_at = next((offset for offset, line in _shutdown_body
                     if "self.host_watcher.stop_all" in line), None)
check("SH-D16 the window throws away the phone-copy cache on the way out, after the LAN services it was served out of have stopped",
      _clear_cache_at is not None and _lan_stopped_at is not None
      and _lan_stopped_at < _clear_cache_at
      and (_watchers_at is None or _clear_cache_at < _watchers_at),
      (_lan_stopped_at, _clear_cache_at, _watchers_at))
check("SH-D17 and it runs that clear itself rather than handing it to a thread - a daemon thread is killed by the interpreter exit that follows, and the files it had not deleted stay where they are",
      _clear_cache_at is not None
      and not any("Thread" in line and "_clear_phone_copies" in line for _offset, line in _shutdown_body),
      _shutdown_body[_clear_cache_at - 1] if _clear_cache_at else None)
check("SH-D18 the cache sweep's timer is stopped with every other timer, so a sweep that is due cannot be fired at a window that is going away",
      _stops_timers_at is not None
      and any("phone_copy_sweep_timer" in line for _offset, line in _shutdown_body),
      [line.strip() for _offset, line in _shutdown_body if "timer" in line][:6])

# The renamer's words are typed by a hand, and a hand does not choose between one dash and two. The
# mistake is not a typo's usual nothing either: the copy opens the player instead, finds a copy of
# itself already open, hands its words to it and quits as if it had done the job - so the entry block
# asks one question, of the flag list itself, before it decides what kind of copy this is, and the
# words that only name the job are dropped by that same answer rather than a second list of them.
from yt_msd.constants import RENAMER_ONLY_FLAGS as _JOB_WORDS          # noqa: E402
from yt_msd.constants import is_renamer_only_arg as _is_job_word       # noqa: E402

_renamer_flag_at = next((i for i, line in enumerate(_entry_lines)
                         if "starts_the_renamer(sys.argv[1:])" in line), None)
_renamer_drop_at = next((i for i, line in enumerate(_entry_lines)
                         if "renamer_words(sys.argv[1:])" in line), None)
check("SH-D19 the renamer branch folds the flag's dashes before it decides, so --renameronly and -renameronly and --Renamer_Only and -renamer every open the renamer and none of them opens the window",
      _renamer_flag_at is not None and _renamer_drop_at is not None
      and _renamer_flag_at < _renamer_drop_at < min(_builds)
      and callable(getattr(mod, "starts_the_renamer", None))
      and all(_is_job_word(_flag) for _flag in
              _JOB_WORDS + ("--Renamer_Only", "--renamer-only", "-RenamerOnly",
                            "-renamer", "-RENAMER", "--Renamer"))
      and not any(_is_job_word(_word) for _word in
                  ("--console", "--trace=all", "", None, "C:\\Music\\My renamer only songs")),
      (_renamer_flag_at, _renamer_drop_at, min(_builds),
       [getattr(mod, "starts_the_renamer", None)]))

# --help is answered twice, on purpose: by the entry block, which is what a copy started from a terminal
# reaches, and by the launcher the packaged exe runs (build_gui_exe.py), because a windowed exe has no
# stream for the first answer to travel in. Both halves read the same words out of one tuple, and the
# words themselves live in the program's own module (yt_msd.cli_help) so the two copies of the answer
# cannot drift apart. A help screen is trusted, which makes it the one piece of text in this program worth
# checking against the code it describes: a flag the list names but the program does not answer sends a
# person away convinced they had typed it correctly.
from yt_msd.cli_help import cli_help_text as _cli_help_text          # noqa: E402
from yt_msd import cli_help as _cli_help                              # noqa: E402  (the print itself)
from yt_msd.constants import HELP_FLAGS as _HELP_FLAGS                # noqa: E402
from yt_msd.constants import RENAMER_ONLY_FLAGS as _RENAMER_FLAGS     # noqa: E402
from yt_msd.constants import REOPEN_GUI_FLAGS as _WINDOW_FLAGS        # noqa: E402

_help_flag_at = next((i for i, line in enumerate(_entry_lines)
                      if "any(is_help_arg(a) for a in sys.argv[1:])" in line), None)
_help_print_at = next((i for i, line in enumerate(_entry_lines) if "print_cli_help()" in line), None)
_help_exit_at = next((i for i, line in enumerate(_entry_lines)
                      if _help_print_at is not None and i > _help_print_at
                      and line.strip() == "sys.exit(0)"), None)
_before_renamer = _entry_lines[_help_flag_at:_renamer_flag_at]
check("SH-D20 the entry block answers --help, -help and -h by printing the flag list and ending the copy with 0, ahead of the renamer branch and of the window, so a command line that only asks how the flags are spelled opens no window, starts no watcher and writes no crash log",
      _help_flag_at is not None and _help_print_at is not None and _help_exit_at is not None
      and _help_flag_at < _help_print_at < _help_exit_at < _renamer_flag_at < min(_builds)
      and not any("install_crash_reporting" in line for line in _before_renamer)
      and not any("MainApp" in line or "QApplication" in line for line in _before_renamer),
      (_help_flag_at, _help_print_at, _help_exit_at, _renamer_flag_at, min(_builds)))

check("SH-D21 the help words are folded the way the renamer's are, so --help, -help, -h and --HELP are one flag and a folder a person typed is never mistaken for one",
      "is_help_arg" in dir(mod) and list(_HELP_FLAGS) == ["--help", "-help", "-h"]
      and all(mod.is_help_arg(_flag) for _flag in
              _HELP_FLAGS + ("--HELP", "-Help", "-H", "help", "h"))
      and not any(mod.is_help_arg(_word) for _word in
                  ("", None, "--console", "--trace=all", "--art", "C:\\Music\\help me maybe",
                   "C:\\Music\\h", "h:")),
      [word for word in ("", None, "C:\\Music\\h", "h:") if mod.is_help_arg(word)])

_help_text = _cli_help_text()
_printed = set()
for _line in _help_text.splitlines():
    _match = re.match(r"^  (\S+(?:, \S+)*)\s\s", _line)   # the flag column, up to its two-space gap
    if _match:
        _printed.update(_token.strip().split("=")[0] for _token in _match.group(1).split(",")
                        if _token.strip().startswith("-"))
_renamer_src = (Path(SRC_DIR) / "yt_msd" / "audio" / "renamer.py").read_text(encoding="utf-8")
_parser_flags = set(re.findall(r"parser\.add_argument\('(--[a-z-]+)'", _renamer_src))
_launcher_flags = {"--console", "--trace", "--from-musicbee", "-v"}
check("SH-D22 every flag the help screen prints is a flag some part of this program answers, and every flag the renamer's own parser builds is printed there - a list that names a dead flag or hides a live one is a list nobody can trust",
      bool(_printed) and _printed <= (_parser_flags | _launcher_flags
                                      | set(_HELP_FLAGS) | set(_RENAMER_FLAGS) | set(_WINDOW_FLAGS))
      and _parser_flags <= _printed and {"--art", "--fetch-art"} <= _printed
      and set(_WINDOW_FLAGS) <= _printed
      and '"-v"' in (Path(SRC_DIR) / "yt_msd" / "util" / "trace.py").read_text(encoding="utf-8"),
      ("printed-but-not-answered",
       sorted(_printed - (_parser_flags | _launcher_flags
                          | set(_HELP_FLAGS) | set(_RENAMER_FLAGS) | set(_WINDOW_FLAGS))),
       "answered-but-hidden", sorted(_parser_flags - _printed)))

_launcher_src = (Path(SRC_DIR).parent / "build_gui_exe.py").read_text(encoding="utf-8")
_l_help_at = _launcher_src.find("if any(is_help_arg(arg) for arg in sys.argv[1:]):")
_l_renamer_at = _launcher_src.find("elif starts_the_console(sys.argv[1:]):")
_l_branch = (_launcher_src[_l_help_at:_l_renamer_at]
             if _l_help_at >= 0 and _l_renamer_at > _l_help_at else "")
check("SH-D23 the launcher the packaged exe runs answers the same three words ahead of the renamer branch and prints the program's own words rather than a second copy of them, holding open the console it had to make for itself - the exe is the half with somewhere to print, and a list that vanishes in the same blink is a list nobody had the chance to read",
      _l_help_at >= 0 and _l_renamer_at > _l_help_at and bool(_l_branch)
      and "attach_console()" in _l_branch and "cli_help_text()" in _l_branch
      and "Press ENTER to close" in _l_branch and "sys.exit(0)" in _l_branch
      and 'HELP_FLAGS = ("--help", "-help", "-h")' in _launcher_src
      and "def is_help_arg" in _launcher_src,
      (_l_help_at, _l_renamer_at, _l_branch[:100]))

# The other half of that hold. A copy started from source has no launcher to tell it whether the console
# window it printed into belongs to it, and the relaunch button starts one detached - `start ""` - so the
# copy is handed a console of its own with nothing behind it. The question is asked of Windows instead.
_cli_help_src = (Path(SRC_DIR) / "yt_msd" / "cli_help.py").read_text(encoding="utf-8")
_cli_hold_at = _cli_help_src.find("def print_cli_help")
_cli_hold_body = _cli_help_src[_cli_hold_at:] if _cli_hold_at >= 0 else ""
check("SH-D23b and the half a copy started from source reaches holds a console it owns with the same words the launcher uses, and asks who else is attached to the window rather than assuming - a copy started detached by a relaunch has no terminal to return to, so a flag list it closed on itself is a list nobody read",
      _cli_hold_at >= 0 and "print(cli_help_text())" in _cli_hold_body
      and "_owns_this_console()" in _cli_hold_body and "input(CLOSE_PROMPT)" in _cli_hold_body
      and "GetConsoleProcessList" in _cli_help_src and _cli_help.CLOSE_PROMPT == "Press ENTER to close... "
      and _cli_help.CLOSE_PROMPT in _launcher_src
      and _cli_hold_body.index("print(cli_help_text())") < _cli_hold_body.index("if _owns_this_console()"),
      (_cli_hold_at, _cli_help.CLOSE_PROMPT, "GetConsoleProcessList" in _cli_help_src))

# And the other direction, because the same rule read the wrong way is a program that stops on a
# keypress nobody asked for: `--help` out of a terminal, or out of a script, prints and is finished. The
# print is only attempted when this copy is not the console's only process - were that the other way
# round, this check would be the program waiting for a key, and the suite would hang rather than fail.
_owns_here = _cli_help._owns_this_console()
_captured_help = io.StringIO()
if not _owns_here:
    with contextlib.redirect_stdout(_captured_help):
        _cli_help.print_cli_help()
check("SH-D23c while a copy that shares its console with the shell that started it prints the list and is done, asking nothing of anybody - which is the check that the hold above is a hold on one window and not a stop at the end of every --help",
      _owns_here is False and _captured_help.getvalue() == _cli_help_text() + "\n",
      (_owns_here, len(_captured_help.getvalue())))

_forward_body = _body_after("run_mp3_renamer")
_art_forwards = [line.strip() for _offset, line in _forward_body
                 if "--fetch-art" in line and not line.strip().startswith("#")]
check("SH-D24 the window hands the album-art setting to the renamer copy on the command line instead of expecting it to read the settings file, because that copy is a separate process and is the same code a terminal runs with no settings file in sight",
      len(_art_forwards) == 1 and "--fetch-art=" in _art_forwards[0]
      and "fetch_album_art" in _art_forwards[0]
      and '"on"' in _art_forwards[0] and '"off"' in _art_forwards[0], _art_forwards)

# The startup tags a person writes into the Settings box are turned into words, and into the
# program's own spelling of each one, only at the moment a relaunch is asked for. Two halves of
# that are worth checking here, because they are the two halves the settings box cannot check by
# itself: the folding, because a copy started with a word this program does not answer prints an
# error and closes before the window ever appears; and the splitting, because the one thing a
# Windows person is likeliest to paste into a box like that is a folder path, and a shell-aware
# split would take its backslashes away before the next copy ever saw them.
from yt_msd.cli_help import normalize_startup_tag, split_startup_tags   # noqa: E402

_d_words = ("--help", "-help", "-h", "--console", "--trace", "-v", "--trace=all", "--renamer",
            "-r", "-renameronly", "--renameronly", "--norm=on", "--auto", "--silence-pad=3",
            "--silence-trim=off", "--norm-threads=4", "--custom-norm-cmd=loudnorm=I=-16",
            "--art", "--fetch-art=off", "--from-musicbee")
check("SH-D25 every spelling the flag list prints comes back as a spelling that list also prints, because a person can only be expected to write what they were shown",
      {normalize_startup_tag(w) for w in _d_words} <= set(_d_words)
      and len({normalize_startup_tag(w) for w in _d_words}) == len(_d_words) - 2,
      {w: normalize_startup_tag(w) for w in _d_words if normalize_startup_tag(w) != w})
check("SH-D26 the four things a flag can only be misremembered as are each read as what they meant",
      normalize_startup_tag("-art") == "--art"
      and normalize_startup_tag("--silence_pad") == "--silence-pad"
      and normalize_startup_tag("-Silence-Pad") == "--silence-pad"
      and normalize_startup_tag("--RenamerOnly") == "--renameronly",
      [normalize_startup_tag(w) for w in ("-art", "--silence_pad", "-Silence-Pad", "--RenamerOnly")])
check("SH-D27 a word the program does not know, a word it only ever spells with one dash, and a word that is not a flag at all are each handed back exactly as they came",
      normalize_startup_tag("-v") == "-v" and normalize_startup_tag("-r") == "-r"
      and normalize_startup_tag("-h") == "-h"
      and normalize_startup_tag("--no-such-flag-yet") == "--no-such-flag-yet"
      and normalize_startup_tag("-D:\\Music") == "-D:\\Music"
      and normalize_startup_tag("C:\\Music\\help me maybe") == "C:\\Music\\help me maybe"
      and normalize_startup_tag("") == "" and normalize_startup_tag("   ") == "",
      [normalize_startup_tag(w) for w in ("-v", "--no-such-flag-yet", "-D:\\Music",
                                          "C:\\Music\\help me maybe", "   ")])
check("SH-D28 what follows an equals sign is carried through the folding untouched, whatever it looks like inside",
      normalize_startup_tag("--custom_norm_cmd=loudnorm=I=-16:TP=-1.5")
      == "--custom-norm-cmd=loudnorm=I=-16:TP=-1.5"
      and normalize_startup_tag("--TRACE=all") == "--trace=all"
      and normalize_startup_tag("-norm=ASK") == "--norm=ASK",
      [normalize_startup_tag(w) for w in ("--custom_norm_cmd=loudnorm=I=-16:TP=-1.5",
                                          "--TRACE=all", "-norm=ASK")])
check("SH-D29 the box's one line becomes words, each of them folded, split on any whitespace, and an empty box starts no second copy at all",
      split_startup_tags("  -art   --SILENCE_PAD=2.5 ") == ["--art", "--silence-pad=2.5"]
      and split_startup_tags("") == [] and split_startup_tags(" \t\n ") == [],
      split_startup_tags("  -art   --SILENCE_PAD=2.5 "))
check("SH-D29b and a folder path typed into that same box keeps every backslash it was given, because nothing here goes through a shell",
      split_startup_tags("--art D:\\Music\\h") == ["--art", "D:\\Music\\h"]
      and split_startup_tags("-D:\\Music") == ["-D:\\Music"],
      split_startup_tags("--art D:\\Music\\h"))
check("SH-D29c a space inside a path is a word break until the path is put between two quotes, which is what a person does with a path like that in a shortcut - and a quote left off at the end does not lose what was typed",
      split_startup_tags("C:\\Users\\mason\\My Music") == ["C:\\Users\\mason\\My", "Music"]
      and split_startup_tags('--renameronly "D:\\My Music"') == ["--renameronly", "D:\\My Music"]
      and split_startup_tags('--renameronly "D:\\My Music') == ["--renameronly", "D:\\My Music"],
      split_startup_tags('--renameronly "D:\\My Music'))

# `-sub` and `-redoart` are typed the way every other tag in that box is typed - one dash, any case - and
# reach the renamer's parser as `--sub` and `--redo-art`. This is the check that the two new words are
# actually in `folded_switch_names()`, which is built out of the flag list: a flag that was added to the
# parser and left out of the list would fold back on itself unchanged, the renamer would call it an
# unknown option, and the copy that was started to redo forty covers would print an error and close.
_d_sub_redo = {"--sub", "--redo-art"}
check("SH-D30 the two shapes a hand writes `-sub` and `-redoart` in are answered by the two words the renamer's parser builds, and both of them are printed by the flag list that a person is looking at while he types them",
      split_startup_tags("-sub -redoart -Sub -REDO_ART")
      == ["--sub", "--redo-art", "--sub", "--redo-art"]
      and _d_sub_redo <= _parser_flags and _d_sub_redo <= _printed,
      (split_startup_tags("-sub -redoart -Sub -REDO_ART"),
       sorted(_d_sub_redo - _parser_flags), sorted(_d_sub_redo - _printed)))

# `-sub` is one flag and not four, which is only a promise until something checks that every pass in the
# run is given the answer. Read off the renamer's own text: the passes it starts, and the hand-written
# folder listing it used to do in two places of its own - the listing is what would have kept saying "the
# top folder only" after the flag said otherwise, and a rename that went into the subfolders while the
# loudness pass stayed out of them is the one mistake this flag exists to make impossible.
_artwork_src = (Path(SRC_DIR) / "yt_msd" / "audio" / "artwork.py").read_text(encoding="utf-8")
_normalize_src = (Path(SRC_DIR) / "yt_msd" / "audio" / "normalize.py").read_text(encoding="utf-8")
check("SH-D31 every pass the renamer starts is handed the subfolders answer, and no pass answers the folder question for itself anywhere - because two passes disagreeing about which files are in the run is the mistake `-sub` could otherwise make, and the loudness pass is the one that cannot be undone",
      _renamer_src.count("include_subfolders=include_subfolders)") >= 5
      and "folder.iterdir()" not in _renamer_src and "folder_path.iterdir()" not in _renamer_src
      and "folder_path.iterdir()" not in _normalize_src
      and all(needle in _renamer_src
              for needle in ("clean_and_tag_files(", "run_loudness_normalization(", "run_art_pass(",
                             "from yt_msd.audio.folders import audio_files"))
      and "from yt_msd.audio.folders import audio_files" in _artwork_src
      and "from yt_msd.audio.folders import audio_files" in _normalize_src,
      (_renamer_src.count("include_subfolders=include_subfolders)"),
       sorted(needle for needle in ("folder.iterdir()", "folder_path.iterdir()")
              if needle in _renamer_src + _normalize_src)))

# And `-redoart`, which is the flag that asks for two rules back at once - the rule about a file that
# already has a picture, and the rule about a recording this machine already asked about. Both halves are
# checked here in the pass's own text, because a redo that started over in the files and not in the cache
# is the confusing one: it writes the same cover the cache already held and calls it a redo.
check("SH-D32 -redo-art is the one thing that opens a file that already carries a picture, and it is also what makes the pass ask the storefronts again instead of reading the answer the last run left in the index",
      "redo=False" in _artwork_src and "already is not None and not redo" in _artwork_src
      and "None if redo else cache.state(key)" in _artwork_src
      and 'counts["replaced"]' in _artwork_src
      and "replaced = already is not None" in _artwork_src,
      [needle for needle in ("already is not None and not redo",
                             "None if redo else cache.state(key)", 'counts["replaced"]')
       if needle not in _artwork_src])

# The box and the renamer, joined at last. Everything above is about a tag reaching *a copy of the
# window*. The renamer is a different copy, started by a button out of a command line built from the
# window's settings - so a flag that only ever reaches the window is a flag a person typed for nothing,
# and a flag typed straight into a terminal is a word that parser has never heard of. Two halves to
# check, then: the window handing the box's switches to the child it starts, and the renamer folding the
# shape a hand types into the shape its own parser answers.
from yt_msd.cli_help import (fold_command_line,                    # noqa: E402  (the same folding, given
                             renamer_switches_from_startup_tags)   #        a whole command line instead)
_box_line = r"-sub -redoart --renameronly D:\My Music --help --console --trace=all -v --norm=off -sub"
check("SH-D33 the switches a person holds in the startup-tags box are handed to the renamer copy, while the folder he typed beside them, the word that says which job a copy has, the word that ends a copy and the words that say where its printing goes are left in the box - where the window is the only thing that can answer them without contradicting itself",
      renamer_switches_from_startup_tags(_box_line) == ["--sub", "--redo-art", "--norm=off"]
      and renamer_switches_from_startup_tags("") == []
      and renamer_switches_from_startup_tags("--renameronly D:\\Music") == [],
      renamer_switches_from_startup_tags(_box_line))
_box_forward_at = [offset for offset, line in _forward_body
                   if "renamer_switches_from_startup_tags(" in line]
_settings_last_at = [offset for offset, line in _forward_body if "--art-source=" in line]
check("SH-D33b and the window really does put them on that child's command line - after the flags it builds from its own settings, which is what makes a flag typed on purpose the one argparse sees last and the one it obeys",
      len(_box_forward_at) == 1 and bool(_settings_last_at)
      and _box_forward_at[0] > _settings_last_at[0]
      and "relaunch_tags" in "".join(line for _offset, line in _forward_body),
      (_box_forward_at, _settings_last_at))
check("SH-D34 a terminal's command line is folded the way the box's one line is, so `-sub` and `-redoart` typed at a prompt reach the parser as the two words it builds - and the folder typed beside them, the short switches, and the words this version has never heard of come back exactly as they went in",
      fold_command_line(["yt-msd-gui.exe", "-renameronly", "D:\\My Music", "-sub", "-redoart",
                         "-norm=off", "-v", "--no-such-flag-yet"])
      == ["yt-msd-gui.exe", "--renameronly", "D:\\My Music", "--sub", "--redo-art", "--norm=off",
          "-v", "--no-such-flag-yet"]
      and "sys.argv = fold_command_line(sys.argv)" in _renamer_src,
      fold_command_line(["p", "-sub", "-redoart"]))

# ---------------------------------------------------------------------------
# Which command line belongs to which half of the program. Three words used to be the whole of the
# answer, and everything else the renamer owns - `-art`, `-sub`, `--norm=off` - opened the player
# instead: it found a window already open, handed the word to it, and ended as if it had done the job.
# The answer is the flag list's own now, and it is asked twice - by the launcher inside the packaged
# exe, and by the entry block a copy started from source reaches.
# ---------------------------------------------------------------------------
from yt_msd.cli_help import (renamer_switch_names, renamer_words, starts_the_renamer,   # noqa: E402
                             wants_the_window_back, without_the_window_word)

_ART_WORDS = ("-art", "--art", "-ART", "--Art", "-redoart", "--redo-art", "--REDO_ART",
              "-Redo_Art", "-redo-art", "--redoart")
_RENAMER_SWITCHES = ("--sub", "-sub", "--norm=off", "-norm=ask", "--fetch-art=off",
                     "--art-source=apple", "--art-names=off", "--silence-pad=3",
                     "--silence-trim=off", "--norm-threads=4", "--auto",
                     "--custom-norm-cmd=loudnorm=I=-16",
                     "--from-musicbee", "-Silence-Pad=2.5")
_COPY_WORDS = ("--help", "-h", "-help", "--HELP", "--console", "--trace", "--trace=all", "-v",
               "-gui", "--gui", "", None, "D:\\Music", "C:\\Music\\help me maybe",
               "--no-such-flag-yet", "-D:\\Music")
check("SH-D35 the two art switches are the renamer's own words, so -art or -redoart typed alone opens the console and means the covers and nothing else - while --redo-art beside --renamer keeps the meaning it was built for, a full run whose covers are done over",
      all(starts_the_renamer([_w]) for _w in _ART_WORDS)
      and renamer_words(["-art"]) == ["-art", "--art"]
      and renamer_words(["-redoart"]) == ["-redoart", "--art"]
      and renamer_words(["--renamer", "-art"]) == ["-art"]
      and renamer_words(["-r", "-redoart"]) == ["-redoart"]
      and renamer_words(["--renameronly"]) == []
      and renamer_words(["-renamer", "-sub", "-redoart"]) == ["-sub", "-redoart"],
      [_w for _w in _ART_WORDS if "--art" not in renamer_words([_w])])
check("SH-D36 and every switch the renamer's own parser builds opens that console, so -sub or --norm=off at a prompt runs the renamer rather than opening a window that has no use for the word",
      all(starts_the_renamer([_w]) for _w in _RENAMER_SWITCHES)
      and {_flag[2:].replace("-", "") for _flag in _parser_flags} <= {_name.replace("-", "")
                                                                      for _name in renamer_switch_names()},
      sorted(_flag for _flag in _parser_flags if not starts_the_renamer([_flag])))
check("SH-D37 while the words that only say what a copy prints, or when it stops, never open a console - a program that went and rewrote a folder because somebody asked for an error log would be the worse kind of helpful",
      not any(starts_the_renamer([_w]) for _w in _COPY_WORDS)
      and set(_cli_help._JOB_NEUTRAL_WORDS) == {"help", "h", "console", "trace", "v", "gui"},
      [_w for _w in _COPY_WORDS if starts_the_renamer([_w])])
check("SH-D38 --gui is said once, by the window, and only about the end of a console run: the flag list prints it, the startup-tags box cannot repeat it, a window never carries it down to Qt, and the renamer is the copy that reads it",
      set(_WINDOW_FLAGS) <= _printed
      and "--gui" not in renamer_switches_from_startup_tags("-sub -gui --redoart -console")
      and without_the_window_word(["yt-msd-gui.exe", "--gui", "--console"])
      == ["yt-msd-gui.exe", "--console"]
      and wants_the_window_back(["--renamer", "D:\\Music", "--gui"])
      and not wants_the_window_back(["--renamer", "D:\\Music"])
      and not starts_the_renamer(["--gui"]),
      renamer_switches_from_startup_tags("-sub -gui --redoart -console"))
check("SH-D39 and both dispatchers ask that one question - the launcher the packaged exe runs and the entry block a terminal reaches - rather than writing the list of the renamer's words down a third time",
      "def starts_the_console(argv):" in _launcher_src
      and "{module}.starts_the_renamer(argv)" in _launcher_src
      and "{module}.renamer_words(sys.argv[1:])" in _launcher_src
      and _renamer_flag_at is not None and _renamer_drop_at is not None,
      [_line.strip() for _line in _launcher_src.splitlines() if "renamer" in _line][:4])

# The question a relaunch asks, which is not "what kind of copy is this" but "will there be a program
# left on the screen when it finishes". A flag list printed and a console closed both end with nothing
# in front of the person, and the copy that closed its own window to start either one is the copy that
# has to promise the window back - while words that open the window as usual must not be given it, or
# every close of the program starts a second one.
check("SH-D40 and the one question a relaunch asks - does this command line end with no window in front of it - is answered the same way for the printed list and for the console, and not at all for a word that opens the window, because a window owed a window is a program that starts itself again every time it is closed",
      all(_cli_help.ends_without_a_window([_w]) for _w in
          ("--help", "-h", "-HELP", "--HELP", "-renamer", "--renamer", "-r", "-renameronly",
           "-sub", "-art", "-redoart", "-norm=off", "-fetch-art"))
      and not _cli_help.ends_without_a_window([])
      and not _cli_help.ends_without_a_window(["--console", "--trace", "--trace=all", "-v",
                                               "--gui", "D:\\Music", "--no-such-flag-yet"]),
      sorted([_w for _w in ("--help", "-h", "-renameronly", "-sub", "-art")
              if not _cli_help.ends_without_a_window([_w])]
             + [_w for _w in ("--console", "--gui", "D:\\Music", "")
                if _cli_help.ends_without_a_window([_w])]))


# ---------------------------------------------------------------------------
# Which storefront a cover is looked up from is a setting. Until now it reached the renamer only on the
# command line a window writes - so `-redoart` sitting in the startup-tags box, `-art` typed at a prompt or
# a shortcut holding `-sub` started a copy that builds no window, found nothing naming the storefronts, and
# answered for itself with the parser's own `auto`: Apple, then Deezer, no waiting, whatever Settings said.
# The console copy already reads one setting out of the file beside the program for exactly that reason -
# `_saved_renamer_folder`, so the folder picker opens where the last run left off - and this is the second.
# ---------------------------------------------------------------------------
from yt_msd.constants import normalize_art_source          # noqa: E402
from yt_msd.audio import renamer as _renamer_mod           # noqa: E402  (the copy the program calls)
_cli_text = (Path(SRC_DIR) / "yt_msd" / "cli_help.py").read_text(encoding="utf-8")
_art_settings = Path(HERE) / "copy" / "shell_fixture" / "art_source_settings"
_art_settings.mkdir(parents=True, exist_ok=True)
_art_settings_file = _art_settings / "gui_config.json"


def _saved_answer(contents):
    """What the settings beside the program say about storefronts, when they hold `contents`.

    `None` for the case that matters most on a fresh machine: no settings file at all.
    """
    if contents is None:
        if _art_settings_file.exists():
            _art_settings_file.unlink()
    else:
        _art_settings_file.write_text(contents, encoding="utf-8")
    with seam.patched("program_folder", lambda: str(_art_settings)):
        return _renamer_mod._saved_art_source()


check("SH-D41 a renamer copy that no window started asks the settings beside the program where a cover should come from - the same file, read the same narrow way, that already says which folder the picker should open - and answers nothing at all for every way there is of settings not saying it, while a value a hand would type is folded to a mode rather than dropped to auto",
      _saved_answer('{"album_art_source": "apple-first"}') == "apple-first"
      and _saved_answer('{"album_art_source": "deezer"}') == "deezer"
      and _saved_answer('{"album_art_source": 7}') == "7"
      and _saved_answer("{}") == ""
      and _saved_answer('{"album_art_source": ""}') == ""
      and _saved_answer('{"renamer_path": "D:\\\\Music"}') == ""
      and _saved_answer("not json at all") == ""
      and _saved_answer("[1, 2]") == ""
      and _saved_answer(None) == ""
      and _saved_answer('{"album_art_source": "Apple First"}') == "Apple First"
      and [normalize_art_source(_saved_answer(_v)) for _v in
           (None, "not json at all", "{}", '{"album_art_source": "Apple First"}')]
      == ["auto", "auto", "auto", "apple-first"],
      [_saved_answer(_v) for _v in (None, "{}", "not json at all")])
check("SH-D42 and that answer is a default rather than an override: the switch is unset until somebody asks for it, the settings are read once and only into the one variable both art passes read, and a flag typed on the line is still the one argparse obeys - which is why the window goes on naming the switch on every command line it writes, and the flag list says what leaving it out now means",
      "parser.add_argument('--art-source', default=None" in _renamer_src
      and "art_source = normalize_art_source(args.art_source or _saved_art_source())" in _renamer_src
      and _renamer_src.count("_saved_art_source()") == 2
      and "def _saved_art_source()" in _renamer_src
      and "run_art_pass(folder, source_mode=art_source" in _renamer_src
      and _renamer_src.count("source_mode=art_source") == 2
      and "--art-source=auto|apple-first|apple|deezer" in _cli_text
      and "Left out, this is the" in _cli_text,
      [needle for needle in ("parser.add_argument('--art-source', default=None",
                             "art_source = normalize_art_source(args.art_source or _saved_art_source())")
       if needle not in _renamer_src])

# The third of the three album-art settings, and the same three-part journey: a box in this window, a
# word on the command line the window writes for the copy it starts, and one variable in that copy that
# both places the art pass runs read. Checked in the source rather than on a screen because the failure
# here is a checkbox that visibly does nothing - which is the exact complaint a person brings back, and
# the one a check can settle without anyone pressing anything.
_art_names_forwards = [line.strip() for _offset, line in _forward_body
                       if "--art-names=" in line and not line.strip().startswith("#")]
check("SH-D43 and the album-name box is handed down the same way the other two are: the window writes --art-names on the child's command line once and always, the renamer's own parser answers that spelling, and the one variable it is read into is the one all three album-art call sites are given - the ordinary run's two, and the repair pass that runs it as its third step",
      len(_art_names_forwards) == 1 and "album_art_names" in _art_names_forwards[0]
      and '"on"' in _art_names_forwards[0] and '"off"' in _art_names_forwards[0]
      and "parser.add_argument('--art-names', choices=['on', 'off'], default='on'" in _renamer_src
      and "album_names = (args.art_names == 'on')" in _renamer_src
      and _renamer_src.count("album_names=album_names") == 3
      and "--art-names=on|off" in _cli_text,
      (_art_names_forwards,
       [needle for needle in ("parser.add_argument('--art-names', choices=['on', 'off'], default='on'",
                              "album_names = (args.art_names == 'on')")
        if needle not in _renamer_src]))


def shares_a_holder(*names):
    """The modules that hold every one of `names`, so a caller and what it calls can be followed."""
    return set.intersection(*(set(seam.owned_by(name)) for name in names))


check("SH-E1 the crash code and the names it reaches for are held by the same module, whichever module that is today",
      bool(shares_a_holder("write_crash_log", "crash_log_entry", "crash_log_folders", "trim_crash_log"))
      and bool(shares_a_holder("show_crash_dialog", "open_crash_log", "crash_dialog_allowed"))
      and bool(shares_a_holder("report_crash", "write_crash_log", "_crash_reporter")),
      {name: seam.owned_by(name) for name in
       ("write_crash_log", "report_crash", "crash_log_folders", "_crash_reporter")})
check("SH-E2 the one `global` in this part of the program rebinds a name held by the function that rebinds it, which is what keeps a re-export from leaving the entry point holding the value from before the rebinding",
      bool(shares_a_holder("install_crash_reporting", "_crash_reporter")),
      (seam.owned_by("install_crash_reporting"), seam.owned_by("_crash_reporter")))
check("SH-E3 the single-instance code and the name it listens on are held by the same module, whichever module that is today",
      bool(shares_a_holder("take_single_instance_name", "ask_running_instance_to_show",
                           "accept_instance_request", "SINGLE_INSTANCE_NAME")),
      seam.owned_by("SINGLE_INSTANCE_NAME"))

_ENTRY_SEAM = seam.original("crash_log_entry")
seam.patch("crash_log_entry", lambda what, detail: "%sSTAND-IN ENTRY: %s\n" % ("=" * 72, what))
_wrote_to = mod.write_crash_log("Written through the seam", "the detail that went with it")
check("SH-E4 writing a crash reaches the module-level name this suite can replace, so a check of what an entry says is a check of the writer rather than of a private copy of it",
      _wrote_to is not None and "STAND-IN ENTRY: Written through the seam"
      in Path(_wrote_to).read_text(encoding="utf-8"), _wrote_to)
seam.restore("crash_log_entry")
check("SH-E5 and the program's own entry builder is back afterwards",
      seam.read("crash_log_entry") is _ENTRY_SEAM and not seam.is_patched("crash_log_entry"),
      seam.read("crash_log_entry"))

seam.patch("traceback_text", lambda *args: "STAND-IN TRACEBACK")
seam.patch("QMessageBox", _FakeBox)
_FakeBox.built.clear()
mod._crash_state["dialog_times"] = []
with contextlib.redirect_stderr(io.StringIO()):
    mod.handle_unhandled_error(*_capture("1 // 0"))
seam.restore("traceback_text")
check("SH-E6 the route an unhandled error takes reaches for the same names this suite patches: the installed hook, the formatter and the dialog are all the seam sees, in whichever module each now lives",
      "STAND-IN TRACEBACK" in log_text() and len(_FakeBox.built) == 1
      and "STAND-IN TRACEBACK" in _FakeBox.built[0].detailed,
      (log_text()[-300:], _FakeBox.built[0].detailed if _FakeBox.built else None))
try:
    seam.patch("_a_name_nothing_in_the_program_holds", lambda: None)
    seam.restore("_a_name_nothing_in_the_program_holds")
    _refused = None
except seam.SeamError as _error:
    _refused = _error
check("SH-E7 patching a name nothing in the program holds is refused out loud, rather than quietly replacing nothing and leaving behind a check that tests nothing",
      _refused is not None, _refused)

_harness = ast.parse(Path(__file__).read_text(encoding="utf-8"), filename=__file__)
_stray_writes = []
for _node in ast.walk(_harness):
    if isinstance(_node, ast.Assign):
        _targets = _node.targets
    elif isinstance(_node, (ast.AugAssign, ast.AnnAssign)):
        _targets = [_node.target]
    else:
        continue
    for _target in _targets:
        if isinstance(_target, ast.Attribute) and isinstance(_target.value, ast.Name) \
                and _target.value.id == "mod":
            _stray_writes.append("mod.%s (line %s)" % (_target.attr, _node.lineno))
check("SH-E8 nothing in this suite writes a name straight into the program: every replacement goes through the seam, which is what makes it reach the code the program actually calls",
      not _stray_writes, _stray_writes)

unguard_dialogs()
sys.excepthook, threading.excepthook = _HOOKS_WERE[0], _HOOKS_WERE[1]
if _HOOKS_WERE[2] is not None:
    sys.unraisablehook = _HOOKS_WERE[2]
check("SH-E9 the three hooks this suite installed are given back to the interpreter, which is state the seam has nothing to restore for",
      sys.excepthook is _HOOKS_WERE[0] and threading.excepthook is _HOOKS_WERE[1]
      and sys.unraisablehook is _HOOKS_WERE[2] and sys.__excepthook__ is _HOOKS_WERE[0],
      (sys.excepthook, threading.excepthook, sys.unraisablehook))

for _name, _value in _STATE_WAS.items():
    mod._crash_state[_name] = list(_value) if isinstance(_value, list) else _value
check("SH-E10 the crash state this suite drove is left as it was found: able to write, able to show, no dialog open, nothing mid-write",
      {key: (list(value) if isinstance(value, list) else value)
       for key, value in mod._crash_state.items()} == _STATE_WAS, mod._crash_state)

for _name in ("crash_log_folders", "QMessageBox", "os", "_crash_reporter", "SINGLE_INSTANCE_NAME",
              "QLocalServer"):
    seam.restore(_name)
_left_patched = [name for name in ("crash_log_folders", "QMessageBox", "os", "_crash_reporter",
                                   "SINGLE_INSTANCE_NAME", "QLocalServer") if seam.is_patched(name)]
check("SH-E11 everything this suite replaced is handed back, so the program is left writing crashes where it really writes them",
      not _left_patched and seam.read("crash_log_folders") is seam.original("crash_log_folders")
      and mod.SINGLE_INSTANCE_NAME == "yt-msd-gui-single-instance",
      (_left_patched, seam.read("crash_log_folders")()))
check("SH-E12 nothing this suite wrote reached the crash log a real copy of the program would write, in either folder it may live in",
      all((saved is None and not log.exists()) or (log.exists() and log.read_bytes() == saved)
          for log, saved in _REAL_LOG_WAS.items()),
      [(str(log), log.exists()) for log in _REAL_LOG_WAS])
shutil.rmtree(FIXTURE_ROOT, ignore_errors=True)
check("SH-E13 and the fixture this suite wrote into is removed, so the next run starts from nothing the last one left behind",
      not FIXTURE_ROOT.exists(), FIXTURE_ROOT)

print(f"{CHECKS - len(FAILS)} / {CHECKS} checks passed")
if FAILS:
    print("FAILED: " + "; ".join(FAILS))
    raise SystemExit(1)

