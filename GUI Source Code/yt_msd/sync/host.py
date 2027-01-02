# Open Source Software under the Apache License, Version 2.0
# Part of the yt-msd GUI package (yt_msd.sync.host).
import os
import json
import random
import threading
import time
from pathlib import Path
import socket
from typing import Dict, List, Optional, Callable, Tuple
from yt_msd.audio.tags import read_metadata_tags
from yt_msd.constants import AUDIO_EXTENSIONS
from yt_msd.deps import FileSystemEventHandler, Observer, _WATCHDOG_AVAILABLE
from yt_msd.sync.config import client_is_push_trusted, host_chain_is_visible, push_file_limit
from yt_msd.sync import protocol
from yt_msd.sync import transcode
from yt_msd.sync.lan import (DISCOVERY_APP_NAME, MAX_CONFIG_PAYLOAD_BYTES, RESTORE_CODE_ALPHABET,
                             RESTORE_CODE_LENGTH, SYNC_PORT_END, SYNC_PORT_START,
                             SYNC_RESTORE_CODE_TIMEOUT, SYNC_RESTORE_HANDSHAKE_TIMEOUT,
                             SYNC_SOCKET_TIMEOUT, restore_code_shape)

from yt_msd.sync.transfer import (compute_file_sha256, filter_audio_files, recv_file_from_socket,
                                  recv_json_msg, send_json_msg, stream_file_to_socket)


def hello_reply(hosted_chains: List[dict], requested_code: str = '', active_port: int = 0) -> dict:
    """What a host says about itself to a client that asks before it authenticates.
    This is the answer a network search reads, so it is the only thing the program says about a
    chain to somebody it has not verified.
    """
    wanted = str(requested_code or '').strip()
    named: List[dict] = []
    for chain in hosted_chains:
        code = str(chain.get('sync_code', '')).strip()
        if not code or (wanted and wanted != code):
            continue
        visible = host_chain_is_visible(chain)
        if not visible and not wanted:
            continue
        named.append({'sync_code': code,
                      'name': chain.get('name', 'Audio Playlist'),
                      'visible': visible})
    if not named:
        return {'status': 'ERROR',
                'reason': f'Sync code {wanted} not found on host' if wanted
                else 'This host advertises no sync chain'}
    return {'status': 'OK', 'app': DISCOVERY_APP_NAME, 'host_name': socket.gethostname(),
            'port': int(active_port or 0), 'protocol_version': protocol.PROTOCOL_VERSION,
            'chains': named}


# --------------------------------------------------------------------------
# Restore offers: the one answer that lets a client rebuild the host
# --------------------------------------------------------------------------

_PENDING_RESTORES: Dict[str, dict] = {}

_PENDING_RESTORES_LOCK = threading.Lock()

# A push - a client offering its own new files to the host rather than rebuilding it - is offered a code
# of exactly the same shape, for exactly the same reason, and it gets its own registry rather than a
# share of the restore one.
_PENDING_PUSHES: Dict[str, dict] = {}

_PENDING_PUSHES_LOCK = threading.Lock()


# The chooser below asks both registries whether a code is already being shown, so it may not run while
# either registry's own lock is held - that would have it waiting on a lock it is already holding.
_CODE_ISSUE_LOCK = threading.Lock()


def _code_already_issued(code: str) -> bool:
    """Is this code already being shown for something, a restore or a push? Checked across both registries
    rather than one, because the two sets of windows are on the same screen.
    """
    with _PENDING_RESTORES_LOCK:
        if any(session.get('code') == code for session in _PENDING_RESTORES.values()):
            return True
    with _PENDING_PUSHES_LOCK:
        return any(session.get('code') == code for session in _PENDING_PUSHES.values())


def new_restore_code(avoid: Optional[str] = None) -> str:
    """Four characters that can be read off a screen and typed in without being misread."""
    while True:
        code = ''.join(random.choice(RESTORE_CODE_ALPHABET) for _ in range(RESTORE_CODE_LENGTH))
        if code != avoid and not _code_already_issued(code):
            return code


def _open_offer(registry: Dict[str, dict], registry_lock: threading.Lock, key: str,
                client_ip: str, wait: float) -> dict:
    """Choose a code and open one offer for one chain, under the one lock that makes that safe.
    The choosing and the storing happen together because there is nothing in between them worth
    letting another offer slip into: a code is only worth having while nothing else on this machine
    is showing the same one.
    """
    with _CODE_ISSUE_LOCK:
        session = {'code': new_restore_code(), 'sync_code': key, 'client_ip': client_ip,
                   'issued_at': time.time(), 'expires_at': time.time() + wait}
        with registry_lock:
            registry.pop(key, None)
            registry[key] = session
        return dict(session)


def issue_restore_code(sync_code: str, client_ip: str,
                       timeout: Optional[float] = None) -> dict:
    """Open one restore offer for one chain, and say what it expires at.
    One at a time per chain, on purpose.
    """
    wait = SYNC_RESTORE_CODE_TIMEOUT if timeout is None else float(timeout)
    return _open_offer(_PENDING_RESTORES, _PENDING_RESTORES_LOCK, str(sync_code), client_ip, wait)


def pending_restore_request(sync_code: str) -> Optional[dict]:
    """The offer still open for this chain, or nothing if it has gone stale."""
    with _PENDING_RESTORES_LOCK:
        session = _PENDING_RESTORES.get(str(sync_code))
        if session is None:
            return None
        if session['expires_at'] <= time.time():
            _PENDING_RESTORES.pop(str(sync_code), None)
            return None
        return dict(session)


def take_restore_offer(sync_code: str, typed_code) -> Optional[dict]:
    """Spend an offer on the code the client named, or refuse and close it.
    The offer is taken out of the registry either way.
    """
    typed = restore_code_shape(typed_code)
    with _PENDING_RESTORES_LOCK:
        session = _PENDING_RESTORES.pop(str(sync_code), None)
    if typed is None or session is None or session['code'] != typed:
        return None
    if session['expires_at'] <= time.time():
        return None
    return dict(session)



def cancel_restore_offer(sync_code: str, code: Optional[str] = None) -> bool:
    """Close an offer from the host's own window.
    `code` is what the window is showing, and it is checked: a card refreshed a moment after
    somebody else was handed the offer must not cancel that one.
    """
    with _PENDING_RESTORES_LOCK:
        session = _PENDING_RESTORES.get(str(sync_code))
        if session is None:
            return False
        if code is not None and str(code).strip().upper() != session['code']:
            return False
        _PENDING_RESTORES.pop(str(sync_code), None)
        return True


def issue_push_code(sync_code: str, client_ip: str,
                    timeout: Optional[float] = None) -> dict:
    """Open one push offer for one chain, and say what it expires at."""
    key = str(sync_code)
    wait = SYNC_RESTORE_CODE_TIMEOUT if timeout is None else float(timeout)
    return _open_offer(_PENDING_PUSHES, _PENDING_PUSHES_LOCK, key, client_ip, wait)


def pending_push_request(sync_code: str) -> Optional[dict]:
    """The push offer still open for this chain, or nothing if it has gone stale."""
    with _PENDING_PUSHES_LOCK:
        session = _PENDING_PUSHES.get(str(sync_code))
        if session is None:
            return None
        if session['expires_at'] <= time.time():
            _PENDING_PUSHES.pop(str(sync_code), None)
            return None
        return dict(session)


def take_push_offer(sync_code: str, typed_code) -> Optional[dict]:
    """Spend a push offer on the code the client named, or refuse and close it."""
    typed = restore_code_shape(typed_code)
    with _PENDING_PUSHES_LOCK:
        session = _PENDING_PUSHES.pop(str(sync_code), None)
    if typed is None or session is None or session['code'] != typed:
        return None
    if session['expires_at'] <= time.time():
        return None
    return dict(session)


def cancel_push_offer(sync_code: str, code: Optional[str] = None) -> bool:
    """Close a push code from the host's own window.
    `code` is what that window is showing and it is checked, for the same reason it is checked for a
    restore: a card refreshed a moment after somebody else was let in closes nothing.
    """
    with _PENDING_PUSHES_LOCK:
        session = _PENDING_PUSHES.get(str(sync_code))
        if session is None:
            return False
        if code is not None and str(code).strip().upper() != session['code']:
            return False
        _PENDING_PUSHES.pop(str(sync_code), None)
        return True


def restore_target(folder_path: Path, name) -> Optional[Path]:
    """Where in this hosted folder a restored file may be written, or nothing.
    A restore is the host taking a filename from another machine and writing it, which is the one
    direction in this whole program where that is possible - so the name is read as a name and not
    as a path.
    """
    raw = str(name or '').strip()
    if not raw or raw in ('.', '..') or raw != Path(raw).name:
        return None
    target = folder_path / raw
    if target.suffix.lower() not in AUDIO_EXTENSIONS:
        return None
    return target





class HostFolderWatcher:
    """Monitors hosted sync chain folders and debounces notifications to avoid spamming."""
    def __init__(self, on_change_callback: Callable[[str], None]):
        self.on_change_callback = on_change_callback
        self.watched_chains: Dict[str, dict] = {}
        # RLock, not Lock: add_or_update_chain() takes this lock and then calls remove_chain(), which
        # takes it again on the same thread.
        self.lock = threading.RLock()

    def add_or_update_chain(self, chain_id: str, folder_path: str, sync_code: str, delay_mins: int = 5):
        with self.lock:
            self.remove_chain(chain_id)
            if not _WATCHDOG_AVAILABLE:
                return
            p = Path(folder_path)
            if not p.is_dir():
                return

            delay_sec = max(5, delay_mins * 60)

            class Handler(FileSystemEventHandler):
                def __init__(self, watcher_ref, cid):
                    self.watcher_ref = watcher_ref
                    self.cid = cid
                def on_any_event(self, event):
                    src = getattr(event, 'src_path', '')
                    dest = getattr(event, 'dest_path', '')
                    ext1 = os.path.splitext(src)[1].lower() if src else ''
                    ext2 = os.path.splitext(dest)[1].lower() if dest else ''
                    if ext1 in AUDIO_EXTENSIONS or ext2 in AUDIO_EXTENSIONS:
                        self.watcher_ref._trigger_debounce(self.cid)

            observer = Observer()
            observer.daemon = True
            handler = Handler(self, chain_id)
            observer.schedule(handler, str(p), recursive=False)
            observer.start()

            self.watched_chains[chain_id] = {
                'folder_path': folder_path,
                'sync_code': sync_code,
                'delay_sec': delay_sec,
                'timer': None,
                'observer': observer
            }

    def remove_chain(self, chain_id: str):
        obs = None
        timer = None
        with self.lock:
            info = self.watched_chains.pop(chain_id, None)
            if info:
                timer = info.get('timer')
                obs = info.get('observer')
        if timer and timer.is_alive():
            timer.cancel()
        if obs:
            try:
                obs.stop()
                obs.join(timeout=0.3)
            except Exception:
                pass

    def stop_all(self):
        with self.lock:
            chain_ids = list(self.watched_chains.keys())
        for cid in chain_ids:
            self.remove_chain(cid)

    def _trigger_debounce(self, chain_id: str):
        with self.lock:
            info = self.watched_chains.get(chain_id)
            if not info:
                return
            timer = info.get('timer')
            if timer and timer.is_alive():
                timer.cancel()

            sync_code = info['sync_code']
            delay_sec = info['delay_sec']

            def _fire():
                self.on_change_callback(sync_code)

            new_timer = threading.Timer(delay_sec, _fire)
            new_timer.daemon = True
            info['timer'] = new_timer
            new_timer.start()



class SyncHostServer:
    """TCP Server serving hosted sync chains to connected clients."""
    def __init__(self, get_hosted_chains_cb: Callable[[], List[dict]],
                 on_client_activity_cb: Optional[Callable[[str, str, str], None]] = None,
                 on_restore_event_cb: Optional[Callable[[str, str, str, str], None]] = None,
                 get_config_cb: Optional[Callable[[], Optional[dict]]] = None):
        self.get_hosted_chains_cb = get_hosted_chains_cb
        self.on_client_activity_cb = on_client_activity_cb
        # Called as (sync_code, client_ip, event, note) at each point of a rebuild or a push the window
        # has to know about.
        self.on_restore_event_cb = on_restore_event_cb
        # What this machine answers a client that asks for its settings. A callback rather than a path,
        # for the same reason the hosted chains and the port are callbacks: this class is the protocol
        # end of a sync chain, and where a settings file lives belongs to the window that owns it.
        self.get_config_cb = get_config_cb
        # Where this host keeps the small copies it makes for phones. Named by the window that owns the
        # folders on this machine - MainApp names its app-data folder here the way it names the hosted
        # chains and the settings file - and read once per copy, so a window that changes where it keeps
        # things needs no restart.
        self.phone_copy_root: Optional[str] = None
        # How many threads the ffmpeg conversions use, and how many run in parallel. Set by MainApp from
        # its `normalization_threads` config value — the same Settings spin box the normalizer reads —
        # so a phone pulling 200 files at 128k gets N conversions at a time, not 18 seconds per file.
        self.normalization_threads: int = 1
        # The whole-folder prefetches this host is warming right now, by cache folder and shape, each
        # with the event that tells it to stop.
        self._prefetches: Dict[tuple, threading.Event] = {}
        self._prefetch_lock = threading.Lock()
        self.server_sock: Optional[socket.socket] = None
        self.active_port: int = 0
        self._running = False
        self._thread: Optional[threading.Thread] = None
        # Chains whose hosted folder is being rebuilt, and the machine it is coming from. The folder
        # watcher fires once per file written and a rebuild is thousands of them; a client told about a
        # half-built copy can sync against it, and a Mirror chain syncing against a half-built copy
        # deletes files to match it.
        self._restoring: Dict[str, str] = {}
        self._restoring_lock = threading.Lock()
        # Chains currently taking a push, and the machine it comes from, kept apart from the rebuilds
        # above because they mean different things to the rest of this machine. A rebuild empties a
        # client's view of this folder and refills it, so GET_INDEX and PULL_FILE have to refuse
        # everybody until it is done.
        self._pushing: Dict[str, str] = {}
        self._pushing_lock = threading.Lock()
        # What the last push to each chain actually did - how many files landed and how many were
        # refused - kept for the window that reports it.
        self._last_push_counts: Dict[str, Tuple[int, int]] = {}

    def is_restoring(self, sync_code) -> bool:
        """Is this chain's hosted folder being rebuilt from a client right now?"""
        with self._restoring_lock:
            return str(sync_code) in self._restoring

    def restoring_from(self, sync_code) -> Optional[str]:
        """Which machine the rebuild is coming from, for the host card and the status line."""
        with self._restoring_lock:
            return self._restoring.get(str(sync_code))

    def cancel_restore_request(self, sync_code, code: Optional[str] = None) -> bool:
        """Close a code this host has offered and nobody has named yet."""
        return cancel_restore_offer(sync_code, code)

    def cancel_push_request(self, sync_code, code: Optional[str] = None) -> bool:
        """Close a push code this host has offered and nobody has named yet."""
        return cancel_push_offer(sync_code, code)

    def is_pushing(self, sync_code) -> bool:
        """Is a client writing its own new files into this chain's folder right now?"""
        with self._pushing_lock:
            return str(sync_code) in self._pushing

    def pushing_from(self, sync_code) -> Optional[str]:
        """Which machine the push is coming from, for the host card and the status line."""
        with self._pushing_lock:
            return self._pushing.get(str(sync_code))

    def last_push_counts(self, sync_code) -> Tuple[int, int]:
        """How many files the last push to this chain wrote, and how many it refused."""
        with self._pushing_lock:
            return self._last_push_counts.get(str(sync_code), (0, 0))

    def _remember_push_counts(self, sync_code, received: int, refused: int):
        """Record what a push just did, for the window that reports it.
        Kept under the pushing lock rather than a third one: nothing else waits on it, and a push is
        already the only thing writing into this chain at that moment.
        """
        with self._pushing_lock:
            self._last_push_counts[str(sync_code)] = (int(received), int(refused))

    def _restore_event(self, event: str, sync_code: str, client_ip: str, note):
        if self.on_restore_event_cb is None:
            return
        try:
            self.on_restore_event_cb(sync_code, client_ip, event, str(note))
        except Exception:
            pass

    def _push_event(self, event, sync_code: str, client_ip: str, note):
        """Report a point of a push to the window, on the same pump a restore uses.
        Pushed through the restore callback rather than a second one because there is one server,
        one connection thread and one window behind it, and the only thing that differs is which of
        its windows each of these opens.
        """
        self._restore_event(f"push_{event}", sync_code, client_ip, note)


    def start(self) -> int:
        if self._running:
            return self.active_port

        for port in range(SYNC_PORT_START, SYNC_PORT_END + 1):
            try:
                s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
                s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
                s.bind(('', port))
                s.listen(10)
                self.server_sock = s
                self.active_port = port
                self._running = True
                self._thread = threading.Thread(target=self._accept_loop, daemon=True)
                self._thread.start()
                return port
            except OSError:
                continue
        return 0

    def stop(self):
        self._running = False
        # Every prefetch still walking a library is told to stop: this server is stopped when a person
        # edits a chain or closes the window, and a background thread converting files nobody can be
        # served any more is a machine still busy long after the window that asked for it has gone.
        with self._prefetch_lock:
            warming = list(self._prefetches.values())
            self._prefetches.clear()
        for warming_event in warming:
            warming_event.set()
        if self.server_sock:
            try:
                self.server_sock.close()
            except Exception:
                pass
            self.server_sock = None
        self.active_port = 0

    def _accept_loop(self):
        while self._running and self.server_sock:
            try:
                client_sock, (client_ip, client_port) = self.server_sock.accept()
                threading.Thread(target=self._handle_client, args=(client_sock, client_ip), daemon=True).start()
            except OSError:
                break

    def _handle_client(self, sock: socket.socket, client_ip: str):
        # The prefetch this connection started, if it starts one - and declared before the `try` rather
        # than where it is used, because every early return in this function runs the `finally` below,
        # and a `finally` that names a variable the function never reached is a second exception on top
        # of the first one.
        prefetch_stop: Optional[threading.Event] = None
        try:
            sock.settimeout(SYNC_SOCKET_TIMEOUT)
            first_msg = recv_json_msg(sock)
            if not first_msg:
                return

            if first_msg.get('cmd') == 'HELLO':
                # Somebody searching the network rather than a client: one answer, and then the
                # connection is done with. It is deliberately not reported as chain activity - a search
                # touches every host on the LAN, and a host card that flashed for each one would be
                # reporting something that is not true.
                send_json_msg(sock, hello_reply(self.get_hosted_chains_cb(),
                                                first_msg.get('sync_code', ''), self.active_port))
                return

            auth_msg = first_msg
            if auth_msg.get('cmd') != 'AUTH':
                send_json_msg(sock, {'status': 'ERROR', 'reason': 'Expected AUTH command'})
                return

            # The protocol version the machine at the other end says it speaks, named on the same frame
            # that names the chain it belongs to.
            refusal = protocol.version_answer(auth_msg)
            if refusal:
                send_json_msg(sock, {'status': 'ERROR', 'reason': refusal})
                return

            sync_code = str(auth_msg.get('sync_code', ''))
            chains = self.get_hosted_chains_cb()
            matching_chain = None
            for c in chains:
                if str(c.get('sync_code')) == sync_code:
                    matching_chain = c
                    break

            if not matching_chain:
                send_json_msg(sock, {'status': 'ERROR', 'reason': f'Sync code {sync_code} not found on host'})
                return

            folder_path = Path(matching_chain.get('folder_path', ''))
            if not folder_path.is_dir():
                send_json_msg(sock, {'status': 'ERROR', 'reason': 'Hosted folder path does not exist on disk'})
                return

            audio_files = filter_audio_files(folder_path)
            send_json_msg(sock, {
                'status': 'OK',
                'chain_name': matching_chain.get('name', 'Audio Playlist'),
                'files_count': len(audio_files),
                'protocol_version': protocol.PROTOCOL_VERSION,
                # What this machine's small copies are made by, so a phone can tell that the copies it
                # is holding came from an older recipe and ask for them again.
                protocol.PHONE_COPY_REV_KEY: protocol.PHONE_COPY_REV,
            })

            if self.on_client_activity_cb:
                self.on_client_activity_cb(sync_code, client_ip, 'Connected')

            # The code this connection was offered, if it asked for one.
            restore_offer = None

            # The same for a push, and kept apart from the one above because a connection can hold one
            # of each and the windows they open are different ones.
            push_offer = None

            # `prefetch_stop` (declared at the top of this function) is the event that tells the
            # folder's prefetch to stand down.

            while self._running:
                req = recv_json_msg(sock, timeout=30.0)
                if not req:
                    break
                cmd = req.get('cmd')
                if cmd == 'GET_INDEX':
                    if self.is_restoring(sync_code):
                        # Another machine is rewriting this folder right now, and a list of it taken
                        # half-way through is a list of a folder that does not exist yet. A client that
                        # compared against it would download the wrong things - and a Mirror chain would
                        # delete the right ones.
                        send_json_msg(sock, {'status': 'ERROR',
                                             'reason': 'This host is being rebuilt from another PC; try again in a moment'})
                        continue
                    index = []
                    unreadable = 0

                    for f in filter_audio_files(folder_path):
                        try:
                            stat = f.stat()
                            art, tit = read_metadata_tags(f)
                            sha = compute_file_sha256(f)
                            index.append({
                                'name': f.name,
                                'size': stat.st_size,
                                'mtime': stat.st_mtime,
                                'sha256': sha,
                                'artist': art,
                                'title': tit
                            })
                        except Exception:
                            # Left out of the list, and counted. A file that will not stat or will not
                            # hash cannot be offered - there is no size or checksum to offer it with -
                            # but a client that read this list as the whole folder would call it a track
                            # this host stopped offering, and a Mirror client would delete it.
                            unreadable += 1
                    send_json_msg(sock, {'status': 'OK', 'files': index,
                                         protocol.INDEX_INCOMPLETE_KEY: unreadable})

                elif cmd == 'PULL_FILE':
                    filename = req.get('filename', '')
                    target_file = folder_path / filename
                    # The shape the client asked for. A client that named none - every build of this
                    # program, and every phone built before the small copies existed - gets the branch
                    # below, which is the branch it has always got, byte for byte.
                    profile = protocol.normalize_pull_profile(req.get(protocol.PULL_PROFILE_KEY))
                    if self.is_restoring(sync_code):
                        send_json_msg(sock, {'status': 'ERROR', 'reason': 'This host is being rebuilt from another PC'})
                    elif not target_file.is_file() or target_file.suffix.lower() not in AUDIO_EXTENSIONS:
                        send_json_msg(sock, {'status': 'ERROR', 'reason': 'File not found or not an audio file'})
                    elif profile:
                        # The first small-copy ask this connection has made for this chain: start
                        # converting the folder ahead of the phone's sequential pulls, so its asks land
                        # on conversions that are already made.
                        if prefetch_stop is None:
                            prefetch_stop = self._start_prefetch(folder_path, profile)
                        small, why = self._phone_copy(target_file, profile)
                        if small is None:
                            send_json_msg(sock, {'status': 'ERROR', 'reason': why})
                        else:
                            # The name is the phone's name for this recording (`title-128k-phone.mp3`),
                            # not the hosted file's, because it is the name the phone will look for when
                            # it decides next time whether it already has this file.
                            send_json_msg(sock, {
                                'status': 'SENDING',
                                'filename': protocol.transcoded_filename(filename, profile),
                                'filesize': small.stat().st_size,
                                'sha256': transcode.phone_copy_sha256(small),
                                protocol.PULL_PROFILE_KEY: profile
                            })
                            if self.on_client_activity_cb:
                                # The name the phone is being handed, not the name the conversion is
                                # filed under: this note is what a person reading the host's screen
                                # while a phone is taking a chain reads, and the two names are the same
                                # file.
                                self.on_client_activity_cb(sync_code, client_ip,
                                                           f'Sending {filename} as '
                                                           f'{protocol.transcoded_filename(filename, profile)}')
                            stream_file_to_socket(sock, small)
                    else:
                        size = target_file.stat().st_size
                        sha = compute_file_sha256(target_file)
                        send_json_msg(sock, {
                            'status': 'SENDING',
                            'filename': filename,
                            'filesize': size,
                            'sha256': sha
                        })
                        if self.on_client_activity_cb:
                            self.on_client_activity_cb(sync_code, client_ip, f'Sending {filename}')
                        stream_file_to_socket(sock, target_file)

                elif cmd == 'PING':
                    # A client holding a connection open while somebody reads a code off the host's
                    # screen keeps this connection alive with nothing else to say.
                    if restore_offer is not None and pending_restore_request(sync_code) is None:
                        # Reported before it is answered, as every other closing of a code is: the offer
                        # is gone from this machine's screen by the time this line is reached, and a
                        # machine told over the wire that it is gone must not be able to ask this
                        # machine's own window where its code is and be told it is still there.
                        self._restore_event('cancelled', sync_code, client_ip, 'offer closed')
                        send_json_msg(sock, {'status': 'RESTORE_CLOSED',
                                             'reason': 'That restore offer is no longer open on the host'})
                        break
                    if push_offer is not None and pending_push_request(sync_code) is None:
                        self._push_event('cancelled', sync_code, client_ip, 'offer closed')
                        send_json_msg(sock, {'status': 'PUSH_CLOSED',
                                             'reason': 'That push offer is no longer open on the host'})
                        break
                    send_json_msg(sock, {'status': 'PONG'})

                elif cmd == 'RESTORE_REQUEST':
                    # "Your host has stopped offering 400 files, and this machine is the one that still
                    # has them." The host does not send the code down the wire - the whole point is that
                    # it appears on this screen and nowhere else, and the only way a client gets it is
                    # somebody reading it out.
                    if restore_offer is not None:
                        send_json_msg(sock, {'status': 'ERROR',
                                             'reason': 'This connection already has a restore offer open'})
                    elif self.is_restoring(sync_code):
                        send_json_msg(sock, {'status': 'ERROR',
                                             'reason': 'This host is already being rebuilt from another PC'})
                    else:
                        session = issue_restore_code(sync_code, client_ip)
                        restore_offer = session['code']
                        # The code is on this machine's screen the moment it is issued, so the report of
                        # it goes out before the answer that tells a client to go and read it: a window
                        # - and a check reading that window - that is asked where the code is must find
                        # it there.
                        self._restore_event('requested', sync_code, client_ip, session['code'])
                        send_json_msg(sock, {'status': 'WAITING_FOR_CODE',
                                             'chain_name': matching_chain.get('name', 'Audio Playlist'),
                                             'expires_in': int(session['expires_at'] - session['issued_at'])})
                        if self.on_client_activity_cb:
                            self.on_client_activity_cb(sync_code, client_ip, 'Restore requested')

                elif cmd == 'RESTORE_CONFIRM':
                    if restore_offer is None:
                        send_json_msg(sock, {'status': 'ERROR',
                                             'reason': 'No restore offer is open on this connection'})
                    else:
                        granted = take_restore_offer(sync_code, req.get('code'))
                        restore_offer = None
                        if granted is None:
                            # The wrong code is an answer, not a hint. It closes the offer rather than
                            # leaving it open to be guessed at, and the client keeps its own copy of
                            # everything and its connection. Reported before it is answered, so this
                            # machine's screen and this machine's answer say the same thing at the same
                            # time.
                            self._restore_event('cancelled', sync_code, client_ip, 'wrong code')
                            send_json_msg(sock, {'status': 'ERROR',
                                                 'reason': 'That is not the code on the host screen'})
                        else:
                            # Answered before the rebuild starts rather than after it: the client is
                            # about to spend a while adding up its own library, and it should find out
                            # in this moment - and not after that work - whether the code it typed was
                            # the one on this screen.
                            with self._restoring_lock:
                                self._restoring[sync_code] = client_ip
                            self._restore_event('started', sync_code, client_ip, granted['code'])
                            send_json_msg(sock, {'status': 'CODE_ACCEPTED',
                                                 'chain_name': matching_chain.get('name', 'Audio Playlist')})
                            received, note = self._receive_restore(sock, folder_path, sync_code, client_ip)
                            self._restore_event('finished', sync_code, client_ip, f"{received}: {note}")
                            break


                elif cmd == 'RESTORE_CANCEL':
                    # The client changed its mind, or the person at it gave up reading the code out.
                    # Closed here so this machine's screen stops showing a code that is no longer any
                    # use to anyone.
                    cancel_restore_offer(sync_code, restore_offer)
                    restore_offer = None
                    # Reported before the answer is sent, not after it.
                    self._restore_event('cancelled', sync_code, client_ip, 'client cancelled')
                    send_json_msg(sock, {'status': 'CANCELLED'})
                    break

                elif cmd == 'PUSH_REQUEST':
                    # "I have made tracks on this machine since our last sync, and your copy does not
                    # have them." A Mirror chain reaches this moment because its own next sync is the
                    # thing that would take those tracks out of its own folder, which is why the host
                    # never has to wonder whether the offer is worth taking seriously: it is an offer to
                    # keep something that both machines would rather keep.
                    if push_offer is not None:
                        send_json_msg(sock, {'status': 'ERROR',
                                             'reason': 'This connection already has a push offer open'})
                    elif restore_offer is not None:
                        send_json_msg(sock, {'status': 'ERROR',
                                             'reason': 'This connection is already holding a restore offer'})
                    elif self.is_restoring(sync_code):
                        send_json_msg(sock, {'status': 'ERROR',
                                             'reason': 'This host is already being rebuilt from another PC'})
                    elif self.is_pushing(sync_code):
                        send_json_msg(sock, {'status': 'ERROR',
                                             'reason': 'Another client is already pushing into this chain'})
                    elif push_file_limit(matching_chain) <= 0:
                        # A chain can be set to take none, and saying so here saves everybody the part
                        # where the files are measured, hashed and shipped for nothing.
                        send_json_msg(sock, {'status': 'ERROR',
                                             'reason': 'This chain does not accept pushed files'})
                    elif client_is_push_trusted(matching_chain, client_ip):
                        send_json_msg(sock, {'status': 'PUSH_ALLOWED', 'code_required': False,
                                             'chain_name': matching_chain.get('name', 'Audio Playlist'),
                                             'limit': push_file_limit(matching_chain)})
                        if self.on_client_activity_cb:
                            self.on_client_activity_cb(sync_code, client_ip, 'Pushing (trusted client)')
                    else:
                        session = issue_push_code(sync_code, client_ip)
                        push_offer = session['code']
                        # Reported before the answer, exactly as a restore code is: the code is on this
                        # machine's screen from the moment it is issued, and a client told to go and
                        # read it must find this machine's own window able to say what it is.
                        self._push_event('requested', sync_code, client_ip, session['code'])
                        send_json_msg(sock, {'status': 'WAITING_FOR_PUSH_CODE',
                                             'chain_name': matching_chain.get('name', 'Audio Playlist'),
                                             'limit': push_file_limit(matching_chain),
                                             'expires_in': int(session['expires_at'] - session['issued_at'])})
                        if self.on_client_activity_cb:
                            self.on_client_activity_cb(sync_code, client_ip, 'Push requested')

                elif cmd == 'PUSH_START':
                    # Either answer to the question above: the code has been named, or this address was
                    # let through without one. Everything after this point is this connection reading
                    # files into this folder, and nothing else on it.
                    limit = push_file_limit(matching_chain)
                    if limit <= 0:
                        send_json_msg(sock, {'status': 'ERROR',
                                             'reason': 'This chain does not accept pushed files'})
                    elif push_offer is None and not client_is_push_trusted(matching_chain, client_ip):
                        send_json_msg(sock, {'status': 'ERROR',
                                             'reason': 'No push offer is open on this connection'})
                    elif push_offer is not None:
                        granted = take_push_offer(sync_code, req.get('code'))
                        push_offer = None
                        if granted is None:
                            # The same rule as a restore code: a wrong answer is an answer, it closes
                            # the offer instead of leaving it open to be guessed at, and this machine's
                            # screen stops showing the thing somebody just failed to type - and says so
                            # before it answers, the way a screen does when it is asked what it is
                            # showing.
                            self._push_event('cancelled', sync_code, client_ip, 'wrong code')
                            send_json_msg(sock, {'status': 'ERROR',
                                                  'reason': 'That is not the code on the host screen'})
                        else:
                            self._push_event('started', sync_code, client_ip, granted['code'])
                            send_json_msg(sock, {'status': 'PUSH_ACCEPTED', 'code_required': True,
                                                  'chain_name': matching_chain.get('name', 'Audio Playlist'),
                                                  'limit': limit})
                            _received, _refused, _push_note = self._receive_push(sock, folder_path,
                                                                                 sync_code, client_ip, limit)
                            self._remember_push_counts(sync_code, _received, _refused)
                            self._push_event('finished', sync_code, client_ip, _push_note)
                            # And the connection stays open, which is where this differs from a rebuild
                            # next door.
                            continue
                    else:
                        # A trusted address. Re-checked here rather than taken from the answer a moment
                        # ago, because the person who grants that trust does it on this machine's own
                        # screen and may have granted it - or taken it back - between the two messages.
                        self._push_event('started', sync_code, client_ip, 'trusted client')
                        send_json_msg(sock, {'status': 'PUSH_ACCEPTED', 'code_required': False,
                                             'chain_name': matching_chain.get('name', 'Audio Playlist'),
                                             'limit': limit})
                        _received, _refused, _push_note = self._receive_push(sock, folder_path, sync_code,
                                                                             client_ip, limit)
                        self._remember_push_counts(sync_code, _received, _refused)
                        self._push_event('finished', sync_code, client_ip, _push_note)
                        # Held open for the same reason as the coded push above: the client that pushed
                        # is very often the one about to ask this folder for its index again.
                        continue

                elif cmd == 'PUSH_CANCEL':
                    # The client changed its mind, or nobody read the code out.
                    cancel_push_offer(sync_code, push_offer)
                    push_offer = None
                    self._push_event('cancelled', sync_code, client_ip, 'client cancelled')
                    send_json_msg(sock, {'status': 'CANCELLED'})
                    break

                elif cmd == 'GET_CONFIG':
                    # "Send me your settings." This client has already been through AUTH for one of this
                    # machine's chains, so it is a machine this host has been sharing a folder with all
                    # along; what it is asking for now is the settings file rather than another track.
                    host_config = None
                    read_problem = ''
                    if self.get_config_cb is None:
                        read_problem = 'This host does not offer its settings'
                    else:
                        try:
                            host_config = self.get_config_cb()
                        except Exception as exc:
                            read_problem = f"This host's settings could not be read: {exc}"
                    if host_config is None:
                        send_json_msg(sock, {'status': 'ERROR', 'reason': read_problem})
                    elif not isinstance(host_config, dict):
                        send_json_msg(sock, {'status': 'ERROR',
                                             'reason': 'This host did not answer with a settings object'})
                    elif not host_config:
                        send_json_msg(sock, {'status': 'ERROR',
                                             'reason': 'This host has no settings written yet'})
                    elif len(json.dumps(host_config)) > MAX_CONFIG_PAYLOAD_BYTES:
                        send_json_msg(sock, {'status': 'ERROR',
                                             'reason': 'This host\'s settings are too large to send over a sync chain'})
                    else:
                        send_json_msg(sock, {'status': 'CONFIG', 'config': host_config})
                        if self.on_client_activity_cb:
                            self.on_client_activity_cb(sync_code, client_ip, 'Sent its settings')

                else:
                    send_json_msg(sock, {'status': 'ERROR', 'reason': f'Unknown command: {cmd}'})

        except Exception:
            pass
        finally:
            # This connection is over, so there is nothing left to warm for.
            if prefetch_stop is not None:
                prefetch_stop.set()
            try:
                sock.close()
            except Exception:
                pass

    def _start_prefetch(self, folder_path: Path, profile: str) -> Optional[threading.Event]:
        """Warm this folder's small copies in the background, and hand back the event that stops it."""
        if self.normalization_threads < 2:
            return None
        key = (str(self.phone_copy_root or transcode.phone_copy_root()),
               protocol.normalize_pull_profile(profile))
        with self._prefetch_lock:
            if key in self._prefetches:
                return None
            stop = threading.Event()
            self._prefetches[key] = stop
        sources = [f for f in filter_audio_files(folder_path) if f.suffix.lower() == '.mp3']
        if not sources:
            with self._prefetch_lock:
                self._prefetches.pop(key, None)
            return None
        threading.Thread(
            target=self._prefetch_worker,
            args=(key, list(sources), profile, stop),
            daemon=True,
        ).start()
        return stop

    def _phone_copy(self, target_file: Path, profile: str) -> Tuple[Optional[Path], str]:
        """The small copy of `target_file` to send a phone, and what to say when there is none.
        `(path, "")` when there is a conversion to send - the one made now, or the one the cache
        already holds - and `(None, the reason)` when there is not, in the words the person holding
        the phone has to act on.
        """
        if self.phone_copy_root:
            transcode.set_phone_copy_root(self.phone_copy_root)
        transcode.set_threads(self.normalization_threads)
        return transcode.phone_copy(target_file, profile)

    def _prefetch_worker(self, key: tuple, sources: List[Path], profile: str,
                         stop: threading.Event) -> None:
        """Convert the folder ahead of the phone's pulls, and take this prefetch off the host's list
        when done.
        Runs on a daemon thread, started by `_start_prefetch` at the first small-copy `PULL_FILE`
        for this folder and shape.
        """
        try:
            if self.phone_copy_root:
                transcode.set_phone_copy_root(self.phone_copy_root)
            transcode.set_threads(self.normalization_threads)
            transcode.prefetch_phone_copies(
                sources, profile,
                lanes=min(transcode.PREFETCH_LANES, self.normalization_threads),
                should_stop=stop.is_set,
            )
        except Exception:
            pass
        finally:
            with self._prefetch_lock:
                if self._prefetches.get(key) is stop:
                    self._prefetches.pop(key, None)

    def _restore_shortlist(self, folder_path: Path, offered: List[dict]) -> Tuple[List[str], int]:
        """Which of the client's files this folder still needs, and how many it already holds."""
        needed: List[str] = []
        already = 0
        for entry in offered:
            target = restore_target(folder_path, entry.get('name', ''))
            if target is None:
                continue
            if target.is_file():
                try:
                    same_size = target.stat().st_size == int(entry.get('size') or -1)
                    promised = str(entry.get('sha256') or '')
                    if same_size and promised and compute_file_sha256(target) == promised:
                        already += 1
                        continue
                except Exception:
                    pass
            needed.append(target.name)
        return needed, already

    def _receive_restore(self, sock: socket.socket, folder_path: Path, sync_code: str,
                         client_ip: str) -> Tuple[int, str]:
        """Rebuild this hosted folder from the client's copy, and hand the host back to itself."""
        with self._restoring_lock:
            self._restoring[sync_code] = client_ip
        try:
            index_msg = recv_json_msg(sock, timeout=SYNC_RESTORE_HANDSHAKE_TIMEOUT)
            if not index_msg or index_msg.get('cmd') != 'PUSH_INDEX':
                send_json_msg(sock, {'status': 'ERROR', 'reason': 'The restore index never arrived'})
                return 0, 'the client never sent its index'

            needed, already_there = self._restore_shortlist(folder_path, index_msg.get('files') or [])
            send_json_msg(sock, {'status': 'RESTORING', 'files': needed,
                                 'already_there': already_there})

            # Only what this host asked for. The client named its whole library a moment ago and this
            # folder answered with the part of it it still needs; a file that arrives that was not on
            # that list is the client overwriting something this folder already holds byte for byte,
            # which is not what a restore was asked for.
            awaited = set(needed)
            received = 0
            while self._running:
                req = recv_json_msg(sock, timeout=SYNC_RESTORE_HANDSHAKE_TIMEOUT)
                if not req:
                    break
                cmd = req.get('cmd')
                if cmd == 'PUSH_FILE':
                    target = restore_target(folder_path, req.get('filename', ''))
                    filesize = int(req.get('filesize') or 0)
                    promised_sha = str(req.get('sha256') or '')
                    if target is None:
                        send_json_msg(sock, {'status': 'ERROR',
                                             'reason': 'Not a name this folder can hold'})
                        continue
                    if target.name not in awaited:
                        send_json_msg(sock, {'status': 'ERROR',
                                             'reason': 'This host did not ask for that file'})
                        continue
                    if filesize <= 0:
                        send_json_msg(sock, {'status': 'ERROR', 'reason': 'No size given for that file'})
                        continue
                    if len(promised_sha) != 64:
                        send_json_msg(sock, {'status': 'ERROR',
                                             'reason': 'No checksum to check that file against'})
                        continue
                    send_json_msg(sock, {'status': 'RECEIVING', 'filename': target.name})
                    if not recv_file_from_socket(sock, target, filesize, promised_sha):
                        send_json_msg(sock, {'status': 'ERROR',
                                             'reason': 'That file did not arrive whole'})
                        continue
                    try:
                        # The date the track was made, not the date it landed here. A restored copy that
                        # looks newer than every other copy is the thing that makes a chain decide it
                        # has to be re-fetched, and a rebuild of a whole library is not a reason for
                        # one.
                        mtime = float(req.get('mtime') or 0.0)
                        if mtime > 0:
                            os.utime(target, (time.time(), mtime))
                    except Exception:
                        pass
                    awaited.discard(target.name)
                    received += 1
                    send_json_msg(sock, {'status': 'OK', 'filename': target.name})
                    if self.on_client_activity_cb:
                        self.on_client_activity_cb(sync_code, client_ip, f'Restoring {target.name}')
                elif cmd == 'PUSH_DONE':
                    send_json_msg(sock, {'status': 'SYNCED', 'received': received,
                                         'missing': sorted(awaited)})
                    if awaited:
                        return received, f"{received} rebuilt, {len(awaited)} the host asked for never arrived"
                    return received, f"{received} file(s) rebuilt, {already_there} already there"
                else:
                    send_json_msg(sock, {'status': 'ERROR', 'reason': f'Unknown command: {cmd}'})
                    return received, f'the client sent {cmd} in the middle of a restore'
            return received, 'the client stopped in the middle of a restore'

        finally:
            with self._restoring_lock:
                self._restoring.pop(sync_code, None)

    def _push_shortlist(self, folder_path: Path, offered: List[dict],
                        limit: int) -> Tuple[List[str], int, int]:
        """What this folder will take from what a client offered, and what it will not.
        Narrower than the restore shortlist next door, on purpose.
        """
        usable: List[Tuple[float, str]] = []
        already_there = 0
        refused = 0
        for entry in offered:
            target = restore_target(folder_path, entry.get('name', ''))
            if target is None:
                refused += 1
                continue
            if target.is_file():
                try:
                    same_size = target.stat().st_size == int(entry.get('size') or -1)
                    promised = str(entry.get('sha256') or '')
                    if same_size and promised and compute_file_sha256(target) == promised:
                        already_there += 1
                        continue
                except Exception:
                    pass
                # Here under that name, and not the same file: this host's copy stays.
                refused += 1
                continue
            try:
                stamp = float(entry.get('mtime') or 0.0)
            except (TypeError, ValueError):
                stamp = 0.0
            usable.append((stamp, target.name))
        usable.sort(key=lambda pair: (-pair[0], pair[1]))
        needed = [name for _stamp, name in usable[:max(0, limit)]]
        refused += len(usable) - len(needed)
        return needed, refused, already_there

    def _receive_push(self, sock: socket.socket, folder_path: Path, sync_code: str,
                      client_ip: str, limit: int) -> Tuple[int, int, str]:
        """Take the files a client is offering this folder, and hand the host back to itself.
        The reading half of a push, and the only place a hosted folder is written to besides a
        rebuild.
        """
        with self._pushing_lock:
            self._pushing[sync_code] = client_ip
        try:
            index_msg = recv_json_msg(sock, timeout=SYNC_RESTORE_HANDSHAKE_TIMEOUT)
            if not index_msg or index_msg.get('cmd') != 'PUSH_INDEX':
                send_json_msg(sock, {'status': 'ERROR', 'reason': 'The push index never arrived'})
                return 0, 0, 'the client never sent its list of files'

            needed, refused, already_there = self._push_shortlist(folder_path,
                                                                  index_msg.get('files') or [], limit)
            send_json_msg(sock, {'status': 'PUSHING', 'files': needed, 'refused': refused,
                                 'already_there': already_there, 'limit': limit})

            awaited = set(needed)
            received = 0
            while self._running:
                req = recv_json_msg(sock, timeout=SYNC_RESTORE_HANDSHAKE_TIMEOUT)
                if not req:
                    break
                cmd = req.get('cmd')
                if cmd == 'PUSH_FILE':
                    target = restore_target(folder_path, req.get('filename', ''))
                    filesize = int(req.get('filesize') or 0)
                    promised_sha = str(req.get('sha256') or '')
                    if target is None:
                        send_json_msg(sock, {'status': 'ERROR',
                                             'reason': 'Not a name this folder can hold'})
                        continue
                    if target.name not in awaited:
                        send_json_msg(sock, {'status': 'ERROR',
                                             'reason': 'This host did not agree to take that file'})
                        continue
                    if filesize <= 0:
                        send_json_msg(sock, {'status': 'ERROR', 'reason': 'No size given for that file'})
                        continue
                    if len(promised_sha) != 64:
                        send_json_msg(sock, {'status': 'ERROR',
                                             'reason': 'No checksum to check that file against'})
                        continue
                    send_json_msg(sock, {'status': 'RECEIVING', 'filename': target.name})
                    if not recv_file_from_socket(sock, target, filesize, promised_sha):
                        send_json_msg(sock, {'status': 'ERROR', 'reason': 'That file did not arrive whole'})
                        continue

                    try:
                        # The date the track was made and not the date it landed here, for the same
                        # reason a restore keeps it: a pushed copy that looks newer than every other
                        # copy is the thing that makes a chain decide it has to be re-fetched, and a
                        # handful of files arriving is not a reason for that.
                        mtime = float(req.get('mtime') or 0.0)
                        if mtime > 0:
                            os.utime(target, (time.time(), mtime))
                    except Exception:
                        pass
                    awaited.discard(target.name)
                    received += 1
                    send_json_msg(sock, {'status': 'OK', 'filename': target.name})
                    if self.on_client_activity_cb:
                        self.on_client_activity_cb(sync_code, client_ip, f'Pushed {target.name}')
                elif cmd == 'PUSH_DONE':
                    send_json_msg(sock, {'status': 'SYNCED', 'received': received, 'refused': refused,
                                         'already_there': already_there, 'missing': sorted(awaited)})
                    if awaited:
                        return received, refused, (f"{received} written, {len(awaited)} this host asked "
                                                   "for never arrived")
                    return received, refused, (f"{received} file(s) written, {already_there} already "
                                               f"there, {refused} refused")
                else:
                    send_json_msg(sock, {'status': 'ERROR', 'reason': f'Unknown command: {cmd}'})
                    return received, refused, f'the client sent {cmd} in the middle of a push'
            return received, refused, 'the client stopped in the middle of a push'

        finally:
            with self._pushing_lock:
                self._pushing.pop(sync_code, None)
