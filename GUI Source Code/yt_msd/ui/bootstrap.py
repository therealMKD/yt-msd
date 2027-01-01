# Open Source Software under the Apache License, Version 2.0
# Part of the yt-msd GUI package (yt_msd.ui.bootstrap).
#
# A mixin, not a standalone module: MainApp inherits from this class, so what is written here
# are ordinary methods and `self` is the MainApp instance. They were lifted out of the class
# body in wave 6 with their text unchanged - only the imports needed to reach the rest of the
# program were added, and the inside of a multi-line string kept the indentation it was written
# with, because changing it would change what the program shows rather than where it is kept.

import os
import sys
import threading
from collections import OrderedDict
from pathlib import Path
# ThreadPoolExecutor is named from the module that defines it, not from concurrent.futures, for the
# reason written out at that import in the entry point: 3.15 hands it over with a "lazy from", and
# the deferred binding is not callable.
from concurrent.futures.thread import ThreadPoolExecutor
from PySide6.QtWidgets import QApplication
from PySide6.QtCore import QTimer
from yt_msd.audio.tuning import TUNING
from yt_msd.constants import ART_SOURCE_AUTO, STOP_AFTER_OFF
from yt_msd.paths import program_folder
from yt_msd.sync.config import SyncConfigManager
from yt_msd.sync.discovery import UDPBeaconBroadcaster
from yt_msd.sync.host import HostFolderWatcher, SyncHostServer
from yt_msd.sync import transcode
from yt_msd.sync.lan import HOST_UP_SYNC_REQUEST_DELAY_MS, get_current_wifi_ssid
from yt_msd.ui.render import LOCAL_RENDER_ROW_HEIGHT_GUESS
from yt_msd.ui.widgets import THUMB_HOVER_RECHECK_MS, THUMBNAIL_FETCH_WORKERS

# How often the window checks its phone-copy cache for copies nobody has asked for lately. Well inside
# transcode.PHONE_COPY_IDLE_SECONDS, the idle window itself: a copy is gone within ten minutes of
# crossing thirty, and each check is a folder of deletes rather than a disk scan worth scheduling.
PHONE_COPY_SWEEP_INTERVAL_MS = 5 * 60 * 1000


class BootstrapMixin:
    def __init__(self):
        super().__init__()
        self.setWindowTitle("yt-msd | YouTube Media Downloader")
        # Started by the MusicBee plugin (it passes --from-musicbee, see
        # MusicBee Plugin/Plugin.cs): open compact, and come back at whatever size
        # and position it was last closed at. Started normally, nothing changes.
        self.launched_by_host = "--from-musicbee" in sys.argv
        if self.launched_by_host:
            self.resize(1100, 700)
        else:
            self.resize(1804, 935)
        
        # State Arrays
        self.search_results = []
        self.queue_items = []
        self.local_folders = []
        self.recent_folders = []
        self.recent_playlists = []
        # Local file editor state: File Explorer style multi-selection.
        self.local_selected_paths = set()
        self.local_rows = []
        self.local_row_by_path = {}
        self.local_btns = []
        # Every folder switch gets its own id. Rows produced by a scan of a folder that
        # has already been replaced are dropped by it instead of landing on the folder
        # that is on screen now.
        self._local_render_id = 0
        # The listing of the folder currently filling the pane, less the rows that have
        # already been drawn, plus what the last chunk cost the GUI thread. A fill that is
        # still running is abandoned by the next folder switch.
        self._local_render_pending = None
        self._local_render_pending_id = 0
        self._local_render_pending_path = None
        self._local_render_step = 0
        self._local_render_chunk_end = None
        self._local_render_chunk_cost = 0.0
        self._local_render_chunk_rows = 0
        self._local_render_row_cost = 0.0
        self._local_render_row_height = LOCAL_RENDER_ROW_HEIGHT_GUESS
        # How many rows the folder on screen is going to have, and the height already handed to
        # the pane for them. See _reserve_local_extent.
        self._local_render_total_rows = 0
        self._local_render_extent_height = 0
        # Chunk N+1 is queued on a zero timer, which Qt runs after it has already laid out
        # and polished chunk N - the reason a folder fills in instead of arriving at once.
        self._local_render_timer = QTimer()
        self._local_render_timer.setSingleShot(True)
        self._local_render_timer.timeout.connect(self._fill_local_chunk)
        self.local_selection_anchor = None
        self.current_local_file_path = ""
        self.splitter_sizes = [300, 800, 300]
        # Qt's own serialisation of the window frame, kept only for windows that
        # were opened from MusicBee. See _apply_host_window_geometry.
        self.host_window_geometry = ""
        # The thumbnails already fetched, kept at the size a row paints them: the box is a fixed
        # 86x46 and the arriving picture is 320x180, so the arriving size is fifteen times the
        # bytes of the only thing the picture is ever used for. Insertion order is the age order,
        # so the cap drops what nothing is looking at, and what is totalled is RGBA bytes - the
        # cost, not the weight of the JPEG it came from. See THUMBNAIL_CACHE_MAX_BYTES.
        self.thumbnail_cache = OrderedDict()
        self.thumbnail_cache_size = 0
        # The pictures are put in by the fetch threads and taken out by the GUI thread's trim, and
        # walking an OrderedDict while another thread is adding to it raises - in a fetch thread,
        # where nobody reads the future, that is a thumbnail that never arrives. Every read, write
        # and trim of the cache takes this lock. See MainApp._thumbnail_cache_lock.
        self._thumbnail_lock = threading.Lock()
        # Fetching a thumbnail is a download, and a scroll asks for a burst of them at once. A
        # handful of workers answers that burst; one thread per row was 100 threads for a
        # playlist a user can scroll through in a second. Tasks from a list that has been replaced
        # are dropped by the generation number below, so a new search is never queued behind the
        # pictures of the one it replaced.
        self._thumb_fetch_pool = ThreadPoolExecutor(max_workers=THUMBNAIL_FETCH_WORKERS,
                                                    thread_name_prefix="thumbs")
        self._thumb_generation = 0
        
        # Config Map
        self.format_var = "mp3"
        self.bitrate_var = "192"
        self.download_path = ""
        self.local_current_path = ""
        self.appearance_mode = "Dark" 
        self.accent_color_name = "Blue"
        self.volume_val = 100
        self.use_custom_args = False
        self.custom_args = ""
        self.minimize_to_tray = False
        # The startup tags a "relaunch with tags" hands to the next copy of this program, exactly
        # as they were typed in Settings. Empty means no relaunch is set up, which is also what a
        # copy started from a terminal with its own flags looks like: nothing here rewrites the
        # command line a person typed - it is only what the button on the Settings window uses.
        self.relaunch_tags = ""
        self.save_place = False
        self.last_session = {}
        self.last_search = ""
        self.run_renamer = False
        self.renamer_path = ""
        self.run_custom_script = False
        self.custom_script_path = ""
        self._last_downloaded_files = []
        self.normalization_mode = "ask"  # "on" | "off" | "ask"
        self.auto_rename = False
        # Read before the first batch is built, so it has to exist here the way the two
        # settings beside it do: the download path asks for it with getattr(..., False).
        self.channel_prefix_rename = True
        # Default on, the same side as the box directly above it: a file that carries no picture is a
        # gap a person can see, and `--fetch-art=off` (or the box) is how it is turned off for someone
        # who puts covers there himself. It is on the list here because the renamer reads it as a flag
        # and a setting the constructor never made is a setting load_config() writes back as a default.
        self.fetch_album_art = True
        # Which of the two storefronts above the pass is allowed to knock on, and the same shape as the
        # box it belongs to: `auto` is Apple then Deezer, which is everything this program has ever done,
        # and the two single-storefront values are for the collection whose covers are known to live in
        # one storefront's catalogue. It reaches the renamer as `--art-source` rather than through this
        # file for the same reason the box above does - the renamer is a second copy, in its own process.
        self.album_art_source = ART_SOURCE_AUTO
        # The album-name box, and on for the same pair of reasons as the box above it: a setting the
        # constructor never made is a setting load_config() writes back out as a default, and the default
        # here is what this program has done with a cover since the day it started fetching them - put the
        # record's name in the file that has no name of its own. It reaches the renamer as `--art-names`.
        self.album_art_names = True
        self.silence_pad_dur = 2.0
        self.silence_trim = True
        self.use_custom_norm_cmd = False
        self.custom_norm_cmd = ""
        self.download_threads = 3
        self.normalization_threads = max(1, os.cpu_count() // 2)
        self.local_rescan_interval = 60  # minutes (default 1 hour)
        self.disable_update_checks = False  # True once the user opts out of update notifications
        # The version this copy has already told the user it is on. Written the moment that box is
        # shown, and read back on the next start, which is how "the first start after an upgrade" is
        # decided from inside this machine's own settings file rather than from a guess about what
        # was just installed. It lives in gui_config.json because that file is the one thing every
        # way of updating yt-msd leaves where it is.
        self.last_seen_version = ""  # "" until a version has been reported once
        self._update_check_running = False  # guards against overlapping network update checks
        self._downloaded_update_tag = None  # tag already downloaded this session (avoid re-prompting)
        self.ytdlp_version = ""  # version the system yt-dlp reported, "" until it is known
        self.disable_ytdlp_updates = False  # True once the user opts out of yt-dlp update prompts
        self.ytdlp_last_update_check = 0.0  # epoch seconds of the last yt-dlp version check
        self._ytdlp_update_check_running = False  # guards against overlapping yt-dlp checks
        self.local_rescan_timer = QTimer(self)
        self.local_rescan_timer.timeout.connect(self._auto_rescan_local_folder)
        
        # Player Flags
        self.is_playing = False
        self.is_downloading = False
        self.cancel_download = False
        self.current_video_id = None
        self.current_playing_title = ""
        self.playback_index = -1
        # The row currently carrying the playing/paused colour: (pane, key, state), or None.
        # Compared against on every player tick so the colour moves only when it has to.
        self._playback_box = None
        # Which thumbnail row is holding its play button, and the timer that keeps asking the
        # pointer whether that row is still the one it is on. The timer only runs while a row is
        # holding the button, so nothing is polled while nobody is pointing at the list - see
        # THUMB_HOVER_RECHECK_MS and _recheck_thumb_hover.
        self._hover_tile = None
        self._thumb_hover_timer = QTimer(self)
        self._thumb_hover_timer.setInterval(THUMB_HOVER_RECHECK_MS)
        self._thumb_hover_timer.timeout.connect(self._recheck_thumb_hover)
        self.is_shuffled = False
        self.shuffle_history = []
        self.shuffle_order = []
        # "Stop after current": off / once / always, cycled by the player-bar button
        # and the tray entry (see the prefetch and stop-after block near play_result).
        # "always" is kept in gui_config.json and read back by load_config() so the next
        # window opens still stopping after every track; "once" is never restored, because
        # the track it was armed for does not exist in a new session.
        self.stop_after_current = STOP_AFTER_OFF
        # Which track an automatic "once" belongs to. A new search arms one for the
        # stream that is playing (see _arm_stop_after_for_new_search), and this id is
        # what lets that arming be forgotten again when a different track starts.
        # None means the armed state, if there is one, is the user's own.
        self._search_stop_after_track = None
        # Streams resolved seconds ahead of time: video id -> (url, user agent, epoch).
        # Written only by the prefetch thread, read once by the play path; the lock is
        # what keeps those two from tripping over the same dictionary.
        self._prefetched_streams = {}
        self._prefetch_lock = threading.Lock()
        self._prefetch_busy = set()     # video ids currently being resolved
        self._prefetch_decision = None  # (video id, next index, next video) decided ahead
        self._prefetch_trigger_key = None  # the track the decision was made for
        # The stream the player is actually loaded with: (video id, url, user agent, how old
        # that URL already was when it was resolved). This is what a dead stream is re-resolved
        # from, and it is None while a local file is playing or nothing has been played - a
        # file on disk is not a link with an expiry, so every question in the stream-liveness
        # block (see the block before "Stop after current") starts by asking whether this is set.
        # The rest is the watchdog for it: the last position libVLC reported and the moment it
        # last moved, whether the stream has been noticed dead, whether it is being re-resolved
        # right now, how many times this track has already reloaded itself, whether anybody has
        # ever heard this media advancing, and a position the user asked for that has to wait
        # until the fresh media answers.
        self._loaded_stream = None
        self._loaded_stream_at = None
        self._stream_seen_ms = -1
        self._stream_moved_at = None
        # Whether the media on the player is one the listener stopped and has not yet been heard
        # advancing again. While it is true the stall clock does not run, and the track gets
        # STREAM_RESUME_GRACE once it is playing again instead of the ordinary STREAM_STALL_SECONDS
        # verdict. See _watch_stream_liveness.
        self._stream_resuming = False
        self._stream_dead = False
        # Only a stream that has been heard advancing can count as having gone idle, which is the
        # only case where the age of its URL is on its own a reason to re-resolve it. A track the
        # session restore preloads at start up starts here as False and stays that way until
        # somebody plays it. See _stream_needs_renew.
        self._stream_listened = False
        self._stream_refetching = False
        self._stream_refetch_attempts = 0
        # How many automatic changeovers in a row have landed on a row with no stream. Each one
        # steps past that row and says so; the allowance is whole again as soon as a track
        # starts. See _on_stream_fetch_failed.
        self._stream_skip_streak = 0
        self._stream_renew_started_at = None
        # The position the media a self-healing reload brought in first reported, or -1 before it
        # has reported one, or None when no reload is waiting to be judged. Half a minute of a
        # track carried past that point is what repays a self-healing try; see
        # _note_stream_renewed_ok and STREAM_RENEW_OK_MS.
        self._stream_renew_probe_ms = None
        self._pending_stream_seek_frac = None
        self._pending_stream_seek_ms = None
        self._pending_stream_pause = False
        self._pending_stream_seek_at = None
        # A track that ran to its end and was left on the player rather than advanced. libVLC is
        # done with that media: it answers neither a scrub nor a resume any more, which is why
        # dragging the bar back after a track finished did nothing at all. While this is set the
        # play button is a replay button and a scrub is a replay to the place the bar was put,
        # both through _replay_finished_track. Armed by _hold_finished_track, and cleared by
        # _note_loaded_stream - that is, by any new media reaching the player.
        self._finished_track = False
        # The "stop after current" state the hold happened under, remembered so that replaying
        # the track a "once" was spent on re-arms it: hearing that track again should not end
        # with the player moving on to a track nobody picked. See _replay_finished_track.
        self._finished_track_armed_under = STOP_AFTER_OFF
        # True between a replay asking for fresh media and that media arriving. It is what tells a
        # failed re-fetch apart from a failed self-heal: only the first has been promised the track
        # from its top, so only the first puts the replay button back. See _on_stream_refreshed.
        self._replay_in_flight = False
        self.is_muted = False
        self.active_downloads = {}
        self.active_downloads_lock = threading.Lock()
        # yt-dlp subprocess handles so cancel_batch_download can kill them
        # immediately instead of waiting for a readline() to return a line.
        self._active_ytdlp_procs = []
        self._active_ytdlp_procs_lock = threading.Lock()
        self.sync_manager_dialog = None
        self.last_wifi_ssid = get_current_wifi_ssid()
        # Persistent sync thread registry - lives at MainApp level so it survives dialog close/reopen
        self.sync_threads = {}  # chain_id -> QThread
        self.sync_progress_state = {}  # chain_id -> {'status': str, 'progress': str}
        # Questions a sync worker has asked the user, waiting for the GUI thread to answer them.
        # request_id -> {'event': threading.Event, 'answer': bool}. See ask_sync_confirm.
        self.sync_confirm_waiters: dict = {}
        self._sync_confirm_lock = threading.Lock()
        self._sync_confirm_counter = 0
        # Restore codes this host has put on its own screen, per chain: sync_code -> the window showing
        # it. A client asking this PC to rebuild itself gets one window and one code, and the window is
        # the thing that cancels it. See _on_host_restore_event.
        self._host_restore_dialogs: dict = {}
        # The same for a push: sync_code -> the window showing that code. Kept apart from the rebuild
        # windows above because a host can be asked to rebuild itself and asked to take new files at the
        # same moment, and each window cancels only the offer it is showing. See _on_host_push_event.
        self._host_push_dialogs: dict = {}
        # Runtime-only registry of currently connected removable drives (not persisted)
        self.active_removable_drives: dict = {}  # folder_path_str -> rc dict
        # Cached answers about the filesystem. Only the background probe thread
        # ever touches a drive; the GUI reads these instead, so a slow USB stick
        # or MP3 player can never stall the interface.
        self.known_connected_drives: set = set()  # drive roots seen by the last probe
        self.mount_state: dict = {}  # folder_path_str -> bool (mounted?)
        self.chain_track_counts: dict = {}  # chain_id -> audio file count
        self._drive_probe_lock = threading.Lock()
        self._drive_probe_busy = False
        self._drive_probe_pending = False
        # Only one import or export at a time: both do heavy filesystem work.
        self._export_import_busy = False
        # And one settings import at a time. Both whole-config imports - the one that asks a chain's host
        # and the one that reads a gui_config.json - write over this machine's settings file, so they
        # take turns with each other and with the export.
        self._config_import_busy = False
        # Guards the cached drive/chain state above: the probe thread reads it,
        # the GUI thread writes it.
        self._runtime_state_lock = threading.RLock()
        
        # gui_config.json lives beside the program. Until wave 6 this constructor was written in
        # the entry point, where __file__ was the program's own file; written here it names a
        # module inside the package, so the folder comes from program_folder() instead - the answer
        # yt_msd.paths already gives the crash log and the window icon, and the mistake
        # probe_windows' G9 check exists to refuse.
        self.config_dir = program_folder()
            
        self.config_path = os.path.join(self.config_dir, "gui_config.json")
        self.load_config()

        # Apply the normalization settings from the loaded config immediately
        TUNING.from_settings(self.silence_trim, self.silence_pad_dur,
                             self.use_custom_norm_cmd, self.custom_norm_cmd)

        # Placeholder so UI code can check readiness before VLC is initialized
        self.vlc_instance = None
        self.vlc_player = None
        self._vlc_ready = False
        # How many 200 ms retries one pick has waited for the thread below. Only used to thin what
        # the window says while it waits - see _note_waiting_for_player.
        self._vlc_ready_waits = 0

        self.setup_ui()
        self.apply_theme()

        self.status_signal.connect(self._on_status_update)
        self.search_results_signal.connect(self._on_search_results)
        self.search_failed_signal.connect(self._on_search_failed)
        self.playback_started_signal.connect(self._on_playback_started)
        self.stream_refreshed_signal.connect(self._on_stream_refreshed)
        self.stream_fetch_failed_signal.connect(self._on_stream_fetch_failed)
        self.sync_confirm_signal.connect(self._on_sync_confirm)
        self.sync_decision_signal.connect(self._on_sync_decision)
        self.restore_code_signal.connect(self._on_restore_code)
        self.push_confirm_signal.connect(self._on_push_confirm)
        self.push_code_signal.connect(self._on_push_code)
        self.host_restore_signal.connect(self._on_host_restore_event)
        self.chain_visibility_signal.connect(self._on_chain_visibility_notice)
        self.queue_update_signal.connect(self._refresh_queue_display)
        self.queue_status_changed_signal.connect(self._on_queue_status_changed)
        self.thumbnails_loaded_signal.connect(self._on_thumbnail_loaded)
        self.dl_progress_signal.connect(lambda txt: self.dl_progress_label.setText(txt))
        self.host_activity_signal.connect(self._on_host_activity)
        self._probe_results_signal.connect(self._apply_probe_results)
        self.local_list_refresh_signal.connect(self._refresh_local_list_async)
        self._local_listing_signal.connect(self._on_local_listing)
        self.update_available_signal.connect(self._show_update_dialog)
        self.update_downloaded_signal.connect(self._prompt_swap_dialog)
        self.missing_deps_signal.connect(self._show_missing_dependencies)
        self.import_finished_signal.connect(self._apply_import_results)
        self.import_failed_signal.connect(self._on_import_failed)
        # A settings file that read all right, brought back from the thread that read it and put in front
        # of the user before it is allowed to replace anything.
        self.config_file_ready_signal.connect(self._on_config_file_read)
        self.ytdlp_missing_signal.connect(self._show_ytdlp_missing_dialog)
        self.ytdlp_update_signal.connect(self._show_ytdlp_update_dialog)
        self.ytdlp_version_signal.connect(self._apply_ytdlp_version)

        self.player_timer = QTimer(self)
        self.player_timer.timeout.connect(self.update_player_ui)
        self.player_timer.start(16)

        self.setup_tray()
        self._update_local_rescan_timer()

        # Wi-Fi network change monitor timer (checks every 15s)
        self.wifi_monitor_timer = QTimer(self)
        self.wifi_monitor_timer.timeout.connect(self._check_wifi_network_change)
        self.wifi_monitor_timer.start(15000)

        # Removable drive auto-detect timer (checks every 3s for plugged drives with TAG.yaml).
        # The very first probe is deferred: enumerating drives at startup would
        # stat every root on the UI thread, including a slow player that happens
        # to be plugged in.
        self.drive_monitor_timer = QTimer(self)
        self.drive_monitor_timer.timeout.connect(self._check_removable_drives_change)
        self.drive_monitor_timer.start(3000)
        QTimer.singleShot(600, self._check_removable_drives_change)

        # Startup dependency validation runs inside the VLC init thread below,
        # so it never blocks the UI thread while the window is appearing.

        # Update check on startup (runs again with every local-folder rescan)
        QTimer.singleShot(1500, self._check_for_updates)

        # The box that says this copy has just become a new version, when it has. It runs later than
        # the update check above on purpose: an update check that finds a newer release is a box
        # about a version this machine has not got yet, and a box about the version it is now running
        # is worth having after that one has been answered. It is shown rather than run modally so a
        # window nobody is looking at cannot hold up the sync pass below.
        QTimer.singleShot(2600, self._show_version_notes)

        # Initialize VLC in a background thread (plugin scanning can take seconds)
        threading.Thread(target=self._init_vlc_background, daemon=True).start()

        # yt-dlp lives outside the executable: find it, and install it with winget
        # on the first run. This stays in a background thread so the window still
        # appears exactly as fast as before.
        threading.Thread(target=self._ensure_yt_dlp_background, daemon=True).start()

        # Defer local folder load until after the window is shown
        if self.local_current_path:
            QTimer.singleShot(0, lambda: self.load_local_folder(self.local_current_path))

        if getattr(self, 'save_place', False) and hasattr(self, 'session_data'):
            sd = self.session_data
            if sd.get('current_video_id') == "local" and sd.get('local_current_path'):
                idx = sd.get('local_playback_index', -1)
                # The folder opened above has only just started streaming its rows, so
                # the track to resume on is remembered here and looked up by
                # _finish_local_render, which runs when that list is actually complete.
                # The folder it belongs to is remembered with it, because a folder that
                # cannot be opened - or one the user switches away from before the rows
                # land - must not have a track of another folder resumed in it.
                self._pending_local_restore_index = idx
                self._pending_local_restore_path = sd.get('local_current_path')

        # --- Local Network Sync Chains Subsystem ---
        self.sync_config_manager = SyncConfigManager(self.config_dir)
        self.sync_host_server = SyncHostServer(
            lambda: self.sync_config_manager.hosted_chains,
            on_client_activity_cb=self.host_activity_signal.emit,
            # A restore is the one thing a hosted chain does that this window has to take part in: the
            # code is made on the server's thread and shown on this one, and the folder watcher has to
            # be told to hold its tongue while the folder is being written into.
            on_restore_event_cb=self.host_restore_signal.emit,
            # A client asking this machine for its settings is answered with the file, read the way the
            # export reads it: under the lock the other two writers of that file hold, on the thread
            # that was asked. Which of the settings in it belong on the machine that asked is decided
            # there, and not here.
            get_config_cb=self._config_payload_for_host
        )
        # The small copies this host makes for phones are kept under this window's own folder, named here
        # the way the hosted chains and the settings file are named: `SyncHostServer` is the protocol end of
        # a chain and knows nothing about where a program keeps its things, and a conversion cache that
        # lived under the system temp folder would be a cache a person cannot find, size, or clear.
        self.sync_host_server.phone_copy_root = os.path.join(str(self.config_dir), "phone-copies")
        self.sync_host_server.normalization_threads = self.normalization_threads
        self.udp_beacon = UDPBeaconBroadcaster(
            lambda: self.sync_config_manager.hosted_chains,
            lambda: self.sync_host_server.active_port,
            on_chain_updated_cb=self._on_lan_chain_updated,
            # A machine down the LAN that hosts chains this PC follows, saying it is ready for them
            # to be fetched. Read here because this is the one socket in a sync chain that is always
            # open on a client, and a client has to be reachable to be told anything.
            on_sync_request_cb=self._on_lan_sync_request
        )
        self.host_watcher = HostFolderWatcher(self._on_hosted_folder_changed)

        # Client Auto-Sync Periodic Timer
        self.sync_timer = QTimer(self)
        self.sync_timer.timeout.connect(self._auto_sync_client_chains)

        # Phone-Copy Cache Sweep Timer: the small copies this machine's host makes for phones are
        # derived audio, and a chain that has finished with this machine stops touching the copies it
        # pulled. This is the timer that notices.
        self.phone_copy_sweep_timer = QTimer(self)
        self.phone_copy_sweep_timer.setInterval(PHONE_COPY_SWEEP_INTERVAL_MS)
        self.phone_copy_sweep_timer.timeout.connect(self._sweep_phone_copies_now)

        # Start host server, UDP beacon, folder watchers, and client check on a background thread
        def _deferred_sync_startup():
            def _bg_init():
                try:
                    # Before the server takes a single connection: the cache a phone is served out of
                    # belongs to the session serving it.
                    self._reset_phone_copy_cache_for_start()
                    self.sync_host_server.start()
                    self.udp_beacon.start()
                    self.refresh_sync_watchers()
                except Exception:
                    pass
            threading.Thread(target=_bg_init, daemon=True).start()
            self._update_sync_timer()
            self.phone_copy_sweep_timer.start()
            # A chain saved by 3.0-3.4 has no visibility setting, and this is where that is noticed:
            # late enough that the main window is up to hold the box, and before a client on the
            # network has had the chance to find such a chain and surprise the user with it instead.
            QTimer.singleShot(1800, self._notify_legacy_visible_chains)
            QTimer.singleShot(2500, self._auto_sync_client_chains)
            # And this machine's turn, from the other end of the same problem. A client of a chain
            # hosted here started its own check 2.5 seconds ago, which is long before a host that
            # booted at the same moment had a port open to answer it; that check has already come
            # back saying the host is offline. So once this machine has been a host for a while, it
            # tells every client of its chains to run their normal fetch, rather than leaving each
            # client to find out when its own interval comes round.
            QTimer.singleShot(HOST_UP_SYNC_REQUEST_DELAY_MS, self._announce_hosted_chains_for_sync)

        QTimer.singleShot(150, _deferred_sync_startup)

        if self.launched_by_host:
            self._apply_host_window_geometry()

        QApplication.instance().installEventFilter(self)

    # ── PHONE-COPY CACHE LIFETIME ─────────────────────────────────────────────
    #
    # A phone pull asks this machine's host to make a small copy of a recording, and the copy lands in
    # `yt-msd-gui/phone-copies` so the next pull of the same recording is a file read rather than a
    # ffmpeg run. That folder is derived audio - a copy of a file that is in a hosted folder, and
    # making it again costs a conversion and not a loss - so the window owns when it is thrown away,
    # and it owns all three of the ways:
    #
    #   on the way in  - `_reset_phone_copy_cache_for_start`, before the host takes a connection, so a
    #                    phone is never served the bytes a previous session made
    #   on the way out - `_clear_phone_copies_for_exit`, from `shutdown_for_exit` in the entry point,
    #                    so the folder a person has watched reach a gigabyte is gone when the program
    #                    closes and not a folder they have to open File Explorer at
    #   while open     - `_sweep_phone_copies_now`, every PHONE_COPY_SWEEP_INTERVAL_MS, for the copies
    #                    no phone has asked for in transcode.PHONE_COPY_IDLE_SECONDS
    #
    # A fourth rule runs beside the first and the third: the small copies made by a conversion recipe
    # this yt-msd no longer runs are dropped (`transcode.drop_phone_copies_from_other_recipes`),
    # because a cache hit is chosen by name and an old recipe's bytes are not the bytes this host tells
    # a phone it now makes. The clear would take them anyway; the drop is what makes an upgrade that
    # left the folder behind - or a cache pointed at a folder an older yt-msd filled - unable to hand
    # a phone a copy it will never ask for again.
    #
    # The rule is here and not in `sync/transcode.py` because this is the program that knows when a
    # session begins and ends. The cache's own module keeps the entries, the lock over them, the
    # touches that say an entry is in use, and the two folder sweeps.

    def _phone_copy_cache_root(self) -> Path:
        """Point the cache module at this window's host's own folder, and say what that is.

        `SyncHostServer` is the protocol end, so it is where the folder is named, and `transcode` is
        the code that writes into it; a clear run without this call would clear the module's own
        system-temp default and leave the app's folder where it is. `host.py` applies the same folder
        on every pull it serves - this is that call, made once, at the points where the window needs
        the answer.
        """
        root = getattr(self.sync_host_server, "phone_copy_root", None)
        if root:
            return transcode.set_phone_copy_root(root)
        return transcode.phone_copy_root()

    def _reset_phone_copy_cache_for_start(self) -> int:
        """Throw away every small copy the last session left, on the way into this one.

        Runs on the startup thread the sync services start on, which is the only place it can run: it
        is a folder of deletes, the window is already on screen at 150 ms, and a phone can find this
        machine's beacon a second later. Returns how many went; nothing shows it, because a start that
        throws away last week's conversions is a start that says nothing about them.
        """
        try:
            self._phone_copy_cache_root()
            # Dropped first: a folder this yt-msd did not fill is a folder whose entries mean the
            # recipe of the yt-msd that did fill it, and the clear below is the one thing that cannot
            # be relied on to notice - a locked file, a drive that has gone to sleep.
            gone = transcode.drop_phone_copies_from_other_recipes()
            return gone + transcode.clear_phone_copies()
        except Exception:
            return 0

    def _clear_phone_copies_for_exit(self) -> int:
        """Throw away every small copy, on the way out.

        Called from `shutdown_for_exit`, on the thread closing the window, and deliberately not on a
        worker: the interpreter exits moments later and takes its daemon threads with it, so a clear
        left to a thread is a clear that leaves its files where they are. A hosted folder of a few
        thousand songs converts to a cache of a gigabyte; deleting it is a folder of unlinks, and it
        is the last thing a closing yt-msd does, after the LAN services it served those files out of
        have stopped.
        """
        try:
            self._phone_copy_cache_root()
            return transcode.clear_phone_copies()
        except Exception:
            return 0

    def _sweep_phone_copies_now(self) -> None:
        """Throw away the small copies no phone has asked for in half an hour.

        The timer's own turn, so it runs off the GUI thread: this is deletes over a folder on a disk
        that may be spinning, on a machine that is also playing audio, and the window has no business
        waiting for it. The sweep holds the cache lock for its pass, so a conversion in flight and a
        copy being streamed are both ahead of it; the folder is applied on this thread, where reading
        the host's setting is safe, and handed to the worker.
        """
        if getattr(self, "_phone_copy_sweep_running", False):
            return
        self._phone_copy_sweep_running = True
        root = self._phone_copy_cache_root()

        def _sweep():
            try:
                transcode.set_phone_copy_root(root)
                # A host whose cache folder was changed under it - the Settings box pointed at a
                # folder an older yt-msd filled - has no start-up clear coming to fix that, so the
                # sweep that is already walking the folder takes the other recipe's entries too.
                transcode.drop_phone_copies_from_other_recipes()
                transcode.sweep_phone_copies()
            except Exception:
                pass
            finally:
                self._phone_copy_sweep_running = False

        threading.Thread(target=_sweep, daemon=True).start()
