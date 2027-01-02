# Open Source Software under the Apache License, Version 2.0
# Part of the yt-msd GUI package (yt_msd.sync.qr).
"""The codes a phone's camera is pointed at, and the words inside them.

A chain has always been joined by reading four digits off one screen and typing them into another. This
is the same four digits, carried in a picture instead of in a person's thumbs - and carried beside the
address and the port they belong to, which the old way never carried and which is the reason a scan of
the network exists at all.

One payload, said in one text::

    ytmsd-chains:1:{"ip":"192.168.1.20","port":63350,"host":"LIVINGROOM",
                    "chains":[{"code":"1234","name":"Front Room"}]}

The head is the app's own word and the payload's version, and the body is one JSON object. The keys are
short and the whole thing is one line, because every character drawn is a module a camera half a room
away has to resolve. The phone's side of this is `QrPayload.kt`, and it reads exactly this.
"""
import json
import socket
from typing import List, Optional, Tuple

# Drawn through Pillow, which this program already ships. `qrcode.image.pil` is named on its own because
# the compiled GUI has no imports a bundler can walk: `qrcode` reaches PIL's own drawing only when a
# picture is actually asked for, and a code that cannot be drawn is a feature that quietly stopped
# existing on the one build nobody tests by hand.
import qrcode
import qrcode.image.pil  # noqa: F401  the factory PIL draws with lives in this module
from PIL import Image

from PySide6.QtCore import Qt
from PySide6.QtGui import QColor, QIcon, QImage, QPainter, QPixmap

from yt_msd.sync.config import host_chain_is_visible
from yt_msd.sync.lan import get_local_ip
from yt_msd.sync.protocol import (QR_CHAINS_KEY, QR_CHAIN_CODE_KEY, QR_CHAIN_NAME_KEY,
                                   QR_HOST_IP_KEY, QR_HOST_NAME_KEY, QR_HOST_PORT_KEY,
                                   QR_PAYLOAD_PREFIX, QR_PAYLOAD_VERSION)

# The error correction a code is drawn with. `M` recovers from a quarter of a code being unreadable,
# which is a monitor at an angle, a phone with a fingerprint on its lens, and a screen with a window
# partway over it - the ordinary case of this, and the reason not to draw the smallest code available.
QR_ERROR_CORRECTION = qrcode.constants.ERROR_CORRECT_M

# Modules of clear space around the code, as the specification counts them. Four is the standard; two
# are drawn here and the rest of the quiet zone is the white the dialog draws the picture onto.
QR_BORDER_MODULES = 2

# How many modules wide a code this program draws is allowed to get, and the length of text that is
# roughly it. A name of any length is welcome in a chain, and a code too dense for a camera to read at
# arm's length is a code that does not work: past this length the one code holding every visible chain
# is drawn as one code per chain instead, and the guard in [render_qr_pixmap] is the last line, not the
# plan.
QR_MAX_PAYLOAD_CHARS = 300
QR_MAX_MODULES = 77


def qr_host_name() -> str:
    """What to call this machine to a person holding a phone.
    A `HELLO` answer already carries this word, and the host card already prints it; this is the same
    word, read off the same machine, and put on the code for the phone to print before a socket of
    anyone's has been opened.
    """
    try:
        return str(socket.gethostname() or '')
    except Exception:
        return ''


def qr_chain_entries(hosted_chains: List[dict], chain_id: Optional[str] = None,
                     visible_only: bool = True) -> List[dict]:
    """The chains a code can be made for, as a code wants them.
    The visibility answer is the one `advertised_chains` reads, because it is the same question: a code
    is handed to whoever is standing in front of the screen with a camera, which is the same stranger a
    broadcast is handed to. `chain_id` names one chain and asks for it whatever it says about itself -
    a person who pressed the press on a private chain's own card is not a stranger.
    """
    wanted = str(chain_id) if chain_id is not None else None
    entries = []
    for chain in (hosted_chains or []):
        code = str(chain.get('sync_code') or '').strip()
        if not code:
            continue
        if wanted is not None and str(chain.get('id')) != wanted:
            continue
        if visible_only and not host_chain_is_visible(chain):
            continue
        entries.append({'id': chain.get('id'), 'code': code,
                        'name': str(chain.get('name') or 'Audio Playlist')})
    return entries


def qr_payload_text(chains: List[dict], tcp_port: int, host_ip: Optional[str] = None,
                    host_name: Optional[str] = None) -> str:
    """The text of one code: this machine's address, and the chains it offers there.
    `host_ip` and `host_name` are there for a caller that has already read them, and for the checks that
    need the text to say something they can pin it on; nothing else names them.
    """
    body = {
        QR_HOST_IP_KEY: host_ip if host_ip is not None else get_local_ip(),
        QR_HOST_PORT_KEY: int(tcp_port),
        QR_HOST_NAME_KEY: qr_host_name() if host_name is None else host_name,
        QR_CHAINS_KEY: [{QR_CHAIN_CODE_KEY: str(entry['code']),
                         QR_CHAIN_NAME_KEY: str(entry.get('name') or '')}
                        for entry in chains],
    }
    return (QR_PAYLOAD_PREFIX + str(QR_PAYLOAD_VERSION) + ':'
            + json.dumps(body, separators=(',', ':')))


def qr_codes_words(entries: List[dict]) -> str:
    """The codes themselves, in the words to print under a picture of them.
    A person holding a phone at arm's length is being asked to trust a picture; the four digits, said
    out under it, are the same chain said in a way a thumb can type if the camera cannot manage it.
    """
    return "   ".join(str(entry['code']) for entry in entries)


def qr_codes_for(hosted_chains: List[dict], tcp_port: int,
                 chain_id: Optional[str] = None) -> List[Tuple[str, str, str]]:
    """The codes to put on a screen: each one a caption to print over it, the text drawn in it, and the
    digits to print under it.
    `chain_id` names one chain's own code. Named nothing, it is the one code holding every chain this
    machine is willing to be found by - the code a phone is pointed at once instead of four times.
    Nothing at all is the answer for a machine hosting nothing of that kind, and for a machine whose
    host has no port open yet: a code that leads to a closed port is a code that wastes a scan.
    """
    if tcp_port <= 0:
        return []
    entries = qr_chain_entries(hosted_chains, chain_id=chain_id,
                               visible_only=(chain_id is None))
    if not entries:
        return []
    payload = qr_payload_text(entries, tcp_port)
    if len(entries) == 1:
        return [(entries[0]['name'], payload, qr_codes_words(entries))]
    if len(payload) <= QR_MAX_PAYLOAD_CHARS:
        return [("%d chains on %s" % (len(entries), qr_host_name() or "this machine"),
                 payload, qr_codes_words(entries))]
    # Too many chains for one picture. One code apiece, which a person scans one at a time - the
    # alternative is a picture no camera this side of a document scanner can read.
    return [(entry['name'], qr_payload_text([entry], tcp_port), str(entry['code']))
            for entry in entries]


def _fitted_qrcode(text: str):
    """The code `text` needs, sized to fit it, or nothing at all when that code has grown past what a
    camera can be pointed at.
    One answer to one question, asked both by the caller deciding between one code for everything and one
    apiece and by the drawer that refuses to draw a third of a screen of dots.
    """
    try:
        code = qrcode.QRCode(version=None, error_correction=QR_ERROR_CORRECTION,
                             box_size=1, border=QR_BORDER_MODULES)
        code.add_data(text)
        code.make(fit=True)
    except Exception:
        return None
    return code if len(code.get_matrix()) <= QR_MAX_MODULES else None


def qr_payload_is_drawable(text: str) -> bool:
    """Whether this text fits a code a camera can be pointed at - asked without drawing a picture of it,
    which is what lets a caller choose between one code for everything and one apiece before it has a
    screen to put either on.
    """
    return _fitted_qrcode(text) is not None


def render_qr_pixmap(text: str, pixels: int) -> Optional[QPixmap]:
    """The code, as a picture `pixels` square or a little under it, and nothing at all if it cannot be
    drawn.
    Drawn one module to the pixel and then scaled up whole, because a code made by asking a library for
    a box size is a code whose modules land on fractional pixels, and a module that is half a pixel wide
    and half a pixel grey is a module a camera reads wrong.
    """
    code = _fitted_qrcode(text)
    if code is None:
        return None
    try:
        image = code.make_image(fill_color='black', back_color='white').get_image().convert('L')
        modules = image.size[0]
        scale = max(1, pixels // modules)
        if scale > 1:
            image = image.resize((modules * scale, modules * scale), Image.NEAREST)
        # Grayscale8 rather than a bitmap: a 1-bit PIL image has no byte buffer to hand a QImage, and
        # widening it to RGB to get one would be three bytes a black-or-white picture does not need.
        grey = QImage(image.tobytes(), image.size[0], image.size[1], image.size[0],
                      QImage.Format_Grayscale8)
        # Copied, because `grey` above borrows the buffer `image` owns, and `image` is a local.
        return QPixmap.fromImage(grey.copy())
    except Exception:
        return None


# A code drawn as a picture too small to read, for the presses that make one: three finder squares and
# a scatter, on the seven-by-seven grid a small code is drawn on, in the exact shape a camera would be
# pointed at if the pixels were big enough. The word for what a press does, written in the thing itself.
_GLYPH = ("1110111",
          "1010101",
          "1110111",
          "0001000",
          "1110101",
          "1010010",
          "1110010")


def qr_glyph_pixmap(pixels: int = 18, colour: str = '#e6e6e6') -> QPixmap:
    """The mark of a code, on a square of `pixels`, for a press to carry."""
    pixmap = QPixmap(pixels, pixels)
    pixmap.fill(Qt.transparent)
    painter = QPainter(pixmap)
    try:
        painter.setRenderHint(QPainter.Antialiasing, False)
        # One module spare around the pattern, so the finder squares do not run into the press's edge.
        cell = max(1, pixels // (len(_GLYPH) + 1))
        offset = (pixels - cell * len(_GLYPH)) // 2
        painter.setPen(Qt.NoPen)
        painter.setBrush(QColor(colour))
        for row, modules in enumerate(_GLYPH):
            for column, module in enumerate(modules):
                if module == '1':
                    painter.drawRect(offset + column * cell, offset + row * cell, cell, cell)
    finally:
        painter.end()
    return pixmap


def qr_press_icon(pixels: int = 18, colour: str = '#e6e6e6') -> QIcon:
    """A press's icon: [qr_glyph_pixmap], in the colour of the words beside it."""
    return QIcon(qr_glyph_pixmap(pixels=pixels, colour=colour))
