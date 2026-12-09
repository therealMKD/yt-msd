"""A phone's whole conversation with a host, proved before there is a phone.

`docs/sync-protocol.md` writes down what a new endpoint has to speak, and this suite is what proves the
document is true of the program that answers it. A phone is a client with no chain configuration, no
window, no Qt and no Python: everything it can do is what `yt_msd.sync.wire` does, and every one of those
moves is driven here against a real `SyncHostServer` over a real socket.

  PW1 - PW8    the wire layer speaks no Qt, and `protocol.py` names the words `host.py` speaks
  PW9 - PW14   the discovery a phone runs: a `HELLO` scan across addresses, and what a host may say
  PW15 - PW21  the whole offline-playback session: AUTH, GET_INDEX, PULL_FILE, GET_CONFIG, PING
  PW22 - PW26  the refusals at the door a phone must read as refusals, and a keepalive that hands the
               socket back clean
  PW27 - PW31  the whole Restore Host exchange - requested, taken away, wrong code, given up, rebuilt
  PW32 - PW36  a Push, with a code and without one, and the host keeping its own copy of a name it holds
  PW37 - PW39  the recorded session compared with `fixtures/protocol/phone_session.json`, the shapes the
               wire promises, and the fixture folders gone again
  PW40 - PW49  a pull that names no shape, answered key for key as it was always answered, and the small
               copies a host with ffmpeg makes for a phone: the 128k and 96k shapes with their own names,
               sizes, checksums and bytes, the host's conversion cache, the refusals, and what a host with
               no ffmpeg says
  PW51 - PW57  how long a small copy lives: the half-hour window, the sweep that takes an idle entry and
               the half-written file a killed conversion left behind, the touch a cache hit writes so a
               phone working through a library is not pulled out from under, and the names a sweep is
               allowed to delete
  PW58 - PW61  the cover a recording carries: it travels into the small copy it is converted to, byte for
               byte, and a recording that carries none is converted without one
  PW62 - PW65  the recipe written into every cache name, so the copies an older recipe made are not the
               answers this host gives, and the sweep that throws those entries away on the way in
  PW66 - PW70  what a conversion may and may not hold: no cache lock across an ffmpeg run, one conversion
               between two askers of one recording, a clear that leaves a running `.part` alone, a prefetch
               on a handful of lanes that stops when its connection goes

Recipe, and it is the one suite in this folder that is different: this suite does not copy
`GUI Source Code/yt-msd-gui.pyw` and does not use `harness_seam.py`. A phone speaks to the `yt_msd`
package and not to the GUI, so what is under test is the package boundary itself -
`yt_msd.sync.wire`, `yt_msd.sync.host` and `yt_msd.sync.protocol`, imported as the modules a phone's
equivalent would import. Nothing here replaces anything in the entry point, which is all the seam is for.

Two boundaries, and they are the ones probe_sync draws for the same reasons:

  - Sockets are on 127.0.0.1 only, and `SyncHostServer.start()` is never called: binding
    `SYNC_PORT_START..SYNC_PORT_END` could collide with a yt-msd genuinely running on this machine. The
    host is served on a listener bound to port 0 over loopback and its `_handle_client` is what answers.
    No beacon is started, nothing is broadcast, and the scan in PW12 is handed its addresses by hand.
  - Files live under `copy/phone_wire_fixture/`, rebuilt at the start of every run and deleted at the
    end. No check touches a real device, the app's own config folder, or a real music library.

Fixture files carry fixed timestamps and fixed bytes, which is what makes PW35 possible: a recorded
session's index entries, sizes and checksums are the same on every machine, so the golden fixture is a
recording of a real exchange and not a template of one.
"""
import hashlib
import json
import os
import shutil
import subprocess
import socket
import sys
import threading
import time
from pathlib import Path

HERE = os.path.dirname(os.path.abspath(__file__))                    # .../GUI Source Code/GUI Test Suite
SRC_DIR = os.path.dirname(HERE)                                      # GUI Source Code, which holds yt_msd
if SRC_DIR not in sys.path:
    sys.path.insert(0, SRC_DIR)

from yt_msd.sync import host as host_mod
from yt_msd.sync import protocol
from yt_msd.sync import transcode
from yt_msd.sync import wire

RECORD = "--record" in sys.argv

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


# ---------------------------------------------------------------------------
# Fixtures: the two libraries, and the host that serves one of them
# ---------------------------------------------------------------------------

FIXTURE_ROOT = Path(HERE) / "copy" / "phone_wire_fixture"
shutil.rmtree(FIXTURE_ROOT, ignore_errors=True)
FIXTURE_ROOT.mkdir(parents=True, exist_ok=True)
FIXTURES = Path(HERE) / "fixtures" / "protocol"
GOLDEN = FIXTURES / "phone_session.json"

HOST_FOLDER = FIXTURE_ROOT / "host library"
HOST_FOLDER.mkdir(parents=True, exist_ok=True)
PUSH_FOLDER = FIXTURE_ROOT / "host library taking pushes"
PUSH_FOLDER.mkdir(parents=True, exist_ok=True)
PUSH2_FOLDER = FIXTURE_ROOT / "host library asked for a code"
PUSH2_FOLDER.mkdir(parents=True, exist_ok=True)
PHONE_FOLDER = FIXTURE_ROOT / "phone library"
PHONE_FOLDER.mkdir(parents=True, exist_ok=True)
PUSH_SOURCE = FIXTURE_ROOT / "phone library that made files"
PUSH_SOURCE.mkdir(parents=True, exist_ok=True)

FIXED_MTIME = 1700000000.0


def audio_file(folder, name, body, mtime=FIXED_MTIME):
    """A file with an audio suffix and a fixed date. The contents are bytes rather than real audio, so
    `read_metadata_tags` finds no tags in it - which is the sparse case a phone has to survive anyway."""
    path = Path(folder) / name
    path.write_bytes(body)
    os.utime(path, (mtime, mtime))
    return path


audio_file(HOST_FOLDER, "one.mp3", b"the first track a phone will ask for")
audio_file(HOST_FOLDER, "two.mp3", b"the second track, longer than the first one", FIXED_MTIME + 5)
(HOST_FOLDER / "notes.txt").write_text("not a track at all", encoding="utf-8")
audio_file(PUSH_FOLDER, "old song.mp3", b"the host's own copy of this name")
audio_file(PUSH2_FOLDER, "old song.mp3", b"the second host's own copy of this name")
audio_file(PHONE_FOLDER, "old song.mp3", b"the phone's different copy of the same name")
for _n, _body in enumerate([b"made on the phone, first", b"made on the phone, second",
                            b"made on the phone, third", b"made on the phone, fourth"], 1):
    audio_file(PHONE_FOLDER, f"new {_n}.mp3", _body, FIXED_MTIME + _n)
audio_file(PUSH_SOURCE, "old song.mp3", b"the phone's own copy of a name the host holds")
for _n, _body in enumerate([b"pushed from the phone, first", b"pushed from the phone, second",
                            b"pushed from the phone, third", b"pushed from the phone, fourth"], 1):
    audio_file(PUSH_SOURCE, f"new {_n}.mp3", _body, FIXED_MTIME + _n)

# PW40 - PW47: the small copies a host is asked to make. A conversion is a program this machine has to
# have, so the fixture's real recording is made with it and the two checks that prove a refusal prove it
# without it. Everything the checks measure is in a folder of its own, on a chain of its own, so the
# session recorded above, the index above and the golden fixture above are the bytes they have always been.
TRANSCODE_FOLDER = FIXTURE_ROOT / "host library with a real recording"
TRANSCODE_FOLDER.mkdir(parents=True, exist_ok=True)
PHONE_COPIES = FIXTURE_ROOT / "phone copies"
PHONE_COPIES.mkdir(parents=True, exist_ok=True)
FFMPEG = transcode.ffmpeg_path()


def make_recording(folder, name, bitrate, seconds=3, frequency=440, mtime=FIXED_MTIME):
    """A real recording, made by this machine's ffmpeg at a named bitrate.

    The other fixture files are bytes with an audio suffix on them, which is enough for every check that
    counts, hashes and streams them. A conversion is not a count, a hash or a stream - it is a decoder
    reading the file - so the checks below need a file that decodes, and the only honest way to get one is
    to make one with the program that will be asked to convert it.
    """
    path = Path(folder) / name
    subprocess.run([FFMPEG, "-v", "error", "-nostdin", "-y", "-f", "lavfi",
                    "-i", f"sine=frequency={frequency}:duration={seconds}",
                    "-ac", "1", "-b:a", bitrate, "-f", "mp3", str(path)], check=True)
    os.utime(path, (mtime, mtime))
    return path


if FFMPEG:
    make_recording(TRANSCODE_FOLDER, "song.mp3", "320k")
    # A container with audio in it that is not an MP3, which is the shape a host refuses to convert.
    subprocess.run([FFMPEG, "-v", "error", "-nostdin", "-y", "-f", "lavfi",
                    "-i", "sine=frequency=300:duration=2", "-ac", "1",
                    "-c:a", "aac", "-f", "adts", str(TRANSCODE_FOLDER / "clip.aac")], check=True)
    os.utime(TRANSCODE_FOLDER / "clip.aac", (FIXED_MTIME, FIXED_MTIME))

# The settings the host hands a client that asks. Plain keys of its own - the phone's own rules about
# which of them describe it are proved in probe_windows against a settings file of its own.
HOST_SETTINGS = {"format": "m4a", "bitrate": "192", "mode": "Light", "accent": "Teal", "volume": 60,
                 "last_search": "grass roots", "folders": ["D:\\Host Downloads"],
                 "hosted_chains": [{"id": "hc_7301", "sync_code": "7301", "name": "Phone Test"}],
                 "client_chains": [], "sync_settings": {"auto_sync_interval_mins": 20}}

HOST_ACTIVITY = []
RESTORE_EVENTS = []

CHAINS = [
    {"sync_code": "7301", "name": "Phone Test", "folder_path": str(HOST_FOLDER), "visible": True,
     "max_pushed_files": 3},
    {"sync_code": "7302", "name": "Private Test", "folder_path": str(HOST_FOLDER), "visible": False},
    {"sync_code": "7303", "name": "Trusted Push", "folder_path": str(PUSH_FOLDER),
     "push_trusted_ips": ["127.0.0.1"], "max_pushed_files": 5},
    {"sync_code": "7304", "name": "Push Test", "folder_path": str(PUSH2_FOLDER),
     "push_trusted_ips": [], "max_pushed_files": 3},
    # The chain the small-copy checks run against. Private, so the discovery answers the checks above read
    # are the answers they have always read.
    {"sync_code": "7305", "name": "Small Copy Test", "folder_path": str(TRANSCODE_FOLDER), "visible": False},
]

SERVER = host_mod.SyncHostServer(
    lambda: CHAINS,
    on_client_activity_cb=lambda code, ip, note: HOST_ACTIVITY.append((code, note)),
    on_restore_event_cb=lambda code, ip, event, note: RESTORE_EVENTS.append((code, event, note)),
    get_config_cb=lambda: dict(HOST_SETTINGS))
# The window that owns the folders names where its host keeps the small copies it makes. A suite of checks
# owns its own folder, and says so the way the running program does - on the server, after it is built.
SERVER.phone_copy_root = str(PHONE_COPIES)


class LoopbackHost:
    """A sync host served over loopback, on a port nobody else is using.

    `SyncHostServer.start()` is what a running yt-msd calls, and this suite must not call it: it binds
    63350 to 63370, and a yt-msd genuinely running on this machine is already sitting on the first free one
    of those. So the server's own `_handle_client` is what answers, behind a listener on port 0 that the
    operating system hands a free port to, and a phone's `connect()` is a real connect to a real port.
    Everything the wire layer does - framing, ordering, timeouts, the raw bytes of a file - is exercised
    over a socket pair, which is the only way a check of a protocol is worth anything.
    """

    def __init__(self, server):
        self.server = server
        self.listener = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        self.listener.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        self.listener.bind(("127.0.0.1", 0))
        self.listener.listen(8)
        self.port = self.listener.getsockname()[1]
        self._stop = threading.Event()
        self._workers = []

    def start(self):
        # `start()` is also what records the port on the server, and the server's HELLO answer names that
        # port as the one a client should fetch from. Set it here, or every discovery answer below says 0
        # and the check that reads it is a check of nothing.
        self.server.active_port = self.port
        self.server._running = True
        threading.Thread(target=self._accept_loop, daemon=True).start()

    def _accept_loop(self):
        while not self._stop.is_set():
            try:
                connection, address = self.listener.accept()
            except OSError:
                return
            worker = threading.Thread(target=self._serve, args=(connection, address[0]), daemon=True)
            self._workers.append(worker)
            worker.start()

    def _serve(self, connection, peer_ip):
        try:
            # The peer of the socket, which is the address a host trusts a push from - not the address a
            # client chooses to name in its own message.
            self.server._handle_client(connection, peer_ip)
        except Exception:
            pass
        finally:
            try:
                connection.close()
            except Exception:
                pass

    def stop(self):
        self._stop.set()
        self.server._running = False
        try:
            self.listener.close()
        except Exception:
            pass
        for worker in self._workers:
            worker.join(3)


HOST = LoopbackHost(SERVER)
HOST.start()

# ---------------------------------------------------------------------------
# PW1 - PW8: the wire layer is Qt-free, and protocol.py names the words host.py speaks
#
# A phone cannot import PySide6, so "Qt-free" is not a style preference here - it is the thing that makes
# the reference importable at all. And a phone reads a list of names rather than a control flow: every
# command and every status protocol.py names has to be a word the host actually says, or the document and
# the code drift apart and the phone is written against a protocol that does not exist.
# ---------------------------------------------------------------------------

import ast                                                     # noqa: E402  (with the suite's imports)

WIRE_PATH = os.path.join(SRC_DIR, "yt_msd", "sync", "wire.py")
PROTOCOL_PATH = os.path.join(SRC_DIR, "yt_msd", "sync", "protocol.py")
HOST_PATH = os.path.join(SRC_DIR, "yt_msd", "sync", "host.py")
DISCOVERY_PATH = os.path.join(SRC_DIR, "yt_msd", "sync", "discovery.py")
HOST_SOURCE = Path(HOST_PATH).read_text(encoding="utf-8")


def _imported_names(path):
    """Every module this file imports, read out of its own syntax tree."""
    tree = ast.parse(Path(path).read_text(encoding="utf-8"))
    found = []
    for node in ast.walk(tree):
        if isinstance(node, ast.Import):
            found.extend(alias.name for alias in node.names)
        elif isinstance(node, ast.ImportFrom):
            found.append(node.module or "")
    return found


def _spoken(source, word):
    """Is this word said in this source as a string, and not merely part of a longer word?"""
    return f"'{word}'" in source or f'"{word}"' in source


check("PW1 the wire layer and the protocol module import nothing from Qt",
      not any("PySide6" in name or "PyQt" in name
              for name in _imported_names(WIRE_PATH) + _imported_names(PROTOCOL_PATH)),
      _imported_names(WIRE_PATH))

check("PW2 importing the wire layer puts no Qt module in this process",
      not [name for name in sys.modules if name.startswith("PySide6")],
      [name for name in sys.modules if name.startswith("PySide6")][:3])

check("PW3 every command protocol.py names is a command the host answers",
      all(_spoken(HOST_SOURCE, command) for command in protocol.CLIENT_COMMANDS),
      [command for command in sorted(protocol.CLIENT_COMMANDS) if not _spoken(HOST_SOURCE, command)])

check("PW4 every status protocol.py names is a status the host sends",
      all(_spoken(HOST_SOURCE, status) for status in protocol.HOST_STATUSES),
      [status for status in sorted(protocol.HOST_STATUSES) if not _spoken(HOST_SOURCE, status)])

check("PW5 the discovery frame types are the types the beacon loop speaks",
      all(_spoken(Path(DISCOVERY_PATH).read_text(encoding="utf-8"), kind)
          for kind in protocol.DISCOVERY_TYPES),
      sorted(protocol.DISCOVERY_TYPES))

check("PW6 this machine speaks one protocol version, and says which",
      protocol.PROTOCOL_VERSION == 1 and protocol.SUPPORTED_PROTOCOL_VERSIONS == (1,)
      and protocol.APP_NAME == host_mod.DISCOVERY_APP_NAME
      and protocol.SHA256_HEX_LENGTH == 64 and protocol.SYNC_CODE_LENGTH == 4,
      (protocol.PROTOCOL_VERSION, protocol.SUPPORTED_PROTOCOL_VERSIONS, protocol.APP_NAME))

check("PW7 a request that names no version, or names nonsense, is read as the version 3.0 speaks",
      protocol.requested_protocol_version({}) == 1
      and protocol.requested_protocol_version({"protocol_version": "2"}) == 2
      and protocol.requested_protocol_version({"protocol_version": True}) == 1
      and protocol.requested_protocol_version({"protocol_version": 0}) == 1
      and protocol.requested_protocol_version({"protocol_version": "last tuesday"}) == 1
      and protocol.requested_protocol_version(None) == 1, None)

check("PW8 a refusal names the version the host speaks and the one it was asked for, in both directions",
      protocol.version_answer({}) is None
      and protocol.version_answer({"protocol_version": 1}) is None
      and "version 1" in protocol.version_refusal(9) and "9" in protocol.version_refusal(9)
      and "on this machine" in protocol.version_refusal(9)
      and "the machine that asked" in protocol.version_refusal(0)
      and protocol.answered_protocol_version({"protocol_version": 1}) == 1
      and protocol.answered_protocol_version({}) is None
      and protocol.with_protocol_version({"cmd": "AUTH"}) == {"cmd": "AUTH", "protocol_version": 1},
      protocol.version_refusal(9))

# ---------------------------------------------------------------------------
# PW9 - PW13: the discovery a phone runs
#
# A phone has no chain file to read, so a scan is where it starts. What it may learn from a stranger is the
# rule the desktop has always had: a visible chain names itself freely, and a private chain names itself
# only to a machine that already has its code - which is the code that machine would need to sync it
# anyway.
# ---------------------------------------------------------------------------

ANSWER = wire.probe_host("127.0.0.1", HOST.port)
NAMED = (ANSWER or {}).get("chains") or []

check("PW9 a HELLO answers the app's name, the machine's name, the port a client would fetch from, and the protocol it speaks",
      (ANSWER or {}).get("status") == "OK" and (ANSWER or {}).get("app") == protocol.APP_NAME
      and (ANSWER or {}).get("port") == HOST.port and (ANSWER or {}).get("protocol_version") == 1
      and bool((ANSWER or {}).get("host_name")), ANSWER)

check("PW10 a HELLO names a visible chain by code and name, and never names the folder it lives in",
      any(row.get("sync_code") == "7301" and row.get("name") == "Phone Test" and row.get("visible")
          for row in NAMED) and not any("folder_path" in row for row in NAMED), NAMED)

check("PW11 a private chain is named to no untargeted search",
      not any(row.get("sync_code") == "7302" for row in NAMED), NAMED)

PRIVATE = wire.probe_host("127.0.0.1", HOST.port, "7302") or {}
check("PW12 a private chain answers a search that already has its code, because that is the code it would need to sync it",
      PRIVATE.get("status") == "OK"
      and any(row.get("sync_code") == "7302" and row.get("visible") is False
              for row in PRIVATE.get("chains") or []), PRIVATE)

check("PW13 an address with nothing behind it answers nothing at all",
      wire.probe_host("127.0.0.1", 0) is None and wire.probe_host("127.0.0.1", 1) is None, None)

SCAN_SEEN = []
SCAN = wire.scan_for_hosts(["127.0.0.1", "127.0.0.2"], [HOST.port, HOST.port + 1], "7301",
                           on_reply=lambda ip, port, reply: SCAN_SEEN.append((ip, port)))
check("PW14 a scan finds the host, tells the caller about each answer as it arrives, and ignores the addresses with nothing behind them",
      len(SCAN) == 1 and SCAN[0]["host_ip"] == "127.0.0.1" and SCAN[0]["port"] == HOST.port
      and SCAN_SEEN == [("127.0.0.1", HOST.port)]
      and SCAN[0]["reply"].get("status") == "OK", (SCAN, SCAN_SEEN))

# ---------------------------------------------------------------------------
# PW15 - PW21: the whole session a phone needs before it can play anything
#
# This is the MVP in one block: say which chain, ask what it holds, take a file, ask for the settings, keep
# the connection warm. Every frame of it is recorded, because PW36 compares the recording with a fixture a
# phone's every move can be checked against.
# ---------------------------------------------------------------------------

SESSION_TRACE: List[dict] = []
RECEIVED = PHONE_FOLDER / "received"
RECEIVED.mkdir(parents=True, exist_ok=True)

phone = wire.WireClient("127.0.0.1", HOST.port, "7301", client_ip="192.168.1.77",
                        socket_timeout=8.0, handshake_timeout=20.0, trace=SESSION_TRACE)
phone.connect()
AUTH = phone.authenticate()
FILES, INDEX_ERROR = phone.index()

check("PW15 a phone says which chain it is and learns what the host calls it, and both ends learn the protocol they are speaking",
      AUTH.get("status") == "OK" and AUTH.get("chain_name") == "Phone Test"
      and phone.chain_name == "Phone Test" and AUTH.get("protocol_version") == 1
      and phone.host_protocol_version == 1
      and SESSION_TRACE[0]["frame"].get("cmd") == "AUTH"
      and SESSION_TRACE[0]["frame"].get("protocol_version") == 1
      and SESSION_TRACE[0]["frame"].get("sync_code") == "7301", (AUTH, SESSION_TRACE[0]))

check("PW16 the host's list names every track with the size, date, hash and tags a phone judges a file by",
      INDEX_ERROR == "" and [row["name"] for row in FILES] == ["one.mp3", "two.mp3"]
      and all(row["size"] == (HOST_FOLDER / row["name"]).stat().st_size
              and len(row["sha256"]) == protocol.SHA256_HEX_LENGTH
              and abs(row["mtime"] - (HOST_FOLDER / row["name"]).stat().st_mtime) < 1.0
              and "artist" in row and "title" in row for row in FILES), (FILES, INDEX_ERROR))

PULLED = []
for _row in FILES:
    _ok, _note = phone.pull(_row["name"], RECEIVED / _row["name"])
    PULLED.append((_row["name"], _ok, _note))
    SESSION_TRACE.append({"dir": "recv_bytes", "frame": {
        "filename": _row["name"],
        "size": (RECEIVED / _row["name"]).stat().st_size if (RECEIVED / _row["name"]).exists() else -1,
        "sha256": hashlib.sha256((RECEIVED / _row["name"]).read_bytes()).hexdigest()
        if (RECEIVED / _row["name"]).exists() else ""}})

check("PW17 a pulled file arrives byte for byte, is checked against the hash the host announced, and leaves no temporary behind",
      all(ok for _n, ok, _t in PULLED)
      and all((RECEIVED / name).read_bytes() == (HOST_FOLDER / name).read_bytes()
              for name in ["one.mp3", "two.mp3"])
      and not list(RECEIVED.glob("*.tmp_sync")), PULLED)

check("PW18 a pull that is asked for twice is answered twice: the host sends the file again and the client keeps the copy it has",
      phone.pull("one.mp3", RECEIVED / "one.mp3")[0]
      and (RECEIVED / "one.mp3").read_bytes() == (HOST_FOLDER / "one.mp3").read_bytes(), None)

RETRY = wire.WireClient("127.0.0.1", HOST.port, "7301", client_ip="192.168.1.77",
                        socket_timeout=8.0, handshake_timeout=20.0)
RETRY.connect()
RETRY.authenticate()
NOT_A_TRACK = RETRY.pull("notes.txt", RECEIVED / "notes.txt")
check("PW19 a host will not hand over a file that is not a track, and says which it is",
      NOT_A_TRACK[0] is False and "audio" in NOT_A_TRACK[1]
      and not (RECEIVED / "notes.txt").exists(), NOT_A_TRACK)

CONFIG_OK, CONFIG_NOTE, CONFIG = phone.fetch_config()
check("PW20 the host sends its settings whole to a client that authenticated, and the phone keeps them as a file of another machine",
      CONFIG_OK is True and CONFIG == HOST_SETTINGS and f"{HOST.port}" in CONFIG_NOTE, (CONFIG_OK, CONFIG_NOTE))

check("PW21 a PING in an ordinary session is answered with a PONG and nothing else moves",
      phone.ping() == {"status": "PONG"}, phone.ping())

phone.close()
RETRY.close()

# ---------------------------------------------------------------------------
# PW22 - PW26: the refusals at the door, and a connection kept warm
#
# A phone has to read a refusal as a refusal. A host answers once at its door and lets the connection go,
# which a client that is not built for it reads as a hung request - and a phone that reports "the host did
# not answer" for a chain it was never given is a phone that tells a person to try again on a machine that
# has already said no.
# ---------------------------------------------------------------------------


def _raw_round(messages, expecting):
    """Send these frames to the host over a real connection and read back what it answers.

    Reads are guarded: a host that refuses at its door closes the connection, and on Windows reading a
    socket the other end has just closed can raise rather than answer nothing.
    """
    sock = socket.create_connection(("127.0.0.1", HOST.port), timeout=8.0)
    answers = []
    try:
        for message in messages:
            wire.send_json_msg(sock, message)
        for _ in range(expecting):
            try:
                answers.append(wire.recv_json_msg(sock, timeout=8.0))
            except OSError:
                answers.append(None)
    finally:
        sock.close()
    return answers


ANSWERS = _raw_round([{"cmd": "GET_INDEX"}], 1)
check("PW22 a client that opens with anything but AUTH is turned away before it is told anything",
      ANSWERS[0] == {"status": "ERROR", "reason": "Expected AUTH command"}, ANSWERS)

ANSWERS = _raw_round([{"cmd": "AUTH", "sync_code": "9999"}], 1)
check("PW23 a sync code this host does not have is refused by name, and the refusal is the only answer",
      ANSWERS[0].get("status") == "ERROR" and "9999" in ANSWERS[0].get("reason", ""), ANSWERS)

# The two halves are read in the order the exchange happens rather than sent together. A host that refuses
# at its door closes the connection, and a socket closed with data it has not read discards what it had
# already queued to send - a client that fires its follow-up request first can be left reading a reset
# instead of the refusal it was given.
REFUSED = []
_refused = socket.create_connection(("127.0.0.1", HOST.port), timeout=8.0)
try:
    wire.send_json_msg(_refused, {"cmd": "AUTH", "sync_code": "7301", "protocol_version": 99})
    try:
        REFUSED.append(wire.recv_json_msg(_refused, timeout=8.0))
    except OSError:
        REFUSED.append(None)
    wire.send_json_msg(_refused, {"cmd": "GET_INDEX"})
    try:
        REFUSED.append(wire.recv_json_msg(_refused, timeout=8.0))
    except OSError:
        REFUSED.append(None)
finally:
    _refused.close()
check("PW24 a client naming a protocol this host does not speak is refused at the door, told which, and not answered at",
      (REFUSED[0] or {}).get("status") == "ERROR"
      and "protocol version 1" in (REFUSED[0] or {}).get("reason", "")
      and "99" in (REFUSED[0] or {}).get("reason", "")
      and not any((answer or {}).get("status") == "OK" for answer in REFUSED[1:]), REFUSED)

ANSWERS = _raw_round([{"cmd": "AUTH", "sync_code": "7301"}, {"cmd": "WAT"}, {"cmd": "GET_INDEX"}], 3)
check("PW25 a command the host does not know is answered as an error naming it, and the session carries on after it",
      ANSWERS[1].get("status") == "ERROR" and "WAT" in ANSWERS[1].get("reason", "")
      and ANSWERS[2].get("status") == "OK" and "files" in ANSWERS[2], ANSWERS)

WARM = wire.WireClient("127.0.0.1", HOST.port, "7301", client_ip="192.168.1.77",
                       socket_timeout=8.0, handshake_timeout=20.0)
WARM.connect()
WARM.authenticate()
KEEP = wire.Keepalive(WARM.sock, interval=0.3)
KEEP.start()
time.sleep(0.75)
KEEP.stop()
WARM_INDEX, WARM_INDEX_ERROR = WARM.index()
check("PW26 a keepalive pings while a person reads a code, and hands the socket back clean - the next command is the next command and not somebody's PONG",
      KEEP.sent >= 2 and WARM_INDEX_ERROR == "" and len(WARM_INDEX) == 2
      and ("7301", "Connected") in HOST_ACTIVITY, (KEEP.sent, WARM_INDEX_ERROR))
WARM.close()

# ---------------------------------------------------------------------------
# PW27 - PW31: rebuilding a host, with a person reading a code off a screen
#
# The exchange a phone is worst at, because the thing that authorises it never travels on the wire: the
# host puts four characters on its own screen and the only way they reach the phone is a person reading
# them out. Every way that can go wrong is here - the offer taken away while somebody is typing, the code
# mistyped, the person giving up, and the rebuild itself.
# ---------------------------------------------------------------------------


def _session(sync_code, trace=None):
    """An authenticated session on one chain, as a phone opens one."""
    client = wire.WireClient("127.0.0.1", HOST.port, sync_code, client_ip="192.168.1.77",
                             socket_timeout=8.0, handshake_timeout=25.0, trace=trace)
    client.connect()
    client.authenticate()
    return client


def _latest_offer(sync_code, event):
    """The code this host last put on its screen for this chain.

    The host reports it to the window that shows it, which is the only place it exists: a client cannot
    ask for it, and that is the design. A test reads it out of the same report, and a phone gets it from a
    person's thumb on a keypad.
    """
    for _code, _event, _note in reversed(RESTORE_EVENTS):
        if _code == sync_code and _event == event:
            return _note
    return None


REBUILD = _session("7301")
REQUEST = REBUILD.restore_request()
check("PW27 a restore request puts a code on the host's screen, names the chain, and says how long the offer lives",
      REQUEST.get("status") == "WAITING_FOR_CODE" and REQUEST.get("chain_name") == "Phone Test"
      and int(REQUEST.get("expires_in") or 0) >= 60
      and _latest_offer("7301", "requested") is not None, REQUEST)

SERVER.cancel_restore_request("7301")
CLOSED = REBUILD.ping()
check("PW28 a code taken off the host's screen is reported to the machine waiting on it, on the next PING",
      CLOSED.get("status") == "RESTORE_CLOSED"
      and _latest_offer("7301", "cancelled") == "offer closed", CLOSED)
REBUILD.close()

REBUILD = _session("7301")
REBUILD.restore_request()
WRONG = REBUILD.restore("NOPE", PHONE_FOLDER)
check("PW29 a code typed wrong is an answer and not a hint: the host refuses it by what it is and closes the offer",
      WRONG[0] is False and "not the code on the host screen" in WRONG[1] and WRONG[2] == 0
      and _latest_offer("7301", "cancelled") == "wrong code", WRONG)
REBUILD.close()

REBUILD = _session("7301")
REBUILD.restore_request()
GAVE_UP = REBUILD.restore_cancel()
check("PW30 nobody read the code out: the client closes the offer and the host takes it off its screen",
      GAVE_UP.get("status") == "CANCELLED"
      and _latest_offer("7301", "cancelled") == "client cancelled", GAVE_UP)
REBUILD.close()

REBUILD = _session("7301")
REBUILD.restore_request()
CODE = _latest_offer("7301", "requested")
REBUILT_OK, REBUILT_NOTE, REBUILT_COUNT = REBUILD.restore(CODE, PHONE_FOLDER)
REBUILD.close()
HOST_NAMES = sorted(p.name for p in HOST_FOLDER.iterdir())
check("PW31 a rebuild writes what the host asked for, keeps what it held, and deletes nothing",
      REBUILT_OK is True and REBUILT_COUNT == 5
      and all((HOST_FOLDER / name).read_bytes() == (PHONE_FOLDER / name).read_bytes()
              for name in ["old song.mp3", "new 1.mp3", "new 2.mp3", "new 3.mp3", "new 4.mp3"])
      and (HOST_FOLDER / "one.mp3").exists() and (HOST_FOLDER / "two.mp3").exists()
      and (HOST_FOLDER / "notes.txt").exists()
      and "Nothing was deleted here." in REBUILT_NOTE
      and abs((HOST_FOLDER / "new 4.mp3").stat().st_mtime - (FIXED_MTIME + 4)) < 2.0,
      (REBUILT_OK, REBUILT_NOTE, REBUILT_COUNT, HOST_NAMES))

# ---------------------------------------------------------------------------
# PW32 - PW36: a Push, with a code and without one
#
# The one thing a client can do to somebody else's library, so the host decides all of it: whether this
# address needs a code, how many files it may bring, and which of them it will take. A name the host
# already holds stays the host's, however different the two copies are.
# ---------------------------------------------------------------------------

PUSHNAMES = sorted(p.name for p in PUSH_SOURCE.iterdir())

CODED = _session("7304")
ASK = CODED.push_request()
check("PW32 an address that has not been given leave to push is offered a code, told the chain's name and how many files the host takes",
      ASK.get("status") == "WAITING_FOR_PUSH_CODE" and ASK.get("chain_name") == "Push Test"
      and int(ASK.get("limit") or 0) == 3 and int(ASK.get("expires_in") or 0) >= 60
      and _latest_offer("7304", "push_requested") is not None, ASK)

BAD_START = CODED.push_start("NOPE")
check("PW33 a push code typed wrong closes the offer, and nothing is written",
      BAD_START.get("status") == "ERROR" and "not the code on the host screen" in BAD_START.get("reason", "")
      and _latest_offer("7304", "push_cancelled") == "wrong code", BAD_START)

CODED.push_request()
START = CODED.push_start(_latest_offer("7304", "push_requested"))
CODED_OK, CODED_NOTE, CODED_SENT, CODED_REFUSED = CODED.push(PUSHNAMES, PUSH_SOURCE)
CODED_INDEX, CODED_INDEX_ERROR = CODED.index()
check("PW34 a coded push writes the newest files up to the host's limit, keeps its own copy of a name it holds, and leaves the connection open",
      START.get("status") == "PUSH_ACCEPTED" and START.get("code_required") is True
      and CODED_OK is True and CODED_SENT == 3 and CODED_REFUSED == 2
      and all((PUSH2_FOLDER / name).read_bytes() == (PUSH_SOURCE / name).read_bytes()
              for name in ["new 2.mp3", "new 3.mp3", "new 4.mp3"])
      and not (PUSH2_FOLDER / "new 1.mp3").exists()
      and (PUSH2_FOLDER / "old song.mp3").read_bytes() == b"the second host's own copy of this name"
      and CODED_INDEX_ERROR == "" and len(CODED_INDEX) == 4,
      (START, CODED_OK, CODED_NOTE, CODED_SENT, CODED_REFUSED))
CODED.close()

TRUSTED = _session("7303")
TRUSTED_ASK = TRUSTED.push_request()
TRUSTED_START = TRUSTED.push_start()
TRUSTED_OK, TRUSTED_NOTE, TRUSTED_SENT, TRUSTED_REFUSED = TRUSTED.push(PUSHNAMES, PUSH_SOURCE)
check("PW35 an address the host has already let through pushes with no code at all, and takes the host's whole limit",
      TRUSTED_ASK.get("status") == "PUSH_ALLOWED" and TRUSTED_ASK.get("code_required") is False
      and TRUSTED_START.get("status") == "PUSH_ACCEPTED"
      and TRUSTED_START.get("code_required") is False and TRUSTED_OK is True
      and TRUSTED_SENT == 4 and TRUSTED_REFUSED == 1
      and all((PUSH_FOLDER / name).read_bytes() == (PUSH_SOURCE / name).read_bytes()
              for name in ["new 1.mp3", "new 2.mp3", "new 3.mp3", "new 4.mp3"])
      and (PUSH_FOLDER / "old song.mp3").read_bytes() == b"the host's own copy of this name",
      (TRUSTED_ASK, TRUSTED_OK, TRUSTED_NOTE, TRUSTED_SENT, TRUSTED_REFUSED))
TRUSTED.close()

CANCELLER = _session("7304")
CANCELLER.push_request()
PUSH_GAVE_UP = CANCELLER.push_cancel()
check("PW36 a push nobody read the code for is closed, and the host takes the code off its screen",
      PUSH_GAVE_UP.get("status") == "CANCELLED"
      and _latest_offer("7304", "push_cancelled") == "client cancelled", PUSH_GAVE_UP)
CANCELLER.close()

# ---------------------------------------------------------------------------
# PW37 - PW39: the recording of the session, and the shapes the wire promises
#
# This is the check the Android app will be measured against. Every frame the phone sends and every frame
# the host answered, in order, from PW15 to PW21 - recorded once into
# `fixtures/protocol/phone_session.json` and compared byte for byte on every run since. Run this suite with
# `--record` to write a new one, read what it wrote, and commit it; the frames a phone will speak are the
# frames in that file.
# ---------------------------------------------------------------------------

RECORDED = {"protocol_version": protocol.PROTOCOL_VERSION, "chain": "7301",
            "client_ip": "192.168.1.77", "frames": SESSION_TRACE}

if RECORD:
    FIXTURES.mkdir(parents=True, exist_ok=True)
    with open(GOLDEN, "w", encoding="utf-8") as handle:
        json.dump(RECORDED, handle, indent=2, sort_keys=True)
        handle.write("\n")
    print(f"    recorded {len(SESSION_TRACE)} frames into {os.path.relpath(GOLDEN, HERE)}")

check("PW37 the recorded session is the session in the fixture - the frames a phone will be written against",
      GOLDEN.exists() and json.load(open(GOLDEN, encoding="utf-8")) == RECORDED,
      "run: python probe_phone_wire.py --record, read the file, commit it")

check("PW38 the index a client sends has exactly the six facts the host judges a file by",
      all(set(row) == set(protocol.INDEX_ENTRY_KEYS) for row in wire.library_index(PHONE_FOLDER))
      and len(wire.library_index(PHONE_FOLDER)) == 5,
      wire.library_index(PHONE_FOLDER)[:1])

def copy_pull(profile, name="song.mp3", target=None):
    """Open a session on the small-copy chain, pull `name` at `profile`, and hand back the answer.

    Returns `(ok, note, path, sending_frame)`, and the frame is read out of this exchange's own trace -
    the frames the client spoke and heard, which is the only record of what the host announced. Each call
    lands its bytes under a name of its own, because a check that compares the size of a file two pulls
    wrote over each other is a check of the last pull only.
    """
    trace: List[dict] = []
    client = wire.WireClient("127.0.0.1", HOST.port, "7305", client_ip="192.168.1.77",
                             socket_timeout=30.0, handshake_timeout=20.0, trace=trace)
    client.connect()
    client.authenticate()
    landing = PHONE_FOLDER / "received" / (target or protocol.transcoded_filename(name, profile))
    ok, note = client.pull(name, landing, profile=profile)
    answer = next((entry["frame"] for entry in reversed(trace)
                   if entry.get("frame", {}).get("status") == protocol.STATUS_SENDING), {})
    client.close()
    return ok, note, landing, answer


RAW = copy_pull("", target="song-raw.mp3")
check("PW40 a pull that names no shape is answered as it was always answered - no profile key, the hosted file's own name, size and checksum",
      RAW[0] is True
      and RAW[3].get("status") == "SENDING"
      and protocol.PULL_PROFILE_KEY not in RAW[3]
      and RAW[3].get("filename") == "song.mp3"
      and RAW[3].get("filesize") == (TRANSCODE_FOLDER / "song.mp3").stat().st_size
      and RAW[2].read_bytes() == (TRANSCODE_FOLDER / "song.mp3").read_bytes(), RAW[3])

check("PW41 a request that names no shape sends the frame every host has always been sent, key for key",
      RAW[3].get("filename") == "song.mp3"
      and {k for k in RAW[3] if k not in ("status", "filename", "filesize", "sha256")} == set(),
      RAW[3])

if FFMPEG:
    SMALL128 = copy_pull("128k", target="song-128k-first.mp3")
    check("PW42 a 128k pull is answered with the small copy's own name, a new size and a new checksum, and the bytes that land hash to what was announced",
          SMALL128[0] is True
          and SMALL128[3].get("filename") == "song-128k-phone.mp3"
          and SMALL128[3].get(protocol.PULL_PROFILE_KEY) == "128k"
          and SMALL128[3].get("filesize") == SMALL128[2].stat().st_size
          and SMALL128[2].stat().st_size < (TRANSCODE_FOLDER / "song.mp3").stat().st_size
          and hashlib.sha256(SMALL128[2].read_bytes()).hexdigest() == SMALL128[3].get("sha256"),
          SMALL128[3])

    check("PW43 the note a small copy lands with names the file that landed, and the host said it was sending that file",
          "song-128k-phone.mp3" in SMALL128[1]
          and any("song.mp3 as song-128k-phone.mp3" in note for _c, note in HOST_ACTIVITY),
          (SMALL128[1], HOST_ACTIVITY[-2:]))

    SMALL96 = copy_pull("96k", target="song-96k.mp3")
    check("PW44 a 96k pull is the same recording in a smaller shape, named for the shape it is",
          SMALL96[0] is True
          and SMALL96[3].get("filename") == "song-96k-phone.mp3"
          and SMALL96[2].stat().st_size < SMALL128[2].stat().st_size,
          (SMALL96[3], SMALL128[2].stat().st_size))

    SECOND = copy_pull("128k", target="song-128k-second.mp3")
    check("PW45 the second small copy of a recording that has not changed is the file the host already made, and not a second conversion",
          SECOND[0] is True
          and SECOND[2].stat().st_size == SMALL128[2].stat().st_size
          and len(list(PHONE_COPIES.glob("*-128k-*.mp3"))) == 1
          and transcode.cache_path_for(TRANSCODE_FOLDER / "song.mp3", "128k").is_file(),
          (SECOND[2].stat().st_size, list(PHONE_COPIES.glob("*.mp3"))))

    # The recording changes under the host: a new conversion, in a new file, with the new bytes' stamp in
    # its name. A cache that answered the old copy here would send a phone a recording that song is not.
    make_recording(TRANSCODE_FOLDER, "song.mp3", "320k", seconds=5, frequency=500, mtime=FIXED_MTIME + 60)
    MOVED = copy_pull("128k", target="song-128k-moved.mp3")
    check("PW46 a recording that has changed is converted again: the cache keeps both stamps, and the copy that arrives is the new bytes",
          MOVED[0] is True
          and len(list(PHONE_COPIES.glob("*-128k-*.mp3"))) == 2
          and MOVED[2].stat().st_size != SMALL128[2].stat().st_size,
          (MOVED[2].stat().st_size, list(PHONE_COPIES.glob("*-128k-*.mp3"))))

    REFUSAL = copy_pull("128k", name="clip.aac", target="clip-128k-phone.mp3")
    check("PW47 a recording that is not an MP3 is refused, and the refusal names what a host can convert",
          REFUSAL[0] is False
          and "MP3" in REFUSAL[1]
          and not (PHONE_FOLDER / "received" / "clip-128k-phone.mp3").exists(),
          REFUSAL[:2])

    check("PW48 a shape no host has a bitrate for is answered as the full copy, because the full copy is what a host always has",
          protocol.normalize_pull_profile("92k") == protocol.PULL_PROFILE_RAW
          and protocol.normalize_pull_profile("nonsense") == protocol.PULL_PROFILE_RAW
          and protocol.normalize_pull_profile("128K") == "128k"
          and protocol.transcoded_filename("song.mp3", "") == "song.mp3"
          and protocol.transcoded_filename("song.mp3", "128k") == "song-128k-phone.mp3",
          protocol.normalize_pull_profile("92k"))

    NO_FFMPEG = transcode.ffmpeg_path
    transcode.ffmpeg_path = lambda: ""
    try:
        NEEDLESS = copy_pull("128k", name="song.mp3", target="song-128k-phone-needless.mp3")
        check("PW49 a host with no ffmpeg says so, in the words a person holding a phone can act on, and sends nothing",
              NEEDLESS[0] is False
              and "ffmpeg" in NEEDLESS[1]
              and not (PHONE_FOLDER / "received" / "song-128k-phone-needless.mp3").exists(),
              NEEDLESS[:2])
    finally:
        transcode.ffmpeg_path = NO_FFMPEG

    # A host is a windowed program, and ffmpeg is a console one. Every small copy a chain asked for ran
    # ffmpeg in a new console, so a chain of 96k copies was a row of black windows marching across the
    # screen of the PC whose phone was being served. The package's own answer to that is
    # `yt_msd.subproc._hidden_window_kwargs`, used by every other ffmpeg, yt-dlp and probe call in the
    # program; this asks the conversion what kwargs it was called with, on a recording of its own so the
    # cache does not answer the question before the conversion is.
    make_recording(TRANSCODE_FOLDER, "quiet.mp3", "320k", seconds=2, mtime=FIXED_MTIME + 120)
    REAL_RUN = subprocess.run
    SEEN = {}

    def _run_and_record(command, **kwargs):
        SEEN.update({"argv": list(command), "kwargs": dict(kwargs)})
        return REAL_RUN(command, **kwargs)

    transcode.subprocess.run = _run_and_record
    try:
        QUIET = transcode.phone_copy(TRANSCODE_FOLDER / "quiet.mp3", "128k")
    finally:
        transcode.subprocess.run = REAL_RUN
    check("PW50 a conversion is asked for with its window hidden and its output taken - no console per file on the host's own screen",
          QUIET[0] is not None
          and bool(SEEN.get("argv")) and SEEN["argv"][0] == FFMPEG
          and SEEN["kwargs"].get("stdout") is subprocess.DEVNULL
          and SEEN["kwargs"].get("stderr") is subprocess.PIPE
          and "shell" not in SEEN["kwargs"]
          and (sys.platform != "win32"
               or (int(SEEN["kwargs"].get("creationflags", 0)) & 0x08000000) == 0x08000000
               and SEEN["kwargs"].get("startupinfo") is not None),
          SEEN.get("kwargs"))
else:

    check("PW42-PW49 the small-copy checks need this machine's ffmpeg", False,
          "ffmpeg not found; these checks are not run without it")

# ---------------------------------------------------------------------------
# PW51 - PW57: how long a small copy lives.
#
# A conversion cache that is only ever added to grows past the library it was made from: a chain moved
# from 128k to 96k names a second shape of every file in the folder, a re-downloaded recording names a
# new stamp and leaves the old one behind, and this machine's own cache reached a gigabyte inside a
# month of phone syncing. So the cache has a lifetime, and these checks are the whole of it - the
# clear, the idle sweep, the touch that keeps a phone mid-library standing on solid ground, and the
# name test that keeps a sweep of derived audio from becoming a sweep of somebody's library.
#
# They need no conversion and no ffmpeg: an entry is a file with the name `cache_path_for` writes, and
# what is being measured is a date, a name and a folder.
# ---------------------------------------------------------------------------

transcode.set_phone_copy_root(PHONE_COPIES)
HOUR_AGO = time.time() - 3600


def cache_entry(name, mtime, body=b"the bytes of a conversion"):
    """A cache entry that did not need a conversion to exist: the file, dated."""
    path = PHONE_COPIES / name
    path.write_bytes(body)
    os.utime(path, (mtime, mtime))
    return path


check("PW51 an untouched small copy is thrown away after half an hour",
      transcode.PHONE_COPY_IDLE_SECONDS == 1800.0, transcode.PHONE_COPY_IDLE_SECONDS)

idle_entry = cache_entry("gone-128k-1700000000-4096.mp3", HOUR_AGO)
idle_part = cache_entry("abandoned-96k-1700000000-4096.mp3.part", HOUR_AGO)
young_entry = cache_entry("kept-128k-1700000000-4096.mp3", time.time())
old_source_made_now = cache_entry("lastmonth-128k-1690000000-8192.mp3", time.time())
SWEPT = transcode.sweep_phone_copies()
check("PW52 a sweep takes an entry nobody has asked for in half an hour, and the half-written file a killed conversion left behind",
      not idle_entry.exists() and not idle_part.exists() and SWEPT == 2,
      (idle_entry.exists(), idle_part.exists(), SWEPT))
check("PW53 a sweep leaves an entry inside the window, however old the recording it was made from is",
      young_entry.exists() and old_source_made_now.exists(),
      (young_entry.name, old_source_made_now.name))

# A phone pulling a library pulls one file every couple of seconds. Each pull is a cache hit on the
# copy it asked for, and a hit that the sweep could not see would be an entry deleted out from under
# the phone holding it - so the hit is the touch, and the sweep works off touches.
touch_source = TRANSCODE_FOLDER / "touch-me.mp3"
touch_source.write_bytes(b"the recording a phone is working through" * 64)
os.utime(touch_source, (HOUR_AGO, HOUR_AGO))
touch_entry = cache_entry(transcode.cache_path_for(touch_source, "128k").name, HOUR_AGO)
check("PW54 before it is asked for, an entry's age is its own date on the disk",
      abs(transcode.last_touch_for(touch_entry) - HOUR_AGO) < 2,
      transcode.last_touch_for(touch_entry))
HIT = transcode.phone_copy(touch_source, "128k")
check("PW55 a pull that reuses a cached copy touches it, and the sweep that runs afterwards deletes nothing",
      HIT[0] == touch_entry
      and time.time() - transcode.last_touch_for(touch_entry) < 5
      and transcode.sweep_phone_copies() == 0
      and touch_entry.exists(),
      (HIT, transcode.last_touch_for(touch_entry)))

# The sweeps take the entries the cache wrote and nothing else. `cache_path_for` names an entry with
# the source's stem, the profile, the recipe, the source's date and the source's size - and the shape
# written before the recipe was part of the name, four parts, is still an entry so a sweep can clean
# up after an older yt-msd. A file that carries neither is a file the cache did not write, and the
# folder is one a person can point anywhere.
somebody = cache_entry("a recording of somebody's.mp3", HOUR_AGO)
somebody_part = cache_entry("somebody's own half-written file.part", HOUR_AGO)
legacy_shape = cache_entry("legacy-128k.mp3", HOUR_AGO)
doomed = cache_entry("to-clear-128k-1700000000-4096.mp3", time.time())
ZAP = transcode.sweep_phone_copies(0.0)
check("PW56 a sweep deletes only the files the cache wrote - a recording, an old shape of a conversion, and a stranger's .part all stay",
      transcode.is_cache_entry("song-128k-1700000000-4096.mp3")
      and transcode.is_cache_entry("song-128k-1700000000-4096.mp3.part")
      and transcode.is_cache_entry(transcode.cache_path_for(touch_source, "96k").name)
      and not transcode.is_cache_entry(somebody.name)
      and not transcode.is_cache_entry(legacy_shape.name)
      and not transcode.is_cache_entry(somebody_part.name)
      and ZAP > 0 and not doomed.exists()
      and somebody.exists() and somebody_part.exists() and legacy_shape.exists(),
      [p.name for p in PHONE_COPIES.iterdir()])

# The clear is what the app runs on the way in and on the way out. It takes the entries, every age of
# them, and it writes nothing - so an entry made now is taken too, which is the point: the first phone
# that connects to a started yt-msd is served conversions that yt-msd made.
doomed = cache_entry("to-clear-96k-1700000000-4096.mp3", time.time())
CLEARED = transcode.clear_phone_copies()
check("PW57 the clear takes every entry, resets what the cache remembers about them, and leaves what it never wrote",
      not doomed.exists() and somebody.exists() and somebody_part.exists()
      and legacy_shape.exists() and CLEARED > 0
      and transcode._LAST_USE == {}
      and transcode.last_touch_for(PHONE_COPIES / "nope-128k-1-1.mp3") == 0.0,
      (CLEARED, [p.name for p in PHONE_COPIES.iterdir()], transcode._LAST_USE))

# ---------------------------------------------------------------------------
# PW58 - PW61: the cover a recording carries travels into the small copy.
#
# A conversion is told `-vn` - a phone wants the audio of a recording and nothing else - and a cover
# travels as a stream, so that switch drops the person's own picture along with the video. A 96k copy of a
# file with a cover therefore reached a phone carrying no cover, and the phone asked a storefront for the
# picture the file on the PC already had - on every play of every file, over the phone's radio. The host
# lifts the picture across itself now, into the `.part`, before the cache entry is published: which is what
# keeps the size and the checksum it announces describing the bytes the phone is finally sent.
#
# These need this machine's ffmpeg, and mutagen. The picture is a real JPEG this machine's ffmpeg draws,
# written into the recording by the program's own `write_art` and read back out of the copy by its own
# `read_art` - the same pair the album-art pass uses, so what is proved here is the shape the phone reads.
# ---------------------------------------------------------------------------
if FFMPEG:
    from yt_msd.audio.artwork import Art, read_art, write_art

    PICTURE = FIXTURE_ROOT / "cover.jpg"
    subprocess.run([FFMPEG, "-v", "error", "-nostdin", "-y", "-f", "lavfi",
                    "-i", "color=c=0x336699:s=64x64:d=1", "-frames:v", "1", str(PICTURE)], check=True)
    COVER = Art(data=PICTURE.read_bytes(), mime="image/jpeg")
    check("PW58 the picture this suite writes is a JPEG", COVER.data[:3] == b"\xff\xd8\xff", COVER.data[:4])

    PAINTED_SOURCE = make_recording(TRANSCODE_FOLDER, "painted.mp3", "320k", mtime=FIXED_MTIME + 180)
    WRITTEN, WHY = write_art(PAINTED_SOURCE, COVER)
    check("PW59 a recording whose own cover the host can read is the case the phone was fetching for",
          WRITTEN and read_art(PAINTED_SOURCE) is not None, WHY)

    PAINTED = transcode.phone_copy(PAINTED_SOURCE, "96k")
    CARRIED = read_art(PAINTED[0]) if PAINTED[0] is not None else None
    check("PW60 a small copy of a recording that carries a cover carries that same cover, byte for byte",
          PAINTED[1] == "" and PAINTED[0] is not None
          and CARRIED is not None and CARRIED.data == COVER.data and CARRIED.mime == "image/jpeg"
          # The picture went in before the rename: the entry is published, and the half-written file the
          # conversion was built in is not lying beside it holding a second copy of the same bytes.
          and not (PHONE_COPIES / (PAINTED[0].name + ".part")).exists(),
          (PAINTED[1], CARRIED.mime if CARRIED else None, PAINTED[0]))

    # And a recording with no picture is not given one: the copy is as bare as the file it was made from,
    # which is the case the phone's own cover chain exists for.
    BARE_SOURCE = make_recording(TRANSCODE_FOLDER, "bare.mp3", "320k", mtime=FIXED_MTIME + 240)
    BARE = transcode.phone_copy(BARE_SOURCE, "96k")
    check("PW61 a recording with no cover is converted to a copy with no cover - the host invents nothing",
          BARE[1] == "" and BARE[0] is not None and read_art(BARE_SOURCE) is None
          and read_art(BARE[0]) is None,
          (BARE[1], read_art(BARE[0])))
else:
    check("PW58-PW61 the cover-carrying checks need this machine's ffmpeg", False,
          "ffmpeg not found; these checks are not run without it")

# ---------------------------------------------------------------------------
# PW62 - PW65: the recipe is written into the name.
#
# A cache hit is chosen by name and nothing else, so an entry made by an older recipe is the answer a
# phone gets when the older entry is still the name this host writes for that recording. That is what
# a recipe change does to a name: the copies made before the recording's own cover began being carried
# into them are the same profile, of the same source, under the same source date and size - and
# different bytes. A phone that was told `copy_rev` had moved, re-asked, and was handed the old file
# would write down the new revision beside a pictureless copy and never ask again: so the recipe is
# part of the name, and the entries of another recipe are not this host's answers at all.
#
# No conversion and no ffmpeg: a name, a date, a size, and a folder.
# ---------------------------------------------------------------------------

RECIPE_SOURCE = FIXTURE_ROOT / "recipe source.mp3"
RECIPE_SOURCE.write_bytes(b"the bytes of a recording")
os.utime(RECIPE_SOURCE, (FIXED_MTIME, FIXED_MTIME))
CURRENT_ENTRY = transcode.cache_path_for(RECIPE_SOURCE, "96k")
check("PW62 a cache entry's own name says which recipe made it, and reads back as that recipe",
      ("-%s-" % transcode.recipe_tag()) in CURRENT_ENTRY.name
      and transcode.recipe_tag() == "r%d" % protocol.PHONE_COPY_REV
      and transcode.is_cache_entry(CURRENT_ENTRY.name)
      and transcode.is_cache_entry(CURRENT_ENTRY.name + ".part")
      and transcode.entry_recipe(CURRENT_ENTRY.name) == protocol.PHONE_COPY_REV,
      (CURRENT_ENTRY.name, transcode.recipe_tag()))

# The name this module wrote before the recipe was in it, and the name a hypothetical recipe 7 would
# write. Both are entries - so a sweep can still clear up after an older yt-msd - and neither is the
# name this host writes for the same recording, which is the whole of the point: the phone that
# re-asks is answered by a conversion made now, and not by the file that has been sitting there.
OLDER_ENTRY = cache_entry("recipe source-96k-%d-%d.mp3" % (int(FIXED_MTIME), RECIPE_SOURCE.stat().st_size),
                          time.time())
OTHER_ENTRY = cache_entry("recipe source-96k-r7-%d-%d.mp3" % (int(FIXED_MTIME), RECIPE_SOURCE.stat().st_size),
                          time.time())
check("PW63 a copy made by another recipe is not the file this host names for that recording - and is still an entry, so it can be swept",
      OLDER_ENTRY != CURRENT_ENTRY and OTHER_ENTRY != CURRENT_ENTRY
      and transcode.is_cache_entry(OLDER_ENTRY.name) and transcode.is_cache_entry(OTHER_ENTRY.name)
      and transcode.entry_recipe(OLDER_ENTRY.name) == protocol.LEGACY_PHONE_COPY_REV
      and transcode.entry_recipe(OTHER_ENTRY.name) == 7,
      (OLDER_ENTRY.name, OTHER_ENTRY.name, CURRENT_ENTRY.name))

# The tidy-up, and the guard it keeps: a stranger's file in a folder a person can point anywhere is
# not an entry, however much it looks like one, and it is never deleted.
KEEP_FOREVER = cache_entry("somebody else's recording.mp3", time.time())
FAKE_CURRENT = cache_entry("recipe source-999k-r2-%d-%d.mp3" % (int(FIXED_MTIME), 24), time.time())
FAKE_TAG = cache_entry("recipe source-96k-rX-%d-%d.mp3" % (int(FIXED_MTIME), 24), time.time())
CURRENT_BODY = cache_entry(CURRENT_ENTRY.name, time.time(), b"the bytes of a conversion, cover included")
DROPPED = transcode.drop_phone_copies_from_other_recipes()
check("PW64 the small copies another recipe made are thrown away on the way in, and the current one stays",
      DROPPED == 2 and not OLDER_ENTRY.exists() and not OTHER_ENTRY.exists()
      and CURRENT_BODY.exists() and CURRENT_BODY.read_bytes() == b"the bytes of a conversion, cover included",
      (DROPPED, [p.name for p in PHONE_COPIES.iterdir()]))
check("PW65 the drop keeps its name guard: a profile this host has never written is not an entry, however close the shape",
      not transcode.is_cache_entry(FAKE_CURRENT.name) and not transcode.is_cache_entry(FAKE_TAG.name)
      and FAKE_CURRENT.exists() and FAKE_TAG.exists() and KEEP_FOREVER.exists(),
      (FAKE_CURRENT.name, FAKE_TAG.name, [p.name for p in PHONE_COPIES.iterdir()]))

# ---------------------------------------------------------------------------
# PW66 - PW70: a conversion holds nothing the next conversion needs
#
# A person could not get a chain onto their PC, and the PC was the problem rather than the phone. The
# answer to a small-copy ask waits for that recording's conversion, and every conversion in the program
# queued behind one global lock that was held for the whole of an ffmpeg run. `host.py` starts a prefetch
# of the entire hosted folder on the first small-copy ask, with as many workers as Settings' thread count
# - thirty on the machine this failed on - so the one conversion the phone was waiting for sat behind
# hundreds of conversions it had not asked for, the phone gave up at its twelve-second read timeout,
# reconnected, and started a second whole-folder prefetch behind the first. These checks are the fix: the
# lock covers the publish and the sweeps and not the ffmpeg, two askers of one recording share one
# conversion, a sweep leaves a `.part` alone while its conversion runs, a prefetch runs on a handful of
# lanes, and a prefetch stands down when the connection that started it goes away.
#
# No ffmpeg: what is measured is who is waiting on whom, and a fake `subprocess` hung from
# `transcode.subprocess` measures it without a machine doing any audio work. Only that module attribute is
# swapped - the real `subprocess` module is never touched - and everything is put back on the way out.
# ---------------------------------------------------------------------------

transcode.set_phone_copy_root(PHONE_COPIES)
transcode.clear_phone_copies()
CONVERSION_STUBS = FIXTURE_ROOT / "conversions that overlap"
CONVERSION_STUBS.mkdir(parents=True, exist_ok=True)
REAL_FFMPEG_PATH = transcode.ffmpeg_path
REAL_SUBPROCESS = transcode.subprocess
transcode.ffmpeg_path = lambda: "ffmpeg-that-never-runs"


class FakeSubprocess:
    """A `subprocess` module the cache can be asked to run, that keeps score of what it was asked for.

    `slow` names a recording whose conversion is made to stand still inside the run - which is the state a
    phone's ask used to be starved by - so a check can look at the rest of the machine while one conversion
    is in the middle of itself. A `.part` is written before the wait, as ffmpeg writes one, so what a sweep
    finds during the wait is what a sweep would have deleted out from under a running conversion.
    """

    DEVNULL = -3
    PIPE = -1

    class TimeoutExpired(Exception):
        pass

    class _Done:
        returncode = 0
        stderr = b""

    def __init__(self):
        self.counted = threading.Lock()
        self.running = 0
        self.most = 0
        self.calls = {}
        self.threads_asked = []
        self.gate = threading.Event()
        self.in_slow = threading.Event()
        self.slow = None

    def run(self, command, **kwargs):
        source = Path(command[command.index("-i") + 1])
        sink = Path(command[-1])
        self.threads_asked.append(command[command.index("-threads") + 1])
        sink.write_bytes(b"half a conversion")
        with self.counted:
            self.running += 1
            self.calls[source.name] = self.calls.get(source.name, 0) + 1
            self.most = max(self.most, self.running)
        try:
            if self.slow is not None and source.name == self.slow:
                self.in_slow.set()
                self.gate.wait(30.0)
            sink.write_bytes(b"the bytes of a conversion")
            return FakeSubprocess._Done()
        finally:
            with self.counted:
                self.running -= 1


def stub_recording(name):
    """A hosted `.mp3` the fake will convert on request: the cache only ever stats the source."""
    path = CONVERSION_STUBS / name
    path.write_bytes(b"the bytes of a recording")
    os.utime(path, (FIXED_MTIME, FIXED_MTIME))
    return path


# **A conversion in flight holds no cache lock.** Two recordings, one of them standing still: the other
# must be converted and announced while the first is still running, and the cache lock must be free for
# the sweeps to walk the folder under. Under the old lock discipline every part of this fails - the ask
# for `fast.mp3` waited for the conversion of `slow.mp3`, which is the phone's sync timing out.
SLOW = stub_recording("slow.mp3")
FAST = stub_recording("fast.mp3")
FAKE = FakeSubprocess()
FAKE.slow = SLOW.name
MADE_SLOW = {}
try:
    transcode.subprocess = FAKE
    slow_worker = threading.Thread(
        target=lambda: MADE_SLOW.update(copy=transcode.phone_copy(SLOW, "128k")), daemon=True)
    slow_worker.start()
    FAKE.in_slow.wait(10.0)
    LOCK_FREE = transcode._CACHE_LOCK.acquire(timeout=1.0)
    if LOCK_FREE:
        transcode._CACHE_LOCK.release()
    QUICK = transcode.phone_copy(FAST, "128k")
    FAKE.gate.set()
    slow_worker.join(10.0)
finally:
    FAKE.gate.set()
    transcode.subprocess = REAL_SUBPROCESS
check("PW66 a conversion in flight holds no cache lock - the next recording is converted while it is still running",
      LOCK_FREE and QUICK[0] is not None and MADE_SLOW.get("copy", (None,))[0] is not None
      and FAKE.most >= 2 and FAKE.calls.get("slow.mp3") == 1 and FAKE.calls.get("fast.mp3") == 1,
      (LOCK_FREE, QUICK[1], FAKE.most, FAKE.calls))

# **Two askers of one recording make one conversion.** The second waits for the file the first is writing
# rather than writing a second copy of it into the same `.part`, and both are handed the entry published.
SHARED = stub_recording("shared.mp3")
FAKE_TWO = FakeSubprocess()
FAKE_TWO.slow = SHARED.name
MADE_SHARED = []
try:
    transcode.subprocess = FAKE_TWO
    asker_one = threading.Thread(target=lambda: MADE_SHARED.append(transcode.phone_copy(SHARED, "96k")),
                                 daemon=True)
    asker_one.start()
    FAKE_TWO.in_slow.wait(10.0)
    asker_two = threading.Thread(target=lambda: MADE_SHARED.append(transcode.phone_copy(SHARED, "96k")),
                                 daemon=True)
    asker_two.start()
    time.sleep(0.4)
    # Both askers are still standing there, and only one ffmpeg has been asked for anything: the second
    # asker is waiting on the first one's conversion rather than writing a second copy of the same file.
    WAITED = (len(MADE_SHARED) == 0 and FAKE_TWO.running == 1
              and FAKE_TWO.calls.get("shared.mp3") == 1)
    FAKE_TWO.gate.set()
    asker_one.join(10.0)
    asker_two.join(10.0)
finally:
    FAKE_TWO.gate.set()
    transcode.subprocess = REAL_SUBPROCESS
check("PW67 the second asker of one recording waits for the conversion that is running instead of starting a second",
      WAITED and len(MADE_SHARED) == 2 and all(row[0] is not None for row in MADE_SHARED)
      and len({row[0].name for row in MADE_SHARED}) == 1 and FAKE_TWO.calls.get("shared.mp3") == 1,
      (WAITED, len(MADE_SHARED), FAKE_TWO.calls))

# **A clear does not pull a `.part` out from under a conversion that is running.** The app clears the
# cache on the way into a session and on the way out, and either of those landing in the middle of a
# phone's library used to turn a conversion one second from finishing into a refusal the phone read.
UNDER_WAY = stub_recording("clearing.mp3")
FAKE_THREE = FakeSubprocess()
FAKE_THREE.slow = UNDER_WAY.name
MADE_UNDER = {}
try:
    transcode.subprocess = FAKE_THREE
    converter = threading.Thread(
        target=lambda: MADE_UNDER.update(copy=transcode.phone_copy(UNDER_WAY, "128k")), daemon=True)
    converter.start()
    FAKE_THREE.in_slow.wait(10.0)
    PART = transcode.cache_path_for(UNDER_WAY, "128k").with_name(
        transcode.cache_path_for(UNDER_WAY, "128k").name + ".part")
    HALF_THERE = PART.is_file()
    transcode.clear_phone_copies()
    HALF_KEPT = PART.is_file()
    FAKE_THREE.gate.set()
    converter.join(10.0)
finally:
    FAKE_THREE.gate.set()
    transcode.subprocess = REAL_SUBPROCESS
check("PW68 a clear leaves the half-written file a conversion is writing into, and the copy still publishes after it",
      HALF_THERE and HALF_KEPT and MADE_UNDER.get("copy", (None,))[0] is not None
      and MADE_UNDER.get("copy", (None,))[0].is_file(),
      (HALF_THERE, HALF_KEPT, MADE_UNDER.get("copy")))

# **A prefetch runs on a handful of lanes, and asks ffmpeg for a handful of threads.** Settings said
# thirty, so thirty workers were started and every one of them asked ffmpeg for thirty threads - which is
# how the machine that could not finish a sync was spending its day.
WARMERS = [stub_recording("warm %d.mp3" % i) for i in range(8)]
FAKE_FOUR = FakeSubprocess()
transcode.set_threads(30)
try:
    transcode.subprocess = FAKE_FOUR
    WARMED = transcode.prefetch_phone_copies(WARMERS, "96k")
finally:
    transcode.subprocess = REAL_SUBPROCESS
check("PW69 a prefetch runs on PREFETCH_LANES and not on the thread count from Settings, and ffmpeg is asked for no more than the cap",
      WARMED == 8 and 1 < FAKE_FOUR.most <= transcode.PREFETCH_LANES
      and all(int(asked) <= transcode.FFMPEG_THREADS_CAP for asked in FAKE_FOUR.threads_asked),
      (WARMED, FAKE_FOUR.most, FAKE_FOUR.threads_asked[:2], transcode.get_threads()))

# **One prefetch per folder and shape, and it stands down with the connection that started it.** A phone
# whose sync drops and reconnects is the ordinary case, and each connection used to start its own
# whole-folder prefetch - and none of them ever stopped.
STARTED_PREFETCHES = []
HOLD_PREFETCH = threading.Event()
REAL_PREFETCH = transcode.prefetch_phone_copies


def _watched_prefetch(sources, profile, lanes=None, should_stop=None):
    """Stand in for a real prefetch of a folder: run until the connection that started it lets go."""
    started = {"count": len(sources), "lanes": lanes, "stopped": False}
    STARTED_PREFETCHES.append(started)
    while not HOLD_PREFETCH.wait(0.05) and not (should_stop is not None and should_stop()):
        pass
    started["stopped"] = should_stop is not None and should_stop()
    return 0


SERVER.normalization_threads = 4
transcode.prefetch_phone_copies = _watched_prefetch
try:
    FIRST_WIRE = wire.WireClient("127.0.0.1", HOST.port, "7305", client_ip="192.168.1.77",
                                 socket_timeout=30.0, handshake_timeout=20.0)
    FIRST_WIRE.connect()
    FIRST_WIRE.authenticate()
    FIRST_WIRE.pull("song.mp3", PHONE_FOLDER / "received" / "song-96k-prefetch.mp3", profile="96k")
    waited = 0.0
    while not STARTED_PREFETCHES and waited < 3.0:
        time.sleep(0.05)
        waited += 0.05
    SECOND_WIRE = wire.WireClient("127.0.0.1", HOST.port, "7305", client_ip="192.168.1.88",
                                  socket_timeout=30.0, handshake_timeout=20.0)
    SECOND_WIRE.connect()
    SECOND_WIRE.authenticate()
    SECOND_WIRE.pull("song.mp3", PHONE_FOLDER / "received" / "song-96k-prefetch-2.mp3", profile="96k")
    time.sleep(0.3)
    ONE_PER_FOLDER = len(STARTED_PREFETCHES) == 1
    LANES_ASKED = bool(STARTED_PREFETCHES) and STARTED_PREFETCHES[0]["lanes"] == transcode.PREFETCH_LANES
    FIRST_WIRE.close()
    SECOND_WIRE.close()
    waited = 0.0
    while not (STARTED_PREFETCHES and STARTED_PREFETCHES[0]["stopped"]) and waited < 5.0:
        time.sleep(0.05)
        waited += 0.05
    STOOD_DOWN = bool(STARTED_PREFETCHES) and STARTED_PREFETCHES[0]["stopped"]
finally:
    HOLD_PREFETCH.set()
    transcode.prefetch_phone_copies = REAL_PREFETCH
    transcode.subprocess = REAL_SUBPROCESS
    transcode.ffmpeg_path = REAL_FFMPEG_PATH
    SERVER.normalization_threads = 1
    transcode.set_threads(1)
    transcode.clear_phone_copies()
check("PW70 one prefetch warms a folder and its shape, on capped lanes, and it stands down when its connection goes",
      ONE_PER_FOLDER and LANES_ASKED and STOOD_DOWN
      and bool(STARTED_PREFETCHES) and STARTED_PREFETCHES[0]["count"] >= 1,
      STARTED_PREFETCHES)

HOST.stop()
shutil.rmtree(FIXTURE_ROOT, ignore_errors=True)
check("PW39 every folder this suite wrote is gone again", not FIXTURE_ROOT.exists())

print(f"{CHECKS - len(FAILS)} / {CHECKS} checks passed")
if FAILS:
    print("FAILED: " + "; ".join(FAILS))
    raise SystemExit(1)







