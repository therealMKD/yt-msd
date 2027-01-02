"""Run the gate - all fourteen probe scripts - at once, and say what the whole of it did.

The gate is fourteen scripts and 2042 checks. Run one after the other, in the order the README lists them,
the wall clock is seven minutes: most scripts start by copying the 7,765-line `.pyw` and importing it,
then build widgets, bind sockets, convert fixture audio, and a check at a time is what it is -
`time.sleep` across all fourteen scripts together is under five seconds, so the time is not waiting, it is
work, and one script's work is the work of one core.

That is the whole reason this file exists. The fourteen scripts touch nothing each other touches: most
copy the entry point to a module of its own name (`yt_msd_under_test.py`, `yt_msd_sync_under_test.py`,
...), each keeps its fixtures in a folder of its own (`copy/sync_fixture/`, `copy/windows_fixture/`,
...), the sockets are loopback on port 0, the registry is a `partial_module` stand-in, the local pipe
belongs to `probe_shell.py` alone, and `check_glyphs.py` writes `captions.png` and nothing else. Any
two of them can run at the same moment and cannot see each other. So they run at the same moment, one
per core, and the gate takes as long as its slowest script - which is how a wave is measured against
the gate before it is accepted, without a seven-minute wait.

The order the scripts land in is not the order they were started in, and the summary says so rather
than pretending: one line per script with its check count, its seconds and its answer, then the total.
The line per check still comes from the script itself, in `copy/logs/<script>.log`, and a failing
script prints its own last lines here, because "probe_windows failed" is not an answer.

Usage, from `GUI Source Code`:

    python "GUI Test Suite\\run_suite.py"                      # every check, all at once
    python "GUI Test Suite\\run_suite.py" --only playback sync
    python "GUI Test Suite\\run_suite.py" --jobs 4             # leave cores for the rest of the machine
    python "GUI Test Suite\\run_suite.py" --serial            # the seven-minute way, for comparing
    python "GUI Test Suite\\run_suite.py" --list
    python "GUI Test Suite\\run_suite.py" --machine           # `GATE <script> exit= checks=` lines,
                                                              # the shape run_gate.ps1 logs
    python "GUI Test Suite\\run_suite.py" --only probe_sync.py probe_windows.py
                                                              # a probe may be named by file name

Exits 0 when every script ran and every check passed, 1 otherwise, so it is safe to chain.
"""
import argparse
import concurrent.futures
import os
import re
import subprocess
import sys
import threading
import time

HERE = os.path.dirname(os.path.abspath(__file__))
SRC_DIR = os.path.dirname(HERE)                       # `GUI Source Code`, where the README says to run from
LOG_DIR = os.path.join(HERE, "copy", "logs")

# The gate, in the README's order, with the count each script is expected to report. These are the counts the
# gate header quotes: they sum to 1923, measured across the thirteen on 1 Jan 2027. A script that reports a
# different number prints its own count with the expected one beside it; `--list` prints this table.
# A script's real count is read out of its own last line; these numbers only say what to compare it to,
# and a difference is printed rather than silenced.
GATE = [
    ("playback", "probe_playback.py", 703),
    ("sync", "probe_sync.py", 257),
    ("phone_wire", "probe_phone_wire.py", 70),
    ("windows", "probe_windows.py", 401),
    ("shell", "probe_shell.py", 108),
    ("export", "probe_export.py", 70),
    ("trace", "probe_trace.py", 53),
    ("local_pane", "probe_local_pane.py", 16),
    ("glyphs", "check_glyphs.py", 22),
    ("tuning", "probe_tuning_seam.py", 14),
    ("artwork", "probe_artwork.py", 107),
    ("clip", "probe_clip.py", 89),
    ("repair", "probe_repair.py", 111),
    ("text", "probe_text.py", 21),
]

# A script that has not finished in this long has hung: a socket that will not answer, a worker parked
# on a gate nobody will open. It is stopped, its log is printed, and the run reports it. Measured
# 2026-11-30, warm, the slowest script of the gate is `probe_sync.py` at 28 s and `probe_playback.py` at
# 19 s; the cap is that with the room a cold cache, a OneDrive scan and a machine doing other things
# needs, so a slow run is a long run and only a hung run is a timeout.
PROBE_TIMEOUT_SECONDS = 1200.0

# A script's own final line: `565 / 565 checks passed`, and with a word in front of `checks` where the
# script names what it counted - `14 / 14 glyph checks passed` from check_glyphs.py.
PASSED_RE = re.compile(r"(\d+)\s*/\s*(\d+)\s+[a-z ]*checks passed", re.IGNORECASE)

# Three of the twelve probes bind loopback sockets in the sync port range - 63350 to 63370 - and two of
# them ask the program what port it found free, which is a question about the whole machine and not
# about the probe. `probe_windows.py`'s `WN-J7` asserts the chain saved 63351 because 63350 was taken;
# run the three at once and which of them is holding what at the moment the question is asked is a
# race. They are given a lock between them: never two of those three at the same moment, and every
# other probe at any moment. Measured 2026-11-30 on 32 threads: the trio serially is 37 s, the nine
# others run inside that, and the gate is under a minute instead of seven minutes.
PORT_SENSITIVE = {"sync", "phone_wire", "windows"}

# Held for the whole of every probe's run - one permit each, `len(GATE)` permits in all, so all twelve
# overlap and nothing is serialised. It exists for the retry: a probe that failed while eleven others were
# converting audio, painting widgets and tearing sockets down is run again with every permit taken, which
# is the run with nothing else on the machine, and that is what separates a check the load broke from a
# check that is broken. A check that passes alone was broken by the load; a check that fails alone failed.
_slots = threading.Semaphore(len(GATE))
_port_range = threading.Lock()


def _alone(count):
    """Take `count` more permits - all the machine's, when every other probe has finished and returned
    the permit it was holding. Returns them with `_together`."""
    for _ in range(count):
        _slots.acquire()


def _together(count):
    """Give back `count` permits taken by `_alone`."""
    for _ in range(count):
        _slots.release()


def _read_log(path):
    """A finished script's own words. UTF-8, because check labels carry names that are not ASCII."""
    try:
        with open(path, "r", encoding="utf-8", errors="replace") as handle:
            return handle.read()
    except OSError:
        return ""


def _spawn(name, script, expected):
    """Run one script once, to its own log, and keep a record of what it did."""
    log_path = os.path.join(LOG_DIR, os.path.splitext(script)[0] + ".log")
    began = time.time()
    timed_out = False
    # `PYTHONIOENCODING` because the logs are read back as UTF-8 below, and a child writing to a pipe
    # on Windows writes the console's code page - which turns a check label naming ADÉLA into a
    # question mark before it ever reaches the log.
    child_env = dict(os.environ, PYTHONIOENCODING="utf-8")
    with open(log_path, "wb") as sink:
        proc = subprocess.Popen([sys.executable, os.path.join(HERE, script)],
                                cwd=SRC_DIR, stdout=sink, stderr=subprocess.STDOUT,
                                stdin=subprocess.DEVNULL, env=child_env)
        try:
            returncode = proc.wait(timeout=PROBE_TIMEOUT_SECONDS)
        except subprocess.TimeoutExpired:
            timed_out = True
            proc.kill()
            proc.wait(timeout=30)
            returncode = proc.returncode
    took = time.time() - began
    text = _read_log(log_path)
    counted = PASSED_RE.findall(text)
    passed, total = (int(counted[-1][0]), int(counted[-1][1])) if counted else (0, 0)
    ok = returncode == 0 and not timed_out and total > 0 and passed == total
    return {"name": name, "script": script, "ok": ok, "returncode": returncode,
            "passed": passed, "total": total, "expected": expected, "seconds": took,
            "timed_out": timed_out, "log": log_path, "attempts": 1,
            "tail": [ln for ln in text.splitlines() if ln.strip()][-12:]}


def run_one(name, script, expected):
    """One script's run: in company with the others, and alone once more when it failed in company.

    The lock a probe takes is the only ordering it gets. The three that bind loopback ports in the sync
    range take a lock between themselves, so the port one probe finds free is not the port a probe
    running beside it is holding. Every probe holds one permit for as long as it runs, and that is what
    makes a second run mean something: the retry takes the permits the others are holding - which means
    it starts when they have all finished - so a probe that failed with nine others on the machine is run
    again with none of them on it.
    """
    def in_company():
        with _slots:                              # one permit for this probe's own run
            record = _spawn(name, script, expected)
            if record["ok"]:
                return record
        _alone(len(GATE) - 1)                     # every other permit: the machine, alone
        try:
            second = _spawn(name, script, expected)
        finally:
            _together(len(GATE) - 1)
        second["attempts"] = 2
        return second

    if name in PORT_SENSITIVE:
        with _port_range:
            return in_company()
    return in_company()


def report(record, machine=False):
    """One script's line: its counts, its time, its answer, and when it failed, its own last words.

    `machine=True` prints the line `build_dir_cython/run_gate.ps1` has always written to
    `gate-protocol.log` - `GATE probe_sync.py exit=0 checks=257` - so a log read by name and by
    regex keeps reading the same way while the scripts behind it run at once.
    """
    if machine:
        print(f"GATE {record['script']} exit={record['returncode']} checks={record['total']}", flush=True)
        if not record["ok"]:
            for line in record["tail"]:
                print(f"  {line[:200]}")
            print(f"  full log: {record['log']}")
        return
    counts = f"{record['passed']}/{record['total']}" if record["total"] else "no count"
    if record["total"] and record["expected"] and record["total"] != record["expected"]:
        counts += f" (README: {record['expected']})"
    words = ("OK" if record["ok"]
             else "TIMEOUT" if record["timed_out"]
             else f"FAIL rc={record['returncode']}")
    if record["attempts"] > 1:
        words += f" (retried alone: {record['attempts']} runs)"
    print(f"{record['name']:>11}  {counts:>20}  {record['seconds']:7.1f}s  {words}", flush=True)
    if not record["ok"]:
        for line in record["tail"]:
            print(f"    | {line[:200]}")
        print(f"    full log: {record['log']}")


def main(argv):
    parser = argparse.ArgumentParser(description="Run the GUI test suite gate in parallel.")
    parser.add_argument("--only", nargs="+", metavar="SCRIPT",
                        help="the scripts to run, by short name or by file name; "
                             f"the gate is {' '.join(n for n, _, _ in GATE)}")
    parser.add_argument("--jobs", type=int, default=0,
                        help="how many scripts run at once (default: one per core)")
    parser.add_argument("--machine", action="store_true",
                        help="print one `GATE <script> exit=<code> checks=<n>` line per script and a "
                             "`GATE TOTAL CHECKS = <n>  NONZERO EXITS = <n>` line, which is the shape "
                             "run_gate.ps1 writes to gate-protocol.log")
    parser.add_argument("--serial", action="store_true",
                        help="one at a time, the way the README lists them - for comparing times")
    parser.add_argument("--list", action="store_true", help="name the gate and its counts, and stop")
    opts = parser.parse_args(argv[1:])

    if opts.list:
        for name, script, expected in GATE:
            print(f"{name:>11}  {script:<24} {expected} checks")
        return 0

    names = [name for name, _, _ in GATE]
    scripts = {script: name for name, script, _ in GATE}
    chosen = opts.only or names
    # A probe may be named by the short name this file prints (`--only sync`) or by the file the suite
    # README names it by (`--only probe_sync.py`), because the harness and the ps1 wrappers both speak
    # in file names and none of them should have to keep a translation table.
    chosen = [scripts.get(token, token) for token in chosen]
    unknown = [name for name in chosen if name not in names]
    if unknown:
        print(f"not a script of the gate: {' '.join(unknown)}")
        print(f"the gate is: {' '.join(names)}")
        return 1
    selected = [row for row in GATE if row[0] in chosen]

    os.makedirs(LOG_DIR, exist_ok=True)
    workers = max(1, min(opts.jobs or max(1, os.cpu_count() or 2), len(selected)))
    if opts.serial:
        workers = 1

    if not opts.machine:
        print(f"running {len(selected)} of {len(GATE)} scripts on {workers} worker(s)", flush=True)
    began = time.time()
    records = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=workers) as pool:
        futures = [pool.submit(run_one, name, script, expected) for name, script, expected in selected]
        for future in concurrent.futures.as_completed(futures):
            record = future.result()
            records.append(record)
            report(record, opts.machine)
    wall = time.time() - began

    by_name = {record["name"]: record for record in records}
    ordered = [by_name[name] for name, _, _ in selected if name in by_name]
    passed = sum(r["passed"] for r in ordered)
    total = sum(r["total"] for r in ordered)
    expected = sum(r["expected"] for r in ordered)
    work = sum(r["seconds"] for r in ordered)
    failed = [r["name"] for r in ordered if not r["ok"]]
    slowest = max(ordered, key=lambda r: r["seconds"])
    if opts.machine:
        print(f"GATE TOTAL CHECKS = {total}  NONZERO EXITS = {len(failed)}")
    else:
        print(flush=True)
        print(f"{passed}/{total} checks passed (the gate is {expected}) across {len(ordered)} scripts "
              f"in {wall:.1f} wall seconds - {work:.1f} script-seconds on {workers} worker(s), "
              f"slowest {slowest['name']} at {slowest['seconds']:.1f}s")
    if failed:
        print(f"failed: {' '.join(failed)}")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
