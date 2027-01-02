# Open Source Software under the Apache License, Version 2.0
# Part of the yt-msd GUI package (yt_msd.sync.dialogs).
import os
import sys
import threading
from pathlib import Path
import time
import socket
from typing import Callable, Optional
from PySide6.QtWidgets import QApplication, QWidget, QVBoxLayout, QHBoxLayout, QLabel, QPushButton, QLineEdit, QComboBox, QScrollArea, QFileDialog, QMessageBox, QDialog, QMenu, QFrame, QSpinBox, QInputDialog, QCheckBox, QListWidget, QListWidgetItem
from PySide6.QtCore import Qt, QTimer
from PySide6.QtGui import QFont, QPalette
from yt_msd.sync.client import (ClientSyncThread, NOTHING_TO_PUSH_NOTE, SYNC_DECISION_DELETE,
                                SYNC_DECISION_KEEP, SYNC_DECISION_RESTORE, deletions_were_declined,
                                files_were_pushed, host_was_rebuilt, last_sync_moment, make_push_code_cb,
                                make_push_confirm_cb, make_restore_code_cb, make_sync_decision_cb,
                                nothing_to_push)

from yt_msd.sync.config import (DEFAULT_DELETE_CONFIRM_LIMIT, DEFAULT_HOST_CHAIN_VISIBLE,
                                DEFAULT_PUSH_FILE_LIMIT, DELETE_CONFIRM_LIMIT_MAX, PUSH_FILE_LIMIT_MAX,
                                SyncConfigManager, chain_can_push, delete_confirm_limit,
                                host_chain_is_visible, is_client_chain_paused, push_file_limit,
                                push_trusted_ips)
from yt_msd.sync.discovery import HostScanThread, advertised_chains, send_lan_sync_request, send_lan_update_notification
from yt_msd.sync.lan import (RESTORE_CODE_LENGTH, SYNC_PORT_START, get_current_wifi_ssid, get_local_ip,
                             restore_code_shape)
from yt_msd.sync.qr import qr_codes_for, qr_press_icon, render_qr_pixmap

from yt_msd.sync.removable import RemovableInitThread
from yt_msd.sync.tags import SYNC_TAG_FILENAME, make_removable_chain_id
from yt_msd.sync.transfer import filter_audio_files



class CreateHostChainDialog(QDialog):
    """Dialog to create a new hosted Sync Chain."""
    def __init__(self, parent_window, config_manager: SyncConfigManager):
        super().__init__(parent_window)
        self.parent_window = parent_window
        self.config_manager = config_manager
        self.setWindowTitle("Create Sync Chain (Host)")
        self.setFixedSize(520, 470)
        self.setWindowFlags(self.windowFlags() | Qt.Tool)

        layout = QVBoxLayout(self)
        layout.setContentsMargins(20, 20, 20, 20)
        layout.setSpacing(12)

        title_lbl = QLabel("CREATE A NEW SYNC CHAIN (HOST)")
        title_lbl.setFont(QFont("Segoe UI Semibold", 11))
        layout.addWidget(title_lbl)

        desc = QLabel("You will host this folder on your local network. Other yt-msd clients with your sync code can connect and sync audio files.")
        desc.setWordWrap(True)
        desc.setStyleSheet("color: #888; font-size: 11px;")
        layout.addWidget(desc)

        layout.addWidget(QLabel("Playlist / Sync Chain Name:"))
        self.name_edit = QLineEdit()
        self.name_edit.setPlaceholderText("e.g. Rock Classics")
        layout.addWidget(self.name_edit)

        layout.addWidget(QLabel("Master Audio Folder to Sync:"))
        folder_h = QHBoxLayout()
        self.folder_edit = QLineEdit()
        self.folder_edit.setPlaceholderText("Select folder...")
        self.folder_edit.textChanged.connect(self._update_file_count)
        folder_h.addWidget(self.folder_edit, 1)

        browse_btn = QPushButton("Browse...")
        browse_btn.setToolTip("Browse for the master audio folder to sync")
        browse_btn.clicked.connect(self._browse_folder)
        folder_h.addWidget(browse_btn)
        layout.addLayout(folder_h)

        self.count_lbl = QLabel("0 audio files detected (subfolders/zips ignored)")
        self.count_lbl.setStyleSheet("color: #3B8ED0; font-size: 11px;")
        # Word-wrapped: the sentence is what it says once a folder is chosen, and at its full length it
        # is wider than this window is pinned to.
        self.count_lbl.setWordWrap(True)
        layout.addWidget(self.count_lbl)

        # The sync code and the notify delay each get a row of their own. Side by side the two labels
        # and the two boxes want 714 pixels, and this window is pinned to 520 - a row wider than the
        # window it is in has both of its labels cut off, which is how a code gets mistyped.
        code_h = QHBoxLayout()
        code_h.addWidget(QLabel("Sync Code (4-digit):"))
        self.code_edit = QLineEdit(self.config_manager.generate_unique_sync_code())
        self.code_edit.setFixedWidth(70)
        code_h.addWidget(self.code_edit)
        code_h.addStretch()
        layout.addLayout(code_h)

        delay_h = QHBoxLayout()
        delay_h.addWidget(QLabel("Change Notify Delay:"))
        self.delay_spin = QSpinBox()
        self.delay_spin.setRange(1, 60)
        self.delay_spin.setValue(5)
        self.delay_spin.setSuffix(" min")
        delay_h.addWidget(self.delay_spin)
        delay_h.addStretch()
        layout.addLayout(delay_h)

        # Whether this chain tells the network it exists.
        self.visible_check = QCheckBox("Visible chain")
        self.visible_check.setChecked(DEFAULT_HOST_CHAIN_VISIBLE)
        self.visible_check.setToolTip("Unset means this chain names itself in nothing and answers no search. A client can still sync it, but only one that was already given the 4-digit sync code.")
        # A check box cannot wrap its label, and that sentence on its own was 816 pixels wide - wider
        # than this window is pinned to by 296 - so the box and the word "code" at the end of its
        # sentence were off the window.
        visible_lbl = QLabel("Clients on my network can find this chain without the code.")
        visible_lbl.setWordWrap(True)
        visible_lbl.setStyleSheet("color: #888; font-size: 11px;")
        layout.addWidget(self.visible_check)
        layout.addWidget(visible_lbl)

        # How much a client may add to this folder in one push.
        push_h = QHBoxLayout()
        push_lbl = QLabel("Accept pushed files (max per push):")
        # Word-wrapped, because this window is held at a fixed 520 and the row's three parts side by
        # side want 856 - a row wider than the window it is inside is a row whose spin box gets
        # squeezed.
        push_lbl.setWordWrap(True)
        push_h.addWidget(push_lbl)
        self.push_spin = QSpinBox()
        self.push_spin.setRange(0, PUSH_FILE_LIMIT_MAX)
        self.push_spin.setValue(DEFAULT_PUSH_FILE_LIMIT)
        self.push_spin.setSuffix(" files")
        self.push_spin.setFixedWidth(110)
        self.push_spin.setToolTip("How many new files a client may add to this folder in one push. Whatever it offers beyond that stays on the client. 0 means this chain accepts no pushed files at all.")
        push_h.addWidget(self.push_spin)
        push_h.addStretch()
        layout.addLayout(push_h)

        layout.addStretch()

        btn_h = QHBoxLayout()
        btn_h.addStretch()
        cancel_btn = QPushButton("Cancel")
        cancel_btn.setToolTip("Cancel")
        cancel_btn.clicked.connect(self.reject)
        btn_h.addWidget(cancel_btn)

        create_btn = QPushButton("Create Chain")
        create_btn.setToolTip("Create the sync chain and start hosting")
        create_btn.clicked.connect(self._create_chain)
        btn_h.addWidget(create_btn)
        layout.addLayout(btn_h)

    def _browse_folder(self):
        f = QFileDialog.getExistingDirectory(self, "Select Master Audio Folder", self.folder_edit.text() or "")
        if f:
            self.folder_edit.setText(f)
            if not self.name_edit.text().strip():
                self.name_edit.setText(Path(f).name)

    def _update_file_count(self, path_str: str):
        p = Path(path_str)
        if p.is_dir():
            files = filter_audio_files(p)
            self.count_lbl.setText(f"✔ {len(files)} audio files detected (non-audio & subfolders ignored)")
            self.count_lbl.setStyleSheet("color: #1abd33; font-size: 11px;")
        else:
            self.count_lbl.setText("Folder does not exist or is invalid")
            self.count_lbl.setStyleSheet("color: #E31E24; font-size: 11px;")

    def _create_chain(self):
        name = self.name_edit.text().strip()
        folder = self.folder_edit.text().strip()
        code = self.code_edit.text().strip()
        delay = self.delay_spin.value()

        if not name:
            QMessageBox.warning(self, "Missing Name", "Please enter a name for this sync chain.")
            return
        if not folder or not Path(folder).is_dir():
            QMessageBox.warning(self, "Invalid Folder", "Please select a valid folder containing your audio files.")
            return
        if not code.isdigit() or len(code) != 4:
            QMessageBox.warning(self, "Invalid Code", "Sync code must be a 4-digit number (e.g. 1002).")
            return

        self.config_manager.add_hosted_chain(name, folder, code, notify_delay_mins=delay,
                                             visible=self.visible_check.isChecked(),
                                             max_pushed_files=self.push_spin.value())
        self.accept()



# How *Connect To Remote Chain* is sized, and how it is sized once a search has put hosts on it.
CLIENT_DIALOG_WIDTH = 560
CLIENT_DIALOG_BASE_HEIGHT = 620
# The found-host list. It is the only row here that can be given less height and lose nothing, because
# it scrolls, so it is the row that gives way when a desktop is small or heavily scaled.
CLIENT_HOST_LIST_HEIGHT = 118
CLIENT_HOST_LIST_MAX_HEIGHT = 148
CLIENT_HOST_LIST_MIN_HEIGHT = 64
CLIENT_HOST_LIST_STEP = 18

# What each sync mode does, said in full once.
MIRROR_MODE_MEANING = ("Mirror Mode: sync every file the host has, take the edits it made, and delete "
                       "the files this folder no longer has on the host's list.")
ADDITIVE_MODE_MEANING = ("Additive Mode: only download new and updated files, and keep every file this "
                         "folder already has whatever the host does.")


class ConnectClientChainDialog(QDialog):
    """Dialog to connect to a remote Host's Sync Chain."""
    def __init__(self, parent_window, config_manager: SyncConfigManager):
        super().__init__(parent_window)
        self.parent_window = parent_window
        self.config_manager = config_manager
        self.setWindowTitle("Connect to Sync Chain (Client)")
        self.setMinimumWidth(CLIENT_DIALOG_WIDTH)
        self.resize(CLIENT_DIALOG_WIDTH, CLIENT_DIALOG_BASE_HEIGHT)
        self.setWindowFlags(self.windowFlags() | Qt.Tool)

        layout = QVBoxLayout(self)
        layout.setContentsMargins(20, 20, 20, 20)
        layout.setSpacing(12)

        title_lbl = QLabel("CONNECT TO A REMOTE SYNC CHAIN")
        title_lbl.setFont(QFont("Segoe UI Semibold", 11))
        layout.addWidget(title_lbl)

        desc = QLabel("Enter the Host PC's IP address and 4-digit Sync Code to subscribe to their sync chain.")
        desc.setWordWrap(True)
        desc.setStyleSheet("color: #888; font-size: 11px;")
        layout.addWidget(desc)

        layout.addWidget(QLabel("Host Computer IP Address:"))
        self.ip_edit = QLineEdit()
        self.ip_edit.setPlaceholderText("e.g. 192.168.1.50")
        layout.addWidget(self.ip_edit)

        # ... or none of the above. A search asks this machine's own networks whether anything on them
        # is hosting a chain, which is the whole point of it: the address is the part nobody knows off
        # by heart, and a visible chain hands over its code with its name. The button is deliberately
        # not pinned to a width any more.
        scan_row = QHBoxLayout()
        self.scan_btn = QPushButton("Find Hosts On My Network")
        self.scan_btn.setMinimumWidth(self.scan_btn.sizeHint().width())
        self.scan_btn.setToolTip("Search this network for yt-msd hosts. A visible chain is named with its code, so nothing has to be typed. A private chain answers only if its code is typed here first.")
        scan_row.addWidget(self.scan_btn)
        scan_row.addStretch()
        layout.addLayout(scan_row)

        # What the search did, on a line of its own across the whole window.
        self.scan_status = QLabel("Nothing searched yet.")
        self.scan_status.setWordWrap(True)
        self.scan_status.setStyleSheet("color: #888; font-size: 11px;")
        layout.addWidget(self.scan_status)

        layout.addWidget(QLabel("4-Digit Sync Code:"))
        self.code_edit = QLineEdit()
        self.code_edit.setPlaceholderText("e.g. 1002")
        self.code_edit.setFixedWidth(100)
        layout.addWidget(self.code_edit)

        self.host_list_label = QLabel("Hosts found:")
        self.host_list_label.setStyleSheet("color: #3B8ED0; font-size: 11px;")
        self.host_list_label.setVisible(False)
        layout.addWidget(self.host_list_label)
        self.host_list = QListWidget()
        # One row of this list is a line of its own - address, port, chain name, code, visible or
        # private - and 112 px inside a window that was not allowed to grow left no room for the hosts a
        # search had actually found. It now holds a height of its own, and the window is made taller for
        # it (see `_fit_to_content`).
        self.host_list.setMinimumHeight(CLIENT_HOST_LIST_HEIGHT)
        self.host_list.setMaximumHeight(CLIENT_HOST_LIST_MAX_HEIGHT)
        # A chain name long enough to need sideways room gets truncated instead: the window has the
        # width it has, and a sideways scrollbar in a list this short is worse than a long name ending
        # in an ellipsis.
        self.host_list.setHorizontalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        self.host_list.setVisible(False)
        self.host_list.setToolTip("Pick one and its address, its code and its chain name go in. A private chain only answers a search that already named its code.")
        self.host_list.currentItemChanged.connect(self._apply_scan_choice)
        layout.addWidget(self.host_list)

        base_folder_lbl = QLabel("Local Base Folder where files should be synced:")
        # Word-wrapped. This sentence wanted 564 pixels on its own, and a row that wants more than the
        # 560 this window is built at is the row that decides how wide the window has to open - so the
        # window opened 44 pixels wider than it was designed to, on a screen that may not have them.
        base_folder_lbl.setWordWrap(True)
        layout.addWidget(base_folder_lbl)
        folder_h = QHBoxLayout()
        self.folder_edit = QLineEdit()
        self.folder_edit.setPlaceholderText("Base folder (e.g. C:\\Music)...")
        folder_h.addWidget(self.folder_edit, 1)

        browse_btn = QPushButton("Browse...")
        browse_btn.setToolTip("Browse for the local folder to sync into")
        browse_btn.clicked.connect(self._browse_base_folder)
        folder_h.addWidget(browse_btn)
        layout.addLayout(folder_h)

        layout.addWidget(QLabel("Playlist / Subfolder Name:"))
        self.playlist_name_edit = QLineEdit()
        self.playlist_name_edit.setPlaceholderText("e.g. Rock Classics")
        layout.addWidget(self.playlist_name_edit)

        layout.addWidget(QLabel("Sync / Deletion Mode:"))
        self.del_mode_combo = QComboBox()
        # The box names the two modes and stops there, and the line under it says what the one chosen
        # does.
        self.del_mode_combo.addItem("Mirror Mode (default)", "mirror")
        self.del_mode_combo.addItem("Additive Mode", "additive")
        self.del_mode_combo.setItemData(0, MIRROR_MODE_MEANING, Qt.ToolTipRole)
        self.del_mode_combo.setItemData(1, ADDITIVE_MODE_MEANING, Qt.ToolTipRole)
        layout.addWidget(self.del_mode_combo)
        self.del_mode_hint = QLabel(MIRROR_MODE_MEANING)
        self.del_mode_hint.setWordWrap(True)
        self.del_mode_hint.setStyleSheet("color: #888; font-size: 11px;")
        layout.addWidget(self.del_mode_hint)

        # How many files this chain may delete before it asks. It lives beside the mode choice because
        # it is a rule about deleting, and the row is hidden for Additive - a chain that keeps every
        # file it has never has anything to be asked about.
        self.delete_limit_row = QWidget()
        limit_row = QHBoxLayout(self.delete_limit_row)
        limit_row.setContentsMargins(0, 0, 0, 0)
        limit_row.setSpacing(8)
        limit_ask_lbl = QLabel("Ask before deleting more than:")
        # Word-wrapped, because these three parts side by side want 651 pixels and this window is built
        # at 560: a row that cannot fit is the row that decides how wide the window has to open, and the
        # window then opens wider than the screen it is meant to fit on.
        limit_ask_lbl.setWordWrap(True)
        limit_row.addWidget(limit_ask_lbl)
        self.delete_limit_spin = QSpinBox()
        self.delete_limit_spin.setRange(0, DELETE_CONFIRM_LIMIT_MAX)
        self.delete_limit_spin.setValue(DEFAULT_DELETE_CONFIRM_LIMIT)
        self.delete_limit_spin.setSuffix(" files")
        self.delete_limit_spin.setFixedWidth(110)
        self.delete_limit_spin.setToolTip("Number of files this chain may delete on its own before it asks you first. 0 means any number - it will never ask.")
        limit_row.addWidget(self.delete_limit_spin)
        limit_hint = QLabel("(0 = never ask)")
        limit_hint.setStyleSheet("color: #888; font-size: 11px;")
        limit_row.addWidget(limit_hint)
        limit_row.addStretch()
        layout.addWidget(self.delete_limit_row)
        self.del_mode_combo.currentIndexChanged.connect(self._sync_delete_limit_row)
        self._sync_delete_limit_row()

        layout.addStretch()

        btn_h = QHBoxLayout()
        btn_h.addStretch()

        cancel_btn = QPushButton("Cancel")
        cancel_btn.setToolTip("Cancel")
        cancel_btn.clicked.connect(self.reject)
        btn_h.addWidget(cancel_btn)

        connect_btn = QPushButton("Connect & Join")
        connect_btn.setToolTip("Connect to the remote sync chain")
        connect_btn.clicked.connect(self._connect_chain)
        btn_h.addWidget(connect_btn)
        layout.addLayout(btn_h)

        # The search this window can start, and what it found. A host takes the first free port from
        # 63350 upwards, so the port a chain was found answering on has to be kept: a chain joined to a
        # host sitting on 63351 that was saved with 63350 would be looking for it on a port nothing is
        # listening on.
        self._scan_thread = None
        self._scan_results = []
        self._scanned_port = SYNC_PORT_START
        self._scanned_ip = ''
        # What a search has told us about the host a chain is about to be saved for: the port it
        # answered on (above) and the name that host's chain has on its own machine. Both belong to the
        # address they came from, so an address typed in afterwards is not quietly given someone else's
        # port or someone else's chain name.
        self._host_chain_name = ''
        # The last name a search put into the box below.
        self._name_from_scan = ''
        self.scan_btn.clicked.connect(self._start_scan)
        # Sizing is the last thing the constructor does, because it is asked of the finished layout:
        # every row above has to be in place before the window can be told the height and width they
        # need together.
        self._fit_to_content()

    def _start_scan(self):
        """Search this machine's networks for hosts, on its own thread, off the GUI thread."""
        self._stop_scan()
        self._scan_results = []
        self._host_chain_name = ''
        self.host_list.clear()
        self._show_scan_results(False)
        self.scan_btn.setEnabled(False)
        self.scan_btn.setText("Searching...")
        self.scan_status.setStyleSheet("color: #888; font-size: 11px;")
        self.scan_status.setText("Asking this network where a chain is being hosted...")
        # The code typed here travels with the search, because that is how a private chain is found: it
        # answers a search that already named it, and nothing else.
        thread = HostScanThread(requested_code=self.code_edit.text().strip(), parent=self)
        thread.host_found.connect(self._on_scan_host)
        thread.scan_finished.connect(self._on_scan_done)
        self._scan_thread = thread
        thread.start()

    def _stop_scan(self):
        """Let go of a search still running, and wait for it to notice.
        The thread is parented to this window and a QThread destroyed while running takes the
        program with it, so a window that is closing - by Connect, by Cancel, or by its close box -
        asks the search to stop first.
        """
        thread = self._scan_thread
        if thread is None:
            return
        self._scan_thread = None
        try:
            thread.requestInterruption()
            thread.wait(3000)
        except RuntimeError:
            pass

    def accept(self):
        self._stop_scan()
        super().accept()

    def reject(self):
        self._stop_scan()
        super().reject()

    def _show_scan_results(self, show: bool):
        """Put the found-host list on the window or take it off, and resize for it."""
        self.host_list.setVisible(show)
        self.host_list_label.setVisible(show)
        self._fit_to_content()

    def _fit_to_content(self):
        """Give the window the size the rows it is holding need."""
        screen = QApplication.primaryScreen()
        available = screen.availableGeometry().height() if screen is not None else 0
        list_height = CLIENT_HOST_LIST_HEIGHT
        width, height = CLIENT_DIALOG_WIDTH, CLIENT_DIALOG_BASE_HEIGHT
        while True:
            self.host_list.setMinimumHeight(list_height)
            self.host_list.setMaximumHeight(max(list_height, CLIENT_HOST_LIST_MAX_HEIGHT))
            asked = self.layout().totalMinimumSize()
            # The width is floored by the same measurement. The complaint that started this was the host
            # list cut off at the side of the window as well as at the bottom, and a window narrower
            # than the row it is holding is where that happens.
            width = max(CLIENT_DIALOG_WIDTH, asked.width())
            height = max(CLIENT_DIALOG_BASE_HEIGHT, asked.height())
            if list_height <= CLIENT_HOST_LIST_MIN_HEIGHT or not available or height <= available:
                break
            list_height -= CLIENT_HOST_LIST_STEP
        self.setMinimumSize(width, height)
        self.resize(width, height)

    def _scan_line(self, entry: dict) -> str:
        """How one found host is written on the list."""
        if not entry.get('sync_code'):
            # The machine answered but would not name a chain: a yt-msd from before a search could be
            # answered. It will still take a client that authenticates, so what it gives is the address,
            # and the code is the part the user has to bring.
            return f"{entry['ip']}:{entry['port']}  -  yt-msd host (older version) - type its sync code"
        found_as = "visible" if entry.get('visible') else "private"
        return f"{entry['ip']}:{entry['port']}  -  {entry['chain_name']}  (code {entry['sync_code']}, {found_as})"

    def _on_scan_host(self, entry: dict):
        item = QListWidgetItem(self._scan_line(entry))
        item.setData(Qt.UserRole, entry)
        self.host_list.addItem(item)
        self._scan_results.append(entry)
        self._show_scan_results(True)
        # The first host found is picked on its own. The point of a search is that nothing has to be
        # chosen, and a second host on the list is the rare case rather than the one to design for.
        if len(self._scan_results) == 1:
            self.host_list.setCurrentItem(item)

    def _on_scan_done(self, count: int, how: str):
        self.scan_btn.setEnabled(True)
        self.scan_btn.setText("Find Hosts On My Network")
        # A search that found nothing has nothing to show, and the room its list was taking is handed
        # back to the window.
        self._show_scan_results(bool(count))
        if count:
            self.scan_status.setStyleSheet("color: #1abd33; font-size: 11px;")
            self.scan_status.setText(f"{count} host(s) found ({how}).")
        else:
            self.scan_status.setStyleSheet("color: #FF8C00; font-size: 11px;")
            self.scan_status.setText("No host found. Is yt-msd running on the other PC, and is its chain Visible?")

    def _apply_scan_choice(self, current, previous=None):
        """Put a picked host into the boxes a chain is made from."""
        entry = current.data(Qt.UserRole) if current is not None else None
        if not isinstance(entry, dict):
            return
        self.ip_edit.setText(entry['ip'])
        self._scanned_ip = entry['ip']
        self._scanned_port = int(entry['port'])
        if entry.get('sync_code'):
            self.code_edit.setText(entry['sync_code'])
        # The name the host gives its own chain.
        host_name = str(entry.get('chain_name') or '').strip()
        if host_name:
            self._host_chain_name = host_name
            holding = self.playlist_name_edit.text().strip()
            if not holding or holding == self._name_from_scan:
                self.playlist_name_edit.setText(host_name)
                self._name_from_scan = host_name
        self.scan_status.setStyleSheet("color: #1abd33; font-size: 11px;")
        self.scan_status.setText(f"Picked {entry['ip']}:{entry['port']}" +
                                 (f", code {entry['sync_code']}" if entry.get('sync_code')
                                  else " - type this host's sync code"))

    def _browse_base_folder(self):
        f = QFileDialog.getExistingDirectory(self, "Select Base Music Directory", self.folder_edit.text() or "")
        if f:
            self.folder_edit.setText(f)

    def _sync_delete_limit_row(self):
        """Show the deletion limit only for a Mirror chain, and say what the mode chosen does.
        The limit is a rule about deleting files this PC no longer has on its host's list.
        """
        is_mirror = self.del_mode_combo.currentData() == 'mirror'
        self.delete_limit_row.setVisible(is_mirror)
        self.delete_limit_spin.setEnabled(is_mirror)
        self.del_mode_hint.setText(MIRROR_MODE_MEANING if is_mirror else ADDITIVE_MODE_MEANING)

    def _connect_chain(self):
        ip = self.ip_edit.text().strip()
        code = self.code_edit.text().strip()
        base_folder = self.folder_edit.text().strip()
        subfolder = self.playlist_name_edit.text().strip()
        del_mode = self.del_mode_combo.currentData()

        if not ip:
            QMessageBox.warning(self, "Missing IP", "Please enter the Host computer IP address.")
            return
        if not code.isdigit() or len(code) != 4:
            QMessageBox.warning(self, "Invalid Code", "Sync code must be a 4-digit number (e.g. 1002).")
            return
        if not base_folder or not Path(base_folder).exists():
            QMessageBox.warning(self, "Invalid Folder", "Please select a valid base folder on your computer.")
            return
        if not subfolder:
            QMessageBox.warning(self, "Missing Name", "Please enter a name for the playlist folder.")
            return

        full_dest_path = str(Path(base_folder) / subfolder)
        # The port travels with the chain because a host takes the first free port from 63350 upward: a
        # chain found answering on 63351 has to be looked for there and not on the port its name
        # suggests.
        host_port = (self._scanned_port if self._scanned_ip == ip else SYNC_PORT_START)
        # The name travels with the chain for the same reason the port does: it came from this address.
        # An address typed in after a search is somebody else's machine, and its name is not the one
        # this window was told.
        host_chain_name = self._host_chain_name if self._scanned_ip == ip else ''
        self.config_manager.add_client_chain(
            name=subfolder,
            folder_path=full_dest_path,
            sync_code=code,
            host_ip=ip,
            host_port=host_port,
            deletion_mode=del_mode,
            delete_confirm_limit=self.delete_limit_spin.value(),
            host_chain_name=host_chain_name
        )
        self.accept()



class ConnectRemovableMediaDialog(QDialog):
    """Dialog to configure and sync a chain onto a Removable Storage Drive (USB/SD Card/MP3 Player)."""
    def __init__(self, parent_window, config_manager: SyncConfigManager):
        super().__init__(parent_window)
        self.parent_window = parent_window
        self.config_manager = config_manager
        self.setWindowTitle("Connect Removable Media (USB / SD Card / MP3 Player)")
        self.setFixedSize(540, 440)
        self.setWindowFlags(self.windowFlags() | Qt.Tool)

        layout = QVBoxLayout(self)
        layout.setContentsMargins(20, 20, 20, 20)
        layout.setSpacing(12)

        title_lbl = QLabel("CONNECT REMOVABLE MEDIA SYNC")
        title_lbl.setFont(QFont("Segoe UI Semibold", 11))
        layout.addWidget(title_lbl)

        desc = QLabel("Tag and synchronize a playlist to a removable USB flash drive, SD card, or portable MP3 player. A TAG.yaml file will be placed in the folder to identify it.")
        desc.setWordWrap(True)
        desc.setStyleSheet("color: #888; font-size: 11px;")
        layout.addWidget(desc)

        # 1. Select Sync Chain
        layout.addWidget(QLabel("Select Sync Chain to Mirror:"))
        self.chain_combo = QComboBox()

        all_chains = []
        for hc in self.config_manager.hosted_chains:
            all_chains.append(("Host", hc))
        for cc in self.config_manager.client_chains:
            all_chains.append(("Client", cc))

        if not all_chains:
            self.chain_combo.addItem("No active chains (Create or join a chain first)", None)
            self.chain_combo.setEnabled(False)
        else:
            for c_type, c in all_chains:
                label = f"[{c_type}] {c.get('name', 'Chain')} (Sync Code: {c.get('sync_code')})"
                self.chain_combo.addItem(label, (c_type, c))

        layout.addWidget(self.chain_combo)

        # 2. Target Removable Drive / Folder
        layout.addWidget(QLabel("Target Removable Drive or Folder:"))
        folder_h = QHBoxLayout()
        self.folder_edit = QLineEdit()
        self.folder_edit.setPlaceholderText("Select drive or folder on USB/SD card (e.g. E:\\Music)...")
        folder_h.addWidget(self.folder_edit, 1)

        browse_btn = QPushButton("Browse...")
        browse_btn.setToolTip("Browse for the removable drive or folder")
        browse_btn.clicked.connect(self._browse_folder)
        folder_h.addWidget(browse_btn)
        layout.addLayout(folder_h)

        # Detected removable drives quick buttons. The list comes from the background drive probe's
        # cache: probing all 26 letters here would stat every root on the GUI thread, and a busy MP3
        # player can sit on one of those calls for seconds.
        detected_drives = []
        app = getattr(self.parent_window, 'parent_app', None)
        cached_drives = getattr(app, 'known_connected_drives', None) if app is not None else None
        if cached_drives:
            detected_drives = sorted(d for d in cached_drives if d.upper() != "C:\\")
        elif sys.platform == 'win32':
            import string
            for letter in string.ascii_uppercase:
                d = f"{letter}:\\"
                if d.upper() != "C:\\" and os.path.exists(d):
                    detected_drives.append(d)

        if detected_drives:
            quick_h = QHBoxLayout()
            quick_lbl = QLabel("Detected Drives:")
            quick_lbl.setStyleSheet("color: #888; font-size: 11px;")
            quick_h.addWidget(quick_lbl)
            for d in detected_drives:
                d_btn = QPushButton(d)
                d_btn.setFixedHeight(22)
                d_btn.setToolTip(f"Use drive {d}")
                d_btn.setStyleSheet("font-size: 11px; padding: 2px 6px;")
                d_btn.clicked.connect(lambda chk=False, drv=d: self._set_drive(drv))
                quick_h.addWidget(d_btn)
            quick_h.addStretch()
            layout.addLayout(quick_h)

        # Subfolder name
        layout.addWidget(QLabel("Playlist / Subfolder Name on Drive:"))
        self.subfolder_edit = QLineEdit()
        self._update_subfolder_placeholder()
        self.chain_combo.currentIndexChanged.connect(self._update_subfolder_placeholder)
        layout.addWidget(self.subfolder_edit)

        # Deletion mode
        layout.addWidget(QLabel("Sync Style:"))
        self.del_mode_combo = QComboBox()
        self.del_mode_combo.addItem("Mirror (Sync all files, delete removed files)", "mirror")
        self.del_mode_combo.addItem("Additive (Only download new/updated, keep existing files)", "additive")
        layout.addWidget(self.del_mode_combo)

        layout.addStretch()

        btn_h = QHBoxLayout()
        btn_h.addStretch()
        cancel_btn = QPushButton("Cancel")
        cancel_btn.setToolTip("Cancel")
        cancel_btn.clicked.connect(self.reject)
        btn_h.addWidget(cancel_btn)

        self.connect_btn = QPushButton("Connect & Initialize Drive")
        self.connect_btn.setToolTip("Connect and initialize the removable drive")
        self.connect_btn.clicked.connect(self._connect_removable)
        btn_h.addWidget(self.connect_btn)
        layout.addLayout(btn_h)

    def _set_drive(self, drive_str: str):
        self.folder_edit.setText(drive_str)

    def _update_subfolder_placeholder(self):
        data = self.chain_combo.currentData()
        if data:
            _, chain = data
            self.subfolder_edit.setText(chain.get('name', ''))

    def _browse_folder(self):
        f = QFileDialog.getExistingDirectory(self, "Select Removable Folder / Drive", self.folder_edit.text() or "")
        if f:
            self.folder_edit.setText(f)

    def _connect_removable(self):
        data = self.chain_combo.currentData()
        if not data:
            QMessageBox.warning(self, "No Chain Selected", "Please create or connect to a sync chain before adding removable media.")
            return

        c_type, chain = data
        base_dir = self.folder_edit.text().strip()
        subfolder = self.subfolder_edit.text().strip()
        del_mode = self.del_mode_combo.currentData()
        sync_code = str(chain.get('sync_code', ''))

        if not base_dir:
            QMessageBox.warning(self, "Missing Folder", "Please select a target folder or drive on the removable device.")
            return

        dest_path = Path(base_dir)
        if subfolder:
            dest_path = dest_path / subfolder

        name = subfolder or chain.get('name', 'Removable Drive')
        parent_folder = chain.get('folder_path', '')
        sync_code = str(chain.get('sync_code', ''))
        chain_name = chain.get('name', name)

        app = getattr(self.parent_window, 'parent_app', None)
        if app is None:
            app = self.parent_window  # SyncManagerDialog -> parent_app

        rc = {
            'id': make_removable_chain_id(sync_code, str(dest_path)),
            'sync_code': sync_code,
            'name': chain_name,
            'folder_path': str(dest_path),
            'deletion_mode': del_mode,
            'last_synced': '',
            'status': 'Ready',
            'drive_root': str(Path(base_dir).anchor),
        }

        # Creating the folder and writing TAG.yaml means talking to the drive. That happens on a worker
        # thread so a slow player cannot freeze this dialog - or the rest of the app - while it thinks
        # about it.
        self._pending_rc = rc
        self._pending_app = app
        self.connect_btn.setEnabled(False)
        self.connect_btn.setText("Initializing drive...")

        thread = RemovableInitThread(dest_path, sync_code, chain_name, del_mode, c_type, parent_folder)
        self._init_thread = thread
        thread.done_signal.connect(self._on_drive_initialized)
        thread.start()

    def _on_drive_initialized(self, ok: bool, msg: str, dest_path: str):
        if not ok:
            self.connect_btn.setEnabled(True)
            self.connect_btn.setText("Connect & Initialize Drive")
            QMessageBox.warning(self, "Invalid Path", msg)
            return

        rc = self._pending_rc
        app = self._pending_app
        # Register in the runtime active drives dict and immediately sync
        with app._runtime_state_lock:
            app.active_removable_drives[str(rc['folder_path'])] = rc
            if hasattr(app, 'mount_state'):
                app.mount_state[str(rc['folder_path'])] = True
        self.accept()
        if hasattr(app, '_auto_sync_removable_chain'):
            QTimer.singleShot(50, lambda r=rc: app._auto_sync_removable_chain(r))



# How many of one host's chains its menu entry names before it says "etc.". The entry has to be readable
# across the window, and its job is to let the person opening the menu recognise the machine they are
# about to overwrite their settings with - not to list every chain that machine serves.
HOST_IMPORT_CHAIN_NAMES_SHOWN = 3


# --------------------------------------------------------------------------
# The codes a phone's camera is pointed at
# --------------------------------------------------------------------------

# The size of a code on the screen, in pixels, the white the picture is drawn on, and the room between
# two of them. A phone's camera reads a monitor at about arm's length, and 250 px of code is what that
# distance asks for on a normal desktop at a normal scale; the quiet zone the code itself carries is two
# modules, which is the code's own saying, and the rest of the margin is drawn here because the edge of
# a window is not a quiet zone.
QR_CODE_PIXELS = 252
QR_CODE_WHITE = 16
QR_TILE_GAP = 20
QR_WINDOW_WIDTH = 420

# What the window calls itself, and what it tells a person to do about it.
QR_WINDOW_TITLE = "SCAN THIS WITH YOUR PHONE"
QR_WINDOW_HINT = ("On the phone: open yt-msd, press Sync, then press Scan Codes and point the phone at "
                  "this screen. Every chain in a code is offered to the phone at once, and the phone "
                  "asks what to call each of them before it keeps any.")


class ChainQrDialog(QDialog):
    """The codes a phone's camera is pointed at, and the names and digits printed around them.
    One window and one code per payload it is handed: the one code holding every visible chain, or a
    single chain's own code, or - when a machine hosts enough chains for one picture to be too small to
    read - one picture apiece. They are laid out sideways and scroll, because the fourth chain is as
    much the person's as the first.
    The window stays above the one it belongs to while it is open. A code is held up to a camera, and
    the person holding the camera is by definition not looking at the desktop that has to stay on top.
    """

    def __init__(self, parent, codes: list, host_line: str = ""):
        super().__init__(parent)
        self.setObjectName("chain_qr_dialog")
        self.setWindowTitle("Sync Chain QR Codes")
        self.setWindowFlags(self.windowFlags() | Qt.Dialog | Qt.WindowStaysOnTopHint)
        self.resize(QR_WINDOW_WIDTH, 440)

        layout = QVBoxLayout(self)
        layout.setContentsMargins(18, 16, 18, 16)
        layout.setSpacing(10)

        title_lbl = QLabel(QR_WINDOW_TITLE)
        title_lbl.setFont(QFont("Segoe UI Semibold", 12))
        layout.addWidget(title_lbl)

        self.host_lbl = QLabel(host_line)
        self.host_lbl.setWordWrap(True)
        self.host_lbl.setStyleSheet("color: #888; font-size: 11px;")
        layout.addWidget(self.host_lbl)

        # The pictures, sideways, in a scroll. Not a wrapping row: a code is as tall as this window, and
        # a row that wrapped would need two of them.
        self.tiles_scroll = QScrollArea()
        self.tiles_scroll.setWidgetResizable(True)
        self.tiles_scroll.setFrameShape(QFrame.NoFrame)
        self.tiles_scroll.setVerticalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        self.tiles = QWidget()
        self.tiles.setObjectName("scrollContent")
        self.tiles_layout = QHBoxLayout(self.tiles)
        self.tiles_layout.setContentsMargins(4, 4, 4, 4)
        self.tiles_layout.setSpacing(QR_TILE_GAP)
        self.tiles_layout.addStretch()
        self.tiles_scroll.setWidget(self.tiles)
        layout.addWidget(self.tiles_scroll, 1)

        hint_lbl = QLabel(QR_WINDOW_HINT)
        hint_lbl.setWordWrap(True)
        hint_lbl.setStyleSheet("color: #888; font-size: 11px;")
        layout.addWidget(hint_lbl)

        footer = QHBoxLayout()
        footer.addStretch()
        self.done_btn = QPushButton("Done")
        self.done_btn.setFixedWidth(100)
        self.done_btn.setToolTip("Take the codes off the screen")
        self.done_btn.clicked.connect(self.accept)
        footer.addWidget(self.done_btn)
        layout.addLayout(footer)

        self.qr_tiles = []
        self.set_codes(codes, host_line)

    def set_codes(self, codes: list, host_line: Optional[str] = None):
        """Put these codes on the window, and nothing else.
        Called again when a phone asks a second time: the chains a machine hosts change, and a code that
        has been sitting on a screen since before one of them went private is a code that still offers
        it. The window is the same window, raised rather than built again - a person holding a phone at
        arm's length does not want the picture to jump.
        """
        if host_line is not None:
            self.host_lbl.setText(host_line)
        while self.tiles_layout.count() > 1:
            item = self.tiles_layout.takeAt(0)
            tile = item.widget()
            if tile:
                tile.setParent(None)
                tile.deleteLater()
        self.qr_tiles = []
        for caption, payload, code_words in codes:
            tile = self._build_tile(caption, payload, code_words)
            self.qr_tiles.append(tile)
            self.tiles_layout.insertWidget(self.tiles_layout.count() - 1, tile)

    def _build_tile(self, caption: str, payload: str, code_words: str) -> QWidget:
        """One code, the name it is offered under, and the four digits it carries."""
        tile = QWidget()
        tile.setObjectName("qr_tile")
        row = QVBoxLayout(tile)
        row.setContentsMargins(0, 0, 0, 0)
        row.setSpacing(6)

        name_lbl = QLabel(caption)
        name_lbl.setFont(QFont("Segoe UI Semibold", 11))
        name_lbl.setAlignment(Qt.AlignCenter)
        name_lbl.setWordWrap(True)
        row.addWidget(name_lbl)

        picture = QLabel()
        picture.setAlignment(Qt.AlignCenter)
        pixmap = render_qr_pixmap(payload, QR_CODE_PIXELS)
        if pixmap is None:
            # Nothing to point a camera at, said out loud rather than drawn as an empty white box. The
            # digits under it still name the chain, which is how it gets joined the way it always was.
            picture.setText("This code came out too dense to draw.")
            picture.setStyleSheet("color: #E31E24; font-size: 11px; padding: %dpx;" % QR_CODE_WHITE)
            picture.setMinimumHeight(QR_CODE_PIXELS)
        else:
            picture.setPixmap(pixmap)
            # White, and margin, because the two modules of quiet zone the code carries are not enough
            # against the edge of a window, and a camera that cannot tell where a code stops reads no
            # code at all.
            picture.setStyleSheet("background: white; padding: %dpx;" % QR_CODE_WHITE)
        row.addWidget(picture, 0, Qt.AlignHCenter)

        digits_lbl = QLabel(code_words)
        digits_lbl.setAlignment(Qt.AlignCenter)
        digits_lbl.setStyleSheet("color: #FF8C00; font-size: 13px; font-weight: bold;")
        row.addWidget(digits_lbl)
        return tile

    def showEvent(self, event):
        super().showEvent(event)
        self.raise_()
        self.activateWindow()


class SyncManagerDialog(QDialog):
    """Main Sync Chains Management Dialog with Host, Client, and Removable Drive cards and live transfer tracking."""
    def __init__(self, parent_app):
        super().__init__(parent_app)
        self.parent_app = parent_app
        self.config_manager: SyncConfigManager = parent_app.sync_config_manager
        self.setWindowTitle("Sync Chains Manager - Local Network Playlist Sync")
        self.resize(920, 620)

        # Check Windows Firewall rule every time the sync window opens
        self._check_firewall_rule()

        # Reference the app-level sync_threads dict (persists across dialog open/close)
        self.sync_threads = parent_app.sync_threads

        main_layout = QVBoxLayout(self)
        main_layout.setContentsMargins(18, 18, 18, 18)
        main_layout.setSpacing(12)

        top_bar = QHBoxLayout()
        local_ip = get_local_ip()
        self.ip_badge = QLabel(f"Your Local IP: <b>{local_ip}</b>")
        self.ip_badge.setStyleSheet("background: rgba(59, 142, 208, 0.15); border: 1px solid #3B8ED0; padding: 6px 12px; border-radius: 4px; font-size: 12px;")
        top_bar.addWidget(self.ip_badge)

        copy_ip_btn = QPushButton("Copy IP")
        copy_ip_btn.setFixedWidth(75)
        copy_ip_btn.setToolTip("Copy your local IP address")
        copy_ip_btn.clicked.connect(lambda: QApplication.clipboard().setText(local_ip))
        top_bar.addWidget(copy_ip_btn)

        # The codes a phone's camera is pointed at, beside the address a phone's keyboard is typed with.
        # Both of them answer "where do I point this thing?", and only one of them can be answered with a
        # thumb. It is never greyed out: pressed when there is nothing to show, it says why instead.
        self.qr_all_btn = QPushButton("QR Codes")
        self.qr_all_btn.setObjectName("qr_all_btn")
        self.qr_all_btn.setFixedWidth(126)
        self.qr_all_btn.setIcon(qr_press_icon(16, colour=self.palette().color(QPalette.ButtonText).name()))
        self.qr_all_btn.setToolTip("Show the QR codes a phone scans to be offered this computer's "
                                   "visible chains")
        self.qr_all_btn.clicked.connect(lambda chk=False: self.show_qr_codes())
        top_bar.addWidget(self.qr_all_btn)

        top_bar.addStretch()

        create_btn = QPushButton("Create Chain (Host)")
        create_btn.setToolTip("Host a folder as a sync chain")
        create_btn.clicked.connect(self._open_create_dialog)
        top_bar.addWidget(create_btn)

        connect_btn = QPushButton("Connect Chain (Client)")
        connect_btn.setToolTip("Connect to an existing sync chain")
        connect_btn.clicked.connect(self._open_connect_dialog)
        top_bar.addWidget(connect_btn)

        removable_btn = QPushButton("Connect Removable Drive (USB)")
        removable_btn.setToolTip("Sync a playlist to a USB / SD drive")
        removable_btn.clicked.connect(self._open_removable_dialog)
        top_bar.addWidget(removable_btn)

        sync_all_btn = QPushButton("Force Sync All")
        sync_all_btn.setToolTip("Force a sync of all chains now")
        sync_all_btn.clicked.connect(self._force_sync_all)
        top_bar.addWidget(sync_all_btn)

        main_layout.addLayout(top_bar)

        settings_bar = QHBoxLayout()
        settings_bar.addWidget(QLabel("Client Auto-Sync Frequency (minutes):"))
        self.interval_spin = QSpinBox()
        self.interval_spin.setRange(1, 1440)
        self.interval_spin.setValue(self.config_manager.settings.get('auto_sync_interval_mins', 30))
        self.interval_spin.setSuffix(" min")
        self.interval_spin.valueChanged.connect(self._update_interval)
        settings_bar.addWidget(self.interval_spin)

        settings_bar.addSpacing(20)
        self.host_port_lbl = QLabel(f"Host Server: Port {getattr(parent_app.sync_host_server, 'active_port', 'Offline')}")
        self.host_port_lbl.setStyleSheet("color: #888; font-size: 11px;")
        settings_bar.addWidget(self.host_port_lbl)

        settings_bar.addStretch()

        # Import Settings From Host, at the right end of the window's top rows and above every chain
        # card.
        self.import_host_btn = QPushButton("Import Settings From Host ▾")
        self.import_host_btn.setToolTip("Ask one of the machines this PC syncs from for the settings it "
                                        "runs with, and put them on this PC. It overwrites this machine's "
                                        "entire config - theme, saved playlist, saved search, download "
                                        "settings - and cannot be undone. This machine's own sync chains "
                                        "and local file paths are left alone.")
        self.import_host_menu = QMenu(self)
        self.import_host_menu.aboutToShow.connect(self._rebuild_import_host_menu)
        self.import_host_btn.setMenu(self.import_host_menu)
        settings_bar.addWidget(self.import_host_btn)

        main_layout.addLayout(settings_bar)

        self.cards_scroll = QScrollArea()
        self.cards_scroll.setWidgetResizable(True)
        self.cards_scroll.setObjectName("scrollContent")
        self.cards_scroll.setAttribute(Qt.WA_StyledBackground, True)

        self.cards_container = QWidget()
        self.cards_container.setObjectName("scrollContent")
        self.cards_container.setAttribute(Qt.WA_StyledBackground, True)
        self.cards_layout = QVBoxLayout(self.cards_container)
        self.cards_layout.setContentsMargins(6, 6, 6, 6)
        self.cards_layout.setSpacing(10)
        self.cards_scroll.setWidget(self.cards_container)
        main_layout.addWidget(self.cards_scroll, 1)

        footer = QHBoxLayout()
        footer.addStretch()
        close_btn = QPushButton("Close")
        close_btn.setFixedWidth(100)
        close_btn.setToolTip("Close this window")
        close_btn.clicked.connect(self.accept)
        footer.addWidget(close_btn)
        main_layout.addLayout(footer)

        self.refresh_cards()

    def _check_firewall_rule(self):
        """Binds to sync ports and triggers the Windows Firewall permission alert if no rule exists yet."""
        if sys.platform != 'win32':
            return
        def _bg_firewall():
            try:
                s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
                s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
                s.bind(('0.0.0.0', 0))
                s.listen(1)
                port = s.getsockname()[1]
                try:
                    c = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
                    c.settimeout(0.2)
                    c.connect(('127.0.0.1', port))
                    c.close()
                except Exception:
                    pass
                s.close()

                s2 = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
                s2.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
                s2.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
                s2.bind(('0.0.0.0', 0))
                port2 = s2.getsockname()[1]
                try:
                    s2.sendto(b'probe', ('127.0.0.1', port2))
                except Exception:
                    pass
                s2.close()
            except Exception:
                pass
        threading.Thread(target=_bg_firewall, daemon=True).start()

    def showEvent(self, event):
        super().showEvent(event)
        self.raise_()
        self.activateWindow()

    def closeEvent(self, event):
        # Hide instead of closing so thread references and state survive across open/close cycles
        event.ignore()
        self.hide()
        if self.parent_app:
            self.parent_app.raise_()
            self.parent_app.activateWindow()

    def accept(self):
        # Hide instead of accepting (would destroy the dialog with exec())
        self.hide()
        if self.parent_app:
            self.parent_app.raise_()
            self.parent_app.activateWindow()

    def reject(self):
        # Hide instead of rejecting
        self.hide()
        if self.parent_app:
            self.parent_app.raise_()
            self.parent_app.activateWindow()

    def _update_interval(self, val: int):
        self.config_manager.settings['auto_sync_interval_mins'] = val
        self.config_manager.save()
        if hasattr(self.parent_app, '_update_sync_timer'):
            self.parent_app._update_sync_timer()

    def _open_create_dialog(self):
        dlg = CreateHostChainDialog(self, self.config_manager)
        if dlg.exec():
            self.config_manager.save()
            self.parent_app.refresh_sync_watchers()
            self.refresh_cards()

    def _open_connect_dialog(self):
        dlg = ConnectClientChainDialog(self, self.config_manager)
        if dlg.exec():
            self.config_manager.save()
            self.refresh_cards()
            if self.config_manager.client_chains:
                self._sync_single_client_chain(self.config_manager.client_chains[-1])

    def showEvent(self, event):
        super().showEvent(event)
        # Immediately scan drives so cards appear as soon as the dialog opens
        if hasattr(self.parent_app, '_check_removable_drives_change'):
            self.parent_app._check_removable_drives_change()
        QTimer.singleShot(300, self.refresh_cards)

    def _open_removable_dialog(self):
        dlg = ConnectRemovableMediaDialog(self, self.config_manager)
        if dlg.exec():
            # Defer refresh to ensure dialog destruction is completed
            QTimer.singleShot(50, self.refresh_cards)

    # -----------------------------------------------------------------------
    # The codes a phone's camera is pointed at
    # -----------------------------------------------------------------------

    def _qr_tcp_port(self) -> int:
        """The port this computer's sync host is listening on, or 0 when it is listening on nothing.
        `SyncHostServer` starts at 0 and takes a real port the first time a chain is hosted here, so a 0
        is not a failure to look the port up - it is this computer having nowhere for a code to point at.
        """
        port = getattr(getattr(self.parent_app, 'sync_host_server', None), 'active_port', 0)
        return port if isinstance(port, int) and port > 0 else 0

    def _qr_codes_for_screen(self, chain_id=None):
        """The codes to put on a screen, how many chains they carry, and - when there are none - why.
        A private chain answers no search, so it is not among the codes at the top of this window. It
        has its own code on its own card, which is how a private chain has always been shared: the code
        said to the person who is asking for it.
        """
        port = self._qr_tcp_port()
        if port <= 0:
            return [], 0, ("This computer's sync host is not listening yet, so there is nowhere for a "
                           "code to point at. It takes a port the first time a chain is hosted here.")
        hosted = self.config_manager.hosted_chains
        codes = qr_codes_for(hosted, port, chain_id=chain_id)
        if not codes:
            if chain_id is not None:
                return [], 0, "That chain has gone, so there is nothing left to put in a code for it."
            if not hosted:
                return [], 0, ("This computer hosts no sync chains, so there is nothing to scan. Press "
                               "Create Chain (Host) to host a folder as one.")
            return [], 0, ("Every chain this computer hosts is private, so none of them tell the network "
                           "that they exist. Press the QR button on one chain's own card to show that "
                           "one, or click its Private badge to make it Visible.")
        return codes, (1 if chain_id is not None else len(advertised_chains(hosted))), ""

    def _paint_qr_press(self):
        """Say on the press what it will do: how many chains would go into a code, or why none would.
        It is never greyed out. A press that does nothing looks like a press that is broken, and this
        one always has something true to say.
        """
        if not hasattr(self, 'qr_all_btn'):
            return
        codes, count, reason = self._qr_codes_for_screen()
        if codes:
            self.qr_all_btn.setText("QR Codes (%d)" % count)
            self.qr_all_btn.setToolTip("Put this computer's %d shared chain%s into one code a phone can "
                                       "scan" % (count, "" if count == 1 else "s"))
        else:
            self.qr_all_btn.setText("QR Codes")
            self.qr_all_btn.setToolTip(reason)

    def show_qr_codes(self, chain_id=None, explain: bool = True):
        """Put the codes on the screen - from a card's press, from the press at the top of this window,
        or from a phone that has asked the network for them.
        The one window is reused rather than built again, because a phone that did not take the first
        scan asks again, and a picture jumping out from under a person holding a phone at arm's length
        is the quickest way to make the second scan fail too.
        `explain` is where the reason goes when there is nothing to put in a code: a box, when a person
        pressed something and is owed an answer; nowhere at all when a phone asked, because that phone
        has already been answered across the network, and a box on a screen nobody is standing in front
        of is a box that sits there until it is dismissed by accident.
        """
        codes, count, reason = self._qr_codes_for_screen(chain_id)
        if not codes:
            if explain:
                QMessageBox.information(self, "No Codes To Show", reason)
            return None
        host_line = "%s : %d   -   %d chain%s on this computer" % (
            get_local_ip(), self._qr_tcp_port(), count, "" if count == 1 else "s")
        dialog = getattr(self, 'qr_dialog', None)
        if dialog is None:
            dialog = ChainQrDialog(self, codes, host_line)
            self.qr_dialog = dialog
        else:
            dialog.set_codes(codes, host_line)
        dialog.show()
        dialog.raise_()
        dialog.activateWindow()
        return dialog

    def _show_chain_qr(self, chain_id):
        """A chain card's own press.
        It says out loud when there is nothing to put in a code for that chain, because the person who
        pressed it is standing in front of the screen and is owed an answer - which is the opposite of
        what a phone's ask does, and why `explain` is left on here and turned off there.
        """
        return self.show_qr_codes(chain_id)

    def _cards_signature(self) -> tuple:
        """Cheap, I/O-free description of everything the cards currently show."""
        mount_state = getattr(self.parent_app, 'mount_state', {})
        counts = getattr(self.parent_app, 'chain_track_counts', {}) or {}
        hosted = tuple(
            (hc.get('id'), hc.get('name'), str(hc.get('sync_code', '')), hc.get('folder_path'),
             counts.get(hc.get('id')), host_chain_is_visible(hc), tuple(push_trusted_ips(hc)))
            # max_pushed_files is left out for the reason delete_confirm_limit is left out below: the
            # card carries a live spin box for it, and a signature that moved with every keystroke in
            # that box would rebuild the card - and the box - out from under the user mid-edit.
            for hc in self.config_manager.hosted_chains
        )
        clients = tuple(
            (cc.get('id'), cc.get('name'), str(cc.get('sync_code', '')), cc.get('last_known_host_ip', ''),
             bool(is_client_chain_paused(cc)[0]), cc.get('wifi_ssid', ''), cc.get('status', ''),
             str(cc.get('host_chain_name') or ''))
            # delete_confirm_limit is left out on purpose. A card carries a live spin box for it now,
            # and a signature that changed every time a keystroke landed in that box would rebuild the
            # card - and the box - out from under the user mid-edit.
            for cc in self.config_manager.client_chains
        )
        removables = tuple(
            (rc.get('id'), rc.get('name'), rc.get('folder_path'), rc.get('status', ''),
             str(rc.get('last_synced', '')), bool(mount_state.get(rc.get('folder_path'), True)))
            for rc in getattr(self.parent_app, 'active_removable_drives', {}).values()
        )
        return (hosted, clients, removables)

    def _open_folder(self, folder_str: str):
        """Hand the path straight to the shell instead of stat()ing a drive that may be busy with a sync
        right now.
        """
        if not folder_str:
            return
        try:
            os.startfile(folder_str)
        except Exception:
            pass

    def refresh_cards(self, force: bool = False):
        # Whether there is anything to put in a code moves with the host's port as well as with the
        # chains, and the port can move while the chain cards sit still - so this is painted on every
        # pass, and not only on the passes that rebuild a card.
        self._paint_qr_press()

        # The background drive probe runs every few seconds. Tearing down and rebuilding every card on
        # each pass is pure churn, so skip the rebuild whenever nothing about the chains has actually
        # changed.
        signature = self._cards_signature()
        if (not force and self.cards_layout.count()
                and signature == getattr(self, '_cards_signature_state', None)):
            self._restore_in_progress_labels()
            return
        self._cards_signature_state = signature

        # Preserve scroll position so rescans don't jump back to the top
        scroll_bar = self.cards_scroll.verticalScrollBar()
        saved_scroll = scroll_bar.value() if scroll_bar else 0

        while self.cards_layout.count():
            item = self.cards_layout.takeAt(0)
            if item.widget():
                w = item.widget()
                w.setParent(None)
                w.deleteLater()

        hosted = self.config_manager.hosted_chains
        clients = self.config_manager.client_chains
        removables = list(getattr(self.parent_app, 'active_removable_drives', {}).values())

        if not hosted and not clients and not removables:
            empty_lbl = QLabel("No active Sync Chains. Click 'Create Chain' to host a folder, 'Connect Chain' to join an existing one, or plug in a USB drive tagged with TAG.yaml.")
            empty_lbl.setAlignment(Qt.AlignCenter)
            empty_lbl.setStyleSheet("color: #888; padding: 40px; font-size: 13px;")
            self.cards_layout.addWidget(empty_lbl)
            self.cards_layout.addStretch()
            self.cards_container.adjustSize()
            self.cards_container.update()
            return

        if hosted:
            sec_lbl = QLabel("HOSTED SYNC CHAINS (This computer is sharing)")
            sec_lbl.setFont(QFont("Segoe UI Semibold", 10))
            sec_lbl.setStyleSheet("color: #3B8ED0; margin-top: 6px;")
            self.cards_layout.addWidget(sec_lbl)

            for hc in hosted:
                card = self._build_host_card(hc)
                self.cards_layout.addWidget(card)

        if clients:
            sec_lbl2 = QLabel("CLIENT SYNC CHAINS (Subscribed to remote hosts)")
            sec_lbl2.setFont(QFont("Segoe UI Semibold", 10))
            sec_lbl2.setStyleSheet("color: #1abd33; margin-top: 14px;")
            self.cards_layout.addWidget(sec_lbl2)

            for cc in clients:
                card = self._build_client_card(cc)
                self.cards_layout.addWidget(card)

        if removables:
            sec_lbl3 = QLabel("REMOVABLE MEDIA SYNC (USB Flash Drives / SD Cards / MP3 Players)")
            sec_lbl3.setFont(QFont("Segoe UI Semibold", 10))
            sec_lbl3.setStyleSheet("color: #9B59B6; margin-top: 14px;")
            self.cards_layout.addWidget(sec_lbl3)

            for rc in removables:
                card = self._build_removable_card(rc)
                self.cards_layout.addWidget(card)

        self.cards_layout.addStretch()
        # Immediately restore live status/progress for any in-progress syncs
        self._restore_in_progress_labels()
        self.cards_container.adjustSize()
        self.cards_container.update()
        # Restore scroll position after layout rebuild
        QTimer.singleShot(0, lambda: self.cards_scroll.verticalScrollBar().setValue(saved_scroll))

    def _build_host_card(self, hc: dict) -> QWidget:
        card = QFrame()
        card.setProperty("chain_id", hc.get('id'))
        card.setProperty("sync_code", str(hc.get('sync_code', '')))
        card.setStyleSheet("background: rgba(255, 255, 255, 0.04); border: 1px solid rgba(255, 255, 255, 0.1); border-radius: 6px; padding: 8px;")
        l = QVBoxLayout(card)
        l.setContentsMargins(10, 8, 10, 8)
        l.setSpacing(6)

        header = QHBoxLayout()
        badge = QLabel("HOST")
        badge.setStyleSheet("background: #3B8ED0; color: white; padding: 2px 6px; border-radius: 3px; font-weight: bold; font-size: 10px;")
        header.addWidget(badge)

        name_lbl = QLabel(f"<b>{hc.get('name', 'Audio Playlist')}</b>")
        name_lbl.setFont(QFont("Segoe UI", 12))
        header.addWidget(name_lbl)

        header.addSpacing(10)
        code_lbl = QLabel(f"Sync Code: <b style='color: #FF8C00;'>{hc.get('sync_code')}</b>")
        header.addWidget(code_lbl)

        # Whether this chain tells the network it exists. It is asked once when the chain is made, and
        # changed afterwards by clicking that answer itself: the badge IS the control, so the state the
        # card shows and the way to change it are one widget rather than a word with a button standing
        # beside it.
        is_visible = host_chain_is_visible(hc)
        vis_badge = QPushButton("Visible" if is_visible else "Private")
        vis_badge.setCursor(Qt.PointingHandCursor)
        badge_bg = "#1abd33" if is_visible else "#FF8C00"
        badge_hover = "#2fd152" if is_visible else "#ffa42e"
        # A badge has no button frame to tell you it can be pressed, so hover and focus are what tell
        # you: the border lights under the pointer, and again when Tab has reached it and Space is the
        # toggle.
        vis_badge.setStyleSheet(
            "QPushButton { background: " + badge_bg + "; color: white; padding: 3px 8px;"
            " border: 1px solid rgba(255, 255, 255, 0); border-radius: 3px;"
            " font-weight: bold; font-size: 10px; }"
            " QPushButton:hover { background: " + badge_hover + ";"
            " border: 1px solid rgba(255, 255, 255, 0.6); }"
            " QPushButton:focus { border: 1px solid #9ecbff; }"
        )
        # The same width for both words, so a card does not shuffle the rest of its row when the answer
        # on it changes.
        vis_badge.setMinimumWidth(72)
        vis_badge.setAutoDefault(False)
        vis_badge.setDefault(False)
        vis_badge.setAccessibleName("Chain visibility")
        vis_badge.setAccessibleDescription("Shared with this network" if is_visible
                                           else "Private to this computer")
        vis_badge.setToolTip(
            "A visible chain names itself to any client searching this network, code included. A "
            "private one answers no search at all, and only a client that was already given the code "
            "can find it. Click to make it " + ("private" if is_visible else "visible") + ".")
        vis_badge.clicked.connect(lambda chk=False, cid=hc.get('id'), want=not is_visible: self._set_chain_visibility(cid, want))
        header.addWidget(vis_badge)


        # This chain's own code. The badge to its left says whether the network is told this chain
        # exists; this says "look here" about this one chain to whatever phone is held up - visible or
        # not, which is the whole point of a private chain, and why the press is on both kinds of card.
        card_qr_btn = QPushButton("QR")
        card_qr_btn.setObjectName("chain_qr_btn")
        card_qr_btn.setFixedWidth(48)
        card_qr_btn.setToolTip("Show this chain's QR code for a phone to scan")
        card_qr_btn.setIcon(qr_press_icon(15, colour=self.palette().color(QPalette.ButtonText).name()))
        card_qr_btn.clicked.connect(lambda chk=False, cid=hc.get('id'): self._show_chain_qr(cid))
        header.addWidget(card_qr_btn)

        header.addStretch()

        copy_code_btn = QPushButton("Copy Code")
        copy_code_btn.setFixedWidth(105)
        copy_code_btn.setToolTip("Copy the sync code")
        code_val = str(hc.get('sync_code', ''))
        copy_code_btn.clicked.connect(lambda chk=False, c=code_val: QApplication.clipboard().setText(c))
        header.addWidget(copy_code_btn)

        del_btn = QPushButton("✕")
        del_btn.setFixedSize(26, 26)
        del_btn.setToolTip("Delete this hosted sync chain")
        del_btn.setStyleSheet("background: #E31E24; color: white; border: none; border-radius: 3px; font-weight: bold;")
        cid_val = hc.get('id')
        del_btn.clicked.connect(lambda chk=False, cid=cid_val: self._delete_chain(cid))
        header.addWidget(del_btn)

        l.addLayout(header)

        vis_hint = QLabel("Any yt-msd on this network can find this chain by name and connect with its code. "
                          "Click the green badge above to keep it to this computer."
                          if is_visible else
                          "This chain names itself in nothing and answers no search: only a client already "
                          "holding the code can reach it. Click the badge above to let a search find it again.")
        vis_hint.setWordWrap(True)
        vis_hint.setStyleSheet("color: #888; font-size: 11px;")
        l.addWidget(vis_hint)

        # How much a client may add to this folder in one push, and who may push into it without a code.
        push_row = QHBoxLayout()
        push_row.setSpacing(8)
        push_lbl = QLabel("Accept pushed files (max per push):")
        push_lbl.setStyleSheet("color: #888; font-size: 11px;")
        push_row.addWidget(push_lbl)
        push_spin = QSpinBox()
        push_spin.setRange(0, PUSH_FILE_LIMIT_MAX)
        push_spin.setValue(push_file_limit(hc))
        push_spin.setSuffix(" files")
        push_spin.setFixedWidth(110)
        push_spin.setToolTip("How many new files one client may add to this folder in a single push. Whatever it offers beyond that stays on the client. 0 means this chain accepts no pushed files.")
        push_spin.valueChanged.connect(lambda val, cid=hc.get('id'): self._update_push_limit(cid, val))
        push_row.addWidget(push_spin)
        push_hint = QLabel("(0 = accept none)")
        push_hint.setStyleSheet("color: #666; font-size: 10px;")
        push_row.addWidget(push_hint)
        push_row.addStretch()
        card.setProperty("push_limit_spin", push_spin)
        l.addLayout(push_row)

        trusted_ips = push_trusted_ips(hc)
        if trusted_ips:
            trusted_lbl = QLabel("Clients that may push here without a code:")
            trusted_lbl.setStyleSheet("color: #888; font-size: 11px;")
            l.addWidget(trusted_lbl)
            trusted_row = QHBoxLayout()
            trusted_row.setSpacing(6)
            for trusted_ip in trusted_ips:
                trust_btn = QPushButton(f"{trusted_ip} ✕")
                trust_btn.setStyleSheet("background: rgba(255, 140, 0, 0.22); color: #ffb04a;"
                                        " border: 1px solid rgba(255, 140, 0, 0.5);"
                                        " padding: 3px 8px; border-radius: 4px; font-size: 11px;")
                trust_btn.setToolTip("This address may push files into this folder without a code. Click to take that back.")
                trust_btn.clicked.connect(lambda chk=False, cid=hc.get('id'), ip=trusted_ip:
                                          self._revoke_push_client(cid, ip))
                trusted_row.addWidget(trust_btn)
            trusted_row.addStretch()
            l.addLayout(trusted_row)
        else:
            no_trust_lbl = QLabel("No client may push files into this folder without typing its code first.")
            no_trust_lbl.setStyleSheet("color: #666; font-size: 10px;")
            l.addWidget(no_trust_lbl)

        folder_str = hc.get('folder_path', '')
        # Track counts come from the background probe's cache: counting files here would scan the folder
        # on the GUI thread.
        counts = getattr(self.parent_app, 'chain_track_counts', {}) or {}
        audio_cnt = counts.get(hc.get('id'))
        cnt_str = f" ({audio_cnt} tracks)" if audio_cnt is not None else ""

        host_activity_lbl = QLabel("Status: Ready (Serving clients)")
        host_activity_lbl.setStyleSheet("color: #888; font-size: 11px;")
        card.setProperty("host_activity_lbl", host_activity_lbl)
        l.addWidget(host_activity_lbl)

        info_h = QHBoxLayout()
        path_lbl = QLabel(f"Path: {folder_str}{cnt_str}")
        path_lbl.setStyleSheet("color: #888; font-size: 11px;")
        # Word-wrapped, on every card's path line.
        path_lbl.setWordWrap(True)
        info_h.addWidget(path_lbl, 1)

        open_btn = QPushButton("Open Folder")
        open_btn.setToolTip("Open this folder in File Explorer")
        open_btn.setFixedWidth(115)
        open_btn.clicked.connect(lambda chk=False, f=folder_str: self._open_folder(f))
        info_h.addWidget(open_btn)

        l.addLayout(info_h)
        return card

    def _on_host_activity_received(self, sync_code: str, client_ip: str, activity: str):
        """Updates host card in UI when a client connects or downloads files."""
        for i in range(self.cards_layout.count()):
            item = self.cards_layout.itemAt(i)
            if item and item.widget():
                w = item.widget()
                if w.property("sync_code") == str(sync_code):
                    lbl = w.property("host_activity_lbl")
                    if lbl:
                        lbl.setText(f"Active Sync Event: {activity} ({client_ip})")
                        lbl.setStyleSheet("color: #1abd33; font-size: 11px; font-weight: bold;")
                        def _reset(_l=lbl):
                            try:
                                _l.setText("Status: Ready (Serving clients)")
                                _l.setStyleSheet("color: #888; font-size: 11px;")
                            except Exception:
                                pass
                        QTimer.singleShot(4000, _reset)

    def _build_client_card(self, cc: dict) -> QWidget:
        card = QFrame()
        cid_val = cc.get('id')
        card.setProperty("chain_id", cid_val)
        card.setStyleSheet("background: rgba(255, 255, 255, 0.04); border: 1px solid rgba(255, 255, 255, 0.1); border-radius: 6px; padding: 8px;")
        l = QVBoxLayout(card)
        l.setContentsMargins(10, 8, 10, 8)
        l.setSpacing(6)

        header = QHBoxLayout()
        # What this chain can be made to do - pause, the Wi-Fi binding, a sync now, a push - goes on a
        # row of its own under the title row.
        actions = QHBoxLayout()
        actions.setSpacing(6)
        badge = QLabel("CLIENT")
        badge.setStyleSheet("background: #1abd33; color: white; padding: 2px 6px; border-radius: 3px; font-weight: bold; font-size: 10px;")
        header.addWidget(badge)

        name_lbl = QLabel(f"<b>{cc.get('name', 'Audio Playlist')}</b>")
        name_lbl.setFont(QFont("Segoe UI", 12))
        header.addWidget(name_lbl)

        header.addSpacing(10)
        # What the host calls this chain, whenever a host has ever told us - through the search that
        # found it, the address it answered after moving, or the AUTH of a sync.
        host_chain_name = str(cc.get('host_chain_name') or '').strip()
        host_chain_info = f" | Host chain: <b>{host_chain_name}</b>" if host_chain_name else ""
        code_lbl = QLabel(f"Code: <b style='color: #FF8C00;'>{cc.get('sync_code')}</b> | Host: {cc.get('last_known_host_ip', 'Unknown')}{host_chain_info}")
        code_lbl.setStyleSheet("color: #aaa; font-size: 11px;")
        header.addWidget(code_lbl)

        header.addStretch()

        # Pause / Resume Sync Controls
        is_paused, pause_until = is_client_chain_paused(cc)
        if is_paused:
            resume_btn = QPushButton("Resume Sync")
            resume_btn.setToolTip("Resume syncing for this chain")
            resume_btn.setStyleSheet("background: #3B8ED0; color: white; font-size: 11px; padding: 3px 8px; border-radius: 4px;")
            resume_btn.clicked.connect(lambda chk=False, cid=cid_val: self._resume_chain_sync(cid))
            actions.addWidget(resume_btn)
        else:
            pause_btn = QPushButton("Pause Sync ▾")
            pause_btn.setToolTip("Pause syncing for this chain")
            pause_btn.setStyleSheet("font-size: 11px; padding: 3px 8px;")
            pause_menu = QMenu(self)
            durations = [
                ("30 Minutes", 30 * 60),
                ("1 Hour", 1 * 3600),
                ("2 Hours", 2 * 3600),
                ("5 Hours", 5 * 3600),
                ("12 Hours", 12 * 3600),
                ("24 Hours", 24 * 3600),
                ("1 Week", 7 * 86400),
                # -1 and not 0. pause_client_chain() turns any other duration into "now +
                # duration_seconds", so 0 asked for a pause that had already expired by the time the
                # card was rebuilt: the chain carried on syncing and the card flipped straight back to
                # "Pause Sync".
                ("Forever (Until Re-enabled)", -1)
            ]
            for label, secs in durations:
                act = pause_menu.addAction(label)
                act.triggered.connect(lambda chk=False, cid=cid_val, s=secs: self._pause_chain_sync(cid, s))
            pause_btn.setMenu(pause_menu)
            actions.addWidget(pause_btn)

        # Wi-Fi SSID Auto-Sync Binding Control
        wifi_ssid = cc.get('wifi_ssid', '')
        wifi_btn = QPushButton(f"Wi-Fi: {wifi_ssid}" if wifi_ssid else "Bind Wi-Fi ▾")
        wifi_btn.setToolTip("Bind this chain to a Wi-Fi network")
        wifi_btn.setStyleSheet("font-size: 11px; padding: 3px 8px;" + (" background: rgba(59, 142, 208, 0.25);" if wifi_ssid else ""))
        wifi_menu = QMenu(self)
        # Reuse the Wi-Fi monitor's cached SSID: shelling out to netsh for every card built would make
        # the sync window crawl.
        curr_ssid = getattr(self.parent_app, 'last_wifi_ssid', None)
        if curr_ssid is None:
            curr_ssid = get_current_wifi_ssid()
        if curr_ssid:
            act_cur = wifi_menu.addAction(f"Bind to current network: '{curr_ssid}'")
            act_cur.triggered.connect(lambda chk=False, cid=cid_val, s=curr_ssid: self._bind_chain_wifi(cid, s))
        act_custom = wifi_menu.addAction("Enter Wi-Fi SSID manually...")
        act_custom.triggered.connect(lambda chk=False, cid=cid_val: self._prompt_custom_wifi(cid))
        if wifi_ssid:
            wifi_menu.addSeparator()
            act_clear = wifi_menu.addAction("Unbind Wi-Fi (Sync on any network)")
            act_clear.triggered.connect(lambda chk=False, cid=cid_val: self._bind_chain_wifi(cid, ""))
        wifi_btn.setMenu(wifi_menu)
        actions.addWidget(wifi_btn)

        sync_btn = QPushButton("Sync Now")
        sync_btn.setToolTip("Sync this chain now")
        sync_btn.clicked.connect(lambda chk=False, c=cc: self._sync_single_client_chain(c))
        actions.addWidget(sync_btn)

        # Push to Host, on the chains that have a use for it. Only a Mirror chain gets the button: a
        # push exists because the next sync of a Mirror chain deletes whatever its host does not offer,
        # and what this button sends is exactly those files.
        if chain_can_push(cc):
            push_btn = QPushButton("Push to Host")
            push_btn.setToolTip("Send the files in this folder that are newer than the last sync up to "
                                "the host. The host decides how many it takes, and nothing the host "
                                "already has is changed or removed.")
            push_btn.setStyleSheet("font-size: 11px; padding: 3px 8px;"
                                   " background: rgba(26, 189, 51, 0.22);"
                                   " border: 1px solid rgba(26, 189, 51, 0.5); border-radius: 4px;")
            push_btn.clicked.connect(lambda chk=False, c=cc: self._push_client_chain(c))
            actions.addWidget(push_btn)

        del_btn = QPushButton("✕")
        del_btn.setFixedSize(26, 26)
        del_btn.setToolTip("Remove this client sync chain")
        del_btn.setStyleSheet("background: #E31E24; color: white; border: none; border-radius: 3px; font-weight: bold;")
        del_btn.clicked.connect(lambda chk=False, cid=cid_val: self._delete_chain(cid))
        header.addWidget(del_btn)

        actions.addStretch()
        l.addLayout(header)
        l.addLayout(actions)

        folder_str = cc.get('folder_path', '')
        last_sync = cc.get('last_synced', 0)
        if isinstance(last_sync, (int, float)) and last_sync > 0:
            last_sync_str = time.strftime("%Y-%m-%d %H:%M:%S", time.localtime(last_sync))
        elif isinstance(last_sync, str) and last_sync.strip():
            last_sync_str = last_sync.strip()
        else:
            last_sync_str = "Never"
        del_mode = cc.get('deletion_mode', 'mirror').capitalize()

        pause_info = ""
        if is_paused:
            if pause_until > 0:
                p_time_str = time.strftime("%Y-%m-%d %H:%M:%S", time.localtime(pause_until))
                pause_info = f"  |  <span style='color: #FF8C00; font-weight: bold;'>Paused until {p_time_str}</span>"
            else:
                pause_info = "  |  <span style='color: #FF8C00; font-weight: bold;'>Paused Forever</span>"

        wifi_info = f"  |  <span style='color: #3B8ED0;'>Wi-Fi: {wifi_ssid}</span>" if wifi_ssid else ""

        status_lbl = QLabel(f"Status: {cc.get('status', 'Idle')}  |  Last Synced: {last_sync_str}  |  Mode: {del_mode}{pause_info}{wifi_info}")
        status_lbl.setStyleSheet("color: #888; font-size: 11px;")
        card.setProperty("status_lbl", status_lbl)
        l.addWidget(status_lbl)

        progress_lbl = QLabel("")
        progress_lbl.setStyleSheet("color: #3B8ED0; font-size: 11px;")
        card.setProperty("progress_lbl", progress_lbl)
        l.addWidget(progress_lbl)

        # The deletion guard, on the chain it applies to. An Additive chain keeps local files whatever
        # its host does, so it has nothing to be asked about and gets no box.
        if cc.get('deletion_mode', 'mirror') != 'additive':
            limit_row = QHBoxLayout()
            limit_row.setSpacing(8)
            limit_lbl = QLabel("Ask before deleting more than:")
            limit_lbl.setStyleSheet("color: #888; font-size: 11px;")
            limit_row.addWidget(limit_lbl)
            limit_spin = QSpinBox()
            limit_spin.setRange(0, DELETE_CONFIRM_LIMIT_MAX)
            limit_spin.setValue(delete_confirm_limit(cc))
            limit_spin.setSuffix(" files")
            limit_spin.setFixedWidth(110)
            limit_spin.setToolTip("Number of files this chain may delete on its own before it asks you first. 0 means any number - it will never ask.")
            limit_spin.valueChanged.connect(lambda val, cid=cid_val: self._update_delete_limit(cid, val))
            limit_row.addWidget(limit_spin)
            limit_hint = QLabel("(0 = never ask)")
            limit_hint.setStyleSheet("color: #666; font-size: 10px;")
            limit_row.addWidget(limit_hint)
            limit_row.addStretch()
            card.setProperty("delete_limit_spin", limit_spin)
            l.addLayout(limit_row)

        info_h = QHBoxLayout()
        path_lbl = QLabel(f"Path: {folder_str}")
        path_lbl.setStyleSheet("color: #888; font-size: 11px;")
        path_lbl.setWordWrap(True)  # Same reason as on the host card: a long folder must not widen the card.
        info_h.addWidget(path_lbl, 1)

        open_btn = QPushButton("Open Folder")
        open_btn.setToolTip("Open this folder in File Explorer")
        open_btn.setFixedWidth(115)
        open_btn.clicked.connect(lambda chk=False, f=folder_str: self._open_folder(f))
        info_h.addWidget(open_btn)

        l.addLayout(info_h)
        return card

    def _build_removable_card(self, rc: dict) -> QWidget:
        card = QFrame()
        cid_val = rc.get('id')
        card.setProperty("chain_id", cid_val)
        card.setStyleSheet("background: rgba(255, 255, 255, 0.04); border: 1px solid rgba(255, 255, 255, 0.1); border-radius: 6px; padding: 8px;")
        l = QVBoxLayout(card)
        l.setContentsMargins(10, 8, 10, 8)
        l.setSpacing(6)

        header = QHBoxLayout()
        badge = QLabel("REMOVABLE")
        badge.setStyleSheet("background: #9B59B6; color: white; padding: 2px 6px; border-radius: 3px; font-weight: bold; font-size: 10px;")
        header.addWidget(badge)

        name_lbl = QLabel(f"<b>{rc.get('name', 'Removable Drive')}</b>")
        name_lbl.setFont(QFont("Segoe UI", 12))
        header.addWidget(name_lbl)

        header.addSpacing(10)
        code_lbl = QLabel(f"Code: <b style='color: #FF8C00;'>{rc.get('sync_code')}</b> | Style: {rc.get('deletion_mode', 'mirror').capitalize()}")
        code_lbl.setStyleSheet("color: #aaa; font-size: 11px;")
        header.addWidget(code_lbl)

        header.addStretch()

        sync_btn = QPushButton("Sync Now")
        sync_btn.setToolTip("Sync this chain now")
        sync_btn.clicked.connect(lambda chk=False, r=rc: self._sync_single_removable_chain(r))
        header.addWidget(sync_btn)

        del_btn = QPushButton("✕")
        del_btn.setFixedSize(26, 26)
        del_btn.setToolTip("Remove this removable sync chain")
        del_btn.setStyleSheet("background: #E31E24; color: white; border: none; border-radius: 3px; font-weight: bold;")
        del_btn.clicked.connect(lambda chk=False, cid=cid_val: self._delete_chain(cid))
        header.addWidget(del_btn)

        l.addLayout(header)

        folder_str = rc.get('folder_path', '')
        last_sync = rc.get('last_synced', 0)
        if isinstance(last_sync, (int, float)) and last_sync > 0:
            last_sync_str = time.strftime("%Y-%m-%d %H:%M:%S", time.localtime(last_sync))
        elif isinstance(last_sync, str) and last_sync.strip():
            last_sync_str = last_sync.strip()
        else:
            last_sync_str = "Never"
        # Mount state comes from the background probe's cache. Calling exists() here would block this
        # thread on a drive that is busy syncing somewhere else.
        is_mounted = getattr(self.parent_app, 'mount_state', {}).get(folder_str, True)
        mount_str = "Mounted" if is_mounted else "Drive Not Connected"

        status_lbl = QLabel(f"Status: {rc.get('status', 'Ready')} ({mount_str})  |  Last Synced: {last_sync_str}")
        status_lbl.setStyleSheet("color: #888; font-size: 11px;")
        card.setProperty("status_lbl", status_lbl)
        l.addWidget(status_lbl)

        progress_lbl = QLabel("")
        progress_lbl.setStyleSheet("color: #9B59B6; font-size: 11px;")
        card.setProperty("progress_lbl", progress_lbl)
        l.addWidget(progress_lbl)

        info_h = QHBoxLayout()
        path_lbl = QLabel(f"Path: {folder_str}")
        path_lbl.setStyleSheet("color: #888; font-size: 11px;")
        path_lbl.setWordWrap(True)  # Same reason as on the host card: a long folder must not widen the card.
        info_h.addWidget(path_lbl, 1)

        open_btn = QPushButton("Open Folder")
        open_btn.setToolTip("Open this folder in File Explorer")
        open_btn.setFixedWidth(115)
        open_btn.clicked.connect(lambda chk=False, f=folder_str: self._open_folder(f))
        info_h.addWidget(open_btn)

        l.addLayout(info_h)
        return card

    def _pause_chain_sync(self, chain_id: str, duration_seconds: int):
        self.config_manager.pause_client_chain(chain_id, duration_seconds)
        self.refresh_cards()

    def _resume_chain_sync(self, chain_id: str):
        self.config_manager.resume_client_chain(chain_id)
        self.refresh_cards()

    def _bind_chain_wifi(self, chain_id: str, ssid: str):
        self.config_manager.bind_client_wifi(chain_id, ssid)
        self.refresh_cards()

    def _prompt_custom_wifi(self, chain_id: str):
        ssid, ok = QInputDialog.getText(self, "Wi-Fi SSID Binding", "Enter Wi-Fi Network SSID:")
        if ok and ssid.strip():
            self._bind_chain_wifi(chain_id, ssid.strip())

    def _delete_chain(self, chain_id: str):
        if QMessageBox.question(self, "Confirm Removal", "Are you sure you want to remove this sync chain? (Audio files on disk will remain untouched)") == QMessageBox.Yes:
            # Check if removable chain
            removables_dict = getattr(self.parent_app, 'active_removable_drives', {})
            with self.parent_app._runtime_state_lock:
                for f_str, rc in list(removables_dict.items()):
                    if rc.get('id') == chain_id:
                        removables_dict.pop(f_str, None)
                        if hasattr(self.parent_app, 'mount_state'):
                            self.parent_app.mount_state.pop(f_str, None)
                        tag_path = str(Path(rc.get('folder_path', '')) / SYNC_TAG_FILENAME)
                        # Deleting TAG.yaml means talking to the drive, so it is done in a worker thread
                        # rather than in this click handler.
                        def _remove_tag(path=tag_path):
                            try:
                                p = Path(path)
                                if p.exists():
                                    p.unlink()
                            except Exception:
                                pass
                        threading.Thread(target=_remove_tag, daemon=True).start()
            self.config_manager.remove_chain(chain_id)
            if hasattr(self.parent_app, 'refresh_sync_watchers'):
                self.parent_app.refresh_sync_watchers()
            self.refresh_cards(force=True)

    def _set_chain_visibility(self, chain_id: str, visible: bool):
        """Flip a hosted chain between findable and unfindable, on its card and in the config.
        Nothing else has to be re-armed to make it take effect: the beacon and a host's answer to a
        search both re-read the chains every time they run, so the next advertisement and the next
        search already see the change.
        """
        self.config_manager.set_host_chain_visibility(chain_id, visible)
        self.refresh_cards(force=True)

    def _update_delete_limit(self, chain_id: str, value):
        """Store the number of files a chain may delete before it asks, and stop there."""
        self.config_manager.set_client_delete_limit(chain_id, value)

    def _update_push_limit(self, chain_id: str, value):
        """Store how many files one push may add to a hosted chain, and stop there.
        The same arrangement as the delete number above, for the same reason: this box is being
        typed into, and rebuilding the card out from under it would drop the keystroke.
        """
        self.config_manager.set_host_chain_push_limit(chain_id, value)

    def _revoke_push_client(self, chain_id: str, client_ip: str):
        """Take a client's leave to push without a code, from the card that shows it."""
        took_back = self.config_manager.revoke_push_client(chain_id, client_ip)
        if hasattr(self.parent_app, 'status_signal'):
            if took_back:
                self.parent_app.status_signal.emit(f"Push permission for {client_ip} taken back. That "
                                                   "machine needs its host's code again.", False, "#FF8C00")
            else:
                self.parent_app.status_signal.emit(f"{client_ip} was not on this chain's list of clients "
                                                   "that may push without a code.", False, "#d9822b")
        self.refresh_cards(force=True)

    def _push_client_chain(self, cc: dict):
        """The button on a Mirror chain's card: send this folder's own new files up to its host.
        The same worker, the same card bookkeeping and the same code window as a sync that decides
        to push mid-flight - only asked for by hand, and only going one way.
        """
        self._sync_single_client_chain(cc, mode='push')

    def _host_import_groups(self) -> list:
        """The machines this PC follows, each one with the chains that reach it."""
        groups: list = []
        by_addr: dict = {}
        for cc in self.config_manager.client_chains:
            addr = str(cc.get('last_known_host_ip') or '').strip()
            if addr not in by_addr:
                by_addr[addr] = (addr, [])
                groups.append(by_addr[addr])
            by_addr[addr][1].append(cc)
        # A chain whose host has never been reached is still a chain with a host - a settings request
        # finds that host by its code the way a sync does - but a menu that leads with a blank address
        # looks broken, so those come last.
        groups.sort(key=lambda group: (group[0] == '', group[0]))
        return groups

    @staticmethod
    def _host_import_chain(chains: list) -> dict:
        """The chain a host's menu entry hands to the main window.
        Every chain in the group reaches the same machine, and a host answers AUTH for any chain it
        hosts, so any one of them opens the door.
        """
        return max(chains, key=lambda cc: last_sync_moment(cc) or 0.0)

    def _rebuild_import_host_menu(self):
        """Fill the host menu the moment it is opened, from the chains as they stand then."""
        self.import_host_menu.clear()
        groups = self._host_import_groups()
        if not groups:
            # The button is still there to open, because the answer to "which machine can I import
            # settings from here?" is a sentence rather than a button that does nothing.
            nowhere = self.import_host_menu.addAction("No chain on this PC follows another machine")
            nowhere.setEnabled(False)
            return
        for addr, chains in groups:
            chain_for_fetch = self._host_import_chain(chains)
            names = [str(cc.get('name') or 'unnamed chain') for cc in chains]
            shown = ", ".join(names[:HOST_IMPORT_CHAIN_NAMES_SHOWN])
            if len(names) > HOST_IMPORT_CHAIN_NAMES_SHOWN:
                shown += ", etc."
            where = addr or "Host address not known yet"
            entry = self.import_host_menu.addAction(f"{where} - Host of {shown}")
            entry.setToolTip(f"Ask {where} for its yt-msd settings and put them on this PC. It "
                             "overwrites this machine's entire config - theme, saved playlist, saved "
                             "search, download settings - and cannot be undone. This machine's own sync "
                             f"chains and local file paths are left alone. Asked through the chain "
                             f"'{chain_for_fetch.get('name') or 'unnamed chain'}'.")
            entry.triggered.connect(lambda chk=False, c=chain_for_fetch: self._import_config_from_host(c))

    def _import_config_from_host(self, cc: dict):
        """One entry of the host menu: the machine that chain reaches, asked for its settings."""
        import_settings = getattr(self.parent_app, 'import_config_from_host', None)
        if callable(import_settings):
            import_settings(cc)
        elif hasattr(self.parent_app, '_on_status_update'):
            self.parent_app._on_status_update("This window cannot import settings.", False, "#d9822b")

    def _sync_single_client_chain(self, cc: dict, mode: str = 'sync'):
        cid = cc.get('id')
        if cid in self.sync_threads and self.sync_threads[cid].isRunning():
            return

        cc['status'] = "Pushing..." if mode == 'push' else "Syncing..."
        self.parent_app.sync_progress_state[cid] = {'status': cc['status'], 'progress': ''}
        self.refresh_cards()

        chain_name = cc.get('name', 'Sync')

        thread = ClientSyncThread(
            cc,
            # None when the app this dialog belongs to cannot put a question on screen, which is how the
            # harness drives these windows; the worker then syncs the way it always did.
            decision_cb=make_sync_decision_cb(self.parent_app, chain_name),
            restore_code_cb=make_restore_code_cb(self.parent_app, chain_name),
            # The two halves of the push question, built the same way: a window that can ask on this
            # machine's screen, or nothing at all for a sync that has nobody to ask.
            push_confirm_cb=make_push_confirm_cb(self.parent_app, chain_name),
            push_code_cb=make_push_code_cb(self.parent_app, chain_name),
            mode=mode
        )

        self.sync_threads[cid] = thread

        def _on_status(txt):
            self.parent_app.sync_progress_state.setdefault(cid, {})['status'] = txt
            self._update_client_card_label(cid, "status_lbl", txt)
            if hasattr(self.parent_app, 'dl_progress_signal'):
                self.parent_app.dl_progress_signal.emit(f"[Sync: {chain_name}] {txt}")

        def _on_progress(done, total, filename, idx, total_items):
            pct = int(done / total * 100) if total > 0 else 0
            prog_txt = f"[{idx}/{total_items}] ({pct}%) {filename}"
            self.parent_app.sync_progress_state.setdefault(cid, {})['progress'] = prog_txt
            self._update_client_card_label(cid, "progress_lbl", prog_txt)
            if hasattr(self.parent_app, 'dl_progress_signal'):
                self.parent_app.dl_progress_signal.emit(f"[Sync: {chain_name}] {prog_txt}")

        def _on_finish(ok, msg, transferred, deleted):
            cc['status'] = "Up to date" if ok else f"Failed: {msg}"
            if ok:
                # A push on its own does not move this chain's last-synced moment.
                if mode != 'push':
                    cc['last_synced'] = time.time()
                if deletions_were_declined(msg):
                    # Say so on the status bar too: the card will read "Up to date" while the files the
                    # host stopped offering are still sitting in the folder.
                    if hasattr(self.parent_app, 'status_signal'):
                        self.parent_app.status_signal.emit(f"Sync Chain '{chain_name}': {msg}", False, "#FF8C00")
                elif host_was_rebuilt(msg):
                    # And the other way round: the card will read "Up to date" here as well, while what
                    # actually happened is that the other end of the chain was rebuilt from this folder.
                    # Nothing on this PC changed, so the card is not where that shows up.
                    if hasattr(self.parent_app, 'status_signal'):
                        self.parent_app.status_signal.emit(f"Sync Chain '{chain_name}': {msg}", False, "#1abd33")
                elif files_were_pushed(msg) or nothing_to_push(msg):
                    # The same reason as the two above. "Up to date" on the card is true of this machine
                    # and says nothing about the other one: a push wrote files onto a host, and a push
                    # that found nothing to write is worth saying out loud rather than going unmentioned
                    # behind a card that looks like a sync that did something.
                    if hasattr(self.parent_app, 'status_signal'):
                        self.parent_app.status_signal.emit(f"Sync Chain '{chain_name}': {msg}", False, "#1abd33")
            self.config_manager.save()

            self.parent_app.sync_progress_state.pop(cid, None)
            self._update_client_card_label(cid, "progress_lbl", "")
            self.refresh_cards()
            if self.parent_app.local_current_path == cc.get('folder_path'):
                # The synced folder may be a slow device: scan it on a worker thread instead of in front
                # of the UI.
                self.parent_app._refresh_local_list_async()
            if hasattr(self.parent_app, 'dl_progress_signal'):
                self.parent_app.dl_progress_signal.emit("")

        thread.status_signal.connect(_on_status)
        thread.progress_signal.connect(_on_progress)
        thread.finished_signal.connect(_on_finish)
        thread.start()

    def _sync_single_removable_chain(self, rc: dict):
        if hasattr(self.parent_app, '_auto_sync_removable_chain'):
            self.parent_app._auto_sync_removable_chain(rc)
            self.refresh_cards()

    def _update_client_card_label(self, chain_id: str, prop_name: str, text: str):
        """Update a visible card's label (status_lbl or progress_lbl) by chain_id."""
        for i in range(self.cards_layout.count()):
            item = self.cards_layout.itemAt(i)
            if item and item.widget():
                w = item.widget()
                if w.property("chain_id") == chain_id:
                    lbl = w.property(prop_name)
                    if lbl:
                        try:
                            lbl.setText(text)
                        except RuntimeError:
                            pass  # widget deleted (dialog closed mid-sync)
                    break

    def _restore_in_progress_labels(self):
        """After refresh_cards(), re-populate status/progress labels for any currently running syncs."""
        state = getattr(self.parent_app, 'sync_progress_state', {})
        threads = getattr(self.parent_app, 'sync_threads', {})
        for cid, ps in state.items():
            thread = threads.get(cid)
            if thread and thread.isRunning():
                if ps.get('status'):
                    self._update_client_card_label(cid, "status_lbl", ps['status'])
                if ps.get('progress'):
                    self._update_client_card_label(cid, "progress_lbl", ps['progress'])

    def _force_sync_all(self):
        # 1. Sync all subscribed client chains
        for cc in self.config_manager.client_chains:
            self._sync_single_client_chain(cc)
        mount_state = getattr(self.parent_app, 'mount_state', {})
        for rc in list(getattr(self.parent_app, 'active_removable_drives', {}).values()):
            if mount_state.get(rc.get('folder_path', ''), True):
                self._sync_single_removable_chain(rc)
        # 3. Push update notification to clients of our hosted chains (force clients to sync)
        port = getattr(self.parent_app.sync_host_server, 'active_port', 0)
        if port > 0:
            codes = [str(hc.get('sync_code')) for hc in self.config_manager.hosted_chains if hc.get('sync_code')]
            # ... and the message that says what this click means at this end: every client of these
            # chains should run its whole normal pass.
            asked = [str(entry.get('sync_code')) for entry in advertised_chains(self.config_manager.hosted_chains)]

            def _notify(codes=codes, asked=asked, port=port):
                for code in codes:
                    send_lan_update_notification(code, port)
                send_lan_sync_request(port, asked)
            threading.Thread(target=_notify, daemon=True).start()
        if hasattr(self.parent_app, 'status_signal'):
            self.parent_app.status_signal.emit("Force Sync initiated: syncing clients & removable drives, notified LAN peers.", False, "#1abd33")


# --------------------------------------------------------------------------
# Restore Host: the windows a rebuild is decided in
# --------------------------------------------------------------------------


class SyncDeleteDecisionDialog(QDialog):
    """The box a client sync shows before deleting more tracks than its chain may delete unheard."""

    def __init__(self, parent_window, title: str, question: str):
        super().__init__(parent_window)
        self.parent_window = parent_window
        # What this window was closed with. It starts as 'keep' and stays that way if the window is
        # closed by its own X, by Escape, or by nobody reading it at all - which is the same answer a
        # confirmation box that timed out has always given.
        self.decision = SYNC_DECISION_KEEP
        self.setWindowTitle(title)
        self.setFixedSize(640, 460)
        self.setWindowFlags(self.windowFlags() | Qt.Tool)

        layout = QVBoxLayout(self)
        layout.setContentsMargins(20, 20, 20, 20)
        layout.setSpacing(12)

        heading = QLabel("THE HOST HAS STOPPED OFFERING THESE FILES")
        heading.setFont(QFont("Segoe UI Semibold", 11))
        layout.addWidget(heading)

        self.question_lbl = QLabel(question)
        self.question_lbl.setWordWrap(True)
        layout.addWidget(self.question_lbl)

        self.delete_note = QLabel("Deleting takes these files out of this folder on this PC. The host is not touched, "
                                  "and nothing here can bring them back.")
        self.delete_note.setWordWrap(True)
        self.delete_note.setStyleSheet("color: #C0392B; font-size: 11px;")
        layout.addWidget(self.delete_note)

        self.restore_note = QLabel("Restore Host turns it around instead: the host rebuilds its own copy from this "
                                   "folder, and nothing on this PC is deleted. The host shows a four-character code "
                                   "on its own screen first, and this PC has to type it in before anything is written.")
        self.restore_note.setWordWrap(True)
        self.restore_note.setStyleSheet("color: #888; font-size: 11px;")
        layout.addWidget(self.restore_note)

        layout.addStretch()

        buttons = QHBoxLayout()
        self.restore_btn = QPushButton("Restore Host")
        self.restore_btn.setMinimumWidth(140)
        self.restore_btn.setToolTip("Rebuild the host's copy from this PC's copy. Nothing here is deleted.")
        self.restore_btn.clicked.connect(lambda: self._choose(SYNC_DECISION_RESTORE))
        buttons.addWidget(self.restore_btn)
        buttons.addStretch()
        self.keep_btn = QPushButton("Keep Them")
        self.keep_btn.setToolTip("Leave every file exactly where it is and finish this sync.")
        self.keep_btn.clicked.connect(lambda: self._choose(SYNC_DECISION_KEEP))
        buttons.addWidget(self.keep_btn)
        self.delete_btn = QPushButton("Delete Them")
        self.delete_btn.setToolTip("Delete the files listed above from this folder.")
        self.delete_btn.clicked.connect(lambda: self._choose(SYNC_DECISION_DELETE))
        buttons.addWidget(self.delete_btn)
        layout.addLayout(buttons)

        # The safe answer is the one the window opens with, and the one Escape gives. A box that a sync
        # is waiting on has to be safe to walk away from.
        self.keep_btn.setDefault(True)
        self.keep_btn.setFocus()

    def _choose(self, decision: str):
        self.decision = decision
        self.accept()


class RestoreHostCodeDialog(QDialog):
    """The box on the client that asks for the four characters the host is showing on its own screen.
    Opened while that client's sync worker is parked mid-sync with its connection to the host still
    open.
    """

    def __init__(self, parent_window, title: str, host_label: str, chain_name: str = '',
                 purpose: str = 'restore'):
        super().__init__(parent_window)
        self.parent_window = parent_window
        self.host_label = str(host_label)
        self.chain_name = str(chain_name or '')
        # Which question this box is the second half of.
        self.purpose = 'push' if str(purpose) == 'push' else 'restore'
        pushing = self.purpose == 'push'
        # What was accepted, or None for "nobody typed anything". The sync reads anything else - a
        # cancelled window, a half-typed one - the same way.
        self.code: Optional[str] = None
        self.setWindowTitle(title)
        self.setFixedSize(560, 350)
        self.setWindowFlags(self.windowFlags() | Qt.Tool)

        layout = QVBoxLayout(self)
        layout.setContentsMargins(20, 20, 20, 20)
        layout.setSpacing(12)

        heading = QLabel("SEND THESE FILES TO THE HOST" if pushing else "REBUILD THE HOST FROM THIS PC")
        heading.setFont(QFont("Segoe UI Semibold", 11))
        layout.addWidget(heading)

        body = QLabel(f"{'This chain is pushing its own new files to ' + self.host_label}.\n\n"
                      "Nothing in this folder is deleted. The host decides which of these files it takes and how "
                      "many it will take at all, it keeps everything it already holds, and nothing on it is "
                      "changed or removed."
                      if pushing else
                      f"{'This chain is being restored from this PC to ' + self.host_label}.\n\n"
                      "Nothing in this folder is deleted. Files are copied from here onto the host, which keeps "
                      "anything it already holds and takes only what it is missing.")
        body.setWordWrap(True)
        layout.addWidget(body)

        ask = QLabel("Four characters are showing on the host's own screen. Type them here:")
        ask.setWordWrap(True)
        ask.setFont(QFont("Segoe UI Semibold", 10))
        layout.addWidget(ask)

        self.code_edit = QLineEdit()
        self.code_edit.setPlaceholderText("e.g. K7PZ")
        self.code_edit.setMaxLength(RESTORE_CODE_LENGTH)
        self.code_edit.setAlignment(Qt.AlignCenter)
        self.code_edit.setFont(QFont("Consolas", 18))
        self.code_edit.textChanged.connect(self._on_typed)
        layout.addWidget(self.code_edit)

        self.hint_lbl = QLabel(f"{RESTORE_CODE_LENGTH} characters, taken from the host's screen.")
        self.hint_lbl.setWordWrap(True)
        self.hint_lbl.setStyleSheet("color: #888; font-size: 11px;")
        layout.addWidget(self.hint_lbl)

        layout.addStretch()

        buttons = QHBoxLayout()
        buttons.addStretch()
        self.cancel_btn = QPushButton("Cancel")
        self.cancel_btn.setToolTip("Leave the host exactly as it is. Nothing on either PC is changed.")
        self.cancel_btn.clicked.connect(self.reject)
        buttons.addWidget(self.cancel_btn)
        self.restore_btn = QPushButton("Push To The Host" if pushing else "Restore The Host")
        self.restore_btn.setToolTip("Send these files to the host. Nothing on this PC is deleted, and nothing "
                                    "the host already has is replaced."
                                    if pushing else
                                    "Send this PC's copy to the host. Nothing on this PC is deleted.")
        self.restore_btn.clicked.connect(self._accept_code)
        # Nothing to accept yet, so nothing to press. The button becomes the default once there is.
        self.restore_btn.setEnabled(False)
        buttons.addWidget(self.restore_btn)
        layout.addLayout(buttons)

        self.code_edit.setFocus()

    def _on_typed(self, text: str):
        """Show whether what has been typed is a code, and only let it be pressed when it is."""
        upper = str(text or '').upper()
        if upper != str(text or ''):
            # Typed in lower case, which is what a keyboard gives. The code is compared upper case at
            # both ends, so this is the same characters - it just stops the box looking wrong.
            self.code_edit.blockSignals(True)
            self.code_edit.setText(upper)
            self.code_edit.blockSignals(False)
        if restore_code_shape(upper) is None:
            self.restore_btn.setEnabled(False)
            if str(upper or '').strip():
                self.hint_lbl.setText("That is not the code: four characters from the host's screen, with no I, O, 0 or 1.")
                self.hint_lbl.setStyleSheet("color: #C0392B; font-size: 11px;")
            else:
                self.hint_lbl.setText(f"{RESTORE_CODE_LENGTH} characters, taken from the host's screen.")
                self.hint_lbl.setStyleSheet("color: #888; font-size: 11px;")
            return
        self.restore_btn.setEnabled(True)
        self.restore_btn.setDefault(True)
        self.hint_lbl.setText("That is a code. The host will check it against the one on its screen.")
        self.hint_lbl.setStyleSheet("color: #1abd33; font-size: 11px;")

    def _accept_code(self):
        """Hand the typed code to the sync, or refuse to until what was typed is one."""
        code = restore_code_shape(self.code_edit.text())
        if code is None:
            self._on_typed(self.code_edit.text())
            return
        self.code = code
        self.accept()


class HostRestoreCodeDialog(QDialog):
    """The code a host shows when a client has asked it to rebuild itself from that client."""

    def __init__(self, parent_window, sync_code: str, chain_name: str, client_ip: str, code: str,
                 expires_in: float, on_cancel: Optional[Callable[[str, str], None]] = None,
                 purpose: str = 'restore'):
        super().__init__(parent_window)
        self.parent_window = parent_window
        self.sync_code = str(sync_code)
        self.chain_name = str(chain_name or 'Sync')
        self.client_ip = str(client_ip)
        self.code = str(code)
        self.on_cancel_cb = on_cancel
        # Which offer this window is showing a code for. A host can be asked to rebuild itself and asked
        # to take a handful of new files in the same minute, and the person reading these four
        # characters out loud has to know which of the two they are handing over.
        self.purpose = 'push' if str(purpose) == 'push' else 'restore'
        pushing = self.purpose == 'push'
        # Whether this window has already closed the offer, and whether it is going away for a reason
        # decided elsewhere (the client backed out, the rebuild started) rather than by somebody here
        # pressing Cancel.
        self.cancelled = False
        self.settled_by_program = False
        self.closed_reason = ''
        self.setWindowTitle(f"Push To Host - Code for {self.chain_name}" if pushing
                            else f"Restore Host - Code for {self.chain_name}")
        self.setFixedSize(540, 400)
        self.setWindowFlags(self.windowFlags() | Qt.Tool)

        layout = QVBoxLayout(self)
        layout.setContentsMargins(20, 20, 20, 20)
        layout.setSpacing(12)

        heading = QLabel("A CLIENT IS SENDING FILES TO THIS HOST" if pushing
                         else "A CLIENT IS ASKING TO REBUILD THIS HOST")
        heading.setFont(QFont("Segoe UI Semibold", 11))
        layout.addWidget(heading)

        body = QLabel(f"{self.client_ip} is waiting to push its own new files into Sync Chain '{self.chain_name}'.\n\n"
                      "Read these four characters to whoever is at that machine and type them in on it. Until they "
                      "are typed nothing here is written to, and this host takes only the files it does not already "
                      "hold and only up to the number its card allows."
                      if pushing else
                      f"{self.client_ip} is waiting to restore Sync Chain '{self.chain_name}' from its own copy.\n\n"
                      "Read these four characters to whoever is at that machine and type them in on it. Until they "
                      "are typed nothing here is written to and nothing here is deleted, and this host takes only "
                      "the files it does not already hold.")
        body.setWordWrap(True)
        layout.addWidget(body)

        self.code_lbl = QLabel(self.code)
        self.code_lbl.setFont(QFont("Consolas", 34))
        self.code_lbl.setAlignment(Qt.AlignCenter)
        self.code_lbl.setStyleSheet("color: #1abd33; letter-spacing: 6px; padding: 10px;")
        # Selectable, so it can be picked at and copied rather than only read out loud across a room.
        self.code_lbl.setTextInteractionFlags(Qt.TextSelectableByMouse)
        layout.addWidget(self.code_lbl)

        self.count_lbl = QLabel("")
        self.count_lbl.setWordWrap(True)
        self.count_lbl.setStyleSheet("color: #888; font-size: 11px;")
        layout.addWidget(self.count_lbl)

        self._seconds_left = max(0, int(round(float(expires_in))))
        self._show_time_left()
        self.count_timer = QTimer(self)
        self.count_timer.setInterval(1000)
        self.count_timer.timeout.connect(self._tick)
        self.count_timer.start()

        layout.addStretch()

        buttons = QHBoxLayout()
        self.copy_btn = QPushButton("Copy Code")
        self.copy_btn.clicked.connect(self._copy_code)
        buttons.addWidget(self.copy_btn)
        buttons.addStretch()
        self.cancel_btn = QPushButton("Cancel Push" if pushing else "Cancel Restore")
        self.cancel_btn.setToolTip("Close this code. The client waiting on it is told it is no longer open.")
        self.cancel_btn.clicked.connect(lambda: self._close_offer("cancelled here"))
        buttons.addWidget(self.cancel_btn)
        layout.addLayout(buttons)

    def _show_time_left(self):
        self.count_lbl.setText(f"This code is good for another {self._seconds_left} second(s). After that it is no "
                               "longer any use to the machine waiting on it.")

    def _tick(self):
        """One second of this offer's life gone, and a window that may have stopped being worth looking at."""
        self._seconds_left -= 1
        if self._seconds_left > 0:
            self._show_time_left()
            return
        self.count_timer.stop()
        self._close_offer("its time ran out")

    def _close_offer(self, reason: str):
        """Stop showing the code, and tell the server that showed it that nobody is going to use it.
        Only for as long as this window is the one that still owns the offer - `settled_elsewhere`
        has already handed it over, and the close it asks for arrives here as a closeEvent.
        """
        if self.cancelled or self.settled_by_program:
            return

        self.cancelled = True
        self.closed_reason = reason
        self.count_timer.stop()
        self.code_lbl.setStyleSheet("color: #888; letter-spacing: 6px; padding: 10px;")
        self.count_lbl.setText(f"{'Push' if self.purpose == 'push' else 'Restore'} not carried out - "
                               f"{reason}. Nothing was written to this host.")
        self.cancel_btn.setEnabled(False)
        self.copy_btn.setEnabled(False)
        if self.on_cancel_cb is not None:
            try:
                self.on_cancel_cb(self.sync_code, self.code)
            except Exception:
                pass

    def _copy_code(self):
        try:
            QApplication.clipboard().setText(self.code)
            self.count_lbl.setText("Code copied. Read it out, or paste it in on the machine waiting for it.")
        except Exception:
            pass

    def settled_elsewhere(self, reason: str):
        """Close this window because something elsewhere has already settled the offer.
        The client backed out, the code was named correctly and the rebuild is writing, or the
        rebuild finished.
        """
        if self.cancelled or self.settled_by_program:
            return
        self.settled_by_program = True
        self.closed_reason = reason
        self.count_timer.stop()
        self.close()

    def closeEvent(self, event):
        # Closed by its X, by Escape or by the window manager: nobody here is going to read this code
        # out, and an offer nobody is looking at is an offer nobody should be able to use.
        self._close_offer("the window was closed")
        super().closeEvent(event)


class PushToHostDialog(QDialog):
    """The box a Mirror sync shows before offering its own new files to its host."""

    def __init__(self, parent_window, title: str, question: str):
        super().__init__(parent_window)
        self.parent_window = parent_window
        # What this window was closed with. It starts as "don't push" and stays that way if the window
        # is closed by its own X, by Escape, or by nobody reading it at all: writing into another
        # machine's folder is not the default answer to a question nobody answered.
        self.confirmed = False
        self.setWindowTitle(title)
        self.setFixedSize(640, 470)
        self.setWindowFlags(self.windowFlags() | Qt.Tool)

        layout = QVBoxLayout(self)
        layout.setContentsMargins(20, 20, 20, 20)
        layout.setSpacing(12)

        heading = QLabel("THE HOST DOES NOT HAVE THESE FILES")
        heading.setFont(QFont("Segoe UI Semibold", 11))
        layout.addWidget(heading)

        self.question_lbl = QLabel(question)
        self.question_lbl.setWordWrap(True)
        layout.addWidget(self.question_lbl)

        self.push_note = QLabel("Pushing copies these files onto the host. The host keeps everything it already "
                                "holds, chooses which of these it takes and how many, and nothing on it is changed "
                                "or removed. It may need the code on its own screen first.")
        self.push_note.setWordWrap(True)
        self.push_note.setStyleSheet("color: #1abd33; font-size: 11px;")
        layout.addWidget(self.push_note)

        self.dont_note = QLabel("Not pushing leaves them here - and this is a Mirror chain, so the rest of this "
                                "sync deletes them from this folder to match the host. Whatever the host refuses to "
                                "take is deleted here too.")
        self.dont_note.setWordWrap(True)
        self.dont_note.setStyleSheet("color: #C0392B; font-size: 11px;")
        layout.addWidget(self.dont_note)

        layout.addStretch()

        buttons = QHBoxLayout()
        buttons.addStretch()
        self.dont_btn = QPushButton("Don't Push")
        self.dont_btn.setToolTip("Leave these files here and let this sync finish. A Mirror chain will delete them.")
        self.dont_btn.clicked.connect(lambda: self._choose(False))
        buttons.addWidget(self.dont_btn)
        self.push_btn = QPushButton("Push To Host")
        self.push_btn.setMinimumWidth(140)
        self.push_btn.setToolTip("Offer these files to the host. Nothing on this PC is deleted by the push itself.")
        self.push_btn.clicked.connect(lambda: self._choose(True))
        buttons.addWidget(self.push_btn)
        layout.addLayout(buttons)

        # The safe answer is the one the window opens with, and the one Escape gives. A box a sync is
        # waiting on has to be safe to walk away from.
        self.dont_btn.setDefault(True)
        self.dont_btn.setFocus()

    def _choose(self, confirmed: bool):
        self.confirmed = confirmed
        self.accept()


class HostPushTrustDialog(QDialog):
    """The box a host shows after a client has pushed files into it: this time, or from now on? The code
    was the permission for this push - somebody at this machine read it out, and the files are already
    down the wire and in the folder by the time this window appears.
    """

    def __init__(self, parent_window, chain_name: str, client_ip: str, what_happened: str = ''):
        super().__init__(parent_window)
        self.parent_window = parent_window
        self.chain_name = str(chain_name or 'Sync')
        self.client_ip = str(client_ip)
        self.what_happened = str(what_happened or '')
        # Whether this address is to be trusted for future pushes. False until somebody at this machine
        # says otherwise, which is the same answer a window closed without being read gives.
        self.trust = False
        self.setWindowTitle(f"Pushed Files - {self.chain_name}")
        self.setFixedSize(620, 440)
        self.setWindowFlags(self.windowFlags() | Qt.Tool)

        layout = QVBoxLayout(self)
        layout.setContentsMargins(20, 20, 20, 20)
        layout.setSpacing(12)

        heading = QLabel("A CLIENT HAS ADDED FILES TO THIS HOST")
        heading.setFont(QFont("Segoe UI Semibold", 11))
        layout.addWidget(heading)

        detail = self.what_happened or "its new files were written"
        body = QLabel(f"{self.client_ip} pushed into Sync Chain '{self.chain_name}': {detail}.\n\n"
                      "Everything it sent is already in the folder, and everything this host already had is "
                      "untouched - a push can only add.")
        body.setWordWrap(True)
        layout.addWidget(body)

        ask = QLabel("Should this PC be able to push here without typing a code again?")
        ask.setWordWrap(True)
        ask.setFont(QFont("Segoe UI Semibold", 10))
        layout.addWidget(ask)

        self.trust_note = QLabel("Trusting it means its next push writes into this folder with no code on this "
                                 "screen at all. Take that back from the \"Clients that may push without a code\" row "
                                 "on this chain's card.")
        self.trust_note.setWordWrap(True)
        self.trust_note.setStyleSheet("color: #888; font-size: 11px;")
        layout.addWidget(self.trust_note)

        self.once_note = QLabel("One time only means this push stands and nothing else does: the next time this "
                                "machine wants to push, it needs a code from this screen again.")
        self.once_note.setWordWrap(True)
        self.once_note.setStyleSheet("color: #888; font-size: 11px;")
        layout.addWidget(self.once_note)

        layout.addStretch()

        buttons = QHBoxLayout()
        buttons.addStretch()
        self.once_btn = QPushButton("One Time Only")
        self.once_btn.setToolTip("Leave this client needing a code for its next push.")
        self.once_btn.clicked.connect(lambda: self._choose(False))
        buttons.addWidget(self.once_btn)
        self.trust_btn = QPushButton("Trust This Client")
        self.trust_btn.setMinimumWidth(150)
        self.trust_btn.setToolTip("Let this address push into this chain without a code, until its permission is "
                                  "taken back on the chain's card.")
        self.trust_btn.clicked.connect(lambda: self._choose(True))
        buttons.addWidget(self.trust_btn)
        layout.addLayout(buttons)

        self.once_btn.setDefault(True)
        self.once_btn.setFocus()

    def _choose(self, trust: bool):
        self.trust = trust
        self.accept()
